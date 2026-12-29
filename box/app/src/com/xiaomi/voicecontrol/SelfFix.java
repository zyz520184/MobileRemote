package com.xiaomi.voicecontrol;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;

/**
 * 自愈：这台盒子的"无障碍设置"页面被固件砍掉了，点不进去。
 * 我们已经拿到 WRITE_SECURE_SETTINGS 权限，所以由 App 自己把无障碍服务挂上。
 */
public class SelfFix {

    static final String ME = "com.xiaomi.voicecontrol/com.xiaomi.voicecontrol.KeyService";

    public static void enableA11y(Context ctx) {
        try {
            ContentResolver cr = ctx.getContentResolver();
            String cur = Settings.Secure.getString(cr, "enabled_accessibility_services");
            if (cur == null) cur = "";
            if (cur.indexOf(ME) < 0) {
                cur = cur.length() == 0 ? ME : cur + ":" + ME;
                Settings.Secure.putString(cr, "enabled_accessibility_services", cur);
            }
            Settings.Secure.putInt(cr, "accessibility_enabled", 1);
        } catch (Throwable ignored) {
        }
    }

    /** 尽量让系统的 ADB 调试保持开启状态 */
    public static void keepAdbOn(Context ctx) {
        try {
            Settings.Global.putInt(ctx.getContentResolver(), "adb_enabled", 1);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 把自己的安装包复制一份到 Download：万一哪天被卸载、又没电脑，
     * 在电视的"文件管理"里点开这个备份就能装回来。
     */
    public static void backupApk(Context ctx) {
        try {
            java.io.File dir = new java.io.File(android.os.Environment.getExternalStorageDirectory(), "Download");
            if (!dir.exists()) dir.mkdirs();
            // 每次都以自己为源覆盖：用长度判断会漏掉"改了代码但字节数刚好一样"的版本
            java.io.File src = new java.io.File(ctx.getPackageCodePath());
            java.io.File dst = new java.io.File(dir, "手机遥控-安装包.apk");
            java.io.FileInputStream in = new java.io.FileInputStream(src);
            java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            out.close();
        } catch (Throwable ignored) {
        }
    }
}
