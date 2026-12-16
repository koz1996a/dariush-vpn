package kittoku.osc.server

import android.app.Activity
import android.content.SharedPreferences
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kittoku.osc.preference.OscPrefKey
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import java.util.Locale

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
                    val reason = result.exceptionOrNull()?.let { error ->
                        when (error) {
                            is UnknownHostException -> "خطای DNS؛ دامنه منبع پیدا نشد."
                            is SocketTimeoutException -> "پاسخ منبع بیش از حد طول کشید."
                            else -> error.message?.take(100) ?: error.javaClass.simpleName
                        }
                    } ?: "صفحه دریافت شد، اما سرور قابل‌تشخیصی در آن پیدا نشد."
                    AlertDialog.Builder(activity)
                        .setTitle("دریافت سرورها ناموفق بود")
                        .setMessage("$reason\n\nلطفاً بعداً دوباره تلاش کنید. این پیام به معنی خراب بودن اینترنت گوشی نیست.")
                        .setPositiveButton("باشه", null)
                        .show()
                    return@runOnUiThread
                }

                val labels = servers.map {
                    val ping = it.ping?.let { value -> "$value ms" } ?: "نامشخص"
                    "${it.country}  •  ${it.host}:${it.port}  •  $ping"
                }.toTypedArray()

                Toast.makeText(
                    activity,
                    "هشدار: سرورهای عمومی ممکن است ناپایدار باشند؛ برای اطلاعات حساس استفاده نکنید.",
                    Toast.LENGTH_LONG
                ).show()

                // Use a plain item list. Combining setMessage() with a choice list can
                // cause the message panel to occupy the dialog content on some devices.
                AlertDialog.Builder(activity)
                    .setTitle("انتخاب سرور رایگان SSTP (${servers.size})")
                    .setItems(labels) { dialog, which ->
                        val server = servers[which]
                        prefs.edit()
                            .putString(OscPrefKey.HOME_HOSTNAME.name, server.host)
                            .putInt(OscPrefKey.SSL_PORT.name, server.port)
                            .putString(OscPrefKey.HOME_USERNAME.name, "vpn")
                            .putString(OscPrefKey.HOME_PASSWORD.name, "vpn")
                            .apply()
                        onApplied()
                        Toast.makeText(activity, "سرور ${server.host} انتخاب شد؛ برای اتصال، کلید اتصال را بزنید.", Toast.LENGTH_LONG).show()
                        dialog.dismiss()
                    }
                    .setNegativeButton("بستن", null)
                    .show()
            }
        }.start()
    }

    private fun fetchServers(): List<Server> {
        fun download(address: String): String {
            val connection = (URL(address).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20000
                readTimeout = 25000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                setRequestProperty("Cache-Control", "no-cache")
            }
            return try {
                val status = connection.responseCode
                if (status !in 200..299) {
                    throw IllegalStateException("HTTP $status from ${URL(address).host}")
                }
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }

        // IPSpeed is tried first. If it blocks the app (HTTP 403), use the official VPN Gate list.
        val (html, vpnGateSource) = try {
            download("https://ipspeed.info/free-sstp.php") to false
        } catch (firstError: Exception) {
            try {
                download("https://www.vpngate.net/en/") to true
            } catch (fallbackError: Exception) {
                throw IllegalStateException(
                    "IPSpeed: ${firstError.message ?: firstError.javaClass.simpleName}; " +
                        "VPN Gate: ${fallbackError.message ?: fallbackError.javaClass.simpleName}"
                )
            }
        }

        if (html.length < 100) throw IllegalStateException("پاسخ منبع خالی یا ناقص است.")
        val rowRegex = Regex("""<tr\b[^>]*>(.*?)</tr>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val cellRegex = Regex("""<td\b[^>]*>(.*?)</td>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val tagRegex = Regex("<[^>]+>")
        val hostRegex = Regex("""(?i)(?:https?://)?([a-z0-9](?:[a-z0-9.-]*[a-z0-9])?\.opengw\.net)(?::(\d{1,5}))?""")
        val entityRegex = Regex("&(#x?[0-9a-f]+|[a-z]+);", RegexOption.IGNORE_CASE)

        fun clean(value: String): String = entityRegex.replace(
            tagRegex.replace(value, " ").replace("&nbsp;", " "),
        ) { match ->
            val entity = match.groupValues[1].lowercase(Locale.ROOT)
            when (entity) {
                "nbsp" -> " "
                "amp" -> "&"
                "quot" -> "\""
                "lt" -> "<"
                "gt" -> ">"
                else -> if (entity.startsWith("#")) {
                    runCatching {
                        val number = if (entity.startsWith("#x")) entity.drop(2).toInt(16) else entity.drop(1).toInt()
                        number.toChar().toString()
                    }.getOrDefault(" ")
                } else " "
            }
        }.trim()

        val tableServers = rowRegex.findAll(html).mapNotNull { row ->
            val rawRow = row.groupValues[1]
            if (vpnGateSource && !rawRow.contains("SSTP Hostname", ignoreCase = true)) {
                return@mapNotNull null
            }
            val rawCells = cellRegex.findAll(rawRow).map { it.groupValues[1] }.toList()
            val cells = rawCells.map(::clean)
            // VPN Gate rows list a general DDNS hostname before the SSTP column.
            // Read only the explicit "SSTP Hostname" cell so we keep its actual TCP port.
            val hostSource = if (vpnGateSource) {
                val marker = Regex("SSTP\\s*Hostname", RegexOption.IGNORE_CASE).find(rawRow)
                marker?.let { rawRow.substring(it.range.last + 1) }.orEmpty()
            } else rawRow
            val candidates = hostRegex.findAll(hostSource).map { match ->
                match.groupValues[1] to (match.groupValues[2].toIntOrNull() ?: 443)
            }.toList()
            val valid = candidates.firstOrNull { (host, port) ->
                port in 1..65535 && host.split('.').all { label ->
                    label.isNotEmpty() && label.length <= 63 &&
                        label.first().isLetterOrDigit() && label.last().isLetterOrDigit()
                }
            } ?: return@mapNotNull null

            val ping = Regex("""(\d{1,5})\s*ms""", RegexOption.IGNORE_CASE)
                .find(cells.joinToString(" "))?.groupValues?.get(1)?.toIntOrNull()
            val country = cells.firstOrNull { it.length in 2..40 && it.none(Char::isDigit) }
                ?.takeIf { it.isNotBlank() } ?: "نامشخص"
            Server(country, valid.first, valid.second, ping)
        }.toList()

        val fallbackServers = if (vpnGateSource || tableServers.isNotEmpty()) emptyList() else {
            hostRegex.findAll(html).mapNotNull { match ->
                val host = match.groupValues[1]
                val port = match.groupValues[2].toIntOrNull() ?: 443
                if (port !in 1..65535) null else Server("نامشخص", host, port, null)
            }.toList()
        }

        return (tableServers + fallbackServers)
            .distinctBy { "${it.host}:${it.port}" }
            .sortedBy { it.ping ?: Int.MAX_VALUE }
            .take(100)
    }
}
