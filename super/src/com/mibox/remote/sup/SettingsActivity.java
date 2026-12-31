package com.mibox.remote.sup;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 输入法设置入口：电视系统设置里点「超级遥控输入法」打开此页
 * （method.xml 的 android:settingsActivity 指向这里）。
 * 大字号、焦点高亮可见、方向键导航、返回退出。
 */
public class SettingsActivity extends Activity {

    private TextView statusView;
    private TextView addrView;
    private WebView qrView;
    private String shownUrl = "";
    private Button bootBtn;
    private Button cursorBtn;
    private Button speedBtn;
    private boolean showingLog = false;
    private final Handler handler = new Handler();
    private final Runnable tick = new Runnable() {
        public void run() {
            if (!showingLog) refresh();
            handler.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Logx.init(this);
        HttpService.start(this);
        GuardService.start(this);
        showMain();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private StateListDrawable btnBg() {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(0xFF1C2833);
        normal.setCornerRadius(dp(10));
        normal.setStroke(dp(1), 0xFF3A4A58);
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(0xFF2563EB);
        focused.setCornerRadius(dp(10));
        focused.setStroke(dp(3), 0xFFBFDBFE);
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, focused);
        s.addState(new int[]{android.R.attr.state_pressed}, focused);
        s.addState(new int[]{}, normal);
        return s;
    }

    private Button makeBtn(LinearLayout parent, String text,
                           View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dp(24), dp(14), dp(24), dp(14));
        b.setBackgroundDrawable(btnBg());
        b.setFocusable(true);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        parent.addView(b, lp);
        return b;
    }

    private TextView makeText(LinearLayout parent, String text, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setLineSpacing(0, 1.25f);
        parent.addView(t);
        return t;
    }

    private void showMain() {
        showingLog = false;
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0F1418);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setPadding(dp(48), dp(36), dp(48), dp(36));
        scroll.addView(root);

