package com.dariush.vpn;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private static final int PICK_PROFILE = 4102;
    private static final int BG = Color.rgb(15, 15, 17);
    private static final int GOLD = Color.rgb(220, 178, 86);
    private TextView status;
    private TextView coreStatus;
    private String selectedProfile;

    private TextView text(String value, int size, int color) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        return v;
    }

    private Button button(String value) {
        Button b = new Button(this);
        b.setText(value);
        b.setTextColor(Color.BLACK);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(GOLD));
        return b;
    }

    private LinearLayout.LayoutParams params(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = top;
        return p;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(28, 48, 28, 28);
        root.setBackgroundColor(BG);

        TextView title = text("DARIUSH VPN", 28, GOLD);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        root.addView(title);

        root.addView(text("موتور آزمایشی OpenVPN 3", 15, Color.LTGRAY), params(10));

        coreStatus = text("", 13, Color.LTGRAY);
        coreStatus.setGravity(Gravity.CENTER);
        root.addView(coreStatus, params(22));
        refreshCoreStatus();

        status = text("هنوز پروفایل انتخاب نشده است", 15, Color.WHITE);
        status.setGravity(Gravity.CENTER);
        status.setPadding(12, 24, 12, 24);
        root.addView(status, params(18));

        Button importButton = button("انتخاب فایل پروفایل .ovpn");
        root.addView(importButton, params(12));
        importButton.setOnClickListener(v -> openProfilePicker());

        Button validateButton = button("اعتبارسنجی پروفایل");
        root.addView(validateButton, params(10));
        validateButton.setOnClickListener(v -> validateSelectedProfile());

        TextView note = text(
            "این نسخه فقط بارگذاری و بررسی ساختار پروفایل را آزمایش می‌کند.\nاتصال VPN تا تکمیل پل TUN و سرویس اندروید فعال نیست.",
            13, Color.GRAY
        );
        note.setGravity(Gravity.CENTER);
        root.addView(note, params(28));

        setContentView(root);
    }

    private void refreshCoreStatus() {
        if (!OpenVpnNative.isAvailable()) {
            coreStatus.setText("هسته native در APK بارگذاری نشده است");
            return;
        }
        coreStatus.setText("هسته OpenVPN بارگذاری شد: " + OpenVpnNative.coreVersion());
    }

    private void openProfilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, PICK_PROFILE);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_PROFILE || resultCode != RESULT_OK || data == null || data.getData() == null) return;

        Uri uri = data.getData();
        try (InputStream input = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (input == null) throw new IllegalStateException("فایل قابل خواندن نیست");
            byte[] buffer = new byte[8192];
            int count;
            int total = 0;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > 1024 * 1024) throw new IllegalArgumentException("حجم پروفایل بیشتر از ۱ مگابایت است");
                output.write(buffer, 0, count);
            }
            selectedProfile = new String(output.toByteArray(), StandardCharsets.UTF_8);
            status.setText("پروفایل انتخاب شد (" + total + " بایت)؛ برای بررسی دکمه اعتبارسنجی را بزنید.");
        } catch (Exception e) {
            selectedProfile = null;
            status.setText("خواندن پروفایل ناموفق بود");
            Toast.makeText(this, e.getMessage() == null ? "خطا در خواندن فایل" : e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void validateSelectedProfile() {
        if (selectedProfile == null || selectedProfile.trim().isEmpty()) {
            Toast.makeText(this, "ابتدا یک فایل پروفایل انتخاب کنید", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!OpenVpnNative.isAvailable()) {
            status.setText("کتابخانه OpenVPN در این APK موجود نیست");
            return;
        }
        String result = OpenVpnNative.validateProfile(selectedProfile);
        status.setText("نتیجه بررسی: " + result);
    }
}
