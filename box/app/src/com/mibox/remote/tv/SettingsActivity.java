package com.mibox.remote.tv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 自制设置页：替掉那个要输密码、还逼你填 IPTV 账号的运营商设置。
 * 只放真正用得着的：有线自动获取、应用管理、关于、重启。
 */
public class SettingsActivity extends Activity {

    static final int ACT_WIRED = 1;
    static final int ACT_APPS = 2;
    static final int ACT_ABOUT = 3;
    static final int ACT_REBOOT = 4;
    static final int ACT_HOME = 5;
    static final int ACT_WIFI = 6;
    static final int ACT_CITY = 7;
    static final int ACT_WIFI_LIST = 8;

    Handler handler;
    LinearLayout box;
    TextView wiredTitle;
    TextView wiredSub;
    TextView wifiTitle;
    TextView wifiSub;
    TextView aboutTitle;
    TextView citySub;

    static class RowClick implements View.OnClickListener {
        private final SettingsActivity host;
        private final int act;

        RowClick(SettingsActivity host, int act) { this.host = host; this.act = act; }

        public void onClick(View v) { host.action(act); }
    }

    static class RowFocus implements View.OnFocusChangeListener {
        private final SettingsActivity host;

        RowFocus(SettingsActivity host) { this.host = host; }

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
        handler = new Handler();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A0A0A);
        root.setPadding(dp(60), dp(30), dp(60), dp(24));

