package com.xiaomi.voicecontrol;

import android.app.Activity;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private TextView status;
    private LinearLayout pageMain;
    private LinearLayout pageConn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.init(this);
        Log.i("app", "盒子端主界面打开 " + Net.ip(this) + ":" + HttpService.PORT);
        SelfFix.enableA11y(this);
        SelfFix.keepAdbOn(this);
        SelfFix.backupApk(this);
        try {
            startService(new Intent(this, GuardService.class));
        } catch (Throwable ignored) {
        }

        int pad = (int) (getResources().getDisplayMetrics().density * 24);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setPadding(pad, pad, pad, pad);

        pageMain = buildMain(pad);
        pageConn = buildConnect(pad);
        pageConn.setVisibility(View.GONE);
        root.addView(pageMain);
        root.addView(pageConn);

        // 风景底图 + 暗色蒙层，保证文字看得清
        FrameLayout frame = new FrameLayout(this);
        ImageView bg = new ImageView(this);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        try {
            bg.setImageBitmap(BitmapFactory.decodeStream(getAssets().open("bg.jpg")));
        } catch (Throwable ignored) {
        }
        frame.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View mask = new View(this);
        mask.setBackgroundColor(Color.parseColor("#8C000000"));
        frame.addView(mask, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(frame);
    }

    /** 主界面：只留状态和几个入口，二维码收进二级页 */
    private LinearLayout buildMain(int pad) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);

        TextView title = new TextView(this);
        title.setText("手机遥控");
        title.setTextColor(Color.WHITE);
        title.setTextSize(30);
        title.setGravity(Gravity.CENTER);
        v.addView(title);

        TextView tip = new TextView(this);
        tip.setText("手机装了「手机遥控」会自动发现这台电视，不用扫码");
        tip.setTextColor(Color.parseColor("#9aa7b1"));
        tip.setTextSize(16);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, pad / 2, 0, pad / 2);
        v.addView(tip);

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#c9d4dd"));
        status.setTextSize(15);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, pad / 3, 0, pad / 2);
        v.addView(status);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, pad / 3, 0, 0);
        row.addView(btn("二维码与地址", 5, pad));
        row.addView(btn("无障碍设置", 1, pad));
        row.addView(btn("重启服务", 2, pad));
        row.addView(btn("清空连接名额", 4, pad));
        v.addView(row);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER);
        row2.setPadding(0, pad / 3, 0, 0);
        row2.addView(btn("回桌面", 3, pad));
        v.addView(row2);

        return v;
    }

    /** 二级页：别的手机（没装客户端）扫码或填地址用 */
    private LinearLayout buildConnect(int pad) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);

        TextView title = new TextView(this);
        title.setText("手机连接");
        title.setTextColor(Color.WHITE);
        title.setTextSize(26);
        title.setGravity(Gravity.CENTER);
        v.addView(title);

        TextView url = new TextView(this);
        url.setText("http://" + Net.ip(this) + ":" + HttpService.PORT + "/");
        url.setTextColor(Color.parseColor("#5ad0a0"));
        url.setTextSize(22);
        url.setGravity(Gravity.CENTER);
        url.setPadding(0, pad / 2, 0, pad / 2);
        v.addView(url);

        ImageView qr = new ImageView(this);
        try {
            qr.setImageBitmap(BitmapFactory.decodeStream(getAssets().open("qr.png")));
        } catch (Throwable ignored) {
        }
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qlp.gravity = Gravity.CENTER;
        qr.setLayoutParams(qlp);
        v.addView(qr);

        TextView hint = new TextView(this);
        hint.setText("手机相机扫上面的码，或在浏览器里输入那个地址");
        hint.setTextColor(Color.parseColor("#9aa7b1"));
        hint.setTextSize(15);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, pad / 2, 0, pad / 2);
        v.addView(hint);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.addView(btn("返回", 6, pad));
        v.addView(row);

        return v;
    }

    private Button btn(String text, int what, int pad) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTag(Integer.valueOf(what));
        b.setOnClickListener(new Act(this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = pad / 3;
        b.setLayoutParams(lp);
        b.setFocusable(true);
        return b;
    }

    static class Act implements View.OnClickListener {
        private final MainActivity act;

        Act(MainActivity act) {
            this.act = act;
        }

        @Override
        public void onClick(View v) {
            int what = 0;
            try {
                what = ((Integer) v.getTag()).intValue();
            } catch (Throwable ignored) {
            }
            if (what == 1) {
                try {
                    act.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (Throwable t) {
                    Toast.makeText(act, "打不开设置", Toast.LENGTH_SHORT).show();
                }
            } else if (what == 2) {
                HttpService.stop(act);
                try { Thread.sleep(300); } catch (Throwable ignored) { }
                HttpService.start(act);
                act.refresh();
            } else if (what == 3) {
                act.moveTaskToBack(true);
            } else if (what == 4) {
                HttpService.clearDevices(act);
                act.refresh();
                Toast.makeText(act, "已清空，手机可以重新扫码连了", Toast.LENGTH_SHORT).show();
            } else if (what == 5) {
                act.showPage(true);
            } else if (what == 6) {
                act.showPage(false);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    void refresh() {
        HttpService.start(this);
        tick();
        try {
            new android.os.Handler(getMainLooper()).postDelayed(new Ticker(this), 1000);
        } catch (Throwable ignored) {
        }
    }

    static class Ticker implements Runnable {
        private final MainActivity act;

        Ticker(MainActivity a) {
            act = a;
        }

        @Override
        public void run() {
            act.tick();
        }
    }

    void tick() {
        String s = "服务：" + (HttpService.isRunning() ? "运行中" : "未启动")
                + "    无障碍：" + (KeyService.get() != null ? "已开" : "未开")
                + "    连接名额：" + HttpService.deviceCount() + "/" + HttpService.MAX_DEVICES;
        if (!TextUtils.isEmpty(s)) status.setText(s);
    }

    void showPage(boolean conn) {
        if (pageMain == null || pageConn == null) return;
        pageMain.setVisibility(conn ? View.GONE : View.VISIBLE);
        pageConn.setVisibility(conn ? View.VISIBLE : View.GONE);
    }

    boolean onConnPage() {
        return pageConn != null && pageConn.getVisibility() == View.VISIBLE;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && onConnPage()) {
            showPage(false);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
