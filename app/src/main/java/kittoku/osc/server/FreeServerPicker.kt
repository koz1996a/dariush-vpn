package kittoku.osc.server

import android.app.Activity
import android.content.SharedPreferences
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kittoku.osc.preference.OscPrefKey
import java.net.HttpURLConnection
import java.net.URL

internal object FreeServerPicker {
    private data class Server(
        val country: String,
        val host: String,
        val port: Int,
        val ping: Int?
    )

    fun show(activity: Activity, prefs: SharedPreferences, onApplied: () -> Unit) {
        Toast.makeText(activity, "در حال دریافت فهرست سرورها…", Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching { fetchServers() }
            activity.runOnUiThread {
                val servers = result.getOrNull().orEmpty()
                if (servers.isEmpty()) {
                    Toast.makeText(activity, "دریافت سرورها ناموفق بود؛ اتصال اینترنت یا سایت را بررسی کنید.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }

                val labels = servers.map {
                    val ping = it.ping?.let { value -> "$value ms" } ?: "نامشخص"
                    "${it.country}  •  ${it.host}:${it.port}  •  $ping"
                }.toTypedArray()

                AlertDialog.Builder(activity)
                    .setTitle("سرورهای رایگان SSTP")
                    .setMessage("سرور عمومی است؛ اطلاعات عبور vpn/vpn از منبع منتشر شده دریافت می‌شود. برای اطلاعات حساس از سرور ناشناس استفاده نکنید.")
                    .setSingleChoiceItems(labels, -1) { dialog, which ->
                        val server = servers[which]
                        prefs.edit()
                            .putString(OscPrefKey.HOME_HOSTNAME.name, server.host)
                            .putInt(OscPrefKey.SSL_PORT.name, server.port)
                            .putString(OscPrefKey.HOME_USERNAME.name, "vpn")
                            .putString(OscPrefKey.HOME_PASSWORD.name, "vpn")
                            .apply()
                        onApplied()
                        Toast.makeText(activity, "سرور انتخاب شد؛ برای اتصال، کلید اتصال را بزنید.", Toast.LENGTH_LONG).show()
                        dialog.dismiss()
                    }
                    .setNegativeButton("بستن", null)
                    .show()
            }
        }.start()
    }

    private fun fetchServers(): List<Server> {
        val connection = (URL("https://ipspeed.info/free-sstp.php").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("User-Agent", "DariushVPN/1.0 (Android)")
            setRequestProperty("Accept", "text/html")
        }

        val html = try {
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }

        val rowRegex = Regex("""<tr\\b[^>]*>(.*?)</tr>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val cellRegex = Regex("""<td\\b[^>]*>(.*?)</td>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val tagRegex = Regex("<[^>]+>")
        val hostRegex = Regex("""^([A-Za-z0-9.-]+)(?::(\\d{1,5}))?$""")

        return rowRegex.findAll(html).mapNotNull { row ->
            val cells = cellRegex.findAll(row.groupValues[1]).map { match ->
                match.groupValues[1].replace(tagRegex, " ").replace("&nbsp;", " ").replace("&#160;", " ").trim()
            }.toList()
            if (cells.size < 5) return@mapNotNull null

            val country = cells[1]
            val match = hostRegex.matchEntire(cells[2]) ?: return@mapNotNull null
            val host = match.groupValues[1]
            if (!host.endsWith(".opengw.net", ignoreCase = true)) return@mapNotNull null

            val port = match.groupValues[2].takeIf { it.isNotBlank() }?.toIntOrNull() ?: 443
            if (port !in 1..65535) return@mapNotNull null
            val ping = Regex("""(\\d+)\\s*ms""", RegexOption.IGNORE_CASE)
                .find(cells[4])?.groupValues?.get(1)?.toIntOrNull()

            Server(country, host, port, ping)
        }.distinctBy { "${it.host}:${it.port}" }
            .sortedBy { it.ping ?: Int.MAX_VALUE }
            .take(100)
            .toList()
    }
}
