package com.mibox.remote.tv;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;

/**
 * 常驻服务：在盒子内部跑一个 HTTP 服务，手机浏览器连上就能遥控、传文件。
 */
public class HttpService extends Service {

    public static final int PORT = 8080;
    private static HttpService inst;
    private ServerSocket server;
    private volatile boolean running;
    public static volatile String lastHomeErr = "";
    private volatile String pageCache;
    static boolean guardLaunched = false;
    static volatile String bindErr = "";
    private PowerManager.WakeLock wakeLock;
    private android.net.wifi.WifiManager.WifiLock wifiLock;

    /** 允许同时连的手机台数 */
    public static final int MAX_DEVICES = 2;
    private static final java.util.LinkedHashSet<String> devices = new java.util.LinkedHashSet<String>();

    public static synchronized int deviceCount() {
        return devices.size();
    }

    public static synchronized java.util.List<String> deviceList() {
        return new java.util.ArrayList<String>(devices);
    }

    public static synchronized void clearDevices(Context ctx) {
        devices.clear();
        try {
            ctx.getSharedPreferences("mibox", 0).edit().remove("devices").commit();
        } catch (Throwable ignored) {
        }
    }

    private synchronized void loadDevices() {
        if (!devices.isEmpty()) return;
        try {
            String s = getSharedPreferences("mibox", 0).getString("devices", "");
            if (s != null && s.length() > 0) {
                String[] arr = s.split(",");
                for (int i = 0; i < arr.length; i++) {
                    if (arr[i].length() > 0 && devices.size() < MAX_DEVICES) devices.add(arr[i]);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private synchronized void saveDevices() {
        try {
            StringBuilder sb = new StringBuilder();
            for (String d : devices) {
                if (sb.length() > 0) sb.append(',');
                sb.append(d);
            }
            getSharedPreferences("mibox", 0).edit().putString("devices", sb.toString()).commit();
        } catch (Throwable ignored) {
        }
    }

    /** 校验请求方是否是已登记的 2 台之一 */
    static String pmReason(String raw) {
        if (raw == null) return "root 执行超时，稍后重试";
        if (raw.indexOf("OLDER_SDK") >= 0) return "这个应用要求的安卓版本比盒子高（本机是 4.4），装不了";
        if (raw.indexOf("NO_MATCHING_ABIS") >= 0) return "安装包架构不匹配（盒子是 32 位 ARMv7）";
        if (raw.indexOf("INSUFFICIENT_STORAGE") >= 0) return "盒子存储空间不足，先清点缓存";
        if (raw.indexOf("UPDATE_INCOMPATIBLE") >= 0) return "签名不一致，先卸载旧版本再装";
        if (raw.indexOf("ALREADY_EXISTS") >= 0) return "已经有同名应用";
        if (raw.indexOf("DELETE_FAILED") >= 0) return "卸载失败，可能是系统应用或已停止运行";
        String t = raw.trim();
        if (t.length() > 160) t = t.substring(t.length() - 160);
        return t.replace("\n", " ");
    }
    private synchronized boolean allowed(String uid) {
        loadDevices();
        if (devices.isEmpty()) return true;
        return uid != null && devices.contains(uid);
    }

    public static boolean isRunning() {
        return inst != null;
    }

    public static void start(Context ctx) {
        try {
            ctx.startService(new Intent(ctx, HttpService.class));
        } catch (Throwable ignored) {
        }
    }

    public static void stop(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, HttpService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        Log.init(this);
        Log.i("svc", "HttpService.onCreate 版本 " + verName());
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        SelfFix.enableA11y(this);
        SelfFix.keepAdbOn(this);
        loadDevices();
        Notification.Builder b = new Notification.Builder(this)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("手机遥控运行中")
                .setContentText("手机打开 http://" + Net.ip(this) + ":" + PORT + "/")
                .setOngoing(true);
        Intent open = new Intent(this, MainActivity.class);
        b.setContentIntent(PendingIntent.getActivity(this, 0, open, 0));
        // 这个精简固件会拒绝第三方应用升前台服务（not allow service become forceground），
        // 硬升会被直接清掉，所以只挂一条普通通知，靠 WakeLock + 守护进程活着
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    getSystemService(Context.NOTIFICATION_SERVICE);
            nm.notify(1, b.build());
        } catch (Throwable ignored) {
        }
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mibox-remote");
                wakeLock.acquire();
            }
        } catch (Throwable ignored) {
        }
        // WiFi 不跟着系统睡，盒子放着不动也能连
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                    getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifiLock == null) {
                wifiLock = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "mibox-wifi");
                wifiLock.acquire();
            }
        } catch (Throwable ignored) {
        }
        // 拉一个独立进程的守护，主进程被清掉时能把自己救回来（只拉一次，防止互相拉起死循环）
        try {
            if (!guardLaunched) {
                guardLaunched = true;
                startService(new Intent(this, GuardService.class));
            }
        } catch (Throwable ignored) {
        }
        startServer();
        scheduleKeepAlive();
        return START_STICKY;
    }

    /** 每 3 分钟唤醒一次自己，被系统清掉后能自动回来 */
    private void scheduleKeepAlive() {
        try {
            android.app.AlarmManager am = (android.app.AlarmManager)
                    getSystemService(Context.ALARM_SERVICE);
            Intent i = new Intent(this, KeepAlive.class);
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, i, 0);
            am.setInexactRepeating(android.app.AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + 180000L, 180000L, pi);
        } catch (Throwable ignored) {
        }
    }

    private synchronized void startServer() {
        if (running) return;
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new java.net.InetSocketAddress(PORT));
        } catch (Throwable t) {
            bindErr = t.toString();
            Log.ex("svc", t);
            stopSelf();
            return;
        }
        running = true;
        Log.i("svc", "监听 0.0.0.0:" + PORT + " 成功");
        Thread t = new Thread(new Acceptor(this));
        t.setDaemon(true);
        t.start();
    }

    static class Acceptor implements Runnable {
        private final HttpService svc;

        Acceptor(HttpService svc) {
            this.svc = svc;
        }

        @Override
        public void run() {
            while (svc.running) {
                try {
                    Socket c = svc.server.accept();
                    c.setTcpNoDelay(true);
                    Thread th = new Thread(new Conn(svc, c));
                    th.setDaemon(true);
                    th.start();
                } catch (Throwable ignored) {
                    if (!svc.running) break;
                }            }
        }
    }

    /** 安装/卸载确认框自动点：没有 INJECT_EVENTS 权限时，这是唯一可靠的办法 */
    static class Clicker implements Runnable {
        private final String[] words;
        private final int tries;

        Clicker(String[] w, int t) {
            words = w;
            tries = t;
        }

        @Override
        public void run() {
            for (int i = 0; i < tries; i++) {
                try { Thread.sleep(800); } catch (Throwable ignored) { }
                KeyService k = KeyService.get();
                if (k == null) continue;
                for (int j = 0; j < words.length; j++) {
                    try {
                        if (k.clickText(words[j])) return;
                    } catch (Throwable ignored) { }
                }
            }
        }
    }

    /** 装完自动删掉 Download 里的源包；自己的备份包永远保留，装失败也不删 */
    static class Cleaner implements Runnable {
        private final HttpService svc;
        private final File apk;
        private final String pkg;
        private final long before;

        Cleaner(HttpService s, File f, String p, long t) {
            svc = s;
            apk = f;
            pkg = p;
            before = t;
        }

        @Override
        public void run() {
            if (svc == null || apk == null || pkg == null || pkg.length() == 0) return;
            if (pkg.equals(svc.getPackageName())) return;
            for (int i = 0; i < 60; i++) {
                try { Thread.sleep(1000); } catch (Throwable ignored) { }
                try {
                    android.content.pm.PackageInfo pi = svc.getPackageManager().getPackageInfo(pkg, 0);
                    if (pi != null && (before == 0 || pi.lastUpdateTime > before)) {
                        try { Thread.sleep(1500); } catch (Throwable ignored2) { }
                        try { if (apk.exists()) apk.delete(); } catch (Throwable ignored3) { }
                        return;
                    }
                } catch (Throwable ignored4) {
                    // 还没装上：继续等，不删
                }
            }
        }
    }

    static class Conn implements Runnable {
        private final HttpService svc;
        private final Socket sock;

        Conn(HttpService svc, Socket sock) {
            this.svc = svc;
            this.sock = sock;
        }

        @Override
        public void run() {
            try {
                svc.handle(sock);
            } catch (Throwable t) {
                Log.ex("conn", t);
            } finally {
                try { sock.close(); } catch (Throwable ignored2) { }
            }
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        inst = null;
        try { if (server != null) server.close(); } catch (Throwable ignored) { }
        try { if (wakeLock != null) wakeLock.release(); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 请求处理

    private void handle(Socket s) throws Exception {
        s.setSoTimeout(30000);
        InputStream raw = s.getInputStream();
        // 逐字节读请求头，避免缓冲吃掉请求体
        ByteArrayOutputStream hb = new ByteArrayOutputStream();
        int p1 = -1, p2 = -1, p3 = -1, c;
        while ((c = raw.read()) >= 0) {
            hb.write(c);
            if (c == '\n' && p1 == '\r' && p2 == '\n' && p3 == '\r') break;
            p3 = p2; p2 = p1; p1 = c;
            if (hb.size() > 32768) break;
        }
        String[] lines = new String(hb.toByteArray(), "ISO-8859-1").split("\r\n");
        if (lines.length == 0) return;
        String[] parts = lines[0].split(" ");
        if (parts.length < 2) return;
        String method = parts[0];
        String target = parts[1];

        Map<String, String> headers = new HashMap<String, String>();
        for (int li = 1; li < lines.length; li++) {
            int i = lines[li].indexOf(':');
            if (i > 0) headers.put(lines[li].substring(0, i).trim().toLowerCase(),
                    lines[li].substring(i + 1).trim());
        }

        String path = target;
        String query = "";
        int qi = target.indexOf('?');
        if (qi >= 0) {
            path = target.substring(0, qi);
            query = target.substring(qi + 1);
        }

        if ("/logs".equals(path)) {
            resp(s, "200 OK", "text/html; charset=utf-8", logPage());
            return;
        }
        if ("/logs.txt".equals(path)) {
            int n = 400;
            try { n = Integer.parseInt(q(query, "n")); } catch (Throwable ignored) { }
            if (n <= 0) n = 400;
            if (n > 3000) n = 3000;
            resp(s, "200 OK", "text/plain; charset=utf-8", Log.tail(n));
            return;
        }
        if ("/logs.clear".equals(path)) {
            Log.clear();
            Log.i("log", "日志已被清空");
            resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
            return;
        }
        if (isAction(path)) {
            String head = method + " " + path;
            if (query.length() > 0) head = head + "?" + query;
            if (head.length() > 180) head = head.substring(0, 180) + "…";
            Log.d("req", head);
        }
        if ("/upload".equals(path) && "POST".equals(method)) {
            doUpload(s, raw, headers, query);
            return;
        }
        if ("/".equals(path) || "/index.html".equals(path)) {
            resp(s, "200 OK", "text/html; charset=utf-8", page());
            return;
        }
        if ("/k".equals(path)) {
            doKey(q(query, "v"));
            resp(s, "200 OK", "text/plain", "ok");
            return;
        }
        if ("/t".equals(path)) {
            doText(q(query, "text"));
            resp(s, "200 OK", "text/plain", "ok");
            return;
        }
        if ("/app".equals(path)) {
            String p = q(query, "p");
            if (p != null && p.length() > 0) {
                try {
                    Intent i = getPackageManager().getLaunchIntentForPackage(p);
                    if (i != null) {
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    }
                } catch (Throwable ignored) {
                }
            }
            resp(s, "200 OK", "text/plain", "ok");
            return;
        }
        if ("/vol".equals(path)) {
            String d = q(query, "d");
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            try {
                if ("up".equals(d)) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0);
                else if ("down".equals(d)) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
                else if ("mute".equals(d)) {
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, cur == 0 ? am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 3 : 0, 0);
                }
            } catch (Throwable ignored) {
            }
            resp(s, "200 OK", "text/plain", "ok");
            return;
        }
        if ("/autolive".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", "ok\n" + AutoLive.now(this));
            return;
        }
        if ("/apks".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            StringBuilder sb = new StringBuilder();
            try {
                File dir = new File(Environment.getExternalStorageDirectory(), "Download");
                File[] fs = dir.listFiles();
                if (fs != null) {
                    for (int i = 0; i < fs.length; i++) {
                        if (fs[i].isFile() && fs[i].getName().toLowerCase().endsWith(".apk")) {
                            sb.append(fs[i].getName()).append('|').append(fs[i].length()).append('\n');
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", sb.toString());
            return;
        }
        if ("/install".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            String f = q(query, "f");
            String sn = safeName(f);
            File dir = new File(Environment.getExternalStorageDirectory(), "Download");
            File apk = sn == null ? null : new File(dir, sn);
            if (apk == null || !apk.exists()) {
                resp(s, "200 OK", "text/plain; charset=utf-8", "missing");
                return;
            }
            if (Root.availableWait(8000)) {
                String cmd = "pm install -r " + apk.getAbsolutePath();
                String ro = Root.exec(cmd, 180000);
                if (ro != null && ro.indexOf("Success") >= 0) {
                    Log.i("pm", "root install ok " + sn);
                    resp(s, "200 OK", "text/plain; charset=utf-8", "ok\nroot\n" + ro.trim());
                    return;
                }
                Log.d("pm", "root install failed: " + ro);
                if (ro != null) {
                    resp(s, "200 OK", "text/plain; charset=utf-8", "err:" + pmReason(ro));
                    return;
                }
            } else {
                Log.d("pm", "root 桥不可用，安装中止");
                resp(s, "200 OK", "text/plain; charset=utf-8",
                        "err:盒子内部授权(root 桥)还没起来，等 10 秒重开页面再点一次");
                return;
            }
            try {
                android.provider.Settings.Secure.putInt(getContentResolver(), "install_non_market_apps", 1);
            } catch (Throwable ignored) {
            }
            String pkg = null;
            long before = 0;
            try {
                android.content.pm.PackageInfo arch = getPackageManager()
                        .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                if (arch != null) pkg = arch.packageName;
                if (pkg != null) {
                    try { before = getPackageManager().getPackageInfo(pkg, 0).lastUpdateTime; }
                    catch (Throwable ignored) { before = 0; }
                }
            } catch (Throwable ignored) {
            }
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                new Thread(new Clicker(new String[]{
                        "继续更新", "确认更新", "更新", "安装", "下一步", "继续安装",
                        "确认安装", "覆盖安装", "重装", "确定", "允许", "已了解",
                        "完成", "取消", "关闭"}, 18)).start();
                new Thread(new Cleaner(this, apk, pkg, before)).start();
                Log.i("pm", "拉起安装 " + sn + " pkg=" + pkg);
                resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
            } catch (Throwable t) {
                Log.ex("pm", t);
                resp(s, "200 OK", "text/plain; charset=utf-8", "err:" + t);
            }
            return;
        }
        if ("/uninstall".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            String p = q(query, "p");
            if (p == null || p.length() == 0) {
                resp(s, "200 OK", "text/plain; charset=utf-8", "missing");
                return;
            }
            if (Root.availableWait(8000)) {
                String cmd = "pm uninstall " + p;
                String ro = Root.exec(cmd, 120000);
                if (ro != null && ro.indexOf("Success") >= 0) {
                    Log.i("pm", "root uninstall ok " + p);
                    resp(s, "200 OK", "text/plain; charset=utf-8", "ok\nroot\n" + ro.trim());
                    return;
                }
                Log.d("pm", "root uninstall failed: " + ro);
                if (ro != null) {
                    resp(s, "200 OK", "text/plain; charset=utf-8", "err:" + pmReason(ro));
                    return;
                }
            } else {
                Log.d("pm", "root 桥不可用，卸载中止");
                resp(s, "200 OK", "text/plain; charset=utf-8",
                        "err:盒子内部授权(root 桥)还没起来，等 10 秒重开页面再点一次");
                return;
            }
            try {
                Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + p));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                new Thread(new Clicker(new String[]{"确定", "卸载", "删除", "完成", "关闭"}, 14)).start();
                Log.i("pm", "拉起卸载 " + p);
                resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
            } catch (Throwable t) {
                Log.ex("pm", t);
                resp(s, "200 OK", "text/plain; charset=utf-8", "err:" + t);
            }
            return;
        }
        if ("/pkgs".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            StringBuilder sb = new StringBuilder();
            try {
                java.util.Set<String> homes = new java.util.HashSet<String>();
                try {
                    Intent hi = new Intent(Intent.ACTION_MAIN);
                    hi.addCategory(Intent.CATEGORY_HOME);
                    java.util.List<android.content.pm.ResolveInfo> ris = getPackageManager().queryIntentActivities(hi, 0);
                    for (int z = 0; z < ris.size(); z++) {
                        homes.add(ris.get(z).activityInfo.packageName);
                    }
                } catch (Throwable ignored) {
                }
                java.util.List<android.content.pm.ApplicationInfo> list = getPackageManager()
                        .getInstalledApplications(0);
                for (int k = 0; k < list.size(); k++) {
                    android.content.pm.ApplicationInfo ai = list.get(k);
                    boolean sys = (ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
                    if (sys) continue;
                    if (ai.packageName.equals(getPackageName())) continue;
                    CharSequence lbl = getPackageManager().getApplicationLabel(ai);
                    sb.append(ai.packageName).append('|').append(lbl);
                    if (homes.contains(ai.packageName)) sb.append("|home");
                    sb.append('\n');
                }
            } catch (Throwable ignored) {
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", sb.toString());
            return;
        }
        if ("/apps".equals(path)) {
            StringBuilder sb = new StringBuilder();
            try {
                java.util.List<android.content.pm.ResolveInfo> ris = getPackageManager()
                        .queryIntentActivities(new Intent(Intent.ACTION_MAIN)
                                .addCategory(Intent.CATEGORY_LAUNCHER), 0);
                for (int k = 0; k < ris.size(); k++) {
                    android.content.pm.ResolveInfo ri = ris.get(k);
                    String pkg = ri.activityInfo.packageName;
                    CharSequence lbl = ri.loadLabel(getPackageManager());
                    sb.append(pkg).append("|").append(lbl).append("\n");
                }
            } catch (Throwable ignored) {
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", sb.toString());
            return;
        }
        if ("/reg".equals(path)) {
            String u = q(query, "u");
            if (u == null || u.length() == 0 || u.length() > 64) {
                resp(s, "200 OK", "text/plain; charset=utf-8", "bad|0");
                return;
            }
            loadDevices();
            String out = "ok";
            synchronized (this) {
                if (!devices.contains(u)) {
                    if (devices.size() >= MAX_DEVICES) {
                        // 满员：顶掉最旧的那台，保证随时能扫码进来
                        java.util.Iterator<String> it = devices.iterator();
                        if (it.hasNext()) {
                            it.next();
                            it.remove();
                        }
                        devices.add(u);
                        saveDevices();
                    } else {
                        devices.add(u);
                        saveDevices();
                    }
                }
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", out + "|" + deviceCount());
            return;
        }
        if ("/nodes".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            KeyService k = KeyService.get();
            StringBuilder sb = new StringBuilder();
            if (k != null) {
                java.util.List<String> list = k.clickables(40);
                for (int i = 0; i < list.size(); i++) sb.append(list.get(i)).append('\n');
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", sb.toString());
            return;
        }
        if ("/tap".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            String t = q(query, "t");
            KeyService k = KeyService.get();
            boolean ok = k != null && k.clickText(t);
            resp(s, "200 OK", "text/plain; charset=utf-8", (ok ? "ok" : "err") + "|" + KeyService.lastTapErr);
            return;
        }
        if ("/scroll".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            KeyService k = KeyService.get();
            String dir = q(query, "d");
            boolean ok;
            if ("left".equals(dir)) {
                ok = k != null && k.scrollX(false);
            } else if ("right".equals(dir)) {
                ok = k != null && k.scrollX(true);
            } else {
                ok = k != null && k.scroll(!"up".equals(dir));
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", (ok ? "ok" : "err") + "|" + KeyService.lastTapErr);
            return;
        }
        if ("/mouse".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            KeyService k = KeyService.get();
            boolean ok = k != null && k.movePointer(q(query, "d"));
            resp(s, "200 OK", "text/plain; charset=utf-8", (ok ? "ok" : "err") + "|" + KeyService.lastTapErr);
            return;
        }
        if ("/ok".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            KeyService k = KeyService.get();
            boolean ok = k != null && k.tapSmart();
            resp(s, "200 OK", "text/plain; charset=utf-8", (ok ? "ok" : "err") + "|" + KeyService.lastTapErr);
            return;
        }
        if ("/ptrreset".equals(path)) {
            KeyService.resetPointer();
            resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
            return;
        }
        if ("/mclick".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            KeyService k = KeyService.get();
            boolean ok = k != null && k.clickPointer();
            resp(s, "200 OK", "text/plain; charset=utf-8", (ok ? "ok" : "err") + "|" + KeyService.lastTapErr);
            return;
        }
        if ("/long".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            KeyService k = KeyService.get();
            boolean ok = k != null && k.longClickFocus();
            resp(s, "200 OK", "text/plain; charset=utf-8", (ok ? "ok" : "err") + "|" + KeyService.lastTapErr);
            return;
        }
        if ("/ime".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            if (q(query, "on") != null) {
                resp(s, "200 OK", "text/plain; charset=utf-8", imeOn() ? "ok" : "err|" + RemoteIme.lastImeErr);
                return;
            }
            RemoteIme ime = RemoteIme.get();
            String it = q(query, "t");
            if (it != null && it.length() > 0) {
                boolean ok = ime != null && ime.pushText(it);
                if (!ok) {
                    // 应用自带九宫格键盘（不请求系统输入法）时，退回老的写入通道
                    doText(it);
                    resp(s, "200 OK", "text/plain; charset=utf-8", "ok|fallback");
                    return;
                }
                resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
                return;
            }
            if (q(query, "del") != null) {
                boolean ok = ime != null && ime.pushDel();
                if (!ok) {
                    Adb.get(this).key(android.view.KeyEvent.KEYCODE_DEL);
                    ok = true;
                }
                resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok|del" : "err|del");
                return;
            }
            if (q(query, "enter") != null) {
                boolean ok = ime != null && ime.pushEnter();
                resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok" : "noime|enter");
                return;
            }
            resp(s, "200 OK", "text/plain; charset=utf-8",
                    "ime=" + (ime != null ? "alive" : (isImeDefault() ? "on" : "off")));
            return;
        }
        if ("/texts".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            KeyService k = KeyService.get();
            StringBuilder sb = new StringBuilder();
            if (k != null) {
                java.util.List<String> list = k.allTexts(200);
                for (int i = 0; i < list.size(); i++) sb.append(list.get(i)).append('\n');
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", sb.toString());
            return;
        }
        if ("/pkg".equals(path)) {
            if (!allowed(q(query, "u"))) {
                resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
                return;
            }
            KeyService k = KeyService.get();
            resp(s, "200 OK", "text/plain; charset=utf-8", k == null ? "" : k.topPackage());
            return;
        }
        if ("/qrjs".equals(path)) {
            try {
                InputStream is = getAssets().open("qrcode.min.js");
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                is.close();
                resp(s, "200 OK", "application/javascript; charset=utf-8", bo.toByteArray());
            } catch (Throwable t) {
                resp(s, "404 Not Found", "text/plain", "no js");
            }
            return;
        }
        if ("/status".equals(path)) {
            resp(s, "200 OK", "text/plain; charset=utf-8",
                    "ip=" + Net.ip(this) + "\nport=" + PORT
                            + "\na11y=" + (KeyService.get() != null)
                            + "\nadb=" + Adb.get(this).alive()
                            + "\nadberr=" + Adb.lastError
                            + "\ninj=" + Inject.lastError
                            + "\na11yerr=" + KeyService.lastErr
                            + "\ntaperr=" + KeyService.lastTapErr
                            + "\ndev=" + deviceCount() + "/" + MAX_DEVICES
                            + "\nhome=" + lastHomeErr
                            + "\nime=" + (RemoteIme.get() != null ? "alive" : (isImeDefault() ? "on" : "off"))
                            + "\ndir=" + Environment.getExternalStorageDirectory() + "/Download");
            return;
        }
        if ("/qr".equals(path)) {
            try {
                InputStream is = getAssets().open("qr.png");
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                is.close();
                resp(s, "200 OK", "image/png", bo.toByteArray());
            } catch (Throwable t) {
                resp(s, "404 Not Found", "text/plain", "no qr");
            }
            return;
        }
        resp(s, "404 Not Found", "text/plain", "404");
    }

    private void doKey(String v) {
        if (v == null) return;
        int code = -1;
        if ("UP".equals(v)) code = 19;
        else if ("DOWN".equals(v)) code = 20;
        else if ("LEFT".equals(v)) code = 21;
        else if ("RIGHT".equals(v)) code = 22;
        else if ("OK".equals(v)) code = 23;
        else if ("BACK".equals(v)) code = 4;
        else if ("HOME".equals(v)) code = 3;
        else if ("MENU".equals(v)) code = 82;
        else if ("POWER".equals(v)) code = 26;
        if (code < 0) return;

        // root 桥最稳：E900-S 上 su 只放行 shell/root，应用侧靠开机常驻的 root 脚本转发
        if (Root.key(code)) return;

        // InputManager 注入在本固件上会被静默丢弃（无 INJECT_EVENTS 权限），改走无障碍
        KeyService k = KeyService.get();
        if (k != null && (code == 3 || code == 4 || code == 187)) {
            int act = code == 3
                    ? android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
                    : code == 4
                    ? android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                    : android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS;
            if (k.global(act)) return;
        }

        if (code == 3) {
            // 回桌面：直接拉起桌面，最稳
            try {
                Intent g = new Intent(Intent.ACTION_MAIN);
                g.setComponent(new android.content.ComponentName("com.glasstv.tvhome",
                        "com.glasstv.tvhome.MainActivity"));
                g.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(g);
                lastHomeErr = "glass-start";
                return;
            } catch (Throwable t) {
                lastHomeErr = "glass:" + t;
            }
            try {
                Intent launch = getPackageManager().getLaunchIntentForPackage("com.glasstv.tvhome");
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                    lastHomeErr = "pkg-start";
                    return;
                }
            } catch (Throwable t) {
                lastHomeErr = "pkg:" + t;
            }
            try {
                Intent home = new Intent(Intent.ACTION_MAIN);
                home.addCategory(Intent.CATEGORY_HOME);
                home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(home);
                lastHomeErr = "home-start";
                return;
            } catch (Throwable t) {
                lastHomeErr = "home:" + t;
            }
        }

        Adb.get(this).key(code);
    }

    /** 输入法 id：包名/类名 */
    private String imeId() {
        return getPackageName() + "/" + RemoteIme.class.getName();
    }

    private boolean isImeDefault() {
        try {
            String cur = android.provider.Settings.Secure.getString(
                    getContentResolver(), android.provider.Settings.Secure.DEFAULT_INPUT_METHOD);
            return cur != null && cur.equals(imeId());
        } catch (Throwable t) {
            return false;
        }
    }

    /** 启用并选中「手机遥控输入法」：先走系统设置，不行再用 su 执行 ime 命令 */
    private boolean imeOn() {
        String id = imeId();
        try {
            android.content.ContentResolver cr = getContentResolver();
            String on = android.provider.Settings.Secure.getString(cr,
                    android.provider.Settings.Secure.ENABLED_INPUT_METHODS);
            if (on == null) on = "";
            if (on.indexOf(id) < 0) {
                on = on.length() == 0 ? id : on + ":" + id;
                android.provider.Settings.Secure.putString(cr,
                        android.provider.Settings.Secure.ENABLED_INPUT_METHODS, on);
            }
            android.provider.Settings.Secure.putString(cr,
                    android.provider.Settings.Secure.DEFAULT_INPUT_METHOD, id);
            if (isImeDefault()) return true;
        } catch (Throwable ignored) {
        }
        try {
            shellQuiet("ime enable " + id);
            shellQuiet("ime set " + id);
            boolean ok = isImeDefault();
            if (!ok) RemoteIme.lastImeErr = "not-set";
            return ok;
        } catch (Throwable t) {
            RemoteIme.lastImeErr = "su:" + t;
            return false;
        }
    }

    /** 用 su 跑一条 shell 命令（盒子已 root，首次会弹授权） */
    private void shellQuiet(String cmd) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            p.waitFor();
        } catch (Throwable ignored) {
        }
    }

    private void doText(String text) {        if (text == null || text.length() == 0) return;
        if (Root.text(text)) return;
        boolean ascii = true;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 127) { ascii = false; break; }
        }
        if (ascii) {
            if (Adb.get(this).text(text)) return;
        }
        KeyService k = KeyService.get();
        if (k != null) k.setText(text);
    }

    private String page() {
        if (pageCache != null) return pageCache;
        try {
            InputStream is = getAssets().open("page.html");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            pageCache = new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            pageCache = "<h1>页面缺失</h1>";
        }
        return pageCache;
    }

    /** 取安装包里的真实版本号，日志里别再写死 */
    private String verName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 有副作用的动作类请求，记日志便于排障 */
    private static boolean isAction(String p) {
        return "/k".equals(p) || "/t".equals(p) || "/app".equals(p) || "/vol".equals(p)
                || "/install".equals(p) || "/uninstall".equals(p) || "/ok".equals(p)
                || "/mouse".equals(p) || "/mclick".equals(p) || "/long".equals(p)
                || "/scroll".equals(p) || "/ptrreset".equals(p) || "/reg".equals(p);
    }

    /** 电脑浏览器看日志：http://盒子IP:8080/logs */
    private String logPage() {
        StringBuilder sb = new StringBuilder();
        sb.append("<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>运行日志</title><style>")
                .append("body{margin:0;background:#111;color:#ddd;font:14px/1.5 -apple-system,sans-serif}")
                .append(".bar{position:sticky;top:0;display:flex;gap:8px;padding:10px;background:#1b1b1b;align-items:center}")
                .append(".bar b{flex:1;font-weight:500;font-size:13px;color:#9c9}")
                .append("button{background:#2a2a2a;color:#eee;border:1px solid #444;border-radius:8px;padding:7px 12px;font-size:13px}")
                .append("pre{margin:0;padding:10px 12px;white-space:pre-wrap;word-break:break-all;font:12px/1.45 ui-monospace,Consolas,monospace}")
                .append(".w{color:#e6b34a}.e{color:#f06b6b}.d{color:#777}")
                .append("</style></head><body><div class=\"bar\"><b>运行日志（保留 7 天）</b>")
                .append("<button onclick=\"load()\">刷新</button>")
                .append("<button onclick=\"clr()\">清空</button></div>")
                .append("<pre id=\"v\">读取中…</pre><script>")
                .append("function esc(s){return s.replace(/&/g,'&amp;').replace(/</g,'&lt;');}")
                .append("function paint(t){var h=esc(t).replace(/^(.*\\bW\\/.*)$/gm,'<span class=\"w\">$1</span>')")
                .append(".replace(/^(.*\\bE\\/.*)$/gm,'<span class=\"e\">$1</span>')")
                .append(".replace(/^(.*\\bD\\/.*)$/gm,'<span class=\"d\">$1</span>');")
                .append("document.getElementById('v').innerHTML=h||'(暂无日志)';}")
                .append("function load(){fetch('/logs.txt?n=800',{cache:'no-store'}).then(function(r){return r.text()})")
                .append(".then(paint).catch(function(e){document.getElementById('v').textContent='读取失败 '+e;});}")
                .append("function clr(){if(!confirm('清空全部日志？'))return;fetch('/logs.clear',{cache:'no-store'})")
                .append(".then(load);}")
                .append("load();setInterval(load,5000);")
                .append("</script></body></html>");
        return sb.toString();
    }

    private void doUpload(Socket s, InputStream raw, Map<String, String> headers, String query) throws Exception {
        String ctype = headers.get("content-type");
        String boundary = null;
        if (ctype != null) {
            int i = ctype.indexOf("boundary=");
            if (i >= 0) {
                boundary = ctype.substring(i + 9).trim();
                if (boundary.startsWith("\"")) boundary = boundary.replace("\"", "");
            }
        }
        int total = 0;
        try { total = Integer.parseInt(headers.get("content-length")); } catch (Throwable ignored) { }
        if (boundary == null || total <= 0) {
            resp(s, "400 Bad Request", "text/plain", "need multipart");
            return;
        }
        if (headers.containsKey("expect")) {
            OutputStream eo = s.getOutputStream();
            eo.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes("ISO-8859-1"));
            eo.flush();
        }

        File dir = new File(Environment.getExternalStorageDirectory(), "Download");
        if (!dir.exists()) dir.mkdirs();

        ByteArrayOutputStream pre = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int remain = total;
        int cut = -1;
        byte[] mark = new byte[]{13, 10, 13, 10};
        while (remain > 0 && pre.size() < 16384) {
            int n = raw.read(buf, 0, Math.min(buf.length, remain));
            if (n <= 0) break;
            pre.write(buf, 0, n);
            remain -= n;
            cut = indexOf(pre.toByteArray(), mark);
            if (cut >= 0) { cut += 4; break; }
        }

        byte[] pb = pre.toByteArray();
        String partHead = new String(pb, 0, cut > 0 ? Math.min(cut, pb.length) : 0, "UTF-8");
        String name = parseName(partHead);
        if (name == null || name.length() == 0) name = "upload-" + System.currentTimeMillis() + ".bin";
        try {
            String qn = q(query, "n");
            if (qn != null && qn.trim().length() > 0) {
                String sn = safeName(qn.trim());
                if (sn != null) name = sn;
            }
        } catch (Throwable ignored) {
        }
        if (cut < 0) cut = 0;

        File out = new File(dir, name);
        FileOutputStream fo = new FileOutputStream(out);
        try {
            if (cut < pb.length) fo.write(pb, cut, pb.length - cut);
            while (remain > 0) {
                int n = raw.read(buf, 0, Math.min(buf.length, remain));
                if (n <= 0) break;
                fo.write(buf, 0, n);
                remain -= n;
            }
            fo.flush();
        } finally {
            fo.close();
        }
        trimTail(out, boundary);
        Log.i("up", "收到文件 " + name + " " + out.length() + " 字节");
        resp(s, "200 OK", "text/plain; charset=utf-8",
                "ok\n" + name + "\n" + out.length() + " bytes\n" + out.getAbsolutePath());
    }

    private static int indexOf(byte[] data, byte[] pat) {
        for (int i = 0; i + pat.length <= data.length; i++) {
            boolean ok = true;
            for (int j = 0; j < pat.length; j++) {
                if (data[i + j] != pat[j]) { ok = false; break; }
            }
            if (ok) return i;
        }
        return -1;
    }

    /** 文件名只保留安全字符，避免路径穿越 */
    private static String safeName(String n) {
        if (n == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length() && sb.length() < 80; i++) {
            char c = n.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"'
                    || c == '<' || c == '>' || c == '|' || c == '\n' || c == '\r') continue;
            sb.append(c);
        }
        String s = sb.toString().trim();
        if (s.length() == 0 || s.equals("..") || s.equals(".")) return null;
        return s;
    }

    private static String parseName(String partHead) {
        if (partHead == null) return null;
        String fn = null;
        int a = partHead.indexOf("filename*=");
        if (a >= 0) {
            int s = a + 10, e = partHead.indexOf(';', s);
            if (e < 0) e = partHead.indexOf('\r', s);
            if (e < 0) e = partHead.length();
            fn = partHead.substring(s, e).trim().replace("\"", "");
            int q = fn.indexOf("''");
            if (q >= 0) fn = fn.substring(q + 2);
        }
        if (fn == null) {
            a = partHead.indexOf("filename=");
            if (a < 0) return null;
            int s = a + 9;
            if (s < partHead.length() && partHead.charAt(s) == '"') {
                s++;
                int e = partHead.indexOf('"', s);
                fn = e > s ? partHead.substring(s, e) : null;
            } else {
                int e = partHead.indexOf(';', s);
                int r = partHead.indexOf('\r', s);
                if (e < 0 || (r >= 0 && r < e)) e = r;
                if (e < 0) e = partHead.length();
                fn = partHead.substring(s, Math.max(s, e)).trim();
            }
        }
        if (fn == null) return null;
        fn = fn.trim();
        if (fn.length() == 0) return null;
        try {
            if (fn.indexOf('%') >= 0) fn = URLDecoder.decode(fn, "UTF-8");
        } catch (Throwable ignored) {
        }
        fn = fn.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_");
        if (fn.startsWith(".")) fn = "_" + fn;
        if (fn.length() > 120) {
            int dot = fn.lastIndexOf('.');
            String ext = dot > 0 ? fn.substring(dot) : "";
            fn = fn.substring(0, 120 - ext.length()) + ext;
        }
        return fn;
    }

    private void trimTail(File f, String boundary) {
        try {
            RandomAccessFile raf = new RandomAccessFile(f, "rw");
            long len = raf.length();
            if (len == 0) { raf.close(); return; }
            int tail = (int) Math.min(len, 8192);
            byte[] buf = new byte[tail];
            raf.seek(len - tail);
            raf.readFully(buf);
            String ts = new String(buf, "ISO-8859-1");
            int idx = ts.lastIndexOf("\r\n--" + boundary);
            if (idx >= 0) raf.setLength(len - tail + idx);
            raf.close();
        } catch (Throwable ignored) {
        }
    }

    private void trimMultipart(File f, String boundary) {
        try {
            RandomAccessFile raf = new RandomAccessFile(f, "rw");
            long len = raf.length();
            if (len == 0) { raf.close(); return; }
            int tail = (int) Math.min(len, 4096);
            byte[] buf = new byte[tail];
            raf.seek(len - tail);
            raf.readFully(buf);
            String tailStr = new String(buf, "ISO-8859-1");
            // 找文件内容的起点：第一个 \r\n\r\n 之后
            long start = 0;
            int head = tailStr.indexOf("\r\n\r\n");
            if (head >= 0) start = len - tail + head + 4;
            // 找结尾 boundary
            String mark = "\r\n--" + boundary;
            int endIdx = tailStr.lastIndexOf(mark);
            long end = len;
            if (endIdx >= 0) end = len - tail + endIdx;
            long newLen = Math.max(0, end - start);
            if (start > 0) {
                byte[] content = new byte[(int) newLen];
                raf.seek(start);
                raf.readFully(content);
                raf.seek(0);
                raf.setLength(0);
                raf.write(content);
            } else {
                raf.setLength(newLen);
            }
            raf.close();
        } catch (Throwable ignored) {
        }
    }

    private void resp(Socket s, String status, String type, String body) throws Exception {
        resp(s, status, type, body.getBytes("UTF-8"));
    }

    private void resp(Socket s, String status, String type, byte[] body) throws Exception {
        OutputStream o = s.getOutputStream();
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(status).append("\r\n");
        sb.append("Content-Type: ").append(type).append("\r\n");
        sb.append("Content-Length: ").append(body.length).append("\r\n");
        sb.append("Cache-Control: no-store\r\n");
        sb.append("Connection: close\r\n\r\n");
        o.write(sb.toString().getBytes("UTF-8"));
        o.write(body);
        o.flush();
    }

    private static String q(String query, String key) {
        if (query == null || query.length() == 0) return null;
        String[] pairs = query.split("&");
        for (int i = 0; i < pairs.length; i++) {
            int e = pairs[i].indexOf('=');
            if (e < 0) continue;
            if (pairs[i].substring(0, e).equals(key)) {
                try {
                    return URLDecoder.decode(pairs[i].substring(e + 1), "UTF-8");
                } catch (Throwable t) {
                    return pairs[i].substring(e + 1);
                }
            }
        }
        return null;
    }
}

