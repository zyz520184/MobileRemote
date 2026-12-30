package com.mibox.remote.tv;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;

/**
 * 独立进程（:guard）里的守护服务：
 * 主进程被系统清掉时，它还能把服务和界面拉回来，并把无障碍补回去。
 */
public class GuardService extends Service {

    static final long TICK = 25000L;

    Handler h = new Handler(Looper.getMainLooper());
    volatile boolean alive = true;
    PowerManager.WakeLock wl;

    @Override
    public void onCreate() {
        super.onCreate();
        Log.init(this);
        Log.i("guard", "守护进程启动");
        // 同上：不硬升前台（固件会拒并清进程），只挂通知
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    getSystemService(Context.NOTIFICATION_SERVICE);
            Notification.Builder b = new Notification.Builder(this)
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle("手机遥控守护中")
                    .setContentText("防止服务被系统清掉")
                    .setOngoing(true);
            nm.notify(2, b.build());
        } catch (Throwable ignored) {
        }
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mibox-guard");
            wl.acquire();
        } catch (Throwable ignored) {
        }
        setAlarm();
        h.postDelayed(new Tick(this), 8000L);
    }

    void setAlarm() {
        try {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            Intent i = new Intent(this, GuardService.class);
            PendingIntent pi = PendingIntent.getService(this, 1, i, 0);
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP,
                    SystemClock.elapsedRealtime() + 60000L, 60000L, pi);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        check();
        return START_STICKY;
    }

    void check() {
        long now = SystemClock.elapsedRealtime();
        if (!portAlive() && now - lastSpawn > 20000L) {
            lastSpawn = now;
            try {
                startService(new Intent(this, HttpService.class));
            } catch (Throwable ignored) {
            }
        }
        fixA11y();
        try {
            AutoLive.maybeBoot(this);
        } catch (Throwable ignored) {
        }
    }

    volatile long lastSpawn = 0;

    boolean portAlive() {
        java.net.Socket s = null;
        try {
            s = new java.net.Socket();
            s.connect(new java.net.InetSocketAddress("127.0.0.1", HttpService.PORT), 350);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                if (s != null) s.close();
            } catch (Throwable ignored) {
            }
        }
    }

    void fixA11y() {
        String want = getPackageName() + "/" + KeyService.class.getName();
        boolean on = false;
        try {
            String cur = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            int flag = Settings.Secure.getInt(getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0);
            on = cur != null && cur.indexOf(want) >= 0 && flag == 1;
            if (!on) {
                // 应用自己写（没有 WRITE_SECURE_SETTINGS，多数会被拒，留作兜底）
                String nv = (cur == null || cur.length() == 0) ? want : cur + ":" + want;
                Settings.Secure.putString(getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, nv);
                Settings.Secure.putInt(getContentResolver(),
                        Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            }
        } catch (Throwable ignored) {
        }
        if (on) return;

        // 走 root 桥强制补回来（重装应用后系统常把这两项清掉）
        long now = System.currentTimeMillis();
        if (now - lastFix < 20000L) return;
        lastFix = now;
        String out = Root.exec("settings put secure enabled_accessibility_services " + want
                + "; sleep 1; settings put secure accessibility_enabled 1; "
                + "settings get secure accessibility_enabled", 9000);
        Log.i("guard", "fixA11y root -> " + (out == null ? Root.lastError : out.trim()));
    }

    volatile long lastFix = 0;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        alive = false;
        try {
            if (wl != null) wl.release();
        } catch (Throwable ignored) {
        }
        try {
            startService(new Intent(this, GuardService.class));
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    static class Tick implements Runnable {
        GuardService s;

        Tick(GuardService x) {
            s = x;
        }

        public void run() {
            if (!s.alive) return;
            s.check();
            s.h.postDelayed(new Tick(s), TICK);
        }
    }
}
