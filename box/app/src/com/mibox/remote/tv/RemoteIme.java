package com.mibox.remote.tv;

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
 * 手机遥控输入法：电视上不显示键盘，只显示一条提示条；
 * 文字由手机网页 http://<盒子IP>:8080 输入，经 /ime 端点直接提交到当前输入框。
 * 专治那些无障碍「写入文字」点不进去的应用（自绘输入框、WebView 搜索框等）。
 */
public class RemoteIme extends InputMethodService {

    private static volatile RemoteIme inst;
    public static volatile String lastImeErr = "";

    public static RemoteIme get() {
        return inst;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        lastImeErr = "created";
    }

    @Override
    public void onDestroy() {
        if (inst == this) inst = null;
        lastImeErr = "destroyed";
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

        String ip = "";
        try {
            ip = Net.ip(this);
        } catch (Throwable ignored) {
        }
        tv.setText("在手机上输入 · " + ip + ":8080");
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(dp(16), dp(8), dp(16), dp(8));
        wrap.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 键盘真的在显示吗（自绘键盘的应用不会请求系统输入法，这时不能直接 commit） */
    public boolean shownNow() {
        try {
            return isInputViewShown();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 手机网页发来的文字：直接提交到当前输入框 */
    public boolean pushText(String t) {
        if (TextUtils.isEmpty(t)) return false;
        if (!shownNow()) {
            lastImeErr = "not-shown";
            return false;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            lastImeErr = "no-ic";
            return false;
        }
        try {
            ic.commitText(t, 1);
            lastImeErr = "ok";
            return true;
        } catch (Throwable e) {
            lastImeErr = String.valueOf(e);
            return false;
        }
    }

    /** 删除一个字 */
    public boolean pushDel() {
        if (!shownNow()) {
            lastImeErr = "not-shown";
            return false;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            lastImeErr = "no-ic";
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
            lastImeErr = "ok";
            return true;
        } catch (Throwable e) {
            lastImeErr = String.valueOf(e);
            return false;
        }
    }

    /** 回车（搜索/确认） */
    public boolean pushEnter() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            lastImeErr = "no-ic";
            return false;
        }
        try {
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
            lastImeErr = "ok";
            return true;
        } catch (Throwable e) {
            lastImeErr = String.valueOf(e);
            return false;
        }
    }
}
