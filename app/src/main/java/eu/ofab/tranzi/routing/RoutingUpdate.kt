package eu.ofab.tranzi.routing

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate

/** Manifiesto publicado en ViaVLC junto a routing.bin. */
data class RoutingManifest(
    val version: String,
    val generatedAt: String,
    val expires: String?,
    val sha256: String,
    val size: Long,
    val url: String
) {
    companion object {
        fun parse(json: String): RoutingManifest? {
            fun str(key: String) =
                Regex("\"$key\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.get(1)
            val version = str("version") ?: return null
            val sha = str("sha256") ?: return null
            val url = str("url") ?: return null
            if (!url.startsWith("https://tranzi.of-ab.eu/")) return null
            val size = Regex("\"size\"\\s*:\\s*(\\d+)").find(json)
                ?.groupValues?.get(1)?.toLongOrNull() ?: return null
            return RoutingManifest(
                version, str("generated_at") ?: "", str("expires"), sha, size, url
            )
        }
    }
}

/** Lógica pura de decisión, testeable en JVM. */
object RoutingUpdatePolicy {
    fun shouldDownload(
        manifest: RoutingManifest,
        installedVersion: String?,
        today: LocalDate
    ): Boolean {
        if (manifest.version == installedVersion) return false
        val expires = manifest.expires?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (expires != null && expires.isBefore(today)) return false
        return true
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun isValid(bytes: ByteArray, manifest: RoutingManifest): Boolean =
        bytes.size.toLong() == manifest.size && sha256(bytes) == manifest.sha256.lowercase()
}

/**
 * Caché descargada de routing.bin en almacenamiento interno. Si algo falla
 * (red, hash, formato), la app sigue con el paquete incluido en el APK.
 */
object RoutingUpdateStore {
    const val MANIFEST_URL = "https://tranzi.of-ab.eu/static/routing/manifest.json"

    private fun dir(context: Context) = File(context.filesDir, "routing").apply { mkdirs() }
    private fun binFile(context: Context) = File(dir(context), "routing.bin")
    private fun manifestFile(context: Context) = File(dir(context), "manifest.json")

    fun installedManifest(context: Context): RoutingManifest? = runCatching {
        val f = manifestFile(context)
        if (!f.exists()) null else RoutingManifest.parse(f.readText())
    }.getOrNull()

    /** Datos descargados válidos, o null para usar el asset empaquetado. */
    fun cachedData(context: Context): RoutingData? = runCatching {
        val f = binFile(context)
        val m = installedManifest(context) ?: return null
        if (!f.exists()) return null
        val bytes = f.readBytes()
        if (!RoutingUpdatePolicy.isValid(bytes, m)) return null
        RoutingData.load(bytes)
    }.getOrNull()

    fun infoLine(context: Context, bundledGenerated: String?): String {
        val m = installedManifest(context)
        return if (m != null && binFile(context).exists()) {
            "Datos de rutas · ${m.version} · caduca ${m.expires ?: "?"} · descargados"
        } else {
            "Datos de rutas · incluidos en la app · generados ${bundledGenerated ?: "?"}"
        }
    }

    /** Comprueba el manifiesto y descarga si hay versión nueva. Devuelve los datos nuevos o null. */
    fun checkAndDownload(context: Context): RoutingData? = runCatching {
        val manifestJson = httpGet(MANIFEST_URL).toString(Charsets.UTF_8)
        val manifest = RoutingManifest.parse(manifestJson) ?: return null
        if (!RoutingUpdatePolicy.shouldDownload(
                manifest, installedManifest(context)?.version, LocalDate.now()
            )
        ) return null
        val bytes = httpGet(manifest.url)
        if (!RoutingUpdatePolicy.isValid(bytes, manifest)) return null
        val data = RoutingData.load(bytes) // valida formato antes de guardar
        val tmp = File(dir(context), "routing.bin.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(binFile(context))) {
            binFile(context).writeBytes(bytes); tmp.delete()
        }
        manifestFile(context).writeText(manifestJson)
        data
    }.getOrNull()

    private fun httpGet(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "TranziAndroid")
        try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}
