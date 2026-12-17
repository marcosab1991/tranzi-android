#!/usr/bin/env python3
"""
Pipeline GTFS -> binario compacto de rutas para la app Tranzi (RAPTOR local).

Descarga los GTFS oficiales de EMT València (portal de datos abiertos del
Ayuntamiento, CC BY 4.0) y Metrovalencia/FGV, los fusiona y escribe
app/src/main/assets/routing.bin en el formato TRNZ v1 que lee
eu.ofab.tranzi.routing.RoutingData.

Idea de compresión (Valencia es una red pequeña):
  - Los viajes se agrupan por patrón (ruta + secuencia de paradas); la
    secuencia se guarda una sola vez por patrón.
  - Viajes idénticos (mismo patrón y mismos horarios) en servicios distintos
    se deduplican fusionando sus servicios: EMT publica 62.321 viajes en el
    periodo pero solo ~8.000 circulan un día dado.
  - Cada servicio se guarda como bitset de fechas activas sobre la ventana
    del feed (calendar.txt + calendar_dates.txt ya expandidos).
  - Horarios como varints: primera salida en segundos desde medianoche del
    día de servicio (puede pasar de 24:00) y deltas entre paradas.
    Se usa departure_time; la llegada a una parada se aproxima con su
    departure_time (el dwell es de segundos).

Uso:
  python3 tools/build_routing_data.py                # descarga y genera
  python3 tools/build_routing_data.py --emt emt.zip --metro metro.zip
  python3 tools/build_routing_data.py --out /ruta/routing.bin

Pensado para correr semanalmente en el servidor (cron) y publicar el
routing.bin resultante; la app lo lleva empaquetado como asset y en el
futuro puede descargarlo y cachearlo sin actualizar el APK.
"""
import argparse
import collections
import csv
import datetime
import io
import json
import hashlib
import struct
import sys
import urllib.request
import zipfile

EMT_CKAN = ("https://opendata.vlci.valencia.es/api/3/action/package_show"
            "?id=google-transit-lines-stops-bus-schedules")
METRO_URL = "https://www.metrovalencia.es/google_transit_feed/google_transit.zip"

MODE_BUS = 0
MODE_METRO = 1


def download(url):
    req = urllib.request.Request(url, headers={"User-Agent": "TranziRoutingPipeline/1.0"})
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read()


def emt_zip_bytes():
    pkg = json.loads(download(EMT_CKAN))
    for res in pkg["result"]["resources"]:
        if (res.get("format") or "").upper() == "ZIP":
            print(f"EMT GTFS: {res['url']}")
            return download(res["url"])
    raise SystemExit("No se encontró recurso ZIP en el dataset EMT")


def read_csv(z, name):
    if name not in z.namelist():
        return []
    with io.TextIOWrapper(z.open(name), encoding="utf-8-sig") as f:
        return [{k.strip(): (v.strip() if isinstance(v, str) else v)
                 for k, v in row.items() if k} for row in csv.DictReader(f)]


def parse_time(s):
    h, m, sec = s.split(":")
    return int(h) * 3600 + int(m) * 60 + int(sec)


def service_active_dates(z):
    """service_id -> set[date] expandiendo calendar + calendar_dates."""
    active = collections.defaultdict(set)
    weekdays = ["monday", "tuesday", "wednesday", "thursday",
                "friday", "saturday", "sunday"]
    for row in read_csv(z, "calendar.txt"):
        start = datetime.datetime.strptime(row["start_date"], "%Y%m%d").date()
        end = datetime.datetime.strptime(row["end_date"], "%Y%m%d").date()
        mask = [row[d] == "1" for d in weekdays]
        d = start
        while d <= end:
            if mask[d.weekday()]:
                active[row["service_id"]].add(d)
            d += datetime.timedelta(days=1)
    for row in read_csv(z, "calendar_dates.txt"):
        d = datetime.datetime.strptime(row["date"], "%Y%m%d").date()
        if row["exception_type"] == "1":
            active[row["service_id"]].add(d)
        else:
            active[row["service_id"]].discard(d)
    return {sid: dates for sid, dates in active.items() if dates}


