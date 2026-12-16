package com.dariush.vpn;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private final int bg = Color.rgb(15, 15, 17);
    private final int gold = Color.rgb(220, 178, 86);
    private TextView status;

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
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(gold));
        return b;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(28, 48, 28, 28);
        root.setBackgroundColor(bg);

        TextView title = text("DARIUSH VPN", 28, gold);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        root.addView(title);

        TextView subtitle = text("اتصال ساده، انتخاب هوشمند سرور", 15, Color.LTGRAY);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.topMargin = 10;
        root.addView(subtitle, sp);

        status = text("هنوز سروی انتخاب نشده است", 16, Color.WHITE);
        status.setGravity(Gravity.CENTER);
        status.setPadding(12, 24, 12, 24);
        LinearLayout.LayoutParams st = new LinearLayout.LayoutParams(-1, -2);
        st.topMargin = 36;
        root.addView(status, st);

        Button importButton = button("وارد کردن کانفیگ");
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = 20;
        root.addView(importButton, bp);
        importButton.setOnClickListener(v ->
            Toast.makeText(this, "قابلیت وارد کردن کانفیگ در نسخه بعدی فعال می‌شود", Toast.LENGTH_LONG).show()
        );

        Button scanButton = button("بررسی سرورها");
        LinearLayout.LayoutParams scanParams = new LinearLayout.LayoutParams(-1, -2);
        scanParams.topMargin = 12;
        root.addView(scanButton, scanParams);
        scanButton.setOnClickListener(v ->
            Toast.makeText(this, "منابع سرور پس از تکمیل موتور اتصال اضافه می‌شوند", Toast.LENGTH_LONG).show()
        );

        TextView note = text("نسخه آزمایشی 0.1.0\nاین نسخه هنوز تونل VPN فعال نمی‌کند.", 13, Color.GRAY);
        note.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = 36;
        root.addView(note, np);

        setContentView(root);
    }
}
