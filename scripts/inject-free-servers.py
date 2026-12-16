from pathlib import Path
import re
import shutil

helper_source = Path("app/src/main/java/kittoku/osc/server/FreeServerPicker.kt")
helper_target = Path("engine/app/src/main/java/kittoku/osc/server/FreeServerPicker.kt")
helper_target.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(helper_source, helper_target)

main = Path("engine/app/src/main/java/kittoku/osc/activity/MainActivity.kt")
text = main.read_text()
anchor = "import kittoku.osc.preference.OscPrefKey\n"
assert anchor in text, "MainActivity import anchor not found"
if "import kittoku.osc.server.FreeServerPicker" not in text:
    text = text.replace(anchor, anchor + "import kittoku.osc.server.FreeServerPicker\n", 1)

anchor = "        when (item.itemId) {\n"
assert anchor in text, "MainActivity menu handler anchor not found"
replacement = anchor + "            R.id.free_servers -> {\n                FreeServerPicker.show(this, prefs) { updatePreferenceView() }\n            }\n\n"
if "R.id.free_servers ->" not in text:
    text = text.replace(anchor, replacement, 1)
# Capture the next fatal exception and show it on the next app launch.
activity_anchor = "        super.onCreate(savedInstanceState)\\n"
assert activity_anchor in text, "MainActivity onCreate anchor not found"
if "dariush_last_crash.txt" not in text:
    text = text.replace(activity_anchor, "        super.onCreate(savedInstanceState)\n\n        // Persist fatal runtime exceptions so the next launch can show an actionable report.\n        val crashFile = java.io.File(filesDir, \"dariush_last_crash.txt\")\n        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()\n        Thread.setDefaultUncaughtExceptionHandler { thread, error ->\n            runCatching { crashFile.writeText(android.util.Log.getStackTraceString(error)) }\n            previousHandler?.uncaughtException(thread, error)\n        }\n        if (crashFile.exists()) {\n            val report = runCatching { crashFile.readText() }.getOrDefault(\"Crash report could not be read.\")\n            AlertDialog.Builder(this)\n                .setTitle(\"Dariush VPN crash report\")\n                .setMessage(report.take(10000))\n                .setPositiveButton(\"Copy report\") { _, _ ->\n                    val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager\n                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(\"Dariush VPN crash\", report))\n                    Toast.makeText(this, \"Crash report copied. Paste it into ChatGPT.\", Toast.LENGTH_LONG).show()\n                }\n                .setNegativeButton(\"Close\", null)\n                .setNeutralButton(\"Clear\") { _, _ -> crashFile.delete() }\n                .show()\n        }\n".replace(/\\n/g, "\n"), 1)
main.write_text(text)

menu = Path("engine/app/src/main/res/menu/home_menu.xml")
text = menu.read_text()
anchor = "</menu>"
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