class Feed:
    def __init__(self, data, mode, label):
        self.z = zipfile.ZipFile(io.BytesIO(data))
        self.mode = mode
        self.label = label
        self.stops = read_csv(self.z, "stops.txt")
        self.routes = read_csv(self.z, "routes.txt")
        self.trips = read_csv(self.z, "trips.txt")
        self.services = service_active_dates(self.z)
        info = read_csv(self.z, "feed_info.txt")
        self.feed_start = info[0]["feed_start_date"] if info else "?"
        self.feed_end = info[0]["feed_end_date"] if info else "?"
        print(f"{label}: {len(self.stops)} paradas, {len(self.routes)} rutas, "
              f"{len(self.trips)} viajes, {len(self.services)} servicios, "
              f"feed {self.feed_start}..{self.feed_end}")


def build(feeds):
    stops = []          # (mode, lat, lng, gtfs_id, name)
    stop_index = {}     # (feed_label, gtfs_id) -> idx
    routes = []         # (mode, color_rgb|-1, short, long)
    route_index = {}    # (feed_label, route_id) -> idx
    services = []       # set[date]
    service_index = {}  # (feed_label, service_id) -> idx

    all_dates = set()
    for feed in feeds:
        for dates in feed.services.values():
            all_dates |= dates
    date_start = min(all_dates)
    date_end = max(all_dates)
    num_days = (date_end - date_start).days + 1
    print(f"Ventana de fechas: {date_start} .. {date_end} ({num_days} días)")

    for feed in feeds:
        for s in feed.stops:
            try:
                lat, lng = float(s["stop_lat"]), float(s["stop_lon"])
            except (ValueError, KeyError):
                continue
            stop_index[(feed.label, s["stop_id"])] = len(stops)
            stops.append((feed.mode, lat, lng, s["stop_id"], s["stop_name"]))
        for r in feed.routes:
            color = r.get("route_color") or ""
            rgb = int(color, 16) if len(color) == 6 else -1
            route_index[(feed.label, r["route_id"])] = len(routes)
            routes.append((feed.mode, rgb, r.get("route_short_name") or r["route_id"],
                           r.get("route_long_name") or ""))
        for sid, dates in feed.services.items():
            service_index[(feed.label, sid)] = len(services)
            services.append(dates)

    patterns = []       # (route_idx, headsign, tuple[stop_idx])
    pattern_index = {}
    # (pattern_idx, times tuple) -> set[service_idx]
    dedup_trips = {}

    for feed in feeds:
        trip_meta = {}
        for t in feed.trips:
            if t["service_id"] not in feed.services:
                continue
            if (feed.label, t["route_id"]) not in route_index:
                continue
            trip_meta[t["trip_id"]] = t
        # stop_times en streaming, agrupados por trip_id (vienen ordenados
        # por viaje en ambos feeds; aun así acumulamos y ordenamos por seq).
        per_trip = collections.defaultdict(list)
        with io.TextIOWrapper(feed.z.open("stop_times.txt"), encoding="utf-8-sig") as f:
            for row in csv.DictReader(f):
                tid = row["trip_id"].strip()
                if tid not in trip_meta:
                    continue
                sidx = stop_index.get((feed.label, row["stop_id"].strip()))
                if sidx is None:
                    continue
                dep = row["departure_time"].strip() or row["arrival_time"].strip()
                if not dep:
                    continue
                per_trip[tid].append((int(row["stop_sequence"]), sidx, parse_time(dep)))
        kept = 0
        for tid, entries in per_trip.items():
            entries.sort()
            # Quita paradas repetidas consecutivas y tiempos que retroceden.
            seq, times = [], []
            for _, sidx, t in entries:
                if seq and seq[-1] == sidx:
                    continue
                if times and t < times[-1]:
                    t = times[-1]
                seq.append(sidx)
                times.append(t)
            if len(seq) < 2:
                continue
            meta = trip_meta[tid]
            ridx = route_index[(feed.label, meta["route_id"])]
            key = (ridx, tuple(seq))
            pidx = pattern_index.get(key)
            if pidx is None:
                pidx = len(patterns)
                pattern_index[key] = pidx
                patterns.append([ridx, meta.get("trip_headsign") or "", tuple(seq),
                                 collections.Counter()])
            patterns[pidx][3][meta.get("trip_headsign") or ""] += 1
            sidx_service = service_index[(feed.label, meta["service_id"])]
            dedup_trips.setdefault((pidx, tuple(times)), set()).add(sidx_service)
            kept += 1
        print(f"{feed.label}: {kept} viajes con horarios utilizables")

    for p in patterns:
        p[1] = p[3].most_common(1)[0][0]
        del p[3]

    trips = sorted(dedup_trips.items(), key=lambda kv: (kv[0][0], kv[0][1][0]))
    print(f"Total: {len(stops)} paradas, {len(routes)} rutas, {len(services)} servicios, "
          f"{len(patterns)} patrones, {len(trips)} viajes deduplicados")
    return date_start, num_days, stops, routes, services, patterns, trips


