from pathlib import Path
import re
import shutil

helper_source = Path("app/src/main/java/kittoku/osc/server/FreeServerPicker.kt")
helper_target = Path("engine/app/src/main/java/kittoku/osc/server/FreeServerPicker.kt")
helper_target.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(helper_source, helper_target)

# Make integer preference reads tolerant of both legacy String and native Number values.
# Some existing installs contain numeric SharedPreferences entries, while upstream reads them as Strings.
int_accessor = Path("engine/app/src/main/java/kittoku/osc/preference/accessor/int.kt")
int_text = int_accessor.read_text()
old_int_reader = """internal fun getIntPrefValue(key: OscPrefKey, prefs: SharedPreferences): Int {
    return prefs.getString(key.name, null)?.toIntOrNull() ?: DEFAULT_INT_MAP[key]!!
}"""
new_int_reader = """internal fun getIntPrefValue(key: OscPrefKey, prefs: SharedPreferences): Int {
    return when (val value = prefs.all[key.name]) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull() ?: DEFAULT_INT_MAP[key]!!
        else -> DEFAULT_INT_MAP[key]!!
    }
}"""
assert old_int_reader in int_text, "Integer preference accessor anchor not found"
if new_int_reader not in int_text:
    int_text = int_text.replace(old_int_reader, new_int_reader, 1)
    int_accessor.write_text(int_text)



# Install the post-connect VPN throughput tester.
helper_source = Path("app/src/main/java/kittoku/osc/server/VpnSpeedTester.kt")
helper_target = Path("engine/app/src/main/java/kittoku/osc/server/VpnSpeedTester.kt")
helper_target.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(helper_source, helper_target)

main = Path("engine/app/src/main/java/kittoku/osc/activity/MainActivity.kt")
text = main.read_text()
anchor = "import kittoku.osc.preference.OscPrefKey\n"
anchor = "import kittoku.osc.preference.OscPrefKey\n"
service_imports = "import kittoku.osc.service.ACTION_VPN_CONNECT\nimport kittoku.osc.service.SstpVpnService\n"
if "import kittoku.osc.service.ACTION_VPN_CONNECT" not in text:
    text = text.replace(anchor, anchor + service_imports, 1)
assert anchor in text, "MainActivity import anchor not found"
if "import kittoku.osc.server.VpnSpeedTester" not in text:
    text = text.replace(anchor, anchor + "import kittoku.osc.server.VpnSpeedTester\n", 1)
assert anchor in text, "MainActivity import anchor not found"
if "import kittoku.osc.server.FreeServerPicker" not in text:
    text = text.replace(anchor, anchor + "import kittoku.osc.server.FreeServerPicker\n", 1)

anchor = "        when (item.itemId) {\n"
assert anchor in text, "MainActivity menu handler anchor not found"
replacement = anchor + """            R.id.free_servers -> {
                FreeServerPicker.show(this, prefs) {
                    updatePreferenceView()
                    // Selecting a server updates preferences only. Restart the active SSTP
                    // controller through its existing connect action so it reads new settings.
                    if (prefs.getBoolean("ROOT_STATE", false)) {
                        val reconnectIntent = Intent(this, SstpVpnService::class.java)
                            .setAction(ACTION_VPN_CONNECT)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            startForegroundService(reconnectIntent)
                        } else {
                            startService(reconnectIntent)
                        }
                    }
                }
            }

"""
if "R.id.free_servers ->" not in text:
    text = text.replace(anchor, replacement, 1)
if "R.id.test_vpn_speed ->" not in text:
    free_start = text.index("            R.id.free_servers -> {")
    free_end = text.index("\n            }", free_start) + len("\n            }")
    text = text[:free_end] + "\n            R.id.test_vpn_speed -> VpnSpeedTester.run(this)" + text[free_end:]
