package com.mibox.remote.tv;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * 桌面（小米盒子风）：顶部状态栏（时间 + 日期天气 + 设置），中间一排 16:9 应用大卡
 * （一屏放得下就铺满整行，多了横向滚动），底部一条快捷栏。无推荐位、无广告。
 */
public class HomeActivity extends Activity {

    private static final int ACCENT = 0xFF4FC3F7;

    static final int ACT_SETTINGS = 1;
    static final int ACT_APPS = 2;
    static final int ACT_NET = 3;
    static final int ACT_CITY = 4;
    static final int ACT_REMOTE = 5;

    static final String[] HIDDEN = {
            "com.android.contacts",
            "com.skyworthdigital.settings",
            "com.android.smart.terminal.ims",
            "com.android.providers.downloads.ui",
            "com.android.providers.downloads"
    };

    Handler handler;
    TextView clock;
    TextView date;
    TextView foot;
    TextView netTip;
    LinearLayout row;
    HorizontalScrollView hsv;
    View firstCard;
    ImageView bgv;
    String shownWall = "";
    final List<Item> items = new ArrayList<Item>();

    static class Item {
        String label;
        String pkg;
        Drawable icon;
        Intent intent;
    }

    static class Ticker implements Runnable {
        private final HomeActivity host;

        Ticker(HomeActivity host) { this.host = host; }

        public void run() {
            host.updateClock();
            if (host.handler != null) host.handler.postDelayed(this, 15000);
        }
    }

    static class CardClick implements View.OnClickListener {
        private final HomeActivity host;
        private final Item item;

        CardClick(HomeActivity host, Item item) { this.host = host; this.item = item; }

        public void onClick(View v) { host.launch(item); }
    }

    /** 卡片获得焦点：底色变亮 + 白边 + 轻微放大 */
    static class CardFocus implements View.OnFocusChangeListener {
        private final HomeActivity host;

        CardFocus(HomeActivity host) { this.host = host; }

        public void onFocusChange(View v, boolean hasFocus) {
            FrameLayout card = (FrameLayout) v;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(host.dp(12));
            g.setColor(hasFocus ? 0xE63E4653 : 0xA6232830);
            g.setStroke(host.dp(1), 0x26FFFFFF);
            card.setBackground(g);
            if (card.getChildCount() > 1) {
                card.getChildAt(1).setVisibility(hasFocus ? View.VISIBLE : View.INVISIBLE);
            }
            float s = hasFocus ? 1.04f : 1f;
            card.animate().scaleX(s).scaleY(s).setDuration(120).start();
            if (hasFocus) host.scrollTo(v);
        }
    }

    static class SettingsClick implements View.OnClickListener {
        private final HomeActivity host;

        SettingsClick(HomeActivity host) { this.host = host; }

        public void onClick(View v) { host.openSettings(); }
    }

    static class FootClick implements View.OnClickListener {
        private final HomeActivity host;

        FootClick(HomeActivity host) { this.host = host; }

        public void onClick(View v) { host.openMain(); }
    }

    static class FootFocus implements View.OnFocusChangeListener {
        public void onFocusChange(View v, boolean hasFocus) {
            ((TextView) v).setTextColor(hasFocus ? ACCENT : 0x80FFFFFF);
        }
    }

    static class SettingsFocus implements View.OnFocusChangeListener {
        private final HomeActivity host;

        SettingsFocus(HomeActivity host) { this.host = host; }

        public void onFocusChange(View v, boolean hasFocus) {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(host.dp(24));
            g.setColor(hasFocus ? Color.WHITE : 0x2EFFFFFF);
            g.setStroke(host.dp(1), hasFocus ? Color.WHITE : 0x40FFFFFF);
            v.setBackground(g);
            ((TextView) v).setTextColor(hasFocus ? 0xFF14171C : 0xE6FFFFFF);
            float s = hasFocus ? 1.06f : 1f;
            v.animate().scaleX(s).scaleY(s).setDuration(110).start();
        }
    }

    static class PkgWatcher extends BroadcastReceiver {
        private final HomeActivity host;

        PkgWatcher(HomeActivity host) { this.host = host; }

