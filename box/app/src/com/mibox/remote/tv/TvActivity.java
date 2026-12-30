package com.mibox.remote.tv;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * 电视直播：直接用系统 MediaPlayer（硬件解码）播放 HTTP 的 m3u8 直播源。
 * 上下换台、OK 出频道列表、菜单键切源、数字键直选、返回退出。
 */
public class TvActivity extends Activity {

    static class Ch {
        String group;
        String name;
        String id;
    }

    static final String HOSTS[] = {
            "http://101.66.198.154:9901/tsfile/live/",
            "http://101.66.198.104:9901/tsfile/live/"
    };
    static final String TAIL = "_1.m3u8?key=txiptv&playlive=0&authid=0";

    final List<Ch> chs = new ArrayList<Ch>();
    int cur = 0;
    int srcIdx = 0;
    boolean listOpen = false;
    String numBuf = "";
    long numTime = 0;

    SurfaceView sv;
    SurfaceHolder holder;
    MediaPlayer mp;
    TextView osd;
    TextView total;
    ScrollView scroll;
    LinearLayout panel;
    LinearLayout panelBox;
    TextView panelTitle;
    Handler ui;
    final List<TextView> rows = new ArrayList<TextView>();

    static class SurfCb implements SurfaceHolder.Callback {
        private final TvActivity host;

        SurfCb(TvActivity host) { this.host = host; }

        public void surfaceCreated(SurfaceHolder h) { host.holder = h; host.replay(); }

        public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { host.holder = h; }

        public void surfaceDestroyed(SurfaceHolder h) { host.holder = null; }
    }

    static class Prep implements MediaPlayer.OnPreparedListener {
        private final TvActivity host;

        Prep(TvActivity host) { this.host = host; }

        public void onPrepared(MediaPlayer p) {
            Log.i("tv", "prepared " + host.cur);
            try {
                p.start();
            } catch (Throwable t) {
            }
            host.hideOsdLater();
        }
    }

    static class Err implements MediaPlayer.OnErrorListener {
        private final TvActivity host;

        Err(TvActivity host) { this.host = host; }

        public boolean onError(MediaPlayer p, int what, int extra) {
            host.failNext("播放出错 " + what);
            return true;
        }
    }

    static class RowClick implements View.OnClickListener {
        private final TvActivity host;
        private final int idx;

        RowClick(TvActivity host, int idx) { this.host = host; this.idx = idx; }

        public void onClick(View v) {
            host.open(idx);
            host.closeList();
        }
    }

    static class RowFocus implements View.OnFocusChangeListener {
        private final TvActivity host;

        RowFocus(TvActivity host) { this.host = host; }

        public void onFocusChange(View v, boolean hasFocus) {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(host.dp(8));
            if (hasFocus) {
                g.setColor(0xFF2E3A46);
                g.setStroke(host.dp(2), Color.WHITE);
            } else {
                g.setColor(0x00000000);
                g.setStroke(0, 0);
            }
            v.setBackground(g);
        }
    }

    static class HideOsd implements Runnable {
        private final TvActivity host;

        HideOsd(TvActivity host) { this.host = host; }

        public void run() {
            if (host.osd != null) host.osd.setVisibility(View.GONE);
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        ui = new Handler();
        loadChannels();
        buildUi();
        replay();
    }

