package com.mibox.remote.tv;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 开机后自动进入 MyDouyin 的「直播」标签。
 * 打开 App 用 startActivity；切标签先 uiautomator 抓一份界面结构，按文字「直播」拿到真实坐标再点，
 * 抓不到才退回固定坐标（1280×720 下约 474,39）。
 */
public class AutoLive {

    /** MyDouyin 电视版包名 */
    static final String PKG = "com.b860.tv2";

    /** 兜底坐标：顶部标签「直播」 */
    static final int TAB_X = 474;
    static final int TAB_Y = 39;

    /** 打开 App 后等多久再去点标签 */
    static final long OPEN_WAIT = 11000L;

    /** uiautomator 抓到的结构文件（根桥写，App 读） */
    static final String DUMP = "dump.xml";

    static volatile boolean busy = false;

    /** 开机触发：记下时间点再排程，进程被清掉也能由守护服务补跑 */
    public static void atBoot(final Context ctx, long delayMs) {
        try {
            ctx.getSharedPreferences("mr", Context.MODE_PRIVATE).edit()
                    .putLong("auto_boot_ts", System.currentTimeMillis())
                    .putBoolean("auto_boot_done", false).commit();
        } catch (Throwable ignored) {
        }
        new Handler(Looper.getMainLooper()).postDelayed(new BootStart(ctx), delayMs);
        Log.i("auto", "开机自动直播已排程 " + delayMs + "ms");
    }

    /** 守护服务每轮调用：开机 35 秒后到 4 分钟内还没跑过，就补一次 */
    public static void maybeBoot(Context ctx) {
        try {
            android.content.SharedPreferences sp =
                    ctx.getSharedPreferences("mr", Context.MODE_PRIVATE);
            long ts = sp.getLong("auto_boot_ts", 0);
            if (ts <= 0) return;
            if (sp.getBoolean("auto_boot_done", false)) return;
            if (busy) return;
            long dt = System.currentTimeMillis() - ts;
            if (dt < 35000L || dt > 240000L) return;
            sp.edit().putBoolean("auto_boot_done", true).commit();
            Log.i("auto", "守护补跑自动直播 dt=" + dt);
            start(ctx);
        } catch (Throwable ignored) {
        }
    }

    /** 网页/调试手动触发 */
    public static String now(Context ctx) {
        if (busy) return "busy";
        start(ctx);
        return "ok";
    }

    static class BootStart implements Runnable {
        private final Context ctx;

        BootStart(Context c) { ctx = c; }

        public void run() { start(ctx); }
    }

    static void start(Context ctx) {
        if (busy) return;
        busy = true;
        try {
            Thread t = new Thread(new Worker(ctx.getApplicationContext()));
            t.start();
        } catch (Throwable t) {
            busy = false;
        }
    }

    /** 整段流程在子线程里跑，不占主线程 */
    static class Worker implements Runnable {
        private final Context ctx;

        Worker(Context c) { ctx = c; }

        public void run() {
            try {
                if (ctx.getPackageManager().getLaunchIntentForPackage(PKG) == null) {
                    Log.i("auto", "没装 " + PKG + "，跳过开机自动直播");
                    return;
                }
                Root.exec("input keyevent 224", 6000);   // 亮屏
                Intent i = new Intent(Intent.ACTION_MAIN);
                i.addCategory(Intent.CATEGORY_LAUNCHER);
                i.setClassName(PKG, PKG + ".MainActivity");
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                ctx.startActivity(i);
                Log.i("auto", "打开 MyDouyin " + SystemClock.elapsedRealtime());

                Thread.sleep(OPEN_WAIT);

                long[] xy = findTab();
                if (xy != null) {
                    String out = Root.exec("input tap " + xy[0] + " " + xy[1], 8000);
                    Log.i("auto", "点直播标签(" + xy[0] + "," + xy[1] + ") -> "
                            + (out == null ? Root.lastError : out.trim()));
                } else {
                    String out = Root.exec("input tap " + TAB_X + " " + TAB_Y, 8000);
                    Log.i("auto", "结构没抓到，按兜底坐标点 -> "
                            + (out == null ? Root.lastError : out.trim()));
                }
                Thread.sleep(1500);
                Log.i("auto", "自动直播流程结束");
            } catch (Throwable t) {
                Log.i("auto", "失败 " + t);
            } finally {
                busy = false;
                try {
                    ctx.getSharedPreferences("mr", Context.MODE_PRIVATE).edit()
                            .putBoolean("auto_boot_done", true).commit();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 抓界面结构，找文字正好是「直播」的那个节点（在顶部那一排），返回它的中心坐标 */
    static long[] findTab() {
        try {
            File sd = android.os.Environment.getExternalStorageDirectory();
            String path = new String(sd.getAbsolutePath() + "/" + DUMP);
            Root.exec("rm -f " + path + "; uiautomator dump " + path, 25000);
            File f = new File(path);
            for (int i = 0; i < 10 && (!f.exists() || f.length() == 0); i++) {
                Thread.sleep(400);
            }
            if (!f.exists() || f.length() == 0) return null;
            String xml = read(f);
            if (xml == null) return null;

            Pattern pt = Pattern.compile("text=\"直播\"[^>]*bounds=\"\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]\"");
            Matcher m = pt.matcher(xml);
            long[] best = null;
            while (m.find()) {
                int x1 = Integer.parseInt(m.group(1));
                int y1 = Integer.parseInt(m.group(2));
                int x2 = Integer.parseInt(m.group(3));
                int y2 = Integer.parseInt(m.group(4));
                if (y2 > 140) continue;              // 只看顶部标签栏
                if (best == null || x1 > best[0]) {  // 多个候选时取最靠右那个（正主「直播」在「关注直播」后面）
                    best = new long[]{(x1 + x2) / 2, (y1 + y2) / 2};
                }
            }
            return best;
        } catch (Throwable t) {
            Log.i("auto", "抓界面失败 " + t);
            return null;
        }
    }

    static String read(File f) {
        try {
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            byte[] buf = new byte[(int) raf.length()];
            raf.readFully(buf);
            raf.close();
            return new String(buf, "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }
}