# Capture the next fatal exception and show it on the next app launch.
activity_anchor = "        super.onCreate(savedInstanceState)\n"
assert activity_anchor in text, "MainActivity onCreate anchor not found"
if "dariush_last_crash.txt" not in text:
    crash_capture = '''        super.onCreate(savedInstanceState)

        // Persist fatal runtime exceptions so the next launch can show an actionable report.
        val crashFile = java.io.File(filesDir, "dariush_last_crash.txt")
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { crashFile.writeText(android.util.Log.getStackTraceString(error)) }
            previousHandler?.uncaughtException(thread, error)
        }
        if (crashFile.exists()) {
            val report = runCatching { crashFile.readText() }.getOrDefault("Crash report could not be read.")
            AlertDialog.Builder(this)
                .setTitle("Dariush VPN crash report")
                .setMessage(report.take(10000))
                .setPositiveButton("Copy report") { _, _ ->
                    val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Dariush VPN crash", report))
                    Toast.makeText(this, "Crash report copied. Paste it into ChatGPT.", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Close", null)
                .setNeutralButton("Clear") { _, _ -> crashFile.delete() }
                .show()
        }
'''
    text = text.replace(activity_anchor, crash_capture, 1)
main.write_text(text)

# Verify the certificate against the selected SNI identity when custom SNI is enabled.
# Keep the actual SSTP endpoint hostname unchanged for TCP and HTTP Host routing.
ssl_terminal = Path("engine/app/src/main/java/kittoku/osc/terminal/SSLTerminal.kt")
ssl_text = ssl_terminal.read_text()
old_verify = "        if (getBooleanPrefValue(OscPrefKey.SSL_DO_VERIFY, bridge.prefs)) {\n            HttpsURLConnection.getDefaultHostnameVerifier().also {\n                if (!it.verify(sslHostname, engine.session)) {\n                    bridge.controlMailbox.send(ControlMessage(Where.SSL, Result.ERR_VERIFICATION_FAILED))\n                    return false\n                }\n            }\n        }"
new_verify = "        if (getBooleanPrefValue(OscPrefKey.SSL_DO_VERIFY, bridge.prefs)) {\n            // Validate the certificate against the selected SNI identity, while keeping\n            // the TCP/SSTP endpoint hostname unchanged for the tunnel and HTTP Host header.\n            val verificationHostname = if (\n                Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&\n                getBooleanPrefValue(OscPrefKey.SSL_DO_USE_CUSTOM_SNI, bridge.prefs)\n            ) {\n                getStringPrefValue(OscPrefKey.SSL_CUSTOM_SNI, bridge.prefs)\n            } else {\n                sslHostname\n            }\n            HttpsURLConnection.getDefaultHostnameVerifier().also {\n                if (!it.verify(verificationHostname, engine.session)) {\n                    bridge.controlMailbox.send(ControlMessage(Where.SSL, Result.ERR_VERIFICATION_FAILED))\n                    return false\n                }\n            }\n        }"
assert old_verify in ssl_text, "SSL hostname verification anchor not found"
if new_verify not in ssl_text:
    ssl_text = ssl_text.replace(old_verify, new_verify, 1)
    ssl_terminal.write_text(ssl_text)

menu = Path("engine/app/src/main/res/menu/home_menu.xml")
text = menu.read_text()
anchor = "</menu>"
assert anchor in text, "Home menu closing tag not found"
if "test_vpn_speed" not in text:
    text = text.replace(anchor, '    <item android:id="@+id/test_vpn_speed" android:title="تست سرعت واقعی VPN" />\n\n' + anchor, 1)
assert anchor in text, "Home menu closing tag not found"
if "free_servers" not in text:
    text = text.replace(anchor, '    <item\n        android:id="@+id/free_servers"\n        android:title="Free SSTP Servers" />\n\n' + anchor, 1)
menu.write_text(text)

# Android 14+ requires a declared subtype for specialUse foreground services.
manifest = Path("engine/app/src/main/AndroidManifest.xml")
text = manifest.read_text()
service_pattern = re.compile(
    r'(<service\b(?=[^>]*android:name="\.service\.SstpVpnService")[^>]*>)(.*?)(</service>)',
    re.DOTALL
)
match = service_pattern.search(text)
assert match, "SstpVpnService manifest declaration not found"
if "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" not in match.group(2):
    property_line = (
        '\n            <property '
        'android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" '
        'android:value="SSTP VPN tunnel for user-requested secure network connectivity" />'
    )
    text = text[:match.start(2)] + property_line + text[match.start(2):]
