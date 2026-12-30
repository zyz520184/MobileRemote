package com.mibox.remote.tv;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 天气城市：默认「自动（按本机公网 IP 定位）」，觉得定位不准就手动选一个。
 */
public class CityActivity extends Activity {

    static final String[][] CITIES = {
            {"恩施", "30.272", "109.488"},
            {"武汉", "30.593", "114.305"},
            {"宜昌", "30.692", "111.286"},
            {"荆州", "30.326", "112.241"},
            {"襄阳", "32.009", "112.122"},
            {"十堰", "32.629", "110.798"},
            {"荆门", "31.035", "112.199"},
            {"黄石", "30.200", "115.038"},
            {"孝感", "30.924", "113.916"},
            {"北京", "39.904", "116.407"},
            {"上海", "31.230", "121.474"},
            {"广州", "23.129", "113.264"},
            {"深圳", "22.543", "114.058"},
            {"成都", "30.572", "104.066"},
            {"重庆", "29.563", "106.551"},
            {"杭州", "30.274", "120.155"},
            {"西安", "34.341", "108.940"}
    };

    LinearLayout box;

    static class RowClick implements View.OnClickListener {
        private final CityActivity host;
        private final int idx;

        RowClick(CityActivity host, int idx) { this.host = host; this.idx = idx; }

        public void onClick(View v) { host.pick(idx); }
    }

    static class RowFocus implements View.OnFocusChangeListener {
        private final CityActivity host;

        RowFocus(CityActivity host) { this.host = host; }

        public void onFocusChange(View v, boolean hasFocus) {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(host.dp(10));
            if (hasFocus) {
                g.setColor(0xF0262626);
                g.setStroke(host.dp(2), Color.WHITE);
            } else {
                g.setColor(0xCC141414);
                g.setStroke(host.dp(1), 0x22FFFFFF);
            }
            v.setBackground(g);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A0A0A);
        root.setPadding(dp(60), dp(24), dp(60), dp(20));

        TextView title = new TextView(this);
        title.setText("天气城市");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(6), 0, 0, dp(10));
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        ScrollView sv = new ScrollView(this);
        sv.setFocusable(false);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box, new LinearLayout.LayoutParams(-1, -2));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView tip = new TextView(this);
        tip.setText("默认按本机公网 IP 定位；定位到的城市不准时，在这里手动选一个");
        tip.setTextColor(0x66FFFFFF);
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(10), 0, 0);
        root.addView(tip, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
        build();
    }

    void build() {
        box.removeAllViews();
        SharedPreferences sp = getSharedPreferences("mr", MODE_PRIVATE);
        String cur = sp.getString("city", "");
        addRow("自动（按 IP 定位）", 0, cur.length() == 0);
        for (int i = 0; i < CITIES.length; i++) {
            addRow(CITIES[i][0], i + 1, CITIES[i][0].equals(cur));
        }
    }

    void addRow(String name, final int idx, boolean selected) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(false);
        row.setPadding(dp(18), dp(13), dp(18), dp(13));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(0xCC141414);
        g.setStroke(dp(1), 0x22FFFFFF);
        row.setBackground(g);

        TextView tv = new TextView(this);
        tv.setText(name);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView st = new TextView(this);
        st.setText(selected ? "当前" : "");
        st.setTextColor(0xFF4FC3F7);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.addView(st, new LinearLayout.LayoutParams(-2, -2));

        row.setOnClickListener(new RowClick(this, idx));
        row.setOnFocusChangeListener(new RowFocus(this));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        box.addView(row, lp);
    }

    void pick(int idx) {
        SharedPreferences.Editor ed = getSharedPreferences("mr", MODE_PRIVATE).edit();
        if (idx == 0) {
            ed.remove("city");
            ed.remove("lat");
            ed.remove("lon");
        } else {
            String[] c = CITIES[idx - 1];
            ed.putString("city", c[0]);
            ed.putFloat("lat", Float.parseFloat(c[1]));
            ed.putFloat("lon", Float.parseFloat(c[2]));
        }
        ed.commit();
        Weather.clear();
        Toast.makeText(this, "已切换，桌面会自动刷新天气", Toast.LENGTH_SHORT).show();
        finish();
    }

    int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
