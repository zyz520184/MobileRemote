package com.mibox.remote.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * WiFi 列表：扫描、选中、输密码连接。换地方没网线的时候用这个。
 */
public class WifiActivity extends Activity {

    LinearLayout box;
    TextView tip;
    Handler handler;
    WifiManager wm;
    final List<ScanResult> list = new ArrayList<ScanResult>();
    String connected = "";

    static class RowClick implements View.OnClickListener {
        private final WifiActivity host;
        private final int idx;

        RowClick(WifiActivity host, int idx) { this.host = host; this.idx = idx; }

        public void onClick(View v) { host.pick(idx); }
    }

    static class RowFocus implements View.OnFocusChangeListener {
        private final WifiActivity host;

        RowFocus(WifiActivity host) { this.host = host; }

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

    /** 扫描结果广播 */
    static class ScanDone extends BroadcastReceiver {
        private final WifiActivity host;

        ScanDone(WifiActivity host) { this.host = host; }

        public void onReceive(Context c, Intent i) {
            host.rebuild();
        }
    }

    /** 隔几秒扫一次，页面不空等 */
    static class Tick implements Runnable {
        private final WifiActivity host;

        Tick(WifiActivity host) { this.host = host; }

        public void run() {
            if (host.isFinishing()) return;
            try { host.wm.startScan(); } catch (Throwable ignored) { }
            if (host.tip != null) host.tip.setText("正在扫描…（若列表为空，说明附近没有可用 WiFi 或无线已关闭）");
            host.handler.postDelayed(this, 6000);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        handler = new Handler();
        wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A0A0A);
        root.setPadding(dp(60), dp(24), dp(60), dp(20));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("WiFi 列表");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView sw = new TextView(this);
        sw.setText("重新扫描");
        sw.setTextColor(0xE6FFFFFF);
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        sw.setGravity(Gravity.CENTER);
        sw.setPadding(dp(18), dp(8), dp(18), dp(8));
        GradientDrawable sg = new GradientDrawable();
        sg.setCornerRadius(dp(22));
        sg.setColor(0x2EFFFFFF);
        sg.setStroke(dp(1), 0x40FFFFFF);
        sw.setBackground(sg);
        sw.setFocusable(true);
        sw.setOnClickListener(new Rescan(this));
        head.addView(sw, new LinearLayout.LayoutParams(-2, -2));
        root.addView(head, new LinearLayout.LayoutParams(-1, -2));

        ScrollView sv = new ScrollView(this);
        sv.setFocusable(false);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(12), 0, 0);
        sv.addView(box, new LinearLayout.LayoutParams(-1, -2));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        tip = new TextView(this);
        tip.setText("方向键选择 · 确定键连接 · 返回键回设置");
        tip.setTextColor(0x66FFFFFF);
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tip.setGravity(Gravity.CENTER);
        root.addView(tip, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);

        if (!wm.isWifiEnabled()) {
            toast("无线已关闭，正在打开…");
            wm.setWifiEnabled(true);
        }
        registerReceiver(new ScanDone(this), new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
        handler.post(new Tick(this));
    }

    static class Rescan implements View.OnClickListener {
        private final WifiActivity host;

        Rescan(WifiActivity host) { this.host = host; }

        public void onClick(View v) {
            try { host.wm.startScan(); } catch (Throwable ignored) { }
            host.toast("正在重新扫描…");
        }
    }

    void rebuild() {
        try {
            List<ScanResult> rs = wm.getScanResults();
            list.clear();
            if (rs != null) list.addAll(rs);
            sort();
        } catch (Throwable ignored) { }
        connected = Net.wifi(this);
        box.removeAllViews();
        for (int i = 0; i < list.size(); i++) {
            ScanResult r = list.get(i);
            String name = r.SSID == null ? "" : r.SSID;
            if (name.length() == 0) continue;
            boolean open = isOpen(r);
            String sub = "信号 " + level(r.level) + (open ? " · 开放网络" : " · 加密");
            if (connected.indexOf(name) >= 0) sub = "已连接 · " + sub;
            addRow(name, sub, i);
        }
        if (box.getChildCount() == 0) {
            addEmpty();
        } else {
            box.getChildAt(0).requestFocus();
        }
    }

