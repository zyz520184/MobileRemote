package com.mibox.remote.sup;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.graphics.Rect;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.security.MessageDigest;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * 超级遥控核心服务：盒子内部 8080 网页服务。
 * 与普通版区别：只做超级权限。没 root 就锁定（除 / 与 /mode /reg 外全部拒绝），
 * 不假装普通模式。所有控制接口统一设备校验。
 */
public class HttpService extends Service {

    public static final int PORT = 8080;
    public static final int MAX_DEVICES = 2;
    private static final int MAX_CONN = 8;
    private static final long MAX_UPLOAD = 200L * 1024 * 1024;
    private static final String NORMAL_PKG = "com.mibox.remote.tv";
    private static final Pattern PKG_OK =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");

    private static HttpService inst;
    private ServerSocket server;
    private volatile boolean running;
    private volatile String pageCache;
    private PowerManager.WakeLock wakeLock;
    private android.net.wifi.WifiManager.WifiLock wifiLock;
    private final Semaphore connSem = new Semaphore(MAX_CONN);

    private static final LinkedHashSet<String> devices = new LinkedHashSet<String>();
    // 鼠标模式光标位置（服务端维护，钳制在屏幕内）；-1 表示未初始化（居中）
    private static volatile int cursorX = -1;
    private static volatile int cursorY = -1;
    // 电视可见光标悬浮窗（主线程操作）
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WindowManager cursorWm;
    private CursorView cursorView;
    private WindowManager.LayoutParams cursorLp;
    private volatile boolean cursorWanted = false;
    private volatile boolean cursorGrantTried = false;
    private static final long CURSOR_IDLE_MS = 60000L;
    private final Runnable cursorIdleHide = new Runnable() {
        public void run() {
            // 60 秒无操作自动隐藏（仍在鼠标模式，下次移动再显示）
            if (cursorView != null) cursorView.setVisibility(View.GONE);
        }
    };
    private final ThreadLocal<Boolean> keepAliveReq = new ThreadLocal<Boolean>();
    // 光标刷新合并：主线程最多排一个待刷新，16ms 内多次移动只画最新坐标
    private final AtomicBoolean cursorMovePending = new AtomicBoolean(false);
    private volatile long cursorLastDraw = 0;
    private volatile long cursorIdleResetAt = 0;
    private volatile int cursorSizeCache = 0;
    private volatile long cursorSizeAt = 0;
    // 复用绘制回调：每帧新建 Runnable/FrameCallback 会在旧盒子上攒 GC 卡顿
    private final Runnable cursorDraw = new Runnable() {
        public void run() {
            cursorMovePending.set(false);
            cursorLastDraw = System.currentTimeMillis();
            try {
                if (!cursorWanted) return;
                if (cursorView == null) { cursorShow(); return; }
                cursorView.setCursor(Math.max(0, cursorX), Math.max(0, cursorY),
                        cursorSizePx());
                if (cursorView.getVisibility() != View.VISIBLE)
                    cursorView.setVisibility(View.VISIBLE);
                long now = System.currentTimeMillis();
                if (now - cursorIdleResetAt > 20000) {
                    cursorIdleResetAt = now;
                    resetCursorIdle();
                }
            } catch (Throwable t) {
                Logx.i("cursor", "overlay move failed: " + t);
            }
        }
    };
    private final Choreographer.FrameCallback cursorFrame =
            new Choreographer.FrameCallback() {
                public void doFrame(long frameTimeNanos) { cursorDraw.run(); }
            };
    private Choreographer choreographer;
    private volatile int screenW = 1920, screenH = 1080;
    private volatile long screenAt = 0;

    public static void start(Context ctx) {
        start(ctx, false);
    }

    public static void start(Context ctx, boolean popup) {
        start(ctx, popup, false);
    }

    public static void start(Context ctx, boolean popup, boolean boot) {
        try {
            Intent i = new Intent(ctx, HttpService.class);
            i.putExtra("popup", popup);
            i.putExtra("boot", boot);
            ctx.startService(i);
        } catch (Throwable ignored) {
        }
    }

    public static boolean isRunning() {
        return inst != null;
    }

    // ---------- 设备登记 ----------
    private synchronized void loadDevices() {
        if (!devices.isEmpty()) return;
        try {
            String s = getSharedPreferences("super", 0).getString("devices", "");
            if (s != null && s.length() > 0) {
                String[] arr = s.split(",");
                for (int i = 0; i < arr.length; i++) {
                    if (arr[i].length() > 0 && devices.size() < MAX_DEVICES) {
                        devices.add(arr[i]);
                    }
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
            getSharedPreferences("super", 0).edit()
                    .putString("devices", sb.toString()).commit();
        } catch (Throwable ignored) {
        }
    }

    private synchronized boolean register(String uid) {
        if (uid == null || uid.length() < 4 || uid.length() > 64) return false;
        loadDevices();
        if (devices.contains(uid)) return true;
        if (devices.size() >= MAX_DEVICES) {
            // 顶掉最旧的一台
            String first = devices.iterator().next();
            devices.remove(first);
        }
        devices.add(uid);
        saveDevices();
        return true;
    }

    private synchronized boolean allowed(String uid) {
        loadDevices();
        return uid != null && devices.contains(uid);
    }

    public static synchronized int deviceCount() {
        return devices.size();
    }

    // ---------- 生命周期 ----------
    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        try { choreographer = Choreographer.getInstance(); } catch (Throwable ignored) {}
        Logx.init(this);
        Logx.i("svc", "HttpService onCreate v1.0");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        cursorWanted = false;
        mainHandler.removeCallbacks(cursorIdleHide);
        try {
            if (cursorWm != null && cursorView != null) cursorWm.removeView(cursorView);
        } catch (Throwable ignored) {
        }
        cursorView = null;
        if (inst == this) inst = null;
        super.onDestroy();
    }

    // ---------- 电视可见光标 ----------
    /** 全屏透明悬浮层：移动只 invalidate 旧/新脏区由 Canvas 重绘箭头，
     *  不再每帧 WindowManager.updateViewLayout（旧盒子 relayout 很贵，
     *  是鼠标一卡一卡的主因）。尖端对准 cursorX/Y。 */
    private static class CursorView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Rect dirty = new Rect();
        private boolean pressed = false;
        private int posX = 0, posY = 0, sizePx = 88;
        private int drawnX = -1, drawnY = -1, drawnSize = 0;
        CursorView(Context ctx) {
            super(ctx);
            fill.setStyle(Paint.Style.FILL);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }
        private void invalidateAt(int x, int y, int size) {
            int pad = Math.max(4, Math.round(size * 0.12f));
            dirty.set(x - pad, y - pad, x + size + pad, y + size + pad);
            invalidate(dirty);
        }
        /** 主线程调用：更新位置/大小，只脏旧、新两个小矩形。 */
        void setCursor(int x, int y, int size) {
            if (x == posX && y == posY && size == sizePx && drawnX >= 0) return;
            if (drawnX >= 0) invalidateAt(drawnX, drawnY, drawnSize);
            posX = x; posY = y; sizePx = size;
            invalidateAt(posX, posY, sizePx);
        }
        void setPressedFx(boolean p) {
            if (pressed == p) return;
            pressed = p;
            invalidateAt(posX, posY, sizePx);
        }
        @Override protected void onDraw(Canvas c) {
            float x = posX, y = posY, w = sizePx, h = sizePx;
            path.reset();
            // 箭头尖端在 (posX,posY)，与 cursorX/Y 坐标对准
            path.moveTo(x + 1, y + 1);
            path.lineTo(x + 1, y + h * 0.80f);
            path.lineTo(x + w * 0.24f, y + h * 0.60f);
            path.lineTo(x + w * 0.38f, y + h * 0.95f);
            path.lineTo(x + w * 0.55f, y + h * 0.87f);
            path.lineTo(x + w * 0.40f, y + h * 0.54f);
            path.lineTo(x + w * 0.66f, y + h * 0.54f);
            path.close();
            fill.setColor(pressed ? 0xFF60A5FA : 0xFFFFFFFF);
            stroke.setColor(0xFF000000);
            stroke.setStrokeWidth(Math.max(2f, w * 0.07f));
            c.drawPath(path, fill);
            c.drawPath(path, stroke);
            drawnX = posX; drawnY = posY; drawnSize = sizePx;
        }
    }

