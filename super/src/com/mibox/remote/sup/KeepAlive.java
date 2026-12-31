package com.mibox.remote.sup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 定时唤醒：被系统清掉后靠闹钟把服务拉回来。 */
public class KeepAlive extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        HttpService.start(context);
        GuardService.start(context);
    }
}
