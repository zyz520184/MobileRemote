package com.mibox.remote.sup;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 电视上的连接页（无桌面图标）：开机/升级覆盖后自动弹出。
 * 只显示二维码、连接地址、一句提示词和返回按钮；
 * root/设备管理器等权限由后台服务启动时自动获取并激活，不在此页提示。
 * 遥控器返回键或点「返回」关闭，后台服务不受影响。
 */
public class MainActivity extends Activity {

    private TextView addr;
    private WebView qrView;
    private String shownUrl = "";
    private final Handler handler = new Handler();
    private final Runnable tick = new Runnable() {
        public void run() {
            refresh();
            handler.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Logx.init(this);
        // 运行软件先获取权限：服务启动即探 root 并自动激活设备管理器
        HttpService.start(this);
        GuardService.start(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFF0F1418);
        root.setPadding(48, 48, 48, 48);

        // 左：二维码（WebView + assets/qrcode.min.js 生成，内容为完整连接地址）
        qrView = new WebView(this);
        qrView.setBackgroundColor(0xFF0F1418);
        qrView.getSettings().setJavaScriptEnabled(true);
        int qrSize = (int) (300 * getResources().getDisplayMetrics().density);
        root.addView(qrView, new LinearLayout.LayoutParams(qrSize, qrSize));

        // 右：提示词、地址、返回
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.CENTER_VERTICAL);
        right.setPadding(48, 0, 0, 0);
        root.addView(right, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView hint = new TextView(this);
        hint.setText("手机扫码连接遥控");
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        right.addView(hint);

        addr = new TextView(this);
        addr.setTextColor(0xFFB8C9D4);
        addr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        addr.setPadding(0, 24, 0, 24);
        right.addView(addr);

        Button closeBtn = new Button(this);
        closeBtn.setText("返回");
        closeBtn.setFocusable(true);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });
        right.addView(closeBtn);

        // 备用入口：部分 OEM 输入法设置不认 settingsActivity，这里也能进设置
        Button settingsBtn = new Button(this);
        settingsBtn.setText("设置");
        settingsBtn.setFocusable(true);
        settingsBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
        right.addView(settingsBtn);

        setContentView(root);
        refresh();
    }

    private String url() {
        return "http://" + Net.ip(this) + ":" + HttpService.PORT + "/";
    }

    private void showQr(String url) {
        String html = "<html><head><meta charset='utf-8'>"
                + "<script src='qrcode.min.js'></script></head>"
                + "<body style='margin:0;background:#0f1418;display:flex;"
                + "align-items:center;justify-content:center;height:100%'>"
                + "<div id='q' style='background:#fff;padding:14px;border-radius:10px'></div>"
                + "<script>new QRCode(document.getElementById('q'),"
                + "{text:'" + url + "',width:260,height:260,"
                + "correctLevel:QRCode.CorrectLevel.M});</script>"
                + "</body></html>";
        qrView.loadDataWithBaseURL("file:///android_asset/", html,
                "text/html", "utf-8", null);
    }

    private void refresh() {
        String url = url();
        if (!url.equals(shownUrl)) {
            shownUrl = url;
            showQr(url);
            addr.setText(url);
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