    private boolean canDrawOverlay() {
        try {
            if (Build.VERSION.SDK_INT >= 23) return Settings.canDrawOverlays(this);
        } catch (Throwable ignored) {
        }
        return true; // 旧系统安装即授权
    }

    /** root 自动授权悬浮窗（初始化与显示失败时各试一次），失败记日志。 */
    private void grantOverlayByRoot() {
        String pkg = getPackageName();
        String r = Root.exec("appops set " + pkg + " SYSTEM_ALERT_WINDOW allow"
                + "; appops set " + pkg + " android:system_alert_window allow"
                + "; cmd appops set " + pkg + " SYSTEM_ALERT_WINDOW allow", 10000);
        Logx.i("cursor", "overlay grant out=" + r + " canDraw=" + canDrawOverlay());
    }

    private int cursorSizePx() {
        // 缓存 5 秒：绘制每帧调用，不反复读 SharedPreferences/DisplayMetrics；
        // 设置页改大小最多 5 秒后（或下次 show 强制刷新）生效
        long now = System.currentTimeMillis();
        if (cursorSizeCache > 0 && now - cursorSizeAt < 5000) return cursorSizeCache;
        cursorSizeAt = now;
        float d = getResources().getDisplayMetrics().density;
        cursorSizeCache = Math.max(28, Math.round(Prefs.cursorDp(HttpService.this) * d));
        return cursorSizeCache;
    }

    private void cursorShow() {
        cursorWanted = true;
        mainHandler.post(new Runnable() {
            public void run() {
                try {
                    if (cursorView == null) {
                        cursorView = new CursorView(HttpService.this);
                        int type = Build.VERSION.SDK_INT >= 26
                                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                                : WindowManager.LayoutParams.TYPE_SYSTEM_ALERT;
                        // 全屏透明层只建一次；之后移动只脏区重绘，不再 relayout
                        cursorLp = new WindowManager.LayoutParams(
                                WindowManager.LayoutParams.MATCH_PARENT,
                                WindowManager.LayoutParams.MATCH_PARENT, type,
                                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                                PixelFormat.TRANSLUCENT);
                        cursorLp.gravity = Gravity.TOP | Gravity.LEFT;
                        cursorLp.x = 0;
                        cursorLp.y = 0;
                        cursorWm = (WindowManager) getSystemService(WINDOW_SERVICE);
                        cursorWm.addView(cursorView, cursorLp);
                        Logx.i("cursor", "overlay fullscreen added type=" + type);
                    }
                    // 设置页改了光标大小时同步绘制尺寸（不改窗口布局）
                    cursorSizeAt = 0;
                    cursorView.setCursor(Math.max(0, cursorX), Math.max(0, cursorY),
                            cursorSizePx());
                    if (cursorView.getVisibility() != View.VISIBLE)
                        cursorView.setVisibility(View.VISIBLE);
                    resetCursorIdle();
                } catch (Throwable t) {
                    Logx.i("cursor", "overlay show failed: " + t
                            + " canDraw=" + canDrawOverlay());
                    cursorView = null;
                    if (!cursorGrantTried && Root.available()) {
                        cursorGrantTried = true;
                        new Thread(new Runnable() {
                            public void run() {
                                grantOverlayByRoot();
                                if (cursorWanted) cursorShow();
                            }
                        }).start();
                    }
                }
            }
        });
    }

    private void cursorHide() {
        cursorWanted = false;
        mainHandler.post(new Runnable() {
            public void run() {
                mainHandler.removeCallbacks(cursorIdleHide);
                if (cursorView != null) cursorView.setVisibility(View.GONE);
            }
        });
    }

    /** move/drag 后同步光标位置（不跑 root 命令）。
     *  坐标已在调用方立即更新；绘制合并到下一帧 VSYNC（Choreographer，
     *  不可用时 8ms Handler 兜底），一帧内多次移动只画最新坐标，
     *  且只 invalidate 旧/新脏区，不做 WindowManager relayout。 */
    private void cursorMoved() {
        if (!cursorWanted) return;
        if (!cursorMovePending.compareAndSet(false, true)) return;
        boolean posted = false;
        try {
            if (choreographer != null) {
                choreographer.postFrameCallback(cursorFrame);
                posted = true;
            }
        } catch (Throwable ignored) {
        }
        if (!posted) mainHandler.postDelayed(cursorDraw, 8);
    }

    private void cursorPulse() {
        if (!cursorWanted) return;
        cursorMoved();
        mainHandler.post(new Runnable() {
            public void run() {
                if (cursorView == null) return;
                cursorView.setPressedFx(true);
                mainHandler.postDelayed(new Runnable() {
                    public void run() {
                        if (cursorView != null) cursorView.setPressedFx(false);
                    }
                }, 180);
            }
        });
    }

