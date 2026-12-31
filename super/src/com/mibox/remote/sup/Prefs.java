package com.mibox.remote.sup;

import android.content.Context;
import android.content.SharedPreferences;

/** 用户设置（电视输入法设置页调节，SharedPreferences 持久化，真实生效）。 */
public class Prefs {

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences("super", 0);
    }

    /** 开机弹窗开关，默认开。关则开机不弹连接页（升级覆盖仍弹一次）。 */
    public static boolean bootPopup(Context ctx) {
        return sp(ctx).getBoolean("boot_popup", true);
    }

    public static void setBootPopup(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean("boot_popup", v).commit();
    }

    /** 鼠标光标大小：0 小 / 1 中 / 2 大，默认中。 */
    public static int cursorSize(Context ctx) {
        int v = sp(ctx).getInt("cursor_size", 1);
        return v < 0 || v > 2 ? 1 : v;
    }

    public static void setCursorSize(Context ctx, int v) {
        sp(ctx).edit().putInt("cursor_size", v).commit();
    }

    public static int cursorDp(Context ctx) {
        int v = cursorSize(ctx);
        return v == 0 ? 32 : (v == 2 ? 60 : 44);
    }

    public static String cursorSizeLabel(Context ctx) {
        int v = cursorSize(ctx);
        return v == 0 ? "小" : (v == 2 ? "大" : "中");
    }

    /** 鼠标速度：0 慢 / 1 标准 / 2 快，默认标准。经 /mode 下发网页端。 */
    public static int mouseSpeed(Context ctx) {
        int v = sp(ctx).getInt("mouse_speed", 1);
        return v < 0 || v > 2 ? 1 : v;
    }

    public static void setMouseSpeed(Context ctx, int v) {
        sp(ctx).edit().putInt("mouse_speed", v).commit();
    }

    public static String mouseSpeedLabel(Context ctx) {
        int v = mouseSpeed(ctx);
        return v == 0 ? "慢" : (v == 2 ? "快" : "标准");
    }

    /** 慢滑基础倍率。 */
    public static double mouseBase(Context ctx) {
        int v = mouseSpeed(ctx);
        return v == 0 ? 1.2 : (v == 2 ? 3.0 : 2.0);
    }

    /** 快滑加速增量（最高约 base+boost 倍）。 */
    public static double mouseBoost(Context ctx) {
        int v = mouseSpeed(ctx);
        return v == 0 ? 0.7 : (v == 2 ? 1.8 : 1.2);
    }
}