    void addEmpty() {
        TextView tv = new TextView(this);
        tv.setText("还没扫到 WiFi。\n把路由器开起来，或点右上角「重新扫描」。");
        tv.setTextColor(0x80FFFFFF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setPadding(dp(8), dp(30), dp(8), dp(30));
        box.addView(tv, new LinearLayout.LayoutParams(-1, -2));
    }

    void addRow(String t, String sub, final int idx) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(false);
        row.setPadding(dp(20), dp(12), dp(20), dp(12));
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
        row.addView(st, new LinearLayout.LayoutParams(-1, -2));

        row.setOnClickListener(new RowClick(this, idx));
        row.setOnFocusChangeListener(new RowFocus(this));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        box.addView(row, lp);
    }

    static boolean isOpen(ScanResult r) {
        if (r.capabilities == null) return true;
        String c = r.capabilities.toUpperCase();
        return c.indexOf("WEP") < 0 && c.indexOf("PSK") < 0 && c.indexOf("EAP") < 0;
    }

    static String level(int l) {
        if (l >= -55) return "强";
        if (l >= -70) return "中";
        return "弱";
    }

    void sort() {
        for (int i = 1; i < list.size(); i++) {
            ScanResult k = list.get(i);
            int j = i - 1;
            while (j >= 0 && list.get(j).level < k.level) {
                list.set(j + 1, list.get(j));
                j--;
            }
            list.set(j + 1, k);
        }
    }

    void pick(int idx) {
        if (idx < 0 || idx >= list.size()) return;
        ScanResult r = list.get(idx);
        if (isOpen(r)) {
            connect(r.SSID, null);
        } else {
            askPassword(r.SSID);
        }
    }

    void askPassword(final String ssid) {
        final EditText et = new EditText(this);
        et.setHint("WiFi 密码");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setTextColor(Color.BLACK);
        et.setSingleLine(true);

        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("连接 " + ssid)
                .setView(et)
                .setPositiveButton("连接", new PwdOk(this, ssid, et))
                .setNegativeButton("取消", null)
                .create();
        d.show();
    }

    static class PwdOk implements DialogInterface.OnClickListener {
        private final WifiActivity host;
        private final String ssid;
        private final EditText et;

        PwdOk(WifiActivity host, String ssid, EditText et) {
            this.host = host;
            this.ssid = ssid;
            this.et = et;
        }

        public void onClick(DialogInterface d, int which) {
            String pwd = et.getText() == null ? "" : et.getText().toString().trim();
            host.connect(ssid, pwd);
        }
    }

    /** 连接指定 SSID（pwd 为空表示开放网络） */
    void connect(String ssid, String pwd) {
        try {
            WifiConfiguration cfg = new WifiConfiguration();
            cfg.SSID = "\"" + ssid + "\"";
            if (pwd == null || pwd.length() == 0) {
                cfg.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
            } else {
                cfg.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK);
                cfg.preSharedKey = "\"" + pwd + "\"";
            }
            // 先删掉同名旧配置，避免密码改了连不上
            List<WifiConfiguration> old = wm.getConfiguredNetworks();
            if (old != null) {
                for (int i = 0; i < old.size(); i++) {
                    WifiConfiguration c = old.get(i);
                    if (c.SSID != null && c.SSID.equals(cfg.SSID)) wm.removeNetwork(c.networkId);
                }
            }
            int id = wm.addNetwork(cfg);
            if (id < 0) {
                toast("保存失败，可能密码格式不对");
                return;
            }
            wm.saveConfiguration();
            wm.disconnect();
            boolean ok = wm.enableNetwork(id, true);
            wm.reconnect();
            toast(ok ? ("正在连接 " + ssid + "…") : "连接启动失败");
            handler.postDelayed(new CheckConn(this, ssid), 5000);
        } catch (Throwable t) {
            Log.i("wifi", "connect fail " + ssid + " " + t);
            toast("连接失败：" + t);
        }
    }

    static class CheckConn implements Runnable {
        private final WifiActivity host;
        private final String ssid;

        CheckConn(WifiActivity host, String ssid) { this.host = host; this.ssid = ssid; }

        public void run() {
            String w = Net.wifi(host);
            host.toast(w.indexOf(ssid) >= 0 ? ("已连上 " + w) : ("还没连上：现在 " + w));
            host.rebuild();
        }
    }

    void toast(String s) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }

    int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