manifest.write_text(text)


# Install the automatic real-throughput monitor and its opt-in menu toggle.
auto_source = Path("app/src/main/java/kittoku/osc/server/AutoSpeedMonitor.kt")
auto_target = Path("engine/app/src/main/java/kittoku/osc/server/AutoSpeedMonitor.kt")
auto_target.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(auto_source, auto_target)

service = Path("engine/app/src/main/java/kittoku/osc/service/SstpVpnService.kt")
service_text = service.read_text()
service_import = "import kittoku.osc.server.AutoSpeedMonitor\n"
if service_import not in service_text:
    anchor = "import kittoku.osc.control.LogWriter\n"
    assert anchor in service_text, "SstpVpnService import anchor not found"
    service_text = service_text.replace(anchor, anchor + service_import, 1)
field_anchor = "    private var jobReconnect: Job? = null\n"
if "private var autoSpeedJob: Job?" not in service_text:
    assert field_anchor in service_text, "SstpVpnService job field anchor not found"
    service_text = service_text.replace(field_anchor, field_anchor + "    private var autoSpeedJob: Job? = null\n", 1)
method_anchor = "    private fun setRootState(state: Boolean) {\n"
if "internal fun startAutoSpeedMonitor()" not in service_text:
    methods = """    internal fun stopAutoSpeedMonitor() {
        autoSpeedJob?.cancel()
        autoSpeedJob = null
    }

    internal fun startAutoSpeedMonitor() {
        if (!prefs.getBoolean("DARIUSH_AUTO_SWITCH_ENABLED", false)) return
        stopAutoSpeedMonitor()
        autoSpeedJob = scope.launch {
            var slowRounds = 0
            while (true) {
                delay(600_000L)
                if (!prefs.getBoolean("DARIUSH_AUTO_SWITCH_ENABLED", false)) break
                if (System.currentTimeMillis() - prefs.getLong("DARIUSH_LAST_AUTO_SWITCH_AT", 0L) < 1_800_000L) continue
                val result = runCatching { AutoSpeedMonitor.check(this@SstpVpnService) }.getOrNull() ?: continue
                if (result.bestMbps >= result.currentMbps * 1.4) {
                    slowRounds += 1
                } else {
                    slowRounds = 0
                }
                if (slowRounds >= 2) {
                    prefs.edit()
                        .putString("HOME_HOSTNAME", result.bestHost)
                        .putString("SSL_PORT", result.bestPort.toString())
                        .putBoolean("SSL_DO_USE_CUSTOM_SNI", false)
                        .putString("SSL_CUSTOM_SNI", "")
                        .putLong("DARIUSH_LAST_AUTO_SWITCH_AT", System.currentTimeMillis())
                        .apply()
                    resetReconnectionLife(prefs)
                    notifyMessage(
                        "افت سرعت تأیید شد؛ انتقال به سرور بهتر",
                        NOTIFICATION_RECONNECT_ID,
                        NOTIFICATION_RECONNECT_CHANNEL
                    )
                    controller?.kill(true, null)
                    break
                }
            }
        }
    }

"""
    assert method_anchor in service_text, "SstpVpnService method anchor not found"
    service_text = service_text.replace(method_anchor, methods + method_anchor, 1)
