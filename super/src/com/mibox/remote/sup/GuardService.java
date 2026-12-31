package com.mibox.remote.sup;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 守护进程（独立 :guard 进程）：每 20 秒探一次 8080 端口，
 * HTTP 服务死了就拉起来；自己被杀时靠闹钟和开机广播复活。
 */
public class GuardService extends Service {

    private volatile boolean alive = true;
    private Thread worker;

    public static void start(Context ctx) {
        try {
            ctx.startService(new Intent(ctx, GuardService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Logx.init(this);
        worker = new Thread(new Runnable() {
            public void run() {
                while (alive) {
                    try {
                        Thread.sleep(20000);
                    } catch (Throwable ignored) {
                    }
                    if (!alive) break;
                    if (!portAlive()) {
                        Logx.i("guard", "8080 dead, restart HttpService");
                        HttpService.start(GuardService.this);
                    }
                }
            }
        });
        worker.setDaemon(true);
        worker.start();
    }

    private boolean portAlive() {
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress("127.0.0.1", HttpService.PORT), 1500);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (s != null) {
                try { s.close(); } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        alive = false;
        // 被系统清掉前尽量把自己拉回来
        start(this);
        super.onDestroy();
    }
}
