package com.mibox.remote.tv;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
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

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 应用管理：列出可停用的应用，确定键切换「停用 / 启用」；第三方应用右侧还有「卸载」，
 * 走 root 桥 pm uninstall 静默删除（这台盒子的系统设置没有卸载入口，只能在这里卸）。
 */
public class AppListActivity extends Activity {

    /** 这些是系统骨架，碰了会开不了机，列表里直接不显示 */
    static final String[] PROTECTED = {
            "android",
            "com.android.systemui",
            "com.android.providers.settings",
            "com.android.providers.media",
            "com.android.providers.downloads",
            "com.android.packageinstaller",
            "com.android.shell",
            "com.android.keyguard",
            "com.android.settings",
            "com.mibox.remote.tv",
            "com.mstar.tv.service",
            "com.mstar.android.providers.tv"
    };

    LinearLayout box;
    final List<String> pkgs = new ArrayList<String>();
    final List<String> labels = new ArrayList<String>();

    static class RowClick implements View.OnClickListener {
        private final AppListActivity host;
        private final String pkg;

        RowClick(AppListActivity host, String pkg) { this.host = host; this.pkg = pkg; }

        public void onClick(View v) { host.toggle(pkg); }
    }

    /** 行尾「卸载」按钮：电视上没有卸载入口，只能从这里卸（仅第三方应用） */
    static class UninstallClick implements View.OnClickListener {
        private final AppListActivity host;
        private final String pkg;
        private final String label;

        UninstallClick(AppListActivity host, String pkg, String label) {
            this.host = host;
            this.pkg = pkg;
            this.label = label;
        }

        public void onClick(View v) { host.confirmUninstall(pkg, label); }
    }

    static class UninstallYes implements android.content.DialogInterface.OnClickListener {
        private final AppListActivity host;
        private final String pkg;
        private final String label;

        UninstallYes(AppListActivity host, String pkg, String label) {
            this.host = host;
            this.pkg = pkg;
            this.label = label;
        }

        public void onClick(android.content.DialogInterface d, int which) {
            new Thread(new UninstallTask(host, pkg, label)).start();
        }
    }

    static class UninstallTask implements Runnable {
        private final AppListActivity host;
        private final String pkg;
        private final String label;

        UninstallTask(AppListActivity host, String pkg, String label) {
            this.host = host;
            this.pkg = pkg;
            this.label = label;
        }

        public void run() {
            String msg;
            if (!Root.availableWait(8000)) {
                msg = "root 桥还没起来，等几秒再试";
            } else {
                String out = Root.exec("pm uninstall " + pkg, 120000);
                if (out != null && out.indexOf("Success") >= 0) {
                    msg = "已卸载 " + label;
                } else if (out != null) {
                    msg = "卸载失败：" + out.replace("__exit", "").trim();
                    if (msg.length() > 90) msg = msg.substring(0, 90);
                } else {
                    msg = "卸载失败：" + Root.lastError;
                }
            }
            host.runOnUiThread(new After(host, msg, 0));
        }
    }

    static class RowFocus implements View.OnFocusChangeListener {
        private final AppListActivity host;

        RowFocus(AppListActivity host) { this.host = host; }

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
        title.setText("应用管理");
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
        tip.setText("确定键 = 停用/启用　·　右移到「卸载」= 彻底删除（只给第三方应用）");
        tip.setTextColor(0x66FFFFFF);
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(10), 0, 0);
        root.addView(tip, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
        build();
    }

    boolean protectedPkg(String pkg) {
        for (int i = 0; i < PROTECTED.length; i++) {
            if (PROTECTED[i].equals(pkg)) return true;
        }
        return false;
    }

    void build() {
        box.removeAllViews();
        pkgs.clear();
        labels.clear();
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> list;
        try {
            list = pm.getInstalledApplications(0);
        } catch (Throwable t) {
            return;
        }
        for (ApplicationInfo ai : list) {
            if (ai == null || ai.packageName == null) continue;
            if (protectedPkg(ai.packageName)) continue;
            String label;
            try {
                CharSequence cs = pm.getApplicationLabel(ai);
                label = cs == null ? ai.packageName : cs.toString().trim();
            } catch (Throwable t) {
                label = ai.packageName;
            }
            pkgs.add(ai.packageName);
            labels.add(label + "　" + ai.packageName);
        }
        sortByLabel();
        for (int i = 0; i < pkgs.size(); i++) {
            box.addView(makeRow(pkgs.get(i), labels.get(i)));
        }
    }