    void loadChannels() {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(getAssets().open("live.txt"), "UTF-8"));
            String ln;
            while ((ln = r.readLine()) != null) {
                ln = ln.trim();
                if (ln.length() == 0 || ln.startsWith("#")) continue;
                String[] p = ln.split("\\|");
                if (p.length < 3) continue;
                Ch c = new Ch();
                c.group = p[0];
                c.name = p[1];
                c.id = p[2];
                chs.add(c);
            }
            r.close();
        } catch (Throwable t) {
            Log.w("tv", "loadChannels " + t);
        }
    }

    int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        sv = new SurfaceView(this);
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-1, -1);
        root.addView(sv, fp);
        sv.getHolder().addCallback(new SurfCb(this));

        osd = new TextView(this);
        osd.setTextColor(Color.WHITE);
        osd.setTextSize(18);
        osd.setTypeface(Typeface.DEFAULT_BOLD);
        osd.setShadowLayer(6, 0, 2, Color.BLACK);
        osd.setPadding(dp(18), dp(10), dp(18), dp(10));
        GradientDrawable og = new GradientDrawable();
        og.setColor(0x99000000);
        og.setCornerRadius(dp(8));
        osd.setBackground(og);
        FrameLayout.LayoutParams op = new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT | Gravity.TOP);
        op.setMargins(dp(20), dp(16), 0, 0);
        osd.setVisibility(View.GONE);
        root.addView(osd, op);

        total = new TextView(this);
        total.setTextColor(0xCCFFFFFF);
        total.setTextSize(13);
        total.setShadowLayer(4, 0, 1, Color.BLACK);
        total.setPadding(dp(20), 0, dp(20), dp(10));
        total.setText("上下换台 · OK 频道列表 · 菜单切源 · 返回退出");
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-1, -2, Gravity.LEFT | Gravity.BOTTOM);
        root.addView(total, tp);

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xF20B0E12);
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));

        panelTitle = new TextView(this);
        panelTitle.setTextColor(0xFFFFFFFF);
        panelTitle.setTextSize(17);
        panelTitle.setTypeface(Typeface.DEFAULT_BOLD);
        panelTitle.setText("频道列表");
        panelTitle.setPadding(dp(4), 0, 0, dp(8));
        panel.addView(panelTitle);

        scroll = new ScrollView(this);
        panelBox = new LinearLayout(this);
        panelBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(panelBox, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(scroll, new LinearLayout.LayoutParams(dp(300), -1));

        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT | Gravity.TOP);
        pp.setMargins(dp(16), dp(52), 0, 0);
        panel.setVisibility(View.GONE);
        root.addView(panel, pp);

        setContentView(root);
        buildRows();
    }

    void buildRows() {
        panelBox.removeAllViews();
        rows.clear();
        String lastGroup = null;
        for (int i = 0; i < chs.size(); i++) {
            Ch c = chs.get(i);
            if (lastGroup == null || !lastGroup.equals(c.group)) {
                lastGroup = c.group;
                TextView gt = new TextView(this);
                gt.setText(c.group);
                gt.setTextColor(0xFF7FA6C9);
                gt.setTextSize(12);
                gt.setPadding(dp(6), dp(8), 0, dp(4));
                panelBox.addView(gt);
            }
            TextView row = new TextView(this);
            row.setText((i + 1) + "  " + c.name);
            row.setTextColor(0xFFDDDDDD);
            row.setTextSize(16);
            row.setPadding(dp(10), dp(9), dp(10), dp(9));
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            row.setOnClickListener(new RowClick(this, i));
            row.setOnFocusChangeListener(new RowFocus(this));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x00000000);
            row.setBackground(bg);
            panelBox.addView(row);
            rows.add(row);
        }
    }

    void openList() {
        if (chs.isEmpty()) return;
        listOpen = true;
        panel.setVisibility(View.VISIBLE);
        final TextView sel = rows.get(Math.min(cur, rows.size() - 1));
        sel.requestFocus();
        ui.post(new FocusRow(sel));
    }

    static class FocusRow implements Runnable {
        private final TextView v;

        FocusRow(TextView v) { this.v = v; }

        public void run() {
            v.requestFocus();
            v.invalidate();
        }
    }

    void closeList() {
        listOpen = false;
        panel.setVisibility(View.GONE);
        sv.requestFocus();
    }

    String dbgUrl() {
        try {
            java.io.File f = new java.io.File("/sdcard/tvurl.txt");
            if (!f.exists()) return "";
            BufferedReader r = new BufferedReader(new InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            String l = r.readLine();
            r.close();
            return l == null ? "" : l.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    String url(int chIdx, int si) {
        Ch c = chs.get(chIdx);
        return HOSTS[si % HOSTS.length] + c.id + TAIL;
    }

    void replay() {
        if (holder == null || chs.isEmpty()) return;
        start(cur, srcIdx);
    }

    void start(int chIdx, int si) {
        if (chIdx < 0 || chIdx >= chs.size()) return;
        cur = chIdx;
        srcIdx = si;
        stopPlayer();
        if (holder == null) return;
        String u = url(chIdx, si);
        String dbg = dbgUrl();
        if (dbg.length() > 0) u = dbg;
        Log.i("tv", "play " + chs.get(chIdx).name + " src" + si + " " + u);
        try {
            mp = new MediaPlayer();
            mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mp.setDisplay(holder);
            mp.setOnPreparedListener(new Prep(this));
            mp.setOnErrorListener(new Err(this));
            Log.i("tv", "ds " + u);
            mp.setDataSource(u);
            mp.prepareAsync();
            showOsd();
        } catch (Throwable t) {
            Log.w("tv", "start " + t);
            failNext("打不开这个源");
        }
    }

    void stopPlayer() {
        if (mp != null) {
            try {
                mp.reset();
            } catch (Throwable t) {
            }
            try {
                mp.release();
            } catch (Throwable t) {
            }
            mp = null;
        }
    }

    void failNext(String why) {
        Log.w("tv", "fail " + why + " ch=" + cur + " src=" + srcIdx);
        if (srcIdx + 1 < HOSTS.length) {
            start(cur, srcIdx + 1);
        } else if (chs.size() > 1) {
            int n = (cur + 1) % chs.size();
            start(n, 0);
        } else {
            toast(why);
        }
    }

    void showOsd() {
        if (osd == null || chs.isEmpty()) return;
        Ch c = chs.get(cur);
        osd.setText((cur + 1) + "/" + chs.size() + "   " + c.name + "    源 " + (srcIdx + 1) + "    " + (mp != null ? "硬解" : ""));
        osd.setVisibility(View.VISIBLE);
        hideOsdLater();
    }

    void hideOsdLater() {
        ui.removeCallbacksAndMessages(null);
        ui.postDelayed(new HideOsd(this), 4000);
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    void open(int idx) {
        start(idx, 0);
    }

    void switchSource() {
        start(cur, (srcIdx + 1) % HOSTS.length);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
            long now = System.currentTimeMillis();
            if (now - numTime > 2500) numBuf = "";
            numTime = now;
            numBuf += (code - KeyEvent.KEYCODE_0);
            showNum();
            return true;
        }
        if (listOpen) {
            if (code == KeyEvent.KEYCODE_BACK) {
                closeList();
                return true;
            }
            return super.onKeyDown(code, e);
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP) {
            if (!chs.isEmpty()) open((cur - 1 + chs.size()) % chs.size());
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (!chs.isEmpty()) open((cur + 1) % chs.size());
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            openList();
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            switchSource();
            return true;
        }
        if (code == KeyEvent.KEYCODE_BACK) {
            finish();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    static class NumGo implements Runnable {
        private final TvActivity host;

        NumGo(TvActivity host) { this.host = host; }

        public void run() {
            host.jumpNum();
        }
    }

    void showNum() {
        if (osd != null) {
            osd.setText("跳到第 " + numBuf + " 台");
            osd.setVisibility(View.VISIBLE);
        }
        ui.removeCallbacksAndMessages(null);
        ui.postDelayed(new NumGo(this), 1200);
    }

    void jumpNum() {
        int n = -1;
        try {
            n = Integer.parseInt(numBuf);
        } catch (Throwable t) {
        }
        numBuf = "";
        if (n >= 1 && n <= chs.size()) {
            open(n - 1);
        } else {
            hideOsdLater();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopPlayer();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mp == null) replay();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopPlayer();
    }
}
