# Tranzi para Android

App nativa en Kotlin (Jetpack Compose) para [Tranzi](https://tranzi.of-ab.eu),
el transporte público en tiempo real en un mapa, sin cuenta, sin publicidad
y sin rastreadores. Ciudades cubiertas: **Valencia** (EMT, Metrovalencia y
MetroBus), **Alicante** (TRAM d'Alacant) y **Barcelona** (TMB, autobús y
metro).

## Instalación

### F-Droid

Añade el repositorio de Tranzi a F-Droid para recibir actualizaciones automáticas:

https://tranzi.of-ab.eu/fdroid/repo?fingerprint=B8DD1763CCD07B6ED7BB8E955DD8EE00D23962190DA6B7A1AE25F82D799F712A

O manualmente: dirección `https://tranzi.of-ab.eu/fdroid/repo`, huella `B8DD1763CCD07B6ED7BB8E955DD8EE00D23962190DA6B7A1AE25F82D799F712A`.

## Funciones

- **Mapa principal** con paradas de autobús y estaciones de metro/tranvía.
  Busca una parada, lugar o dirección (OpenStreetMap) y la app centra el
  destino para confirmarlo; «Cómo llegar» dibuja la ruta sugerida en el
  mismo mapa con los colores oficiales de cada línea.
- **Enrutado en el dispositivo en Valencia** (RAPTOR propio) a partir de los
  datos GTFS oficiales de EMT València y Metrovalencia. Los datos de rutas se descargan
  y actualizan solos desde tranzi.of-ab.eu, con verificación de integridad,
  y la app sigue funcionando con los datos ya descargados o los incluidos.
- **Próximas llegadas en tiempo real** y paradas favoritas guardadas en el
  dispositivo.
- **Widget de pantalla de inicio** con las próximas llegadas de hasta 4
  paradas favoritas, con refresco manual y automático.

## Datos y servicios

- Llegadas en tiempo real: servicio propio en `tranzi.of-ab.eu` (y el
  geoportal de EMT València para las llegadas de autobús).
- Búsqueda de lugares: Nominatim / OpenStreetMap.
- Mapas: OpenStreetMap (osmdroid).
- `app/src/main/assets/routing.bin` es un fichero de datos generado con
  `tools/build_routing_data.py` desde los GTFS oficiales de EMT València y
  Metrovalencia; no es código ejecutable.

La ubicación solo se usa en el dispositivo para centrar el mapa y calcular
rutas desde donde estás. No se envía a ningún servidor de analítica ni de
terceros.

## Permisos

- Ubicación: centrar el mapa y rutas desde tu posición.
- Internet: llegadas en tiempo real, búsqueda y actualización de datos.
- Alarmas exactas, arranque y exención de optimización de batería: que el
  widget se refresque a tiempo en ROMs agresivas (p. ej. HyperOS/MIUI).

## Compilar

Requiere JDK 17 y el Android SDK (compileSdk 34, minSdk 26).

```sh
./gradlew testDebugUnitTest assembleDebug
```

El APK queda en `app/build/outputs/apk/debug/`.

## Licencia

Copyright © 2026 Marcos Albernaz Bicho.

Este programa es software libre: puedes redistribuirlo y/o modificarlo bajo
los términos de la **GNU Affero General Public License, versión 3**
(AGPL-3.0-only), tal como la publica la Free Software Foundation. Ver
[LICENSE](LICENSE).

La fuente Outfit incluida en `app/src/main/res/font/` es © 2021 The Outfit
Project Authors y se distribuye bajo la SIL Open Font License 1.1; ver
[licenses/Outfit-OFL.txt](licenses/Outfit-OFL.txt).
