package com.xiaomi.voicecontrol;

import android.content.Context;
import android.os.SystemClock;
import android.view.InputEvent;
import android.view.KeyEvent;

import java.lang.reflect.Method;

/**
 * 直接调系统 InputManager 注入按键（需要 INJECT_EVENTS 权限，已用 adb pm grant 授予）。
 * 这条路不依赖 ADB 连接，重启后照样可用。
 */
public class Inject {

    public static volatile String lastError = "";

    private static Object im;
    private static Method inject;

    private static boolean init(Context ctx) {
        if (im != null && inject != null) return true;
        try {
            im = ctx.getSystemService(Context.INPUT_SERVICE);
            Class<?> c = Class.forName("android.hardware.input.InputManager");
            inject = c.getMethod("injectInputEvent", InputEvent.class, int.class);
            return im != null && inject != null;
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            return false;
        }
    }

    public static boolean key(Context ctx, int code) {
        if (!init(ctx)) return false;
        try {
            long now = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0);
            KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0);
            inject.invoke(im, down, Integer.valueOf(0));
            inject.invoke(im, up, Integer.valueOf(0));
            lastError = "ok";
            return true;
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            return false;
        }
    }
}
