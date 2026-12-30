package com.mibox.remote.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            HttpService.start(context);
        } catch (Throwable ignored) {
        }
        // 开机后等系统稳住（约 40 秒）自动进 MyDouyin 的直播标签
        try {
            AutoLive.atBoot(context, 40000L);
        } catch (Throwable ignored) {
        }
        // 补 ADB 网络调试 + DNS
        try {
            new Thread(new BootAdb(context.getApplicationContext())).start();
        } catch (Throwable ignored) {
        }
    }
}