def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def w_str(out, s):
    b = s.encode("utf-8")[:255]
    out.append(len(b))
    out += b


def serialize(date_start, num_days, stops, routes, services, patterns, trips):
    out = bytearray()
    out += b"TRNZ"
    out.append(1)  # versión
    out += struct.pack("<iH", date_start.toordinal() - 719163, num_days)  # epochDay
    generated = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d")
    w_str(out, generated)

    out += struct.pack("<H", len(stops))
    for mode, lat, lng, gtfs_id, name in stops:
        out.append(mode)
        out += struct.pack("<ii", round(lat * 1e6), round(lng * 1e6))
        w_str(out, gtfs_id)
        w_str(out, name)

    out += struct.pack("<H", len(routes))
    for mode, rgb, short, long_ in routes:
        out.append(mode)
        out += struct.pack("<i", rgb)
        w_str(out, short)
        w_str(out, long_)

    bitset_len = (num_days + 7) // 8
    out += struct.pack("<H", len(services))
    for dates in services:
        bits = bytearray(bitset_len)
        for d in dates:
            i = (d - date_start).days
            if 0 <= i < num_days:
                bits[i // 8] |= 1 << (i % 8)
        out += bits

    out += struct.pack("<H", len(patterns))
    for ridx, headsign, seq in patterns:
        out += struct.pack("<H", ridx)
        w_str(out, headsign)
        out += struct.pack("<H", len(seq))
        for sidx in seq:
            out += struct.pack("<H", sidx)

    out += struct.pack("<i", len(trips))
    for (pidx, times), service_set in trips:
        out += struct.pack("<H", pidx)
        out.append(len(service_set))
        for s in sorted(service_set):
            out += struct.pack("<H", s)
        out += varint(times[0])
        prev = times[0]
        for t in times[1:]:
            out += varint(t - prev)
            prev = t
    return bytes(out)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--emt", help="zip GTFS EMT local (si no, descarga)")
    ap.add_argument("--metro", help="zip GTFS Metrovalencia local (si no, descarga)")
    ap.add_argument("--out", default="app/src/main/assets/routing.bin")
    ap.add_argument("--manifest", help="escribe manifiesto JSON (versión/fecha/caducidad/sha256)")
    ap.add_argument("--url", default="https://tranzi.of-ab.eu/static/routing/routing.bin")
    args = ap.parse_args()

    emt_data = open(args.emt, "rb").read() if args.emt else emt_zip_bytes()
    metro_data = open(args.metro, "rb").read() if args.metro else download(METRO_URL)
    feeds = [Feed(emt_data, MODE_BUS, "EMT"), Feed(metro_data, MODE_METRO, "Metrovalencia")]
    blob = serialize(*build(feeds))
    with open(args.out, "wb") as f:
        f.write(blob)
    if args.manifest:
        sha = hashlib.sha256(blob).hexdigest()
        generated = datetime.datetime.now(datetime.timezone.utc)
        ends = [f.feed_end for f in feeds if f.feed_end not in ("?", "")]
        expires = min(ends) if ends else None
        manifest = {
            "version": generated.strftime("%Y-%m-%d") + "-" + sha[:8],
            "generated_at": generated.strftime("%Y-%m-%dT%H:%M:%SZ"),
            "expires": (f"{expires[:4]}-{expires[4:6]}-{expires[6:]}" if expires else None),
            "sha256": sha,
            "size": len(blob),
            "url": args.url,
        }
        with open(args.manifest, "w") as f:
            json.dump(manifest, f, indent=2)
        print("manifiesto:", manifest)
    import gzip
    print(f"{args.out}: {len(blob)/1e6:.2f} MB ({len(gzip.compress(blob))/1e6:.2f} MB gzip)")


if __name__ == "__main__":
    main()
