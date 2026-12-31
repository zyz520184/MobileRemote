package com.mibox.remote.sup;

import android.app.admin.DeviceAdminReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

/**
 * 设备管理器：激活后卸载前必须先取消激活，防误卸载。
 * 被取消激活时尝试用 root 自愈恢复（dpm set-active-admin）。
 */
public class AdminReceiver extends DeviceAdminReceiver {

    public static ComponentName component(Context ctx) {
        return new ComponentName(ctx.getPackageName(), AdminReceiver.class.getName());
    }

    public static boolean isActive(Context ctx) {
        try {
            android.app.admin.DevicePolicyManager dpm =
                    (android.app.admin.DevicePolicyManager)
                            ctx.getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isAdminActive(component(ctx));
        } catch (Throwable t) {
            return false;
        }
    }

    /** 用 root 激活设备管理器，成功返回 true。
     *  包名 com.mibox.remote.super 与类包 sup 不一致（super 是 Java 关键字），
     *  组件名必须写全类名；逐个尝试几种写法并校验、记完整输出。 */
    public static boolean activateByRoot(Context ctx) {
        if (isActive(ctx)) return true;
        if (!Root.available()) {
            Logx.i("admin", "activate skipped: no root");
            return false;
        }
        String comp = ctx.getPackageName() + "/" + AdminReceiver.class.getName();
        String[] cmds = {
                "dpm set-active-admin " + comp,
                "dpm set-active-admin --user 0 " + comp,
                "cmd device_policy set-active-admin " + comp,
        };
        for (int i = 0; i < cmds.length; i++) {
            String r = Root.exec(cmds[i], 20000);
            boolean active = isActive(ctx);
            Logx.i("admin", "try" + (i + 1) + " [" + cmds[i] + "] out=[" + r
                    + "] err=[" + Root.lastError + "] active=" + active);
            if (active) return true;
        }
        // 排查用：系统当前认的 admin 列表
        String list = Root.exec("dpm list-owners; dumpsys device_policy | grep -i -A2 admin", 15000);
        Logx.i("admin", "activate failed comp=" + comp + " list=[" + list + "]");
        return isActive(ctx);
    }

    @Override
    public void onEnabled(Context context, Intent intent) {
        Logx.i("admin", "device admin enabled");
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        Logx.i("admin", "device admin disabled, try self-heal");
        // 自愈：后台尝试用 root 重新激活
        final Context app = context.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                try {
                    Thread.sleep(1500);
                    if (!Root.available()) Root.probe();
                    activateByRoot(app);
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    @Override
    public CharSequence onDisableRequested(Context context, Intent intent) {
        return "取消激活后超级遥控将被卸载，遥控、输入法和保活都会失效。确定要取消吗？";
    }
}
