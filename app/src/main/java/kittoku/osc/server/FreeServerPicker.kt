package kittoku.osc.server

import android.app.Activity
import android.content.SharedPreferences
import android.widget.Toast
import org.json.JSONObject
import androidx.appcompat.app.AlertDialog
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.SSLSocket
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal object FreeServerPicker {
    private const val FAV = "DARIUSH_SSTP_FAVORITES"
    // Accept syntactically valid public DNS names from any domain; no provider suffix allowlist.
    // Keep only SSTP endpoints whose hostname explicitly contains the word "public".
    private fun isPublicServer(host: String): Boolean = host.contains("public", ignoreCase = true)

    private fun isValidHost(host: String): Boolean {
        val value = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (value.length !in 4..253 || !value.contains('.')) return false
        if (value == "localhost" || value.endsWith(".localhost") || value.endsWith(".local")) return false
        val labels = value.split(".")
        if (labels.any { it.isEmpty() || it.length > 63 || !it.matches(Regex("""(?i)[a-z0-9](?:[a-z0-9-]*[a-z0-9])?""")) }) return false
        return labels.last().length >= 2 && labels.last().all { it.isLetter() }
    }
    private val SNI_HOSTS = listOf(
        "hcaptcha.com",
        "www.sciencedirect.com",
        "auth.vercel.com",
        "chess.com",
        "unpkg.com",
        "static.cloudflareinsights.com",
        "www.speedtest.net",
        "www.microsoft.com",
        "www.amazon.com",
        "www.wikipedia.org",
        "www.mozilla.org",
        "www.github.com",
        "www.apple.com",
        "www.cloudflare.com",
        "www.google.com"
    )
    private data class SniResult(val server:Server,val sni:String,val ms:Int)
    private data class Server(
        val country:String,
        val host:String,
        val port:Int,
        val ping:Int?=null,
        val throughputMbps:Double?=null,
        val sessions:Int?=null,
        val sourcePing:Int?=null,
        val measuredMbps:Float?=null
    ) {
        val key get() = "$host:$port"
        val label get() = "$country • $host:$port • ${measuredMbps?.let { "تست‌شده ${"%.1f".format(Locale.US,it)} Mbps" } ?: "بدون تست واقعی"} • TCP ${ping?.let { "$it ms" } ?: "—"}"
    }

    fun show(a:Activity,p:SharedPreferences,done:()->Unit) {
        Toast.makeText(a,"در حال دریافت و آزمایش سرورها…",Toast.LENGTH_SHORT).show()
        Thread {
            val result=runCatching { probe(fetch(),p) }
            result.getOrNull()?.let { servers -> p.edit().putStringSet("DARIUSH_KNOWN_SERVERS", servers.map { it.key }.toSet()).apply() }
            a.runOnUiThread {
                if(a.isFinishing)return@runOnUiThread
                val list=result.getOrNull().orEmpty()
                if(list.isEmpty()) {
                    AlertDialog.Builder(a).setTitle("سرور سالم پیدا نشد")
                        .setMessage(result.exceptionOrNull()?.message ?: "هیچ سروری در آزمایش اتصال پاسخ نداد.")
                        .setPositiveButton("باشه",null).show()
                } else actions(a,p,list,done)
            }
        }.start()
    }

    fun showFavorites(a:Activity,p:SharedPreferences,done:()->Unit) {
        val saved=p.getStringSet(FAV,emptySet())?.toSet().orEmpty()
        if(saved.isEmpty()) {
            AlertDialog.Builder(a).setMessage("هنوز سروری ذخیره نشده است.")
                .setPositiveButton("باشه",null).show()
            return
        }
        Toast.makeText(a,"در حال بررسی علاقه‌مندی‌ها…",Toast.LENGTH_SHORT).show()
        Thread {
            val candidates=saved.mapNotNull { key ->
                val port=key.substringAfterLast(':',"").toIntOrNull() ?: return@mapNotNull null
                val host=key.substringBeforeLast(':')
                if(host.isBlank() || !isValidHost(host) || !isPublicServer(host)) null else Server("★",host,port)
            }
            val live=probe(candidates,p)
            p.edit().putStringSet(FAV,live.map{it.key}.toSet()).apply()
            a.runOnUiThread {
                if(a.isFinishing)return@runOnUiThread
                if(live.isEmpty()) AlertDialog.Builder(a).setMessage("سرورهای ذخیره‌شده پاسخ نمی‌دهند؛ موارد خراب حذف شدند.")
                    .setPositiveButton("باشه",null).show()
                else listDialog(a,p,live,done)
            }
        }.start()
    }

    private fun actions(a:Activity,p:SharedPreferences,list:List<Server>,done:()->Unit) {
        AlertDialog.Builder(a).setTitle("سرورهای سالم: ${list.size}")
            .setItems(arrayOf("انتخاب از فهرست آزمایش‌شده","انتخاب بهترین بر اساس تست واقعی قبلی","علاقه‌مندی‌ها","تست چندگانه SNI")) { _,n ->
                when(n) {
                    0 -> listDialog(a,p,list,done)
                    1 -> apply(a,p,list.first(),list,done)
                    2 -> showFavorites(a,p,done)
                    3 -> runSniTests(a,p,list,done)
                }
            }.setNegativeButton("بستن",null).show()
    }

    private fun listDialog(a:Activity,p:SharedPreferences,list:List<Server>,done:()->Unit) {
        if(list.isEmpty())return
        val saved=p.getStringSet(FAV,emptySet()).orEmpty()
        val labels=list.map { (if(it.key in saved) "★ " else "")+it.label }.toTypedArray()
        var chosen=0
        AlertDialog.Builder(a).setTitle("انتخاب سرور (${list.size})")
            .setSingleChoiceItems(labels,0) { _,which -> chosen=which }
            .setPositiveButton("انتخاب و فعال‌سازی") { _,_ -> apply(a,p,list[chosen],list.drop(chosen) + list.take(chosen),done) }
            .setNeutralButton("★ ذخیره/حذف علاقه‌مندی") { _,_ ->
                val key=list[chosen].key
                val next=saved.toMutableSet()
                if(!next.add(key))next.remove(key)
                p.edit().putStringSet(FAV,next).apply()
                Toast.makeText(a,"فهرست علاقه‌مندی‌ها به‌روزرسانی شد.",Toast.LENGTH_SHORT).show()
                listDialog(a,p,list,done)
            }.setNegativeButton("بستن",null).show()
    }

    private fun runSniTests(a:Activity,p:SharedPreferences,servers:List<Server>,done:()->Unit) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) {
            AlertDialog.Builder(a).setMessage("اعمال SNI سفارشی به Android 7 یا بالاتر نیاز دارد.")
                .setPositiveButton("باشه",null).show()
            return
        }
        Toast.makeText(a,"در حال آزمایش ${SNI_HOSTS.size} دامنه SNI روی سرورها…",Toast.LENGTH_LONG).show()
        Thread {
            val pool=Executors.newFixedThreadPool(16)
            val tlsSuccess=java.util.concurrent.atomic.AtomicInteger()
            val certMismatch=java.util.concurrent.atomic.AtomicInteger()
            val handshakeFailure=java.util.concurrent.atomic.AtomicInteger()
            val candidates=servers.take(12)
            val results=try {
                candidates.flatMap { server ->
                    // Test only the explicitly configured SNI candidates; never inject server.host.
                    (listOf(server.host) + SNI_HOSTS).distinct().map { sni -> pool.submit<SniResult?> {
                        val started=System.nanoTime()
                        try {
                            val socket=javax.net.ssl.SSLSocketFactory.getDefault().createSocket() as SSLSocket
                            socket.use {
                                it.connect(InetSocketAddress(server.host,server.port),2500)
                                it.soTimeout=3500
                                val params=it.sslParameters
                                params.serverNames=listOf(SNIHostName(sni))
                                it.sslParameters=params
                                it.startHandshake()
                                tlsSuccess.incrementAndGet()
                                // Only offer combinations whose peer certificate matches
                                // the selected SNI; never bypass certificate verification.
                                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(sni, it.session)) {
                                    certMismatch.incrementAndGet()
                                    return@submit null
                                }
                            }
                            SniResult(server,sni,TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started).toInt().coerceAtLeast(1))
                        } catch(_:Exception) {
                            handshakeFailure.incrementAndGet()
                            null
                        }
                    }}
                }.mapNotNull { runCatching { it.get(7,TimeUnit.SECONDS) }.getOrNull() }
                    .sortedBy { it.ms }
            } finally { pool.shutdownNow() }
            a.runOnUiThread {
                if(a.isFinishing)return@runOnUiThread
                if(results.isEmpty()) {
                    val message = "سرورهای بررسی‌شده: ${candidates.size}\\n" +
                        "تلاش‌های SNI: ${candidates.size * SNI_HOSTS.distinct().size}\\n" +
                        "TLS Handshake موفق: ${tlsSuccess.get()}\\n" +
                        "گواهی نامنطبق با SNI: ${certMismatch.get()}\\n" +
                        "Handshake ناموفق/قطع اتصال: ${handshakeFailure.get()}\\n\\n" +
                        "نام سرور اصلی هم آزمایش شد. اگر TLS موفق باشد ولی گواهی نامنطبق باشد، ترکیب برای اتصال امن پیشنهاد نمی‌شود."
                    AlertDialog.Builder(a).setTitle("نتایج SNI: ناموفق")
                        .setMessage(message)
                        .setPositiveButton("باشه",null).show()
                    return@runOnUiThread
                }
                val top=results.take(40)
                val labels=top.mapIndexed { index, item ->
                    "${if(index==0) "★ " else ""}${item.server.host}  |  ${item.sni}  |  ${item.ms} ms"
                }.toTypedArray()
                AlertDialog.Builder(a).setTitle("ترکیب‌های موفق SNI: ${results.size}")
                    .setItems(labels) { _,which -> applySni(a,p,top[which],done) }
                    .setPositiveButton("اتصال با سریع‌ترین ترکیب") { _,_ -> applySni(a,p,top.first(),done) }
                    .setNegativeButton("بستن",null)
                    .show()
            }
        }.start()
    }

    private fun applySni(a:Activity,p:SharedPreferences,result:SniResult,done:()->Unit) {
        p.edit()
            .putString("HOME_HOSTNAME",result.server.host)
            .putString("SSL_PORT",result.server.port.toString())
            .putString("HOME_USERNAME","vpn")
            .putString("HOME_PASSWORD","vpn")
            .putBoolean("SSL_DO_USE_CUSTOM_SNI",true)
            .putString("SSL_CUSTOM_SNI",result.sni)
            .putBoolean("RECONNECTION_ENABLED",true)
            .putString("RECONNECTION_COUNT","5")
            .putString("RECONNECTION_INTERVAL","10")
            .commit()
        // Refresh the activity's preference widgets after persisting the selected values.
        done()
        Toast.makeText(a,"اطلاعات سرور و SNI ذخیره شد: ${result.server.host} | ${result.sni}",Toast.LENGTH_LONG).show()
    }

    private fun apply(a:Activity,p:SharedPreferences,s:Server,failover:List<Server> = listOf(s),done:()->Unit) {
        p.edit().putString("HOME_HOSTNAME",s.host).putString("SSL_PORT",s.port.toString())
            .putString("HOME_USERNAME","vpn").putString("HOME_PASSWORD","vpn")
            // A plain server selection must not inherit a previous server hostname as custom SNI.
            .putBoolean("SSL_DO_USE_CUSTOM_SNI",false).putString("SSL_CUSTOM_SNI","")
            .putBoolean("RECONNECTION_ENABLED",true).putString("RECONNECTION_COUNT","5")
            .putString("RECONNECTION_INTERVAL","10")
            .putString("DARIUSH_FAILOVER_SERVERS", org.json.JSONArray(failover.distinctBy { it.key }.map { it.key }).toString())
            .putInt("DARIUSH_FAILOVER_INDEX", 0)
            .commit()
        done()
        Toast.makeText(a,"سرور ${s.host} انتخاب شد؛ پایش افت سرعت فعال است.",Toast.LENGTH_LONG).show()
    }

    private fun probe(input:List<Server>,prefs:SharedPreferences):List<Server> {
        val pool=Executors.newFixedThreadPool(12)
        return try {
            input.distinctBy{it.key}.map { s -> pool.submit<Server?> {
                val start=System.nanoTime()
                try {
                    // A reachable TCP port alone does not prove that the SSTP TLS layer works.
                    // Require a TLS handshake with hostname verification before offering a server.
                    Socket().use { raw ->
                        raw.connect(InetSocketAddress(s.host,s.port),2500)
                        raw.soTimeout=4000
                        val ssl=(javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory)
                            .createSocket(raw,s.host,s.port,true) as SSLSocket
                        ssl.use { secure ->
                            val params=secure.sslParameters
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                                params.serverNames=listOf(SNIHostName(s.host))
                            }
                            params.endpointIdentificationAlgorithm="HTTPS"
                            secure.sslParameters=params
                            secure.startHandshake()
                        }
                    }
                    val scoreKey="DARIUSH_SPEED_${s.host}_${s.port}"
                    val timeKey="DARIUSH_SPEED_TIME_${s.host}_${s.port}"
                    val age=System.currentTimeMillis()-prefs.getLong(timeKey,0L)
                    val measured=prefs.getFloat(scoreKey,-1f).takeIf { it > 0f && age in 0..86_400_000L }
                    s.copy(ping=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start).toInt().coerceAtLeast(1),measuredMbps=measured)
                } catch(_:Exception) { null }
            }}.mapNotNull { runCatching{it.get(7,TimeUnit.SECONDS)}.getOrNull() }
                // Historical throughput measured through this exact VPN server wins.
                // Untested servers remain explicitly unverified and are only fallback candidates.
                .sortedWith(compareByDescending<Server> { it.measuredMbps ?: -1f }
                    .thenBy { it.ping ?: Int.MAX_VALUE })
        } finally { pool.shutdownNow() }
    }
    private fun fetch():List<Server> {
        fun get(url:String):String {
            val c=URL(url).openConnection() as HttpURLConnection
            c.connectTimeout=9000;c.readTimeout=12000;c.instanceFollowRedirects=true
            c.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            c.setRequestProperty("Accept","text/html,application/xhtml+xml,*/*")
            return try {
                if(c.responseCode !in 200..299) error("HTTP ${c.responseCode} از ${URL(url).host}")
                c.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()}
            } finally { c.disconnect() }
        }

        val errors=mutableListOf<String>()

        // Prefer a GitHub-hosted snapshot refreshed by GitHub Actions.
        // This avoids relying on the phone's DNS/reachability to VPN Gate and rate-limited public proxies.
        val hostedUrls = listOf(
            "https://raw.githubusercontent.com/koz1996a/dariush-vpn/main/servers.json",
            "https://cdn.jsdelivr.net/gh/koz1996a/dariush-vpn@main/servers.json"
        )
        for (hostedUrl in hostedUrls) {
            try {
                val root = JSONObject(get(hostedUrl))
                val array = root.optJSONArray("servers") ?: continue
                val hosted = (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val host = item.optString("host").trim()
                    val port = item.optInt("port", 443)
                    if (host.isBlank() || !isValidHost(host) || !isPublicServer(host) || port !in 1..65535) null
                    else Server(
                        item.optString("country", "نامشخص"), host, port,
                        throughputMbps = item.optDouble("throughputMbps", 0.0).takeIf { it > 0.0 },
                        sessions = item.optInt("sessions", -1).takeIf { it >= 0 },
                        sourcePing = item.optInt("sourcePingMs", -1).takeIf { it >= 0 }
                    )
                }.distinctBy { it.key }.take(100)
                if (hosted.isNotEmpty()) return hosted
                errors.add("${URL(hostedUrl).host}: فهرست میزبانی‌شده خالی است")
            } catch (e: Exception) {
                errors.add("${URL(hostedUrl).host}: ${e.message}")
            }
        }

        // Direct sources are retained as fallbacks.
        val sources=listOf(
            "https://ipspeed.info/free-sstp.php" to false,
            "https://www.vpngate.net/en/howto_sstp.aspx" to true,
            "https://vpngate.4d.workers.dev/en/howto_sstp.aspx" to true,
            "https://sstp.mehdi-hoore.workers.dev/en/howto_sstp.aspx" to true
        )
        for ((url,gate) in sources) {
            val html=try { get(url) } catch(e:Exception) {
                errors.add("${URL(url).host}: ${e.message}")
                continue
            }
            if(html.length<100) {
                errors.add("${URL(url).host}: پاسخ ناقص")
                continue
            }
            val rows=Regex("""<tr\b[^>]*>(.*?)</tr>""",setOf(RegexOption.IGNORE_CASE,RegexOption.DOT_MATCHES_ALL))
            val cells=Regex("""<td\b[^>]*>(.*?)</td>""",setOf(RegexOption.IGNORE_CASE,RegexOption.DOT_MATCHES_ALL))
            val hostRe=Regex("""(?i)\b((?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,})(?::(\d{1,5}))?\b""")
            fun clean(x:String)=Regex("<[^>]+>").replace(x," ").replace("&nbsp;"," ").trim()
            val parsed=rows.findAll(html).mapNotNull { row ->
                val raw=row.groupValues[1]
                if(gate && !raw.contains("SSTP Hostname",true))return@mapNotNull null
                val source=if(gate) {
                    val marker=Regex("SSTP\\s*Hostname",RegexOption.IGNORE_CASE).find(raw)
                    marker?.let{raw.substring(it.range.last+1)}.orEmpty()
                } else raw
                val match=hostRe.find(source) ?: return@mapNotNull null
                val port=match.groupValues[2].toIntOrNull() ?: 443
                if(port !in 1..65535 || !isValidHost(match.groupValues[1]) || !isPublicServer(match.groupValues[1]))return@mapNotNull null
                val country=cells.findAll(raw).map{clean(it.groupValues[1])}.firstOrNull{it.length in 2..40 && it.none(Char::isDigit)} ?: "نامشخص"
                val throughput=Regex("""([\d,.]+)\s*Mbps""",RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)?.replace(",","")?.toDoubleOrNull()
                val sessions=Regex("""([\d,]+)\s*sessions""",RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)?.replace(",","")?.toIntOrNull()
                val sourcePing=Regex("""Ping:\s*(\d+)\s*ms""",RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)?.toIntOrNull()
                Server(country,match.groupValues[1],port,throughputMbps=throughput,sessions=sessions,sourcePing=sourcePing)
            }.toList()
            val fallback=if(gate || parsed.isNotEmpty()) emptyList() else hostRe.findAll(html).mapNotNull{
                val port=it.groupValues[2].toIntOrNull()?:443
                if(port in 1..65535 && isValidHost(it.groupValues[1]) && isPublicServer(it.groupValues[1]))Server("نامشخص",it.groupValues[1],port) else null
            }.toList()
            val servers=(parsed+fallback).distinctBy{it.key}.take(100)
            if(servers.isNotEmpty()) return servers
            errors.add("${URL(url).host}: هیچ میزبان SSTP در پاسخ پیدا نشد")
        }
        error(errors.joinToString("; ").ifBlank { "هیچ منبعی در دسترس نیست." })
    }
}