        public void onReceive(Context c, Intent i) {
            if (host == null || host.handler == null) return;
            try {
                host.loadApps();
                host.buildCards();
            } catch (Throwable ignored) { }
            // 包刚落地时 PackageManager 可能还没刷干净，1.5 秒后再补一次
            host.handler.postDelayed(new DelayedRefresh(host), 1500);
        }
    }

    /** 延后刷新一次（d8 对匿名类不稳，这里用命名内部类） */
    static class DelayedRefresh implements Runnable {
        private final HomeActivity host;

        DelayedRefresh(HomeActivity host) { this.host = host; }

        public void run() {
            if (host == null) return;
            try {
                host.loadApps();
                host.buildCards();
            } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        handler = new Handler();

        // 装完/卸完应用后桌面自动刷新（不然会留旧卡片、或同一应用出现两张）
        try {
            IntentFilter pf = new IntentFilter();
            pf.addAction(Intent.ACTION_PACKAGE_ADDED);
            pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
            pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
            pf.addDataScheme("package");
            registerReceiver(new PkgWatcher(this), pf);
        } catch (Throwable ignored) { }

        // 第一次跑：天气默认按家里（恩施）定位，IP 定位常把湖北的宽带认成武汉
        try {
            SharedPreferences sp = getSharedPreferences("mr", MODE_PRIVATE);
            if (!sp.contains("city_inited")) {
                sp.edit().putString("city", "恩施")
                        .putFloat("lat", 30.272f).putFloat("lon", 109.488f)
                        .putBoolean("city_inited", true).commit();
            }
        } catch (Throwable ignored) { }

        FrameLayout root = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF1D2229, 0xFF14181E, 0xFF0B0D11});
        root.setBackgroundDrawable(bg);

        // 壁纸：assets/bg.jpg（远山云雾）+ 上深下深的遮罩，让白字和卡片都能看清
        bgv = new ImageView(this);
        try {
            InputStream is = getAssets().open("bg.jpg");
            Bitmap bm = BitmapFactory.decodeStream(is);
            is.close();
            if (bm != null) bgv.setImageBitmap(bm);
            Wallpaper.init(this);
        } catch (Throwable ignored) { }
        bgv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(bgv, new FrameLayout.LayoutParams(-1, -1));

