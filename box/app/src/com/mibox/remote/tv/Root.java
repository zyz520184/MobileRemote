package com.mibox.remote.tv;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;

/**
 * root 桥：盒子上的 su 只允许 shell(2000)/root 使用，普通应用直接 su 会被拒
 * （su: uid 10025 not allowed to su）。所以走开机常驻的 root 守护脚本：
 *   /system/etc/install-recovery.sh -> /system/etc/mrwd.sh（init 的 flash_recovery 服务）
 * 它轮询 /data/local/mr/cmd，用 root 身份执行，结果写 /data/local/mr/out。
 * 应用只负责写命令、读结果，不需要任何特殊权限。
 */
public class Root {

    static final File CMD = new File("/data/local/mr/cmd");
    static final File OUT = new File("/data/local/mr/out");
    static final String END = "__exit=";

    public static volatile String lastError = "not-tried";
    private static int checked = -1;

    public static synchronized boolean available() {
        if (checked == 1) return true;
        String r = exec("echo ping", 3000);
        if (r != null && r.indexOf("ping") >= 0) {
            checked = 1;
            return true;
        }
        // 开机那几十秒 root 桥可能还没起来：失败不缓存，下次调用再试
        checked = -1;
        return false;
    }

    /** 等一会儿再判定（桥刚起来时最常见），最多等 ms 毫秒 */
    public static boolean availableWait(int ms) {
        long deadline = System.currentTimeMillis() + ms;
        while (true) {
            if (available()) return true;
            if (System.currentTimeMillis() >= deadline) return false;
            try {
                Thread.sleep(1200);
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    /** 交给 root 守护执行一条 shell 命令，返回输出（含 __exit= 行），超时返回 null */
    public static synchronized String exec(String command, int timeoutMs) {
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
            lastError = "timeout";
            return null;
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            checked = -1;
            return null;
        }
    }

    static String readAll(File f) {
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

    public static boolean key(int code) {
        boolean ok = exec("input keyevent " + code, 2500) != null;
        Log.d("root", "key " + code + " -> " + ok + " " + lastError);
        return ok;
    }

    public static boolean text(String s) {
        if (s == null || s.length() == 0) return false;
        // input text 只吃 ASCII，空格用 %s；单引号要转义
        String q = s.replace(" ", "%s").replace("'", "'\\''");
        boolean ok = exec("input text '" + q + "'", 2500) != null;
        Log.d("root", "text -> " + ok + " " + lastError);
        return ok;
    }
}

