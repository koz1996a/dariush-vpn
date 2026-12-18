package kittoku.osc.server

import android.app.Activity
import android.app.AlertDialog
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.SSLCertificateSocketFactory
import android.widget.Toast
import androidx.preference.PreferenceManager
import java.io.BufferedInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.roundToInt

internal object VpnSpeedTester {
    private const val DOWNLOAD_BYTES = 2097152
    private const val UPLOAD_BYTES = 524288
    private const val SAMPLE_COUNT = 3
    private const val TEST_HOST = "www.cloudflare.com"

    private data class Timing(
        val dnsMs: Long,
        val tcpMs: Long,
        val tlsMs: Long,
        val ttfbMs: Long
    )

    fun run(activity: Activity) {
        val manager = activity.getSystemService(ConnectivityManager::class.java)
        val network = manager.activeNetwork
        val caps = network?.let { manager.getNetworkCapabilities(it) }
        if (network == null || caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
            Toast.makeText(activity, "ابتدا VPN را وصل کن؛ سپس تست سرعت را اجرا کن.", Toast.LENGTH_LONG).show()
            return
        }

        Toast.makeText(activity, "تست چندمرحله‌ای VPN آغاز شد؛ حدود 2.5MB مصرف می‌شود.", Toast.LENGTH_LONG).show()
        Thread {
            val result = runCatching { measure(network, activity) }
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                val message = result.getOrElse { "تست ناموفق: ${it.message ?: it.javaClass.simpleName}" }
                AlertDialog.Builder(activity)
                    .setTitle("گزارش تست واقعی VPN")
                    .setMessage(message)
                    .setPositiveButton("باشه", null)
                    .show()
            }
        }.start()
    }

    private fun median(values: List<Long>): Long {
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun measureStages(network: Network): Timing {
        val dnsStart = System.nanoTime()
        val address = network.getAllByName(TEST_HOST).firstOrNull()
            ?: error("DNS returned no address")
        val dnsMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - dnsStart)

        val raw = Socket()
        var ssl: SSLSocket? = null
        try {
            network.bindSocket(raw)
            val tcpStart = System.nanoTime()
            raw.connect(InetSocketAddress(address, 443), 10000)
            val tcpMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - tcpStart)

            ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(raw, TEST_HOST, 443, true) as SSLSocket
            ssl.soTimeout = 10000
            val params: SSLParameters = ssl.sslParameters
            params.serverNames = listOf(SNIHostName(TEST_HOST))
            params.endpointIdentificationAlgorithm = "HTTPS"
            ssl.sslParameters = params

            val tlsStart = System.nanoTime()
            ssl.startHandshake()
            val tlsMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - tlsStart)

            val request = "GET /cdn-cgi/trace HTTP/1.1\r\nHost: $TEST_HOST\r\nConnection: close\r\nCache-Control: no-cache\r\nUser-Agent: DariushVPN-SpeedTest/2.0\r\n\r\n"
            val output = ssl.outputStream
            output.write(request.toByteArray(Charsets.US_ASCII))
            output.flush()

            val input = BufferedInputStream(ssl.inputStream)
            val ttfbStart = System.nanoTime()
            val first = input.read()
            if (first < 0) error("HTTPS response was empty")
            val ttfbMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ttfbStart)
            if (first !in 0..255) error("Invalid HTTPS response")
            return Timing(dnsMs, tcpMs, tlsMs, ttfbMs)
        } finally {
            runCatching { ssl?.close() }
            runCatching { raw.close() }
        }
    }

    private fun measure(network: Network, activity: Activity): String {
        val samples = (1..SAMPLE_COUNT).map { measureStages(network) }
        val dns = median(samples.map { it.dnsMs })
        val tcp = median(samples.map { it.tcpMs })
        val tls = median(samples.map { it.tlsMs })
        val ttfb = median(samples.map { it.ttfbMs })

        val downStart = System.nanoTime()
        var received = 0L
        val download = (network.openConnection(java.net.URL("https://speed.cloudflare.com/__down?bytes=$DOWNLOAD_BYTES")) as java.net.HttpURLConnection)
        download.connectTimeout = 10000
        download.readTimeout = 15000
        download.setRequestProperty("Cache-Control", "no-cache")
        try {
            download.requestMethod = "GET"
            if (download.responseCode !in 200..299) error("Download HTTP ${download.responseCode}")
            download.inputStream.use { stream ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    received += count
                }
            }
        } finally {
            download.disconnect()
        }
        val downSeconds = (System.nanoTime() - downStart) / 1_000_000_000.0
        if (received <= 0 || downSeconds <= 0) error("Download data unavailable")
        val downMbps = received * 8.0 / downSeconds / 1_000_000.0

        val payload = ByteArray(UPLOAD_BYTES)
        val upStart = System.nanoTime()
        val upload = (network.openConnection(java.net.URL("https://speed.cloudflare.com/__up")) as java.net.HttpURLConnection)
        upload.connectTimeout = 10000
        upload.readTimeout = 15000
        upload.setRequestProperty("Cache-Control", "no-cache")
        try {
            upload.requestMethod = "POST"
            upload.doOutput = true
            upload.setFixedLengthStreamingMode(payload.size)
            upload.outputStream.use { it.write(payload); it.flush() }
            if (upload.responseCode !in 200..299) error("Upload HTTP ${upload.responseCode}")
            upload.inputStream.use { it.readBytes() }
        } finally {
            upload.disconnect()
        }
        val upSeconds = (System.nanoTime() - upStart) / 1_000_000_000.0
        if (upSeconds <= 0) error("Upload timing unavailable")
        val upMbps = payload.size * 8.0 / upSeconds / 1_000_000.0
        fun speed(value: Double) = "${(value * 10).roundToInt() / 10.0}"

        val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
        val host = prefs.getString("HOME_HOSTNAME", null)?.trim().orEmpty()
        val port = prefs.getString("SSL_PORT", "443")?.toIntOrNull() ?: 443
        if (host.isNotBlank()) {
            prefs.edit()
                .putFloat("DARIUSH_SPEED_${host}_${port}", downMbps.toFloat())
                .putLong("DARIUSH_SPEED_TIME_${host}_${port}", System.currentTimeMillis())
                .apply()
        }

        return "میانه $SAMPLE_COUNT نمونه (ms)\nDNS: ${dns}ms\nTCP: ${tcp}ms\nTLS: ${tls}ms\nزمان پاسخ HTTPS (TTFB): ${ttfb}ms\n\nسرعت واقعی تونل\nدانلود: ${speed(downMbps)} Mbps\nآپلود: ${speed(upMbps)} Mbps\n\nنتیجه برای سرور $host:$port ذخیره شد.\nحجم تست: ${received / 1024}KB دانلود + ${UPLOAD_BYTES / 1024}KB آپلود"
    }
}