# Try the next ranked SSTP endpoint after a failed connection/reconnection.
failover_method = """    private fun advanceDariushFailoverServer(): Boolean {
        val raw = prefs.getString("DARIUSH_FAILOVER_SERVERS", null) ?: return true
        val servers = runCatching {
            val array = org.json.JSONArray(raw)
            (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.contains(":") } }
        }.getOrDefault(emptyList())
        if (servers.isEmpty()) return true
        val nextIndex = prefs.getInt("DARIUSH_FAILOVER_INDEX", 0) + 1
        if (nextIndex >= servers.size) return false
        val key = servers[nextIndex]
        val port = key.substringAfterLast(':').toIntOrNull() ?: return false
        val host = key.substringBeforeLast(':')
        if (host.isBlank() || port !in 1..65535) return false
        prefs.edit()
            .putString("HOME_HOSTNAME", host)
            .putString("SSL_PORT", port.toString())
            .putBoolean("SSL_DO_USE_CUSTOM_SNI", false)
            .putString("SSL_CUSTOM_SNI", "")
            .putInt("DARIUSH_FAILOVER_INDEX", nextIndex)
            .commit()
        notifyMessage(
            "اتصال به سرور قبلی ناموفق بود؛ تلاش با سرور بعدی: $host",
            NOTIFICATION_RECONNECT_ID,
            NOTIFICATION_RECONNECT_CHANNEL
        )
        return true
    }

"""
if "private fun advanceDariushFailoverServer()" not in service_text:
    service_text = service_text.replace(method_anchor, failover_method + method_anchor, 1)
reconnect_anchor = """                delay(getIntPrefValue(OscPrefKey.RECONNECTION_INTERVAL, prefs) * 1000L)

                initializeClient()"""
reconnect_replacement = """                delay(getIntPrefValue(OscPrefKey.RECONNECTION_INTERVAL, prefs) * 1000L)

                if (!advanceDariushFailoverServer()) {
                    notifyError("تمام سرورهای آزمایش‌شده ناموفق بودند؛ فهرست را دوباره بررسی کن.")
                    setRootState(false)
                    close()
                    return@launch
                }

                initializeClient()"""
if "advanceDariushFailoverServer())" not in service_text:
    assert reconnect_anchor in service_text, "SSTP reconnect insertion point missing"
    service_text = service_text.replace(reconnect_anchor, reconnect_replacement, 1)

service.write_text(service_text)

controller = Path("engine/app/src/main/java/kittoku/osc/control/Controller.kt")
controller_text = controller.read_text()
observer_anchor = "            observer = NetworkObserver(bridge)\n"
if "bridge.service.startAutoSpeedMonitor()" not in controller_text:
    assert observer_anchor in controller_text, "Controller connected anchor not found"
    controller_text = controller_text.replace(observer_anchor, observer_anchor + "            bridge.service.startAutoSpeedMonitor()\n", 1)
kill_anchor = "    internal fun kill(isReconnectionRequested: Boolean, cleanup: (suspend () -> Unit)?) {\n"
if "bridge.service.stopAutoSpeedMonitor()" not in controller_text:
    assert kill_anchor in controller_text, "Controller kill anchor not found"
    controller_text = controller_text.replace(kill_anchor, kill_anchor + "        bridge.service.stopAutoSpeedMonitor()\n", 1)
controller.write_text(controller_text)

main = Path("engine/app/src/main/java/kittoku/osc/activity/MainActivity.kt")
main_text = main.read_text()
toggle_anchor = "            R.id.free_servers -> {\n"
if "R.id.auto_speed_switch ->" not in main_text:
    assert toggle_anchor in main_text, "MainActivity free-server menu anchor not found"
    toggle = """            R.id.auto_speed_switch -> {
                val enabled = !prefs.getBoolean("DARIUSH_AUTO_SWITCH_ENABLED", false)
                prefs.edit().putBoolean("DARIUSH_AUTO_SWITCH_ENABLED", enabled).apply()
                Toast.makeText(
                    this,
                    if (enabled) "تعویض خودکار سرعت فعال شد؛ از اتصال بعدی اجرا می‌شود."
                    else "تعویض خودکار سرعت غیرفعال شد.",
                    Toast.LENGTH_LONG
                ).show()
            }

"""
    main_text = main_text.replace(toggle_anchor, toggle + toggle_anchor, 1)
main.write_text(main_text)

menu = Path("engine/app/src/main/res/menu/home_menu.xml")
menu_text = menu.read_text()
if "auto_speed_switch" not in menu_text:
    assert "</menu>" in menu_text, "Home menu closing tag not found"
    menu_text = menu_text.replace(
        "</menu>",
        '    <item android:id="@+id/auto_speed_switch" android:title="تعویض خودکار در افت سرعت" />\n</menu>',
        1
    )
menu.write_text(menu_text)
