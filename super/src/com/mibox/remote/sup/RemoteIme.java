package com.mibox.remote.sup;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.InputConnection;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 超级遥控输入法：电视上不显示键盘，只显示一条提示条；
 * 文字由手机网页输入，经 /t 端点直接提交到当前输入框。
 * 安装后由 root 注入为系统默认输入法。
 */
public class RemoteIme extends InputMethodService {

    private static volatile RemoteIme inst;
    public static volatile String lastErr = "";

    public static RemoteIme get() {
        return inst;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        // 输入法被拉起说明服务在跑，顺手确保 HTTP 服务活着
        HttpService.start(this);
    }

    @Override
    public void onDestroy() {
        if (inst == this) inst = null;
        super.onDestroy();
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public View onCreateInputView() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        wrap.setPadding(0, dp(4), 0, dp(10));

        TextView tv = new TextView(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2141418);
        bg.setCornerRadius(dp(14));
        tv.setBackground(bg);
        tv.setText("超级遥控 · 在手机上输入 · " + Net.ip(this) + ":" + HttpService.PORT);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(dp(16), dp(8), dp(16), dp(8));
        wrap.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    public boolean shownNow() {
        try {
            return isInputViewShown();
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean pushText(String t) {
        if (TextUtils.isEmpty(t)) return false;
        if (!shownNow()) {
            lastErr = "not-shown";
            return false;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            lastErr = "no-ic";
            return false;
        }
        try {
            ic.commitText(t, 1);
            lastErr = "ok";
            return true;
        } catch (Throwable e) {
            lastErr = String.valueOf(e);
            return false;
        }
    }

    public boolean pushDel() {
        if (!shownNow()) {
            lastErr = "not-shown";
            return false;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            lastErr = "no-ic";
            return false;
        }
        try {
            CharSequence before = ic.getTextBeforeCursor(1, 0);
            if (before != null && before.length() > 0) {
                ic.deleteSurroundingText(1, 0);
            } else {
                ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
                ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL));
            }
            lastErr = "ok";
            return true;
        } catch (Throwable e) {
            lastErr = String.valueOf(e);
            return false;
        }
    }

    public boolean pushEnter() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            lastErr = "no-ic";
            return false;
        }
        try {
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
            lastErr = "ok";
            return true;
        } catch (Throwable e) {
            lastErr = String.valueOf(e);
            return false;
        }
    }
}
