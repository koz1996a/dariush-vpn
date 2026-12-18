package kittoku.osc.server

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kittoku.osc.service.SstpVpnService
import java.net.HttpURLConnection
import java.net.URL

internal object AutoSpeedMonitor {
    data class Result(
        val currentMbps: Double,
        val bestHost: String,
        val bestPort: Int,
        val bestMbps: Double
    )

    fun check(service: SstpVpnService): Result? {
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(service)
        val manager = service.getSystemService(ConnectivityManager::class.java)
        val network = manager.activeNetwork ?: return null
        val caps = manager.getNetworkCapabilities(network) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null

        val host = prefs.getString("HOME_HOSTNAME", null)?.trim().orEmpty()
        val port = prefs.getString("SSL_PORT", "443")?.toIntOrNull() ?: 443
        if (host.isBlank()) return null

        val url = URL("https://speed.cloudflare.com/__down?bytes=2097152")
        val started = System.nanoTime()
        var received = 0L
        val connection = network.openConnection(url) as HttpURLConnection
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    received += count
                }
            }
        } finally {
            connection.disconnect()
        }
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0
        if (received < 1048576L || seconds <= 0.0) return null
        val current = received * 8.0 / seconds / 1_000_000.0
        val now = System.currentTimeMillis()
        prefs.edit()
            .putFloat("DARIUSH_SPEED_${host}_${port}", current.toFloat())
            .putLong("DARIUSH_SPEED_TIME_${host}_${port}", now)
            .apply()

        val known = prefs.getStringSet("DARIUSH_KNOWN_SERVERS", emptySet())?.toSet().orEmpty()
        val best = known.mapNotNull { key ->
            val candidatePort = key.substringAfterLast(':', "").toIntOrNull() ?: return@mapNotNull null
            val candidateHost = key.substringBeforeLast(':')
            if (candidateHost.isBlank() || !candidateHost.contains("public", ignoreCase = true) || (candidateHost == host && candidatePort == port)) return@mapNotNull null
            val age = now - prefs.getLong("DARIUSH_SPEED_TIME_${candidateHost}_${candidatePort}", 0L)
            if (age !in 0..86_400_000L) return@mapNotNull null
            val speed = prefs.getFloat("DARIUSH_SPEED_${candidateHost}_${candidatePort}", -1f)
            if (speed <= 0f) null else Triple(candidateHost, candidatePort, speed.toDouble())
        }.maxByOrNull { it.third } ?: return null

        return Result(current, best.first, best.second, best.third)
    }
}
