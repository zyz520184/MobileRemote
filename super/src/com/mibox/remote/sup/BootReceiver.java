package com.mibox.remote.sup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Logx.init(context);
        String action = intent == null ? "" : intent.getAction();
        Logx.i("boot", action + ", start services");
        // 弹窗交给 HttpService 在服务进程里延迟执行：BroadcastReceiver
        // 里起的线程在 onReceive 返回后可能被系统回收（1.1 没弹窗的原因）。
        HttpService.start(context, true,
                !"android.intent.action.MY_PACKAGE_REPLACED".equals(action));
        GuardService.start(context);
    }
}
