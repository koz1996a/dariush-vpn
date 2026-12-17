package com.dariush.vpn;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.VpnService;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private static final int PICK_PROFILE = 4102;
    private static final int VPN_PERMISSION = 4103;
    private static final int BG = Color.rgb(15, 15, 17);
    private static final int GOLD = Color.rgb(220, 178, 86);
    private TextView status;
    private TextView coreStatus;
    private EditText usernameInput;
    private EditText passwordInput;
    private String selectedProfile;
    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent != null && DariushVpnService.ACTION_STATUS.equals(intent.getAction())) {
                String message = intent.getStringExtra("message");
                if (message != null && status != null) status.setText(message);
            }
        }
    };

    private TextView text(String value, int size, int color) {
        TextView v = new TextView(this);
        v.setText(value); v.setTextSize(size); v.setTextColor(color); return v;
    }
    private Button button(String value) {
        Button b = new Button(this); b.setText(value); b.setTextColor(Color.BLACK);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(GOLD)); return b;
    }
    private LinearLayout.LayoutParams params(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = top; return p;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL); root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(28, 48, 28, 28); root.setBackgroundColor(BG);
        TextView title = text("DARIUSH VPN", 28, GOLD);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD); root.addView(title);
        root.addView(text("اتصال واقعی با OpenVPN 3", 15, Color.LTGRAY), params(10));
        coreStatus = text("", 13, Color.LTGRAY); coreStatus.setGravity(Gravity.CENTER);
        root.addView(coreStatus, params(22)); refreshCoreStatus();
        status = text("هنوز پروفایل انتخاب نشده است", 15, Color.WHITE);
        status.setGravity(Gravity.CENTER); status.setPadding(12, 24, 12, 24); root.addView(status, params(18));

        Button importButton = button("انتخاب فایل پروفایل .ovpn");
        root.addView(importButton, params(12)); importButton.setOnClickListener(v -> openProfilePicker());
        Button validateButton = button("اعتبارسنجی پروفایل");
        root.addView(validateButton, params(10)); validateButton.setOnClickListener(v -> validateSelectedProfile());
        usernameInput = new EditText(this);
        usernameInput.setSingleLine(true);
        usernameInput.setHint("نام کاربری (در صورت نیاز)");
        usernameInput.setTextColor(Color.WHITE);
        usernameInput.setHintTextColor(Color.GRAY);
        usernameInput.setBackgroundTintList(android.content.res.ColorStateList.valueOf(GOLD));
        root.addView(usernameInput, params(8));
        passwordInput = new EditText(this);
        passwordInput.setSingleLine(true);
        passwordInput.setHint("رمز عبور (در صورت نیاز)");
        passwordInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordInput.setTextColor(Color.WHITE);
        passwordInput.setHintTextColor(Color.GRAY);
        passwordInput.setBackgroundTintList(android.content.res.ColorStateList.valueOf(GOLD));
        root.addView(passwordInput, params(8));
        Button connectButton = button("اتصال به VPN");
        root.addView(connectButton, params(10)); connectButton.setOnClickListener(v -> requestVpnPermission());
        Button disconnectButton = button("قطع اتصال");
        root.addView(disconnectButton, params(10)); disconnectButton.setOnClickListener(v -> stopService(new Intent(this, DariushVpnService.class)));
        TextView note = text("برای اتصال، فایل .ovpn معتبر و دسترسی VPN اندروید لازم است. در صورت نیاز، نام کاربری و رمز عبور را وارد کن؛ اطلاعات ورود ذخیره نمی‌شوند.", 13, Color.GRAY);
        note.setGravity(Gravity.CENTER); root.addView(note, params(24));
        setContentView(root);

        IntentFilter filter = new IntentFilter(DariushVpnService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(statusReceiver, filter);
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(statusReceiver); } catch (IllegalArgumentException ignored) {}
        super.onDestroy();
    }

    private void refreshCoreStatus() {
        if (!OpenVpnNative.isAvailable()) coreStatus.setText("هسته native در APK بارگذاری نشده است");
        else coreStatus.setText("هسته OpenVPN آماده است: " + OpenVpnNative.coreVersion());
    }
    private void openProfilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE); intent.setType("*/*");
        startActivityForResult(intent, PICK_PROFILE);
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == VPN_PERMISSION) {
            if (resultCode == RESULT_OK) startVpnService();
            else status.setText("اجازه ایجاد VPN داده نشد");
            return;
        }
        if (requestCode != PICK_PROFILE || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try (InputStream input = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (input == null) throw new IllegalStateException("فایل قابل خواندن نیست");
            byte[] buffer = new byte[8192]; int count; int total = 0;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > 1024 * 1024) throw new IllegalArgumentException("حجم پروفایل بیشتر از ۱ مگابایت است");
                output.write(buffer, 0, count);
            }
            selectedProfile = new String(output.toByteArray(), StandardCharsets.UTF_8);
            status.setText("پروفایل انتخاب شد (" + total + " بایت)");
        } catch (Exception e) {
            selectedProfile = null; status.setText("خواندن پروفایل ناموفق بود");
            Toast.makeText(this, e.getMessage() == null ? "خطا در خواندن فایل" : e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
    private void validateSelectedProfile() {
        if (selectedProfile == null || selectedProfile.trim().isEmpty()) {
            Toast.makeText(this, "ابتدا یک فایل پروفایل انتخاب کنید", Toast.LENGTH_SHORT).show(); return;
        }
        if (!OpenVpnNative.isAvailable()) { status.setText("کتابخانه OpenVPN در این APK موجود نیست"); return; }
        status.setText("نتیجه بررسی: " + OpenVpnNative.validateProfile(selectedProfile));
    }
    private void requestVpnPermission() {
        if (selectedProfile == null || selectedProfile.trim().isEmpty()) {
            Toast.makeText(this, "ابتدا فایل .ovpn را انتخاب کنید", Toast.LENGTH_SHORT).show(); return;
        }
        if (!OpenVpnNative.isAvailable()) { status.setText("کتابخانه OpenVPN در این APK موجود نیست"); return; }
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) startActivityForResult(prepare, VPN_PERMISSION);
        else startVpnService();
    }
    private void startVpnService() {
        Intent intent = new Intent(this, DariushVpnService.class);
        intent.putExtra(DariushVpnService.EXTRA_PROFILE, selectedProfile);
        intent.putExtra(DariushVpnService.EXTRA_USERNAME, usernameInput == null ? "" : usernameInput.getText().toString());
        intent.putExtra(DariushVpnService.EXTRA_PASSWORD, passwordInput == null ? "" : passwordInput.getText().toString());
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
        else startService(intent);
        status.setText("درخواست اتصال ارسال شد…");
    }
}