        TextView title = new TextView(this);
        title.setText("设置");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(6), 0, 0, dp(14));
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        ScrollView sv = new ScrollView(this);
        sv.setFocusable(false);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box, new LinearLayout.LayoutParams(-1, -2));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 有线：开关 + 自动获取 IP
        LinearLayout wired = addRow("有线网络", "", ACT_WIRED);
        wiredTitle = (TextView) wired.getChildAt(0);
        wiredSub = (TextView) wired.getChildAt(1);

        // 无线：开关
        LinearLayout wifi = addRow("无线网络", "", ACT_WIFI);
        wifiTitle = (TextView) wifi.getChildAt(0);
        wifiSub = (TextView) wifi.getChildAt(1);

        // WiFi 列表：扫描并连接（换地方没网线时用）
        addRow("WiFi 列表 · 扫描并连接", "换地方没网线时，在这里选 WiFi 输密码", ACT_WIFI_LIST);

        // 天气城市
        LinearLayout wcity = addRow("天气城市", "", ACT_CITY);
        citySub = (TextView) wcity.getChildAt(1);
        addRow("应用管理（停用 / 启用 / 卸载）", "把不要的应用关掉，桌面就不会出现", ACT_APPS);

        LinearLayout about = addRow("关于本机", "", ACT_ABOUT);
        aboutTitle = (TextView) about.getChildAt(0);

        addRow("重启盒子", "重启后约 17 秒进入桌面", ACT_REBOOT);
        addRow("返回桌面", "", ACT_HOME);

        TextView tip = new TextView(this);
        tip.setText("方向键选择 · 确定键执行 · 返回键回桌面");
        tip.setTextColor(0x66FFFFFF);
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(12), 0, 0);
        root.addView(tip, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
        refresh();
        handler.post(new FocusFirst(this));
    }

    static class FocusFirst implements Runnable {
        private final SettingsActivity host;

        FocusFirst(SettingsActivity host) { this.host = host; }

        public void run() {
            if (host.box != null && host.box.getChildCount() > 0) host.box.getChildAt(0).requestFocus();
        }
    }

    LinearLayout addRow(String t, String sub, final int act) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(false);
        row.setPadding(dp(20), dp(14), dp(20), dp(14));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(0xCC141414);
        g.setStroke(dp(1), 0x22FFFFFF);
        row.setBackground(g);

        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        row.addView(tv, new LinearLayout.LayoutParams(-1, -2));

        TextView st = new TextView(this);
        st.setText(sub);
        st.setTextColor(0x8CFFFFFF);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        st.setPadding(0, dp(4), 0, 0);
        if (sub == null || sub.length() == 0) st.setVisibility(View.GONE);
        row.addView(st, new LinearLayout.LayoutParams(-1, -2));

        row.setOnClickListener(new RowClick(this, act));
        row.setOnFocusChangeListener(new RowFocus(this));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        box.addView(row, lp);
        return row;
    }

    void setSub(TextView tv, String s) {
        if (tv == null) return;
        if (s == null || s.length() == 0) {
            tv.setVisibility(View.GONE);
        } else {
            tv.setVisibility(View.VISIBLE);
            tv.setText(s);
        }
    }

    void refresh() {
        setSub(wiredTitle, Net.ethEnabled() ? "有线网络 · 已启用" : "有线网络 · 已关闭");
        setSub(wiredSub, Net.wired(this) + "　（按确定键切换开关）");
        setSub(wifiTitle, Net.wlanOn(this) ? "无线网络 · 已打开" : "无线网络 · 已关闭");
        setSub(wifiSub, Net.wifi(this) + "　（按确定键切换开关）");
        String c = getSharedPreferences("mr", MODE_PRIVATE).getString("city", "");
        setSub(citySub, c.length() == 0 ? "自动（按 IP 定位）" : c);
        if (handler != null) handler.postDelayed(new Refresh(this), 5000);
    }

    void toggleWired() {
        final boolean want = !Net.ethEnabled();
        toast(want ? "正在打开有线并获取 IP…" : "正在关闭有线…");
        new Thread(new EthTask(this, want)).start();
    }

    void toggleWlan() {
        boolean want = !Net.wlanOn(this);
        boolean ok = Net.setWlan(this, want);
        toast(ok ? (want ? "无线已打开" : "无线已关闭") : "切换失败");
        new Thread(new DelayRefresh(this)).start();
    }

    static class EthTask implements Runnable {
        private final SettingsActivity host;
        private final boolean up;

        EthTask(SettingsActivity host, boolean up) { this.host = host; this.up = up; }

        public void run() {
            if (up) {
                Root.exec("ifconfig eth0 up; sleep 2; dhcpcd eth0; sleep 2", 20000);
            } else {
                Root.exec("ifconfig eth0 down", 8000);
            }
            host.runOnUiThread(new AsyncRefresh(host));
        }
    }

    static class DelayRefresh implements Runnable {
        private final SettingsActivity host;

        DelayRefresh(SettingsActivity host) { this.host = host; }

        public void run() {
            try { Thread.sleep(2500); } catch (Throwable ignored) { }
            host.runOnUiThread(new AsyncRefresh(host));
        }
    }

    static class AsyncRefresh implements Runnable {
        private final SettingsActivity host;

        AsyncRefresh(SettingsActivity host) { this.host = host; }

        public void run() {
            if (host.isFinishing()) return;
            host.refresh();
            host.toast("有线 " + Net.wired(host) + "　无线 " + Net.wifi(host));
        }
    }

    static class Refresh implements Runnable {
        private final SettingsActivity host;

        Refresh(SettingsActivity host) { this.host = host; }

        public void run() {
            if (host.isFinishing()) return;
            host.setSub(host.wiredSub, Net.wired(host));
            host.setSub(host.wifiSub, Net.wifi(host));
            host.handler.postDelayed(this, 5000);
        }
    }

    void action(int act) {
        switch (act) {
            case ACT_WIRED:
                toggleWired();
                break;
            case ACT_WIFI:
                toggleWlan();
                break;
            case ACT_WIFI_LIST:
                startActivity(new Intent(this, WifiActivity.class));
                break;
            case ACT_CITY:
                startActivity(new Intent(this, CityActivity.class));
                break;
            case ACT_APPS:
                startActivity(new Intent(this, AppListActivity.class));
                break;
            case ACT_ABOUT:
                about();
                break;
            case ACT_REBOOT:
                toast("正在重启…");
                new Thread(new RebootTask()).start();
                break;
            case ACT_HOME:
                finish();
                break;
            default:
                break;
        }
    }

    static class WiredTask implements Runnable {
        private final SettingsActivity host;

        WiredTask(SettingsActivity host) { this.host = host; }

        public void run() {
            final boolean ok = Root.exec(
                    "ifconfig eth0 up; cat /sys/class/net/eth0/carrier > /dev/null; "
                            + "dhcpcd eth0; sleep 3", 15000) != null;
            host.runOnUiThread(new Result(host, ok));
        }
    }

    static class Result implements Runnable {
        private final SettingsActivity host;
        private final boolean ok;

        Result(SettingsActivity host, boolean ok) { this.host = host; this.ok = ok; }

        public void run() {
            String w = Net.wired(host);
            host.setSub(host.wiredSub, w);
            host.toast(ok ? "已执行 · " + w : "失败：检查网线是否插好");
        }
    }

    static class RebootTask implements Runnable {
        public void run() {
            Root.exec("sync; reboot", 3000);
        }
    }

    void about() {
        StringBuilder sb = new StringBuilder();
        sb.append("型号 Skyworth E900-S · Android ").append(android.os.Build.VERSION.RELEASE);
        sb.append("\n应用版本 ").append(verName()).append("（").append(verCode()).append("）");
        sb.append("\nIP ").append(Net.ip(this)).append("　端口 8080");
        sb.append("\nroot 桥 ").append(Root.available() ? "正常" : "不可用");
        try {
            Runtime rt = Runtime.getRuntime();
            sb.append("\n内存 ").append((rt.totalMemory() - rt.freeMemory()) / 1048576)
                    .append("M / ").append(rt.maxMemory() / 1048576).append("M");
        } catch (Throwable ignored) { }
        toast(sb.toString());
        if (aboutTitle != null) aboutTitle.setText("关于本机 · " + verName());
    }

    String verName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    int verCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            return -1;
        }
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}

