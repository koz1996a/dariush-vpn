from pathlib import Path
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
main.write_text(text)

menu = Path("engine/app/src/main/res/menu/home_menu.xml")
text = menu.read_text()
anchor = "</menu>"
assert anchor in text, "Home menu closing tag not found"
if "free_servers" not in text:
    text = text.replace(anchor, '    <item\n        android:id="@+id/free_servers"\n        android:title="Free SSTP Servers" />\n\n' + anchor, 1)
menu.write_text(text)
