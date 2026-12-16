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

                AlertDialog.Builder(activity)
                    .setTitle("سرورهای رایگان SSTP (${servers.size})")
                    .setMessage("سرورها از منبع عمومی دریافت شده‌اند و ممکن است ناپایدار باشند. برای اطلاعات حساس از سرور ناشناس استفاده نکنید.")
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
            connectTimeout = 20000
            readTimeout = 25000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
            setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            setRequestProperty("Cache-Control", "no-cache")
        }

        val html = try {
            val status = connection.responseCode
            if (status !in 200..299) {
                val detail = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }?.take(160).orEmpty()
                throw IllegalStateException("پاسخ سایت: HTTP $status ${detail}")
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }

        if (html.length < 100) throw IllegalStateException("پاسخ سایت خالی یا ناقص است.")
        val rowRegex = Regex("""<tr\b[^>]*>(.*?)</tr>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val cellRegex = Regex("""<td\b[^>]*>(.*?)</td>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val tagRegex = Regex("<[^>]+>")
        val hostRegex = Regex("""(?i)(?:https?://)?([a-z0-9](?:[a-z0-9.-]*[a-z0-9])?\.[a-z]{2,})(?::(\d{1,5}))?""")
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
            val rawCells = cellRegex.findAll(row.groupValues[1]).map { it.groupValues[1] }.toList()
            if (rawCells.isEmpty()) return@mapNotNull null
            val cells = rawCells.map(::clean)

            val candidates = cells.flatMap { cell ->
                hostRegex.findAll(cell).map { match ->
                    val host = match.groupValues[1].trim('.')
                    val port = match.groupValues[2].toIntOrNull() ?: 443
                    host to port
                }.toList()
            }
            val valid = candidates.firstOrNull { (host, port) ->
                host.endsWith(".opengw.net", true) &&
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

        // Fallback: some versions of the source render the server list without HTML <tr>/<td> rows.
        // Scan the complete response for the provider's hostnames so a changed table layout
        // does not make the app report an empty server list.
        val fallbackServers = if (tableServers.isNotEmpty()) emptyList() else {
            hostRegex.findAll(html).mapNotNull { match ->
                val host = match.groupValues[1].trim('.')
                val port = match.groupValues[2].toIntOrNull() ?: 443
                if (!host.endsWith(".opengw.net", true) || port !in 1..65535) {
                    null
                } else {
                    val start = (match.range.first - 100).coerceAtLeast(0)
                    val end = (match.range.last + 101).coerceAtMost(html.length)
                    val nearby = clean(html.substring(start, end))
                    val ping = Regex("""(\d{1,5})\s*ms""", RegexOption.IGNORE_CASE)
                        .find(nearby)?.groupValues?.get(1)?.toIntOrNull()
                    Server("نامشخص", host, port, ping)
                }
            }.toList()
        }

        return (tableServers + fallbackServers)
            .distinctBy { "${it.host}:${it.port}" }
            .sortedBy { it.ping ?: Int.MAX_VALUE }
            .take(100)
    }
}