        // 左：标题、状态、设置项
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        root.addView(left, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f));

        makeText(left, "超级遥控设置", 32, Color.WHITE);
        statusView = makeText(left, "", 20, 0xFFB8C9D4);
        statusView.setPadding(0, dp(14), 0, dp(14));

        bootBtn = makeBtn(left, "", new View.OnClickListener() {
            public void onClick(View v) {
                boolean now = !Prefs.bootPopup(SettingsActivity.this);
                Prefs.setBootPopup(SettingsActivity.this, now);
                Logx.i("settings", "boot_popup=" + now);
                refreshButtons();
            }
        });
        cursorBtn = makeBtn(left, "", new View.OnClickListener() {
            public void onClick(View v) {
                int now = (Prefs.cursorSize(SettingsActivity.this) + 1) % 3;
                Prefs.setCursorSize(SettingsActivity.this, now);
                Logx.i("settings", "cursor_size=" + now);
                refreshButtons();
            }
        });
        speedBtn = makeBtn(left, "", new View.OnClickListener() {
            public void onClick(View v) {
                int now = (Prefs.mouseSpeed(SettingsActivity.this) + 1) % 3;
                Prefs.setMouseSpeed(SettingsActivity.this, now);
                Logx.i("settings", "mouse_speed=" + now);
                refreshButtons();
                Toast.makeText(SettingsActivity.this,
                        "鼠标速度：" + Prefs.mouseSpeedLabel(SettingsActivity.this)
                                + "（手机网页自动生效）", Toast.LENGTH_SHORT).show();
            }
        });
        makeBtn(left, "重新检测 root", new View.OnClickListener() {
            public void onClick(View v) {
                Toast.makeText(SettingsActivity.this, "正在检测…",
                        Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    public void run() {
                        Root.probe();
                        Logx.i("settings", "reprobe root=" + Root.source);
                        handler.post(new Runnable() {
                            public void run() {
                                refresh();
                                Toast.makeText(SettingsActivity.this,
                                        Root.available()
                                                ? "root 已获得（" + Root.source + "）"
                                                : "未获得 root，请在电视上授权",
                                        Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                }).start();
            }
        });
        makeBtn(left, "查看运行日志", new View.OnClickListener() {
            public void onClick(View v) {
                showLog();
            }
        });
        makeBtn(left, "重启盒子", new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(SettingsActivity.this)
                        .setTitle("重启盒子？")
                        .setMessage("电视会立刻重启，正在看的内容会中断。")
                        .setPositiveButton("重启", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                Logx.i("settings", "reboot from settings page");
                                new Thread(new Runnable() {
                                    public void run() {
                                        Root.power(true);
                                    }
                                }).start();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        makeBtn(left, "返回", new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });

        // 右：二维码 + 连接地址
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.CENTER_HORIZONTAL);
        right.setPadding(dp(48), 0, 0, 0);
        root.addView(right, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        makeText(right, "手机扫码连接遥控", 24, Color.WHITE);
        qrView = new WebView(this);
        qrView.setBackgroundColor(0xFF0F1418);
        qrView.getSettings().setJavaScriptEnabled(true);
        qrView.setFocusable(false);
        int qrSize = dp(280);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(qrSize, qrSize);
        qlp.setMargins(0, dp(16), 0, dp(16));
        right.addView(qrView, qlp);
        addrView = makeText(right, "", 20, 0xFFB8C9D4);
        shownUrl = "";

        setContentView(scroll);
        refreshButtons();
        refresh();
        bootBtn.requestFocus();
    }

    private void showLog() {
        showingLog = true;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0F1418);
        root.setPadding(dp(48), dp(30), dp(48), dp(30));

        makeText(root, "运行日志（方向键上下滚动，返回键回设置）", 24, Color.WHITE);

        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(true);
        TextView log = new TextView(this);
        String tail = Logx.tail(30000);
        log.setText(tail.length() == 0 ? "（暂无日志）" : tail);
        log.setTextColor(0xFFB8C9D4);
        log.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        log.setTypeface(Typeface.MONOSPACE);
        scroll.addView(log);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.setMargins(0, dp(14), 0, dp(14));
        root.addView(scroll, slp);

        final String logText = tail;
        makeBtn(root, "复制日志到剪贴板", new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    ClipboardManager cm = (ClipboardManager)
                            getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText(
                            "超级遥控运行日志", logText));
                    Toast.makeText(SettingsActivity.this,
                            "已复制日志", Toast.LENGTH_SHORT).show();
                } catch (Throwable t) {
                    Toast.makeText(SettingsActivity.this,
                            "复制失败：" + t, Toast.LENGTH_LONG).show();
                }
            }
        });
        makeBtn(root, "返回设置", new View.OnClickListener() {
            public void onClick(View v) {
                showMain();
            }
        });

        setContentView(root);
        scroll.requestFocus();
        // 默认滚到日志尾部看最新
        final ScrollView fs = scroll;
        handler.post(new Runnable() {
            public void run() {
                fs.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void refreshButtons() {
        if (bootBtn != null) {
            bootBtn.setText("开机弹窗：" + (Prefs.bootPopup(this) ? "开" : "关")
                    + "（点按切换）");
        }
        if (cursorBtn != null) {
            cursorBtn.setText("鼠标光标大小：" + Prefs.cursorSizeLabel(this)
                    + "（点按切换 小/中/大）");
        }
        if (speedBtn != null) {
            speedBtn.setText("鼠标速度：" + Prefs.mouseSpeedLabel(this)
                    + "（点按切换 慢/标准/快）");
        }
    }

    private String url() {
        return "http://" + Net.ip(this) + ":" + HttpService.PORT + "/";
    }

    private void refresh() {
        if (statusView == null) return;
        String root;
        if (!Root.probed()) root = "检测中";
        else if ("bridge".equals(Root.source)) root = "已获得（桥）";
        else if ("su".equals(Root.source)) root = "已获得（su）";
        else root = "未获得";
        boolean overlay = true;
        try {
            if (Build.VERSION.SDK_INT >= 23) overlay = Settings.canDrawOverlays(this);
        } catch (Throwable ignored) {
        }
        String ime = "";
        try {
            ime = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD);
        } catch (Throwable ignored) {
        }
        boolean imeMine = ime != null && ime.indexOf(getPackageName()) >= 0;
        statusView.setText(
                "root：" + root + "\n"
                        + "设备管理器：" + (AdminReceiver.isActive(this) ? "已激活" : "未激活") + "\n"
                        + "无障碍：" + (KeyService.get() != null ? "已开启" : "未开启") + "\n"
                        + "悬浮窗（鼠标光标）：" + (overlay ? "已授权" : "未授权") + "\n"
                        + "默认输入法：" + (imeMine ? "超级遥控输入法" : "不是本应用"));
        String url = url();
        if (!url.equals(shownUrl)) {
            shownUrl = url;
            addrView.setText(url);
            String html = "<html><head><meta charset='utf-8'>"
                    + "<script src='qrcode.min.js'></script></head>"
                    + "<body style='margin:0;background:#0f1418;display:flex;"
                    + "align-items:center;justify-content:center;height:100%'>"
                    + "<div id='q' style='background:#fff;padding:14px;border-radius:10px'></div>"
                    + "<script>new QRCode(document.getElementById('q'),"
                    + "{text:'" + url + "',width:240,height:240,"
                    + "correctLevel:QRCode.CorrectLevel.M});</script>"
                    + "</body></html>";
            qrView.loadDataWithBaseURL("file:///android_asset/", html,
                    "text/html", "utf-8", null);
        }
    }

    @Override
    public void onBackPressed() {
        if (showingLog) {
            showMain();
        } else {
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        try {
            if (qrView != null) qrView.destroy();
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }
}
