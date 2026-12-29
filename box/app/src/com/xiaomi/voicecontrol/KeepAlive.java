package com.xiaomi.voicecontrol;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class KeepAlive extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            HttpService.start(context);
        } catch (Throwable ignored) {
        }
    }
}