        View veil = new View(this);
        veil.setBackgroundDrawable(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xD9080A0E, 0x66000000, 0xE6050709}));
        root.addView(veil, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        // ── 顶部状态栏
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(44), 0, dp(34), 0);
        top.setBackgroundColor(0x59000000);

        LinearLayout tl = new LinearLayout(this);
        tl.setOrientation(LinearLayout.VERTICAL);
        clock = new TextView(this);
        clock.setTextColor(Color.WHITE);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        clock.setTypeface(Typeface.DEFAULT_BOLD);
        tl.addView(clock, new LinearLayout.LayoutParams(-2, -2));
        date = new TextView(this);
        date.setTextColor(0xB3FFFFFF);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tl.addView(date, new LinearLayout.LayoutParams(-2, -2));
        top.addView(tl, new LinearLayout.LayoutParams(0, -2, 1f));

        netTip = new TextView(this);
        netTip.setTextColor(0x8CFFFFFF);
        netTip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        netTip.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-2, -2);
        np.rightMargin = dp(16);
        top.addView(netTip, np);

        TextView set = new TextView(this);
        set.setText("设置");
        set.setTextColor(0xE6FFFFFF);
        set.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        set.setGravity(Gravity.CENTER);
        set.setPadding(dp(20), dp(8), dp(20), dp(8));
        GradientDrawable sg = new GradientDrawable();
        sg.setCornerRadius(dp(24));
        sg.setColor(0x2EFFFFFF);
        sg.setStroke(dp(1), 0x40FFFFFF);
        set.setBackground(sg);
        set.setFocusable(true);
        set.setOnClickListener(new SettingsClick(this));
        set.setOnFocusChangeListener(new SettingsFocus(this));
        top.addView(set, new LinearLayout.LayoutParams(-2, -2));

        col.addView(top, new LinearLayout.LayoutParams(-1, dp(70)));

        // ── 中间：应用大卡（垂直居中，别让屏幕发空）
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setGravity(Gravity.TOP);
        mid.setPadding(dp(48), dp(38), dp(48), 0);

        TextView sec = new TextView(this);
        sec.setText("我的应用");
        sec.setTextColor(0xF2FFFFFF);
        sec.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        sec.setTypeface(Typeface.DEFAULT_BOLD);
        sec.setPadding(dp(4), 0, 0, dp(12));
        mid.addView(sec, new LinearLayout.LayoutParams(-1, -2));

        hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setHorizontalFadingEdgeEnabled(false);
        hsv.setFocusable(false);
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(6), dp(4), dp(6));
        hsv.addView(row, new FrameLayout.LayoutParams(-2, -2));
        mid.addView(hsv, new LinearLayout.LayoutParams(-1, -2));

        col.addView(mid, new LinearLayout.LayoutParams(-1, 0, 1f));

        // ── 底部快捷栏
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(40), dp(10), dp(34), dp(10));
        bottom.setBackgroundColor(0x66040709);

        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.HORIZONTAL);
        pills.setGravity(Gravity.CENTER_VERTICAL);
        pills.addView(makePill("设置", ACT_SETTINGS), pillLp());
        pills.addView(makePill("应用管理", ACT_APPS), pillLp());
        pills.addView(makePill("天气城市", ACT_CITY), pillLp());
        pills.addView(makePill("自动获取 IP", ACT_NET), pillLp());
        pills.addView(makePill("手机遥控页面", ACT_REMOTE), pillLp());
        bottom.addView(pills, new LinearLayout.LayoutParams(0, -2, 1f));

        foot = new TextView(this);
        foot.setTextColor(0x80FFFFFF);
        foot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        foot.setFocusable(true);
        foot.setPadding(dp(10), dp(8), dp(10), dp(8));
        foot.setOnClickListener(new FootClick(this));
        foot.setOnFocusChangeListener(new FootFocus());
        bottom.addView(foot, new LinearLayout.LayoutParams(-2, -2));

        col.addView(bottom, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
        try {
            startService(new Intent(this, HttpService.class));
        } catch (Throwable ignored) { }
        handler.post(new Ticker(this));
    }

    LinearLayout.LayoutParams pillLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(52));
        p.rightMargin = dp(12);
        return p;
    }

    View makePill(String text, int act) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xE6FFFFFF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(dp(24), 0, dp(24), 0);
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(false);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(26));
        g.setColor(0x1FFFFFFF);
        g.setStroke(dp(1), 0x33FFFFFF);
        tv.setBackground(g);
        tv.setOnClickListener(new PillClick(this, act));
        tv.setOnFocusChangeListener(new PillFocus(this));
        return tv;
    }

    static class PillClick implements View.OnClickListener {
        private final HomeActivity host;
        private final int act;

        PillClick(HomeActivity host, int act) { this.host = host; this.act = act; }

        public void onClick(View v) { host.action(act); }
    }

    static class PillFocus implements View.OnFocusChangeListener {
        private final HomeActivity host;

        PillFocus(HomeActivity host) { this.host = host; }

        public void onFocusChange(View v, boolean hasFocus) {
            TextView tv = (TextView) v;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(host.dp(26));
            g.setColor(hasFocus ? Color.WHITE : 0x1FFFFFFF);
            g.setStroke(host.dp(hasFocus ? 2 : 1), hasFocus ? Color.WHITE : 0x33FFFFFF);
            tv.setBackground(g);
            tv.setTextColor(hasFocus ? 0xFF14171C : 0xE6FFFFFF);
            float s = hasFocus ? 1.06f : 1f;
            tv.animate().scaleX(s).scaleY(s).setDuration(110).start();
        }
    }

    void action(int act) {
        try {
            if (act == ACT_SETTINGS) {
                openSettings();
            } else if (act == ACT_APPS) {
                startActivity(new Intent(this, AppListActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else if (act == ACT_CITY) {
                startActivity(new Intent(this, CityActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else if (act == ACT_REMOTE) {
                openMain();
            } else if (act == ACT_NET) {
                toast("正在重新获取 IP…");
                new Thread(new NetTask()).start();
            }
        } catch (Throwable t) {
            Log.i("home", "action fail " + act + " " + t);
        }
    }

    static class NetTask implements Runnable {
        public void run() {
            Root.exec("ifconfig eth0 up; sleep 1; dhcpcd eth0", 25000);
        }
    }

    void toast(String s) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }

    void openMain() {
        try {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) { }
    }

    /** 设置直接进系统自带的小米盒子设置，不要塞自制的设置页 */
    void openSettings() {
        try {
            Intent i = new Intent();
            i.setClassName("com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.entry.MainActivity");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            Log.i("home", "open mitv settings");
            return;
        } catch (Throwable t) {
            Log.i("home", "mitv settings fail " + t);
        }
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            Log.i("home", "open system settings");
            return;
        } catch (Throwable t) {
            Log.i("home", "sys settings fail " + t);
        }
        try {
            startActivity(new Intent(this, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Log.i("home", "open fallback settings");
        } catch (Throwable t) {
            Log.i("home", "settings fail " + t);
        }
    }

    void scrollTo(View v) {
        if (hsv == null || v == null) return;
        hsv.post(new ScrollTask(this, v.getLeft() - dp(60)));
    }

    static class ScrollTask implements Runnable {
        private final HomeActivity host;
        private final int x;

        ScrollTask(HomeActivity host, int x) { this.host = host; this.x = x; }

        public void run() {
            if (host.hsv != null) host.hsv.smoothScrollTo(Math.max(0, x), 0);
        }
    }

    void updateClock() {
        if (clock != null) {
            java.util.Calendar c = java.util.Calendar.getInstance();
            if (c.get(java.util.Calendar.YEAR) < 2000) {
                clock.setText("--:--");
            } else {
                clock.setText(new SimpleDateFormat("HH:mm", Locale.CHINA).format(c.getTime()));
            }
        }
        if (foot != null) {
            foot.setText("手机遥控 " + Net.ip(this) + ":8080");
        }
        if (netTip != null) {
            netTip.setText(Net.wired(this) + "　" + Net.wifi(this));
        }
        applyWall();
        updateDate();
    }

    /** 日期 + 天气一行 */
    /** 每日必应风景：拿到新图就换，拿不到继续用自带素材 */
    void applyWall() {
        if (bgv == null) return;
        Wallpaper.refresh(this);
        String p = Wallpaper.path;
        if (p == null || p.length() == 0 || p.equals(shownWall)) return;
        shownWall = p;
        try {
            Bitmap bm = BitmapFactory.decodeFile(p);
            if (bm != null) {
                bgv.setImageBitmap(bm);
                Log.i("wall", "desk wall -> " + p);
            }
        } catch (Throwable t) {
            Log.i("wall", "load fail " + t);
        }
    }

    void updateDate() {
        if (date == null) return;
        java.util.Calendar c = java.util.Calendar.getInstance();
        String d;
        if (c.get(java.util.Calendar.YEAR) < 2000) {
            d = "";
        } else {
            d = new SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(c.getTime());
        }
        Weather.refresh(this);
        String w = Weather.line;
        if (w != null && w.length() > 0) {
            date.setText(d.length() == 0 ? w : d + "　" + w);
        } else {
            date.setText(d);
        }
    }

    void buildCards() {
        if (row == null) return;
        row.removeAllViews();
        loadApps();
        int n = items.size();
        // 一屏放得下（最多 5 个）就均分铺满整行，再多就固定宽度横向滚动
        int avail = getResources().getDisplayMetrics().widthPixels - dp(48) * 2 - dp(8);
        int gap = dp(20);
        int w;
        if (n > 0 && n <= 5) {
            w = (avail - gap * (n - 1)) / n;
            if (w > dp(400)) w = dp(400);
        } else {
            w = dp(320);
        }
        for (int i = 0; i < n; i++) {
            View card = makeCard(items.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, dp(214));
            lp.rightMargin = gap;
            row.addView(card, lp);
            if (i == 0) firstCard = card;
        }
    }

    View makeCard(Item it) {
        FrameLayout card = new FrameLayout(this);
        card.setFocusable(true);
        card.setFocusableInTouchMode(false);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(0xA6232830);
        g.setStroke(dp(1), 0x26FFFFFF);
        card.setBackground(g);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);
        inner.setPadding(dp(12), dp(16), dp(12), dp(16));

        ImageView ic = new ImageView(this);
        ic.setImageDrawable(it.icon);
        inner.addView(ic, new LinearLayout.LayoutParams(dp(86), dp(86)));

        TextView tv = new TextView(this);
        tv.setText(it.label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = dp(14);
        inner.addView(tv, tp);

        card.addView(inner, new FrameLayout.LayoutParams(-1, -1));

        View border = new View(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(0x00000000);
        bg.setStroke(dp(3), Color.WHITE);
        border.setBackground(bg);
        border.setVisibility(View.INVISIBLE);
        card.addView(border, new FrameLayout.LayoutParams(-1, -1));

        card.setOnClickListener(new CardClick(this, it));
        card.setOnFocusChangeListener(new CardFocus(this));
        return card;
    }

    void loadApps() {
        items.clear();
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN, null);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list;
        try {
            list = pm.queryIntentActivities(main, 0);
        } catch (Throwable t) {
            return;
        }
        HashSet<String> seen = new HashSet<String>();
        for (ResolveInfo ri : list) {
            if (ri.activityInfo == null) continue;
            if (hidden(ri.activityInfo.packageName)) continue;
            if (seen.contains(ri.activityInfo.packageName)) continue;
            seen.add(ri.activityInfo.packageName);
            Item it = new Item();
            it.pkg = ri.activityInfo.packageName;
            CharSequence l = ri.loadLabel(pm);
            String lab = l == null ? "" : l.toString().trim();
            if (lab.length() == 0 || "空".equals(lab)) continue;
            it.label = lab;
            it.icon = ri.loadIcon(pm);
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            i.setClassName(ri.activityInfo.packageName, ri.activityInfo.name);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            it.intent = i;
            items.add(it);
        }
        sortByLabel();
        pinFirst();
    }

    /** 常用应用按固定顺序放到最前面，其余保持拼音序 */
    static final String[] PINNED = {
            "com.b860.tv2",            // MyDouyin 电视版
            "com.hgtv.star",           // HGTV 红果
            "com.mibox.remote.tv"  // 手机遥控
    };

    void pinFirst() {
        ArrayList<Item> out = new ArrayList<Item>();
        for (int i = 0; i < PINNED.length; i++) {
            for (int j = 0; j < items.size(); j++) {
                if (PINNED[i].equals(items.get(j).pkg)) {
                    out.add(items.get(j));
                    items.remove(j);
                    break;
                }
            }
        }
        items.addAll(0, out);
    }

    boolean hidden(String pkg) {
        for (int i = 0; i < HIDDEN.length; i++) {
            if (HIDDEN[i].equals(pkg)) return true;
        }
        return false;
    }

    /** 按中文拼音排序（不用 Comparator，避开 d8 的桥方法问题） */
    void sortByLabel() {
        Collator collator = Collator.getInstance(Locale.CHINA);
        for (int i = 1; i < items.size(); i++) {
            Item key = items.get(i);
            int j = i - 1;
            while (j >= 0 && collator.compare(items.get(j).label, key.label) > 0) {
                items.set(j + 1, items.get(j));
                j--;
            }
            items.set(j + 1, key);
        }
    }

    void launch(Item it) {
        try {
            startActivity(it.intent);
            Log.i("home", "launch " + it.label);
        } catch (Throwable t) {
            Log.i("home", "launch fail " + it.label + " " + t);
        }
    }

    int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    public void onBackPressed() {
        // 桌面按返回不退出
    }

    @Override
    protected void onResume() {
        super.onResume();
        buildCards();
        updateClock();
        if (firstCard != null) {
            hsv.scrollTo(0, 0);
            firstCard.requestFocus();
        }
    }
}
