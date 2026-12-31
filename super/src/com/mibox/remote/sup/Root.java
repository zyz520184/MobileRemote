package com.mibox.remote.sup;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;

/**
 * 超级遥控 root 通道，两级：
 * 1) root 桥：盒子上预埋的守护脚本轮询 /data/local/mr/cmd，结果写 /data/local/mr/out
 * 2) su：直接 su -c 执行（Magisk/SuperSU 弹授权框）
 * 都拿不到就是 none，超级遥控锁定，不假装普通模式。
 */
public class Root {

    public static final String SRC_BRIDGE = "bridge";
    public static final String SRC_SU = "su";
    public static final String SRC_NONE = "none";

    private static final File CMD = new File("/data/local/mr/cmd");
    private static final File OUT = new File("/data/local/mr/out");
    private static final String END = "__exit=";

    public static volatile String source = SRC_NONE;
    public static volatile String lastError = "not-tried";
    private static volatile boolean probed = false;

    public static boolean available() {
        return !SRC_NONE.equals(source);
    }

    /** 探测 root（阻塞，须在后台线程调用）。桥优先，其次 su。 */
    public static synchronized boolean probe() {
        String r = execBridge("echo ping", 3000);
        if (r != null && r.indexOf("ping") >= 0) {
            source = SRC_BRIDGE;
            probed = true;
            Logx.i("root", "root via bridge");
            return true;
        }
        r = execSu("id", 15000);
        if (r != null && r.indexOf("uid=0") >= 0) {
            source = SRC_SU;
            probed = true;
            Logx.i("root", "root via su");
            return true;
        }
        source = SRC_NONE;
        probed = true;
        Logx.i("root", "no root: " + lastError);
        return false;
    }

    public static boolean probed() {
        return probed;
    }

    /** 执行一条 root 命令，返回输出，失败/超时返回 null。 */
    public static synchronized String exec(String command, int timeoutMs) {
        if (SRC_BRIDGE.equals(source)) return execBridge(command, timeoutMs);
        if (SRC_SU.equals(source)) return execSu(command, timeoutMs);
        lastError = "no-root";
        return null;
    }

    private static String execBridge(String command, int timeoutMs) {
        try {
            OUT.delete();
            FileOutputStream fos = new FileOutputStream(CMD, false);
            fos.write((command + "\n").getBytes("UTF-8"));
            fos.flush();
            fos.close();
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                if (OUT.exists() && OUT.length() > 0) {
                    String s = readAll(OUT);
                    if (s != null && s.indexOf(END) >= 0) {
                        lastError = "ok";
                        return s;
                    }
                }
                Thread.sleep(60);
            }
            lastError = "bridge-timeout";
            return null;
        } catch (Throwable t) {
            lastError = "bridge:" + t;
            return null;
        }
    }

    private static String execSu(final String command, int timeoutMs) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", command});
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(new Runnable() {
                public void run() {
                    try {
                        BufferedReader br = new BufferedReader(
                                new InputStreamReader(proc.getInputStream(), "UTF-8"));
                        String line;
                        while ((line = br.readLine()) != null) {
                            synchronized (sb) { sb.append(line).append('\n'); }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            reader.setDaemon(true);
            reader.start();
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                try {
                    int code = p.exitValue();
                    reader.join(500);
                    lastError = "ok";
                    synchronized (sb) { return sb.toString() + END + code; }
                } catch (IllegalThreadStateException e) {
                    Thread.sleep(80);
                }
            }
            lastError = "su-timeout";
            return null;
        } catch (Throwable t) {
            lastError = "su:" + t;
            return null;
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readAll(File f) {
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

    /** 重启/关机：多通道兜底。su 通道 PATH 可能不全，用全路径；
     *  setprop sys.powerctl 是 init 的标准电源控制，最可靠，放第一位。 */
    public static void power(boolean reboot) {
        String what = reboot ? "reboot" : "shutdown";
        String[] cmds = reboot ? new String[]{
                "export PATH=/system/bin:/system/xbin:$PATH; setprop sys.powerctl reboot",
                "/system/bin/svc power reboot",
                "/system/bin/reboot",
                "reboot"}
            : new String[]{
                "export PATH=/system/bin:/system/xbin:$PATH; setprop sys.powerctl shutdown",
                "/system/bin/svc power shutdown",
                "/system/bin/reboot -p",
                "reboot -p"};
        for (int i = 0; i < cmds.length; i++) {
            Logx.i("power", what + " try: " + cmds[i]);
            String out = exec(cmds[i], 6000);
            Logx.i("power", what + " out=" + out + " err=" + lastError);
            try { Thread.sleep(1500); } catch (Throwable ignored) { }
        }
    }

    public static boolean key(int code) {
        return exec("input keyevent " + code, 3000) != null;
    }

    public static boolean tap(int x, int y) {
        return exec("input tap " + x + " " + y, 3000) != null;
    }

    public static boolean swipe(int x1, int y1, int x2, int y2, int ms) {
        return exec("input swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + ms,
                ms + 3000) != null;
    }

    public static boolean textAscii(String s) {
        if (s == null || s.length() == 0) return false;
        String q = s.replace(" ", "%s").replace("'", "'\\''");
        return exec("input text '" + q + "'", 3000) != null;
    }
}
