package kittoku.osc.server

import android.app.Activity
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

internal object VpnSpeedTester {
    private const val DOWNLOAD_BYTES = 524288
    private const val UPLOAD_BYTES = 131072

    fun run(activity: Activity) {
        val manager = activity.getSystemService(ConnectivityManager::class.java)
        val network = manager.activeNetwork
        val caps = network?.let { manager.getNetworkCapabilities(it) }
        if (network == null || caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
            Toast.makeText(activity, "ابتدا VPN را وصل کن؛ سپس تست سرعت را اجرا کن.", Toast.LENGTH_LONG).show()
            return
        }

        Toast.makeText(activity, "تست سرعت واقعی از داخل تونل VPN آغاز شد (حدود 640KB مصرف).", Toast.LENGTH_LONG).show()
        Thread {
            val result = runCatching { measure(network) }
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                val message = result.getOrElse { "تست ناموفق: ${it.message ?: it.javaClass.simpleName}" }
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun open(network: Network, address: String): HttpURLConnection {
        return (network.openConnection(URL(address)) as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "DariushVPN-SpeedTest/1.0")
        }
    }

    private fun measure(network: Network): String {
        val latencyStart = System.nanoTime()
        open(network, "https://www.cloudflare.com/cdn-cgi/trace").run {
            try {
                requestMethod = "GET"
                responseCode.also { code ->
                    if (code !in 200..299) error("Latency HTTP $code")
                }
                inputStream.use { stream -> val buffer = ByteArray(256); stream.read(buffer) }
            } finally { disconnect() }
        }
        val latency = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - latencyStart)

        val downStart = System.nanoTime()
        var received = 0L
        open(network, "https://speed.cloudflare.com/__down?bytes=$DOWNLOAD_BYTES").run {
            try {
                requestMethod = "GET"
                if (responseCode !in 200..299) error("Download HTTP $responseCode")
                inputStream.use { stream ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        received += count
                    }
                }
            } finally { disconnect() }
        }
        val downSeconds = (System.nanoTime() - downStart) / 1_000_000_000.0
        if (received <= 0 || downSeconds <= 0) error("Download data unavailable")
        val downMbps = received * 8.0 / downSeconds / 1_000_000.0

        val payload = ByteArray(UPLOAD_BYTES)
        val upStart = System.nanoTime()
        open(network, "https://speed.cloudflare.com/__up").run {
            try {
                requestMethod = "POST"
                doOutput = true
                setFixedLengthStreamingMode(payload.size)
                outputStream.use { it.write(payload); it.flush() }
                if (responseCode !in 200..299) error("Upload HTTP $responseCode")
                inputStream.use { it.readBytes() }
            } finally { disconnect() }
        }
        val upSeconds = (System.nanoTime() - upStart) / 1_000_000_000.0
        if (upSeconds <= 0) error("Upload timing unavailable")
        val upMbps = payload.size * 8.0 / upSeconds / 1_000_000.0

        return "سرعت واقعی VPN\nپینگ HTTPS: ${latency}ms\nدانلود: ${(downMbps * 10).roundToInt() / 10.0} Mbps\nآپلود: ${(upMbps * 10).roundToInt() / 10.0} Mbps\nحجم تست: ${received / 1024}KB دانلود + ${UPLOAD_BYTES / 1024}KB آپلود"
    }
}