    private void resetCursorIdle() {
        mainHandler.removeCallbacks(cursorIdleHide);
        mainHandler.postDelayed(cursorIdleHide, CURSOR_IDLE_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        loadDevices();
        try {
            Notification.Builder b = new Notification.Builder(this)
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle("超级遥控运行中")
                    .setContentText("手机打开 http://" + Net.ip(this) + ":" + PORT + "/")
                    .setOngoing(true);
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    getSystemService(Context.NOTIFICATION_SERVICE);
            nm.notify(2, b.build());
        } catch (Throwable ignored) {
        }
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mibox-super");
                wakeLock.acquire();
            }
        } catch (Throwable ignored) {
        }
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                    getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wifiLock == null) {
                wifiLock = wm.createWifiLock(
                        android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "mibox-super-wifi");
                wifiLock.acquire();
            }
        } catch (Throwable ignored) {
        }
        GuardService.start(this);
        startServer();
        scheduleKeepAlive();
        setupAsync();
        if (intent != null && intent.getBooleanExtra("popup", false)) {
            // 设置页「开机弹窗」开关：关则开机不弹（升级覆盖仍弹一次确认）
            if (intent.getBooleanExtra("boot", false) && !Prefs.bootPopup(this)) {
                Logx.i("boot", "popup skipped by setting");
            } else {
                popupAsync();
            }
        }
        return START_STICKY;
    }

    private volatile boolean popupRunning = false;

    /** 开机/升级后弹连接页。放在服务进程里延迟执行（BroadcastReceiver
     *  的线程在 onReceive 返回后可能被系统回收，1.1 弹窗没出来疑似此因）。
     *  先等 root 探测完，用 root am start 拉起（绕过后台启动限制），
     *  没 root 再普通 startActivity。 */
    private void popupAsync() {
        if (popupRunning) return;
        popupRunning = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    Thread.sleep(5000);
                    long deadline = System.currentTimeMillis() + 20000;
                    while (!Root.probed() && System.currentTimeMillis() < deadline) {
                        Thread.sleep(500);
                    }
                    boolean shown = false;
                    if (Root.available()) {
                        String r = Root.exec("am start -n " + getPackageName()
                                + "/com.mibox.remote.sup.MainActivity", 8000);
                        shown = r != null && r.indexOf("Error") < 0;
                        Logx.i("boot", "popup via root am start: " + shown);
                    }
                    if (!shown) {
                        Intent i = new Intent(HttpService.this, MainActivity.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                        Logx.i("boot", "popup via startActivity");
                    }
                } catch (Throwable t) {
                    Logx.i("boot", "popup failed: " + t);
                } finally {
                    popupRunning = false;
                }
            }
        }).start();
    }

    private void scheduleKeepAlive() {
        try {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            Intent i = new Intent(this, KeepAlive.class);
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, i, 0);
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + 180000L, 180000L, pi);
        } catch (Throwable ignored) {
        }
    }

    private volatile boolean setupDone = false;
    private volatile boolean setupRunning = false;

    /** 启动初始化顺序：先获取 root 权限（桥 -> su 授权），拿到后立刻自动
     *  激活设备管理器，再注入输入法/无障碍、顶掉普通版。
     *  没拿到 root 不标记完成，下次启动服务时重试，不等用户手动点。 */
    private void setupAsync() {
        if (setupDone || setupRunning) return;
        setupRunning = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    // 1) 先获取权限
                    Logx.i("setup", "step1 acquire root");
                    if (!Root.probed() || !Root.available()) Root.probe();
                    if (!Root.available()) {
                        Logx.i("setup", "no root, locked; will retry on next start");
                        return;
                    }
                    Logx.i("setup", "step1 root ok via " + Root.source);
                    // 2) 自动激活设备管理器（防卸载），被取消时 AdminReceiver 自愈
                    Logx.i("setup", "step2 auto-activate device admin");
                    boolean admin = AdminReceiver.activateByRoot(HttpService.this);
                    Logx.i("setup", "step2 device admin active=" + admin);
                    String pkg = getPackageName();
                    // 3) 注入默认输入法
                    String ime = pkg + "/" + RemoteIme.class.getName();
                    Root.exec("ime enable " + ime, 8000);
                    Root.exec("ime set " + ime, 8000);
                    // 自动开无障碍
                    String a11y = pkg + "/" + KeyService.class.getName();
                    Root.exec("settings put secure enabled_accessibility_services " + a11y, 8000);
                    Root.exec("settings put secure accessibility_enabled 1", 8000);
                    // 保 ADB
                    Root.exec("settings put global adb_enabled 1", 8000);
                    // 自动授权悬浮窗（鼠标模式电视光标）
                    grantOverlayByRoot();
                    // 顶掉普通版
                    try {
                        getPackageManager().getPackageInfo(NORMAL_PKG, 0);
                        Logx.i("setup", "normal version found, uninstall it");
                        Root.exec("pm uninstall " + NORMAL_PKG, 60000);
                    } catch (Throwable ignored) {
                        // 普通版不存在，正常
                    }
                    setupDone = true;
                    Logx.i("setup", "setup done, root=" + Root.source);
                } catch (Throwable t) {
                    Logx.i("setup", "err " + t);
                } finally {
                    setupRunning = false;
                }
            }
        }).start();
    }

    private synchronized void startServer() {
        if (running) return;
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new java.net.InetSocketAddress(PORT));
        } catch (Throwable t) {
            Logx.i("svc", "bind err " + t);
            stopSelf();
            return;
        }
        running = true;
        Logx.i("svc", "listening 0.0.0.0:" + PORT);
        Thread t = new Thread(new Runnable() {
            public void run() {
                while (running) {
                    try {
                        final Socket c = server.accept();
                        if (!connSem.tryAcquire()) {
                            try { c.close(); } catch (Throwable ignored) {
                            }
                            continue;
                        }
                        c.setTcpNoDelay(true);
                        Thread th = new Thread(new Runnable() {
                            public void run() {
                                try {
                                    handle(c);
                                } catch (Throwable ignored) {
                                } finally {
                                    connSem.release();
                                    try { c.close(); } catch (Throwable ignored) {
                                    }
                                }
                            }
                        });
                        th.setDaemon(true);
                        th.start();
                    } catch (Throwable ignored) {
                        if (!running) break;
                    }
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    // ---------- HTTP ----------
    private void handle(Socket s) throws Exception {
        // 连接复用（keep-alive）：鼠标 move 高频上报不反复建连；
        // 空闲连接 4 秒超时释放，避免占满连接数。上传后主动断开。
        InputStream raw = s.getInputStream();
        boolean first = true;
        while (running) {
            s.setSoTimeout(first ? 30000 : 4000);
            String line = readLineRaw(raw);
            if (line == null) return;
            String[] parts = line.split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String uri = parts[1];
            Map<String, String> headers = new HashMap<String, String>();
            String h;
            while ((h = readLineRaw(raw)) != null && h.length() > 0) {
                int i = h.indexOf(':');
                if (i > 0) {
                    headers.put(h.substring(0, i).trim().toLowerCase(),
                            h.substring(i + 1).trim());
                }
            }
            String path = uri;
            String query = "";
            int qi = uri.indexOf('?');
            if (qi >= 0) {
                path = uri.substring(0, qi);
                query = uri.substring(qi + 1);
            }
            if ("/ws".equals(path)) {
                handleWebSocket(s, raw, query, headers);
                return;
            }
            String conn = headers.get("connection");
            boolean keep = conn == null || conn.toLowerCase().indexOf("close") < 0;
            if ("/upload".equals(path)) keep = false;
            keepAliveReq.set(Boolean.valueOf(keep));
            route(s, raw, method, path, query, headers);
            first = false;
            if (!keep) return;
        }
    }

    private void route(Socket s, InputStream raw, String method, String path,
                       String query, Map<String, String> headers) throws Exception {
        if ("/".equals(path) || "/index.html".equals(path)) {
            resp(s, "200 OK", "text/html; charset=utf-8", page());
            return;
        }
        // 探活/识别接口：普通版手机客户端（安卓壳/鸿蒙壳）扫描同网段时
        // 请求 GET /status，鸿蒙端要求返回 200 才算扫到。免设备校验，
        // 只回标识信息，不回 root/设备等敏感状态。
        if ("/status".equals(path)) {
            resp(s, "200 OK", "text/plain; charset=utf-8",
                    "app=mobileremote\n"
                            + "name=超级遥控\n"
                            + "mode=super\n"
                            + "ip=" + Net.ip(this) + "\n"
                            + "port=" + PORT + "\n");
            return;
        }
        if ("/reg".equals(path)) {
            boolean ok = register(q(query, "u"));
            resp(s, ok ? "200 OK" : "403 Forbidden", "text/plain; charset=utf-8",
                    ok ? "ok" : "denied");
            return;
        }
        // 以下全部要设备校验
        if (!allowed(q(query, "u"))) {
            resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
            return;
        }
        if ("/mode".equals(path)) {
            DisplayMetrics dm = new DisplayMetrics();
            try {
                WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
                wm.getDefaultDisplay().getRealMetrics(dm);
            } catch (Throwable ignored) {
            }
            String body = "mode=super\n"
                    + "root=" + Root.source + "\n"
                    + "probed=" + (Root.probed() ? "1" : "0") + "\n"
                    + "admin=" + (AdminReceiver.isActive(this) ? "1" : "0") + "\n"
                    + "a11y=" + (KeyService.get() != null ? "1" : "0") + "\n"
                    + "ime=" + (RemoteIme.get() != null ? "1" : "0") + "\n"
                    + "w=" + dm.widthPixels + "\n"
                    + "h=" + dm.heightPixels + "\n"
                    + "devices=" + deviceCount() + "\n"
                    + "mouseBase=" + Prefs.mouseBase(this) + "\n"
                    + "mouseBoost=" + Prefs.mouseBoost(this) + "\n"
                    + "mouseSpeed=" + Prefs.mouseSpeed(this) + "\n"
                    + "cursorSize=" + Prefs.cursorSize(this) + "\n";
            resp(s, "200 OK", "text/plain; charset=utf-8", body);
            return;
        }
        if ("/wallpaper".equals(path)) {
            serveWallpaper(s);
            return;
        }
        if ("/reprobe".equals(path)) {
            setupDone = false;
            setupAsync();
            resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
            return;
        }
        if ("/tvsettings".equals(path)) {
            // 备用入口：OEM 输入法设置进不去时，手机网页直接拉起电视设置页
            boolean ok = false;
            if (Root.available()) {
                String r = Root.exec("am start -n " + getPackageName()
                        + "/com.mibox.remote.sup.SettingsActivity", 8000);
                ok = r != null && r.indexOf("Error") < 0;
                Logx.i("settings", "tvsettings via root ok=" + ok);
            }
            if (!ok) {
                try {
                    Intent it = new Intent(this, SettingsActivity.class);
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(it);
                    ok = true;
                } catch (Throwable e) {
                    Logx.i("settings", "tvsettings start failed: " + e);
                }
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok" : "err");
            return;
        }
        // 没 root：超级遥控锁定，除 mode/reprobe 外全部拒绝
        if (!Root.available()) {
            resp(s, "423 Locked", "text/plain; charset=utf-8",
                    "locked: 超级遥控未获得 root，请在电视上授权后重试");
            return;
        }

        if ("/k".equals(path)) {
            int code = keyCode(q(query, "v"));
            boolean ok = code > 0 && Root.key(code);
            resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok" : "err");
        } else if ("/swipe".equals(path)) {
            int x1 = clampInt(q(query, "x1"), 0, 10000);
            int y1 = clampInt(q(query, "y1"), 0, 10000);
            int x2 = clampInt(q(query, "x2"), 0, 10000);
            int y2 = clampInt(q(query, "y2"), 0, 10000);
            int t = clampInt(q(query, "t"), 50, 3000);
            if (t <= 0) t = 300;
            boolean ok = Root.swipe(x1, y1, x2, y2, t);
            resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok" : "err");
        } else if ("/tap".equals(path)) {
            int x = clampInt(q(query, "x"), 0, 10000);
            int y = clampInt(q(query, "y"), 0, 10000);
            boolean lng = "1".equals(q(query, "long"));
            boolean ok = lng ? Root.swipe(x, y, x, y, 650) : Root.tap(x, y);
            resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok" : "err");
        } else if ("/t".equals(path)) {
            String text = q(query, "text");
            boolean ok = false;
            RemoteIme ime = RemoteIme.get();
            if (ime != null && text != null) ok = ime.pushText(text);
            if (!ok && text != null && isAscii(text)) ok = Root.textAscii(text);
            if (!ok) {
                KeyService k = KeyService.get();
                if (k != null && text != null) ok = k.setText(text);
            }
            // 发送+搜索：送字后自动按确定/搜索（输入法回车优先，其次 KEYCODE_ENTER）
            if (ok && "1".equals(q(query, "search"))) {
                try { Thread.sleep(350); } catch (Throwable ignored) { }
                boolean sent = false;
                if (ime != null) sent = ime.pushEnter();
                if (!sent) sent = Root.key(66);
                Logx.i("ime", "send+search enter=" + sent);
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok" : "err");
        } else if ("/ime".equals(path)) {
            String a = q(query, "a");
            RemoteIme ime = RemoteIme.get();
            boolean ok = false;
            if (ime != null) {
                if ("del".equals(a)) ok = ime.pushDel();
                else if ("enter".equals(a)) ok = ime.pushEnter();
            }
            if (!ok && "del".equals(a)) ok = Root.key(67);
            if (!ok && "enter".equals(a)) ok = Root.key(66);
            resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok" : "err");
        } else if ("/cursor".equals(path)) {
            // HTTP 兜底通道（WS 不可用时）；逻辑与 WS 共用 cursorAction
            String a = q(query, "a");
            int dx = clampInt(q(query, "dx"), -4000, 4000);
            int dy = clampInt(q(query, "dy"), -4000, 4000);
            boolean ok = cursorAction(a, dx, dy);
            if ("move".equals(a) || "hide".equals(a) || a == null) {
                resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok" : "err");
                return;
            }
            resp(s, "200 OK", "text/plain; charset=utf-8",
                    (ok ? "ok" : "err") + "\nx=" + cursorX + "\ny=" + cursorY + "\n");
        } else if ("/vol".equals(path)) {
            String d = q(query, "d");
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            try {
                if ("up".equals(d)) am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_RAISE, 0);
                else if ("down".equals(d)) am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_LOWER, 0);
                else if ("mute".equals(d)) {
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    am.setStreamVolume(AudioManager.STREAM_MUSIC,
                            cur == 0 ? am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 3 : 0, 0);
                }
            } catch (Throwable ignored) {
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
        } else if ("/app".equals(path)) {
            String p = q(query, "p");
            boolean ok = false;
            if (p != null && PKG_OK.matcher(p).matches()) {
                try {
                    Intent i = getPackageManager().getLaunchIntentForPackage(p);
                    if (i != null) {
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                        ok = true;
                    }
                } catch (Throwable ignored) {
                }
                if (!ok) {
                    String r = Root.exec("monkey -p " + p
                            + " -c android.intent.category.LAUNCHER 1", 8000);
                    ok = r != null;
                }
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok" : "err");
        } else if ("/apps".equals(path)) {
            StringBuilder sb = new StringBuilder();
            try {
                PackageManager pm = getPackageManager();
                List<ApplicationInfo> apps = pm.getInstalledApplications(0);
                for (int i = 0; i < apps.size(); i++) {
                    ApplicationInfo ai = apps.get(i);
                    if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue;
                    CharSequence label = pm.getApplicationLabel(ai);
                    sb.append(ai.packageName).append('|')
                            .append(label == null ? ai.packageName : label).append('\n');
                }
            } catch (Throwable ignored) {
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", sb.toString());
        } else if ("/apks".equals(path)) {
            StringBuilder sb = new StringBuilder();
            File dir = downloadDir();
            File[] fs = dir.listFiles();
            if (fs != null) {
                for (int i = 0; i < fs.length; i++) {
                    if (fs[i].isFile()
                            && fs[i].getName().toLowerCase().endsWith(".apk")) {
                        sb.append(fs[i].getName()).append('|')
                                .append(fs[i].length()).append('\n');
                    }
                }
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", sb.toString());
        } else if ("/install".equals(path)) {
            String sn = safeName(q(query, "f"));
            File apk = sn == null ? null : new File(downloadDir(), sn);
            if (apk == null || !apk.exists() || !sn.toLowerCase().endsWith(".apk")) {
                resp(s, "200 OK", "text/plain; charset=utf-8", "err:文件不存在");
                return;
            }
            long apkSize = apk.length();
            int curVc = -1;
            try {
                curVc = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
            } catch (Throwable ignored) {
            }
            Logx.i("pm", "install start " + sn + " size=" + apkSize
                    + " path=" + apk.getAbsolutePath()
                    + " installedSelfVc=" + curVc);
            // -d 允许降级覆盖；Download 路径可能因权限/SELinux 被拒，
            // 失败自动拷到 /data/local/tmp 再装一次
            String r = Root.exec("pm install -r -d '" + apk.getAbsolutePath() + "'", 180000);
            boolean ok = r != null && r.indexOf("Success") >= 0;
            Logx.i("pm", "install try1 " + sn + " size=" + apkSize + " -> " + ok
                    + " out=[" + r + "] err=[" + Root.lastError + "]");
            if (!ok) {
                String tmp = "/data/local/tmp/super-remote-install.apk";
                String cp = Root.exec("cp '" + apk.getAbsolutePath() + "' " + tmp
                        + " && chmod 644 " + tmp + " && ls -l " + tmp, 30000);
                Logx.i("pm", "install copy to tmp out=[" + cp + "] err=["
                        + Root.lastError + "]");
                r = Root.exec("pm install -r -d " + tmp, 180000);
                ok = r != null && r.indexOf("Success") >= 0;
                Logx.i("pm", "install try2(tmp) " + sn + " size=" + apkSize
                        + " -> " + ok + " out=[" + r + "] err=["
                        + Root.lastError + "]");
            }
            // 安装成功自动删除安装包，失败保留
            boolean deleted = ok && deleteDownloadApk(apk);
            Logx.i("pm", "install " + sn + " size=" + apkSize + " -> " + ok
                    + " deleted=" + deleted);
            resp(s, "200 OK", "text/plain; charset=utf-8",
                    ok ? (deleted ? "ok:deleted" : "ok:kept") : "err:" + trimOut(r));
        } else if ("/delapk".equals(path)) {
            // 删除 Download 里的安装包：已过 allowed() 设备校验，
            // 文件名白名单过滤 + 规范路径校验，只允许删 Download 内 .apk
            String sn = safeName(q(query, "f"));
            File apk = sn == null ? null : new File(downloadDir(), sn);
            if (apk == null || !apk.exists() || !sn.toLowerCase().endsWith(".apk")) {
                resp(s, "200 OK", "text/plain; charset=utf-8", "err:文件不存在");
                return;
            }
            boolean ok = deleteDownloadApk(apk);
            Logx.i("pm", "delapk " + sn + " -> " + ok);
            resp(s, "200 OK", "text/plain; charset=utf-8",
                    ok ? "ok" : "err:删除失败");
        } else if ("/uninstall".equals(path)) {
            String p = q(query, "p");
            if (p == null || !PKG_OK.matcher(p).matches()
                    || p.equals(getPackageName())) {
                resp(s, "200 OK", "text/plain; charset=utf-8", "err:包名不合法");
                return;
            }
            String r = Root.exec("pm uninstall " + p, 120000);
            boolean ok = r != null && r.indexOf("Success") >= 0;
            resp(s, "200 OK", "text/plain; charset=utf-8",
                    ok ? "ok" : "err:" + trimOut(r));
        } else if ("/force".equals(path)) {
            String p = q(query, "p");
            if (p == null || !PKG_OK.matcher(p).matches()) {
                resp(s, "200 OK", "text/plain; charset=utf-8", "err:包名不合法");
                return;
            }
            Root.exec("am force-stop " + p, 8000);
            resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
        } else if ("/clearcache".equals(path)) {
            String p = q(query, "p");
            if (p == null || !PKG_OK.matcher(p).matches()) {
                resp(s, "200 OK", "text/plain; charset=utf-8", "err:包名不合法");
                return;
            }
            // 新系统支持 --cache-only，老系统退回清数据前先报错提示
            String r = Root.exec("pm clear --cache-only " + p, 30000);
            boolean ok = r != null && r.indexOf("Success") >= 0;
            resp(s, "200 OK", "text/plain; charset=utf-8",
                    ok ? "ok" : "err:本机系统不支持只清缓存，可用清数据");
        } else if ("/cleardata".equals(path)) {
            String p = q(query, "p");
            if (p == null || !PKG_OK.matcher(p).matches()
                    || p.equals(getPackageName())) {
                resp(s, "200 OK", "text/plain; charset=utf-8", "err:包名不合法");
                return;
            }
            String r = Root.exec("pm clear " + p, 30000);
            boolean ok = r != null && r.indexOf("Success") >= 0;
            resp(s, "200 OK", "text/plain; charset=utf-8",
                    ok ? "ok" : "err:" + trimOut(r));
        } else if ("/upload".equals(path) && "POST".equals(method)) {
            doUpload(s, raw, headers, query);
        } else if ("/grab".equals(path)) {
            KeyService k = KeyService.get();
            StringBuilder sb = new StringBuilder();
            if (k != null) {
                sb.append("pkg=").append(k.topPackage()).append('\n');
                List<String> texts = k.allTexts(120);
                for (int i = 0; i < texts.size(); i++) {
                    sb.append(texts.get(i)).append('\n');
                }
            } else {
                sb.append("err:无障碍未开启\n");
            }
            resp(s, "200 OK", "text/plain; charset=utf-8", sb.toString());
        } else if ("/clicktext".equals(path)) {
            KeyService k = KeyService.get();
            boolean ok = k != null && k.clickText(q(query, "t"));
            resp(s, "200 OK", "text/plain; charset=utf-8", ok ? "ok" : "err");
        } else if ("/log".equals(path)) {
            resp(s, "200 OK", "text/plain; charset=utf-8", Logx.tail(30000));
        } else if ("/reboot".equals(path)) {
            resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
            new Thread(new Runnable() {
                public void run() {
                    try { Thread.sleep(500); } catch (Throwable ignored) {
                    }
                    Root.power(true);
                }
            }).start();
        } else if ("/shutdown".equals(path)) {
            resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
            new Thread(new Runnable() {
                public void run() {
                    try { Thread.sleep(500); } catch (Throwable ignored) {
                    }
                    Root.power(false);
                }
            }).start();
        } else if ("/reprobe".equals(path)) {
            setupDone = false;
            setupAsync();
            resp(s, "200 OK", "text/plain; charset=utf-8", "ok");
        } else {
            resp(s, "404 Not Found", "text/plain; charset=utf-8", "not found");
        }
    }


    // ---------- 鼠标动作（HTTP /cursor 与 WebSocket 共用） ----------
    private void refreshScreen() {
        long now = System.currentTimeMillis();
        // 60 秒才重查：getRealMetrics 是 WM IPC，原 5 秒一次正好在长滑
        // 中途周期性卡一下；分辨率基本不变，show 时也会走到这里
        if (now - screenAt < 60000 && cursorX >= 0) return;
        screenAt = now;
        try {
            DisplayMetrics dm = new DisplayMetrics();
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            wm.getDefaultDisplay().getRealMetrics(dm);
            if (dm.widthPixels > 0) screenW = dm.widthPixels;
            if (dm.heightPixels > 0) screenH = dm.heightPixels;
        } catch (Throwable ignored) {
        }
        if (cursorX < 0 || cursorY < 0) { cursorX = screenW / 2; cursorY = screenH / 2; }
    }

    /** a: show/hide/move/click/dbl/long/drag。move 不跑 root、不记日志。 */
    private boolean cursorAction(String a, int dx, int dy) {
        if ("hide".equals(a)) { cursorHide(); return true; }
        // move 高频路径只更新坐标：已初始化就不查屏幕尺寸、不做任何 IO
        if (!"move".equals(a) || cursorX < 0 || cursorY < 0) refreshScreen();
        dx = Math.max(-4000, Math.min(4000, dx));
        dy = Math.max(-4000, Math.min(4000, dy));
        if ("show".equals(a)) {
            cursorShow();
            return true;
        } else if ("move".equals(a) || a == null) {
            cursorX = Math.max(0, Math.min(screenW - 1, cursorX + dx));
            cursorY = Math.max(0, Math.min(screenH - 1, cursorY + dy));
            cursorMoved();
            return true;
        } else if ("click".equals(a)) {
            cursorPulse();
            return Root.tap(cursorX, cursorY);
        } else if ("dbl".equals(a)) {
            cursorPulse();
            boolean ok = Root.tap(cursorX, cursorY);
            try { Thread.sleep(120); } catch (Throwable ignored) { }
            return Root.tap(cursorX, cursorY) && ok;
        } else if ("long".equals(a)) {
            cursorPulse();
            return Root.swipe(cursorX, cursorY, cursorX, cursorY, 650);
        } else if ("drag".equals(a)) {
            int x1 = cursorX, y1 = cursorY;
            int x2 = Math.max(0, Math.min(screenW - 1, cursorX + dx));
            int y2 = Math.max(0, Math.min(screenH - 1, cursorY + dy));
            cursorX = x2; cursorY = y2;
            cursorPulse();
            return Root.swipe(x1, y1, x2, y2, 450);
        }
        return false;
    }

    // ---------- WebSocket 鼠标通道（同 8080 端口，RFC6455 最小实现） ----------
    // 消息（文本）：m,dx,dy 移动 / c 点击 / d 双击 / l 长按 /
    //               g,dx,dy 拖动 / s show / h hide。长连接保序、无逐帧 HTTP 开销。
    private void handleWebSocket(Socket s, InputStream raw, String query,
                                 Map<String, String> headers) throws Exception {
        if (!allowed(q(query, "u"))) {
            resp(s, "403 Forbidden", "text/plain; charset=utf-8", "denied");
            return;
        }
        String key = headers.get("sec-websocket-key");
        String upgrade = headers.get("upgrade");
        if (key == null || upgrade == null
                || upgrade.toLowerCase().indexOf("websocket") < 0) {
            resp(s, "400 Bad Request", "text/plain; charset=utf-8", "bad ws");
            return;
        }
        if (!Root.available()) {
            resp(s, "423 Locked", "text/plain; charset=utf-8", "locked");
            return;
        }
        String accept = Base64.encodeToString(MessageDigest.getInstance("SHA-1")
                .digest((key.trim() + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
                        .getBytes("ISO-8859-1")), Base64.NO_WRAP);
        OutputStream out = s.getOutputStream();
        String head = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
        out.write(head.getBytes("ISO-8859-1"));
        out.flush();
        Logx.i("ws", "mouse ws connected");
        StringBuilder frag = null;
        try {
            while (running) {
                // 帧首字节带超时：空闲 30s 发 ping 保活（不在帧中间超时）
                s.setSoTimeout(30000);
                int b0;
                try {
                    b0 = raw.read();
                } catch (java.net.SocketTimeoutException te) {
                    wsSend(out, 0x9, new byte[0]);
                    continue;
                }
                if (b0 < 0) break;
                s.setSoTimeout(10000);
                int b1 = raw.read();
                if (b1 < 0) break;
                boolean fin = (b0 & 0x80) != 0;
                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7F;
                if (len == 126) {
                    len = (readByte(raw) << 8) | readByte(raw);
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | readByte(raw);
                }
                if (len < 0 || len > 65536) break;
                byte[] mask = new byte[4];
                if (masked) readFully(raw, mask, 4);
                byte[] payload = new byte[(int) len];
                readFully(raw, payload, (int) len);
                if (masked) {
                    for (int i = 0; i < payload.length; i++)
                        payload[i] = (byte) (payload[i] ^ mask[i % 4]);
                }
                if (opcode == 0x8) {           // close
                    try { wsSend(out, 0x8, new byte[0]); } catch (Throwable ignored) { }
                    break;
                } else if (opcode == 0x9) {    // ping -> pong
                    wsSend(out, 0xA, payload);
                } else if (opcode == 0xA) {    // pong，忽略
                } else if (opcode == 0x1 || opcode == 0x0) {  // text / 续帧
                    String text = new String(payload, "UTF-8");
                    if (!fin) {
                        if (frag == null) frag = new StringBuilder();
                        frag.append(text);
                        continue;
                    }
                    if (frag != null) {
                        text = frag.append(text).toString();
                        frag = null;
                    }
                    onWsMessage(text);
                }
                // binary 等其它帧忽略
            }
        } catch (Throwable t) {
            Logx.i("ws", "mouse ws closed: " + t);
        }
        Logx.i("ws", "mouse ws disconnected");
    }

    private void onWsMessage(String msg) {
        if (msg == null || msg.length() == 0) return;
        if (msg.startsWith("log,")) {
            String clean = msg.substring(4).replaceAll("[^A-Za-z0-9 =._-]", "");
            if (clean.length() > 120) clean = clean.substring(0, 120);
            Logx.i("mouse", clean);
            return;
        }
        char c = msg.charAt(0);
        if (c == 'm' || c == 'g') {
            // 手工解析 m,dx,dy，避免每帧 split 正则分配；WS 线程只更新坐标
            int dx = 0, dy = 0;
            int i1 = msg.indexOf(',');
            int i2 = i1 < 0 ? -1 : msg.indexOf(',', i1 + 1);
            if (i1 >= 0 && i2 > i1) {
                dx = clampInt(msg.substring(i1 + 1, i2), -4000, 4000);
                dy = clampInt(msg.substring(i2 + 1), -4000, 4000);
            }
            cursorAction(c == 'm' ? "move" : "drag", dx, dy);
        } else if (c == 'c') {
            cursorAction("click", 0, 0);
        } else if (c == 'd') {
            cursorAction("dbl", 0, 0);
        } else if (c == 'l') {
            cursorAction("long", 0, 0);
        } else if (c == 's') {
            cursorAction("show", 0, 0);
        } else if (c == 'h') {
            cursorAction("hide", 0, 0);
        }
    }

    private void wsSend(OutputStream out, int opcode, byte[] payload) throws Exception {
        synchronized (out) {
            out.write(0x80 | opcode);
            if (payload.length < 126) {
                out.write(payload.length);
            } else if (payload.length <= 65535) {
                out.write(126);
                out.write((payload.length >> 8) & 0xFF);
                out.write(payload.length & 0xFF);
            } else {
                out.write(127);
                for (int i = 7; i >= 0; i--)
                    out.write((int) ((payload.length >> (8 * i)) & 0xFF));
            }
            out.write(payload);
            out.flush();
        }
    }

    private static int readByte(InputStream in) throws Exception {
        int b = in.read();
        if (b < 0) throw new java.io.EOFException();
        return b;
    }

    private static void readFully(InputStream in, byte[] buf, int len) throws Exception {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) throw new java.io.EOFException();
            off += n;
        }
    }

    /** 逐字节读一行（不预读缓冲，避免吞掉 WS 帧/上传体）。 */
    private static String readLineRaw(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int b;
        boolean any = false;
        while ((b = in.read()) >= 0) {
            any = true;
            if (b == '\n') break;
            if (b != '\r') bos.write(b);
            if (bos.size() > 16384) break;
        }
        if (!any) return null;
        return new String(bos.toByteArray(), "ISO-8859-1");
    }

    /** 电视桌面壁纸：root 读常见壁纸路径，拷到 Download 临时文件再回给网页做背景。
     *  已走设备校验；读不到回 404，网页回退深海蓝渐变。 */
    private void serveWallpaper(Socket s) throws Exception {
        String[] paths = {
                "/data/system/users/0/wallpaper",
                "/data/system/users/0/wallpaper_orig",
                "/data/system/wallpaper",
                "/data/system/users/10/wallpaper"
        };
        File tmp = new File(downloadDir(), ".super-wallpaper");
        byte[] data = null;
        for (int i = 0; i < paths.length && data == null; i++) {
            // 先试直读（部分固件可读），不行用 root 拷贝
            data = readFileBytes(new File(paths[i]), 8 * 1024 * 1024);
            if (data == null && Root.available()) {
                Root.exec("cp '" + paths[i] + "' '" + tmp.getAbsolutePath()
                        + "' 2>/dev/null; chmod 644 '" + tmp.getAbsolutePath() + "'", 8000);
                data = readFileBytes(tmp, 8 * 1024 * 1024);
            }
        }
        if (data == null || data.length < 100) {
            resp(s, "404 Not Found", "text/plain; charset=utf-8", "no wallpaper");
            return;
        }
        String ctype = "image/jpeg";
        if (data.length > 4 && (data[0] & 0xFF) == 0x89 && data[1] == 'P') ctype = "image/png";
        else if (data.length > 4 && data[0] == 'R' && data[1] == 'I') ctype = "image/webp";
        OutputStream out = s.getOutputStream();
        String head = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + ctype + "\r\n"
                + "Content-Length: " + data.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: " + (Boolean.TRUE.equals(keepAliveReq.get())
                        ? "keep-alive" : "close") + "\r\n\r\n";
        out.write(head.getBytes("ISO-8859-1"));
        out.write(data);
        out.flush();
    }

    private static byte[] readFileBytes(File f, int max) {
        try {
            if (!f.exists() || !f.isFile() || f.length() < 100 || f.length() > max) return null;
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return bos.size() >= 100 ? bos.toByteArray() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private void doUpload(Socket s, InputStream raw, Map<String, String> headers,
                          String query) throws Exception {
        long total = 0;
        try {
            total = Long.parseLong(headers.get("content-length"));
        } catch (Throwable ignored) {
        }
        if (total <= 0 || total > MAX_UPLOAD) {
            resp(s, "413 Payload Too Large", "text/plain; charset=utf-8",
                    "err:文件太大或为空（上限 200MB）");
            return;
        }
        String ctype = headers.get("content-type");
        String boundary = null;
        if (ctype != null) {
            int i = ctype.indexOf("boundary=");
            if (i >= 0) boundary = ctype.substring(i + 9).trim();
        }
        if (headers.containsKey("expect")) {
            OutputStream eo = s.getOutputStream();
            eo.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes("ISO-8859-1"));
            eo.flush();
        }
        File dir = downloadDir();
        if (!dir.exists()) dir.mkdirs();

        ByteArrayOutputStream pre = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        long remain = total;
        int cut = -1;
        byte[] mark = new byte[]{13, 10, 13, 10};
        while (remain > 0 && pre.size() < 16384) {
            int n = raw.read(buf, 0, (int) Math.min(buf.length, remain));
            if (n <= 0) break;
            pre.write(buf, 0, n);
            remain -= n;
            cut = indexOf(pre.toByteArray(), mark);
            if (cut >= 0) {
                cut += 4;
                break;
            }
        }
        byte[] pb = pre.toByteArray();
        String partHead = new String(pb, 0,
                cut > 0 ? Math.min(cut, pb.length) : 0, "UTF-8");
        String name = parseName(partHead);
        String qn = safeName(q(query, "n"));
        if (qn != null) name = qn;
        if (name == null || name.length() == 0) {
            name = "upload-" + System.currentTimeMillis() + ".bin";
        }
        if (cut < 0) cut = 0;
        File out = new File(dir, name);
        FileOutputStream fo = new FileOutputStream(out);
        try {
            if (cut < pb.length) fo.write(pb, cut, pb.length - cut);
            while (remain > 0) {
                int n = raw.read(buf, 0, (int) Math.min(buf.length, remain));
                if (n <= 0) break;
                fo.write(buf, 0, n);
                remain -= n;
            }
            fo.flush();
        } finally {
            fo.close();
        }
        trimTail(out, boundary);
        Logx.i("up", "received " + name + " " + out.length());
        resp(s, "200 OK", "text/plain; charset=utf-8",
                "ok\n" + name + "\n" + out.length() + " bytes");
    }

    // ---------- 工具 ----------
    private File downloadDir() {
        return new File(Environment.getExternalStorageDirectory(), "Download");
    }

    private String page() {
        if (pageCache != null) return pageCache;
        try {
            InputStream in = getAssets().open("page.html");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            pageCache = new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            pageCache = "<html><body>page missing</body></html>";
        }
        return pageCache;
    }

    private void resp(Socket s, String status, String ctype, String body) throws Exception {
        byte[] b = body.getBytes("UTF-8");
        OutputStream out = s.getOutputStream();
        String head = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + ctype + "\r\n"
                + "Content-Length: " + b.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: " + (Boolean.TRUE.equals(keepAliveReq.get())
                        ? "keep-alive" : "close") + "\r\n\r\n";
        out.write(head.getBytes("ISO-8859-1"));
        out.write(b);
        out.flush();
    }

    static String q(String query, String key) {
        if (query == null) return null;
        String[] pairs = query.split("&");
        for (int i = 0; i < pairs.length; i++) {
            int eq = pairs[i].indexOf('=');
            if (eq > 0 && pairs[i].substring(0, eq).equals(key)) {
                try {
                    return URLDecoder.decode(pairs[i].substring(eq + 1), "UTF-8");
                } catch (Throwable t) {
                    return pairs[i].substring(eq + 1);
                }
            }
        }
        return null;
    }

    static int clampInt(String v, int min, int max) {
        try {
            int n = Integer.parseInt(v.trim());
            if (n < min) return min;
            if (n > max) return max;
            return n;
        } catch (Throwable t) {
            return min;
        }
    }

    static boolean isAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) return false;
        }
        return true;
    }

    /** 只删 Download 目录内的 .apk：规范路径校验防穿越，普通删除失败再用 root。 */
    private boolean deleteDownloadApk(File apk) {
        try {
            if (apk == null || !apk.getName().toLowerCase().endsWith(".apk")) return false;
            File dir = downloadDir().getCanonicalFile();
            File f = apk.getCanonicalFile();
            if (!dir.equals(f.getParentFile())) return false;
            if (f.delete() || !f.exists()) return true;
            // safeName 已剔除单引号，路径可安全单引号包裹
            Root.exec("rm -f '" + f.getAbsolutePath() + "'", 15000);
            return !f.exists();
        } catch (Throwable t) {
            return false;
        }
    }

    static String safeName(String n) {
        if (n == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length() && sb.length() < 100; i++) {
            char c = n.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?'
                    || c == '"' || c == '<' || c == '>' || c == '|'
                    || c == '\n' || c == '\r' || c == '\'') continue;
            sb.append(c);
        }
        String s = sb.toString().trim();
        if (s.length() == 0 || s.equals("..") || s.equals(".")) return null;
        return s;
    }

    private static String parseName(String partHead) {
        if (partHead == null) return null;
        int a = partHead.indexOf("filename=");
        if (a < 0) return null;
        int s = a + 9;
        String fn = null;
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
        if (fn == null) return null;
        try {
            if (fn.indexOf('%') >= 0) fn = URLDecoder.decode(fn, "UTF-8");
        } catch (Throwable ignored) {
        }
        return safeName(fn);
    }

    private static int indexOf(byte[] data, byte[] pat) {
        for (int i = 0; i + pat.length <= data.length; i++) {
            boolean ok = true;
            for (int j = 0; j < pat.length; j++) {
                if (data[i + j] != pat[j]) {
                    ok = false;
                    break;
                }
            }
            if (ok) return i;
        }
        return -1;
    }

    private void trimTail(File f, String boundary) {
        if (boundary == null) return;
        try {
            RandomAccessFile raf = new RandomAccessFile(f, "rw");
            long len = raf.length();
            if (len == 0) {
                raf.close();
                return;
            }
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

    private static String trimOut(String r) {
        if (r == null) return Root.lastError;
        String t = r.replaceAll("__exit=\\d+", "").trim().replace('\n', ' ');
        if (t.length() > 300) t = t.substring(t.length() - 300);
        return t;
    }

    static int keyCode(String v) {
        if (v == null) return -1;
        if ("up".equals(v)) return 19;
        if ("down".equals(v)) return 20;
        if ("left".equals(v)) return 21;
        if ("right".equals(v)) return 22;
        if ("ok".equals(v) || "center".equals(v)) return 23;
        if ("back".equals(v)) return 4;
        if ("home".equals(v)) return 3;
        if ("menu".equals(v)) return 82;
        if ("power".equals(v)) return 26;
        if ("volup".equals(v)) return 24;
        if ("voldown".equals(v)) return 25;
        if ("mute".equals(v)) return 164;
        if ("del".equals(v)) return 67;
        if ("enter".equals(v)) return 66;
        if ("search".equals(v)) return 84;
        try {
            int n = Integer.parseInt(v);
            return (n >= 0 && n <= 300) ? n : -1;
        } catch (Throwable t) {
            return -1;
        }
    }
}