    void sortByLabel() {
        Collator collator = Collator.getInstance(Locale.CHINA);
        for (int i = 1; i < labels.size(); i++) {
            String kl = labels.get(i);
            String kp = pkgs.get(i);
            int j = i - 1;
            while (j >= 0 && collator.compare(labels.get(j), kl) > 0) {
                labels.set(j + 1, labels.get(j));
                pkgs.set(j + 1, pkgs.get(j));
                j--;
            }
            labels.set(j + 1, kl);
            pkgs.set(j + 1, kp);
        }
    }

    View makeRow(final String pkg, String text) {
        boolean enabled = true;
        boolean sys = false;
        try {
            enabled = getPackageManager().getApplicationInfo(pkg, 0).enabled;
            ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
            sys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    || (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
        } catch (Throwable ignored) { }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(false);
        row.setPadding(dp(18), dp(12), dp(18), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(0xCC141414);
        g.setStroke(dp(1), 0x22FFFFFF);
        row.setBackground(g);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(enabled ? Color.WHITE : 0x66FFFFFF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setSingleLine(true);
        row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView st = new TextView(this);
        st.setText(enabled ? "启用中" : "已停用");
        st.setTextColor(enabled ? 0xFF4FC3F7 : 0xFF888888);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.addView(st, new LinearLayout.LayoutParams(-2, -2));

        // 第三方应用后面挂一个「卸载」；系统应用不给卸，只显示"系统"
        TextView del = new TextView(this);
        del.setText(sys ? "系统" : "卸载");
        del.setTextColor(sys ? 0x55FFFFFF : 0xFFFF8A80);
        del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        del.setPadding(dp(14), dp(6), dp(14), dp(6));
        GradientDrawable dg = new GradientDrawable();
        dg.setCornerRadius(dp(8));
        dg.setColor(sys ? 0x1AFFFFFF : 0x33FF5252);
        dg.setStroke(dp(1), sys ? 0x22FFFFFF : 0x66FF5252);
        del.setBackground(dg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.leftMargin = dp(12);
        row.addView(del, dlp);

        if (!sys) {
            del.setFocusable(true);
            del.setFocusableInTouchMode(false);
            del.setOnClickListener(new UninstallClick(this, pkg, text));
            del.setOnFocusChangeListener(new RowFocus(this));
        } else {
            del.setFocusable(false);
        }

        row.setOnClickListener(new RowClick(this, pkg));
        row.setOnFocusChangeListener(new RowFocus(this));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(row, lp);
        return wrap;
    }

    void toggle(final String pkg) {
        new Thread(new ToggleTask(this, pkg)).start();
    }

    void confirmUninstall(String pkg, String text) {
        String label = text == null ? pkg : text;
        int idx = label.indexOf('　');
        if (idx > 0) label = label.substring(0, idx);
        try {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("卸载应用")
                    .setMessage("确定卸载「" + label + "」？\n\n会把应用和它的数据一起删掉。")
                    .setPositiveButton("卸载", new UninstallYes(this, pkg, label))
                    .setNegativeButton("取消", null)
                    .show();
        } catch (Throwable t) {
            Toast.makeText(this, "打不开确认框：" + t, Toast.LENGTH_LONG).show();
        }
    }

    static class ToggleTask implements Runnable {
        private final AppListActivity host;
        private final String pkg;

        ToggleTask(AppListActivity host, String pkg) { this.host = host; this.pkg = pkg; }

        public void run() {
            boolean enabled = true;
            try {
                enabled = host.getPackageManager().getApplicationInfo(pkg, 0).enabled;
            } catch (Throwable ignored) { }
            final boolean target = !enabled;
            String out = Root.exec("pm " + (target ? "enable " : "disable") + " " + pkg, 12000);
            final boolean ok = out != null;
            final String msg = ok
                    ? (target ? "已启用 " : "已停用 ") + pkg
                    : "操作失败（root 桥不可用？）";
            host.runOnUiThread(new After(host, msg, target ? 1 : 0));
        }
    }

    static class After implements Runnable {
        private final AppListActivity host;
        private final String msg;

        After(AppListActivity host, String msg, int unused) { this.host = host; this.msg = msg; }

        public void run() {
            Toast.makeText(host, msg, Toast.LENGTH_SHORT).show();
            host.build();
        }
    }

    int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
