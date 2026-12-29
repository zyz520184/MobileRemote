package com.xiaomi.voicecontrol;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * 盒子端滚动日志：按天一个文件（box-yyyyMMdd.log），保留 7 天，
 * 全部日志总量超过 4 MB 时从最旧的开始删。
 *
 * 目录：/data/data/<包名>/files/logs/
 * 查看：http://盒子IP:8080/logs.txt  或  页面上的「运行日志」卡片
 */
public class Log {

    private static final int KEEP_DAYS = 7;
    private static final long MAX_TOTAL = 4L * 1024 * 1024;
    private static final long PRUNE_INTERVAL = 3600000L; // 一小时检查一次

    private static File dir;
    private static final Object lock = new Object();
    private static long lastPrune = 0;

    public static void init(Context c) {
        try {
            dir = new File(c.getFilesDir(), "logs");
            if (!dir.exists()) dir.mkdirs();
        } catch (Throwable ignored) {
        }
        prune(true);
    }

    public static String dirPath() {
        return dir == null ? "" : dir.getAbsolutePath();
    }

    private static String day() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }

    private static String stamp() {
        return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
    }

    public static void d(String tag, String msg) { write("D", tag, msg, null); }

    public static void i(String tag, String msg) { write("I", tag, msg, null); }

    public static void w(String tag, String msg) { write("W", tag, msg, null); }

    public static void e(String tag, String msg) { write("E", tag, msg, null); }

    public static void ex(String tag, Throwable t) {
        write("E", tag, t == null ? "null" : (t.toString() + "\n" + trace(t)), null);
    }

    private static String trace(Throwable t) {
        StringBuilder sb = new StringBuilder();
        StackTraceElement[] st = t.getStackTrace();
        int n = st == null ? 0 : Math.min(st.length, 8);
        for (int i = 0; i < n; i++) {
            sb.append("    at ").append(st[i].toString()).append("\n");
        }
        Throwable cause = t.getCause();
        if (cause != null && cause != t) {
            sb.append("  caused by ").append(cause.toString()).append("\n");
            StackTraceElement[] cs = cause.getStackTrace();
            int m = cs == null ? 0 : Math.min(cs.length, 5);
            for (int j = 0; j < m; j++) {
                sb.append("    at ").append(cs[j].toString()).append("\n");
            }
        }
        return sb.toString();
    }

    private static void write(String lvl, String tag, String msg, Throwable unused) {
        if (dir == null) return;
        String line = stamp() + " " + lvl + "/" + tag + " " + msg + "\n";
        synchronized (lock) {
            FileOutputStream fo = null;
            try {
                File f = new File(dir, "box-" + day() + ".log");
                fo = new FileOutputStream(f, true);
                fo.write(line.getBytes("UTF-8"));
                fo.flush();
            } catch (Throwable ignored) {
            } finally {
                try { if (fo != null) fo.close(); } catch (Throwable ignored2) { }
            }
            prune(false);
        }
    }

    /** 清空全部日志 */
    public static void clear() {
        synchronized (lock) {
            if (dir == null) return;
            File[] fs = dir.listFiles();
            if (fs == null) return;
            for (int i = 0; i < fs.length; i++) {
                try { fs[i].delete(); } catch (Throwable ignored) { }
            }
            lastPrune = 0;
        }
    }

    /** 删除过期文件、压缩总量 */
    public static void prune(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastPrune < PRUNE_INTERVAL) return;
        lastPrune = now;
        if (dir == null) return;
        try {
            File[] fs = dir.listFiles();
            if (fs == null || fs.length == 0) return;
            sortByName(fs);
            long cutoff = now - KEEP_DAYS * 86400000L;
            ArrayList<File> keep = new ArrayList<File>();
            long total = 0;
            for (int i = 0; i < fs.length; i++) {
                File f = fs[i];
                if (!f.isFile()) continue;
                if (f.lastModified() < cutoff) {
                    try { f.delete(); } catch (Throwable ignored) { }
                } else {
                    keep.add(f);
                    total += f.length();
                }
            }
            // 总量超上限：从最旧的开始删，至少留一个
            int k = 0;
            while (total > MAX_TOTAL && k < keep.size() - 1) {
                File old = keep.get(k++);
                total -= old.length();
                try { old.delete(); } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 文件名就是 box-yyyyMMdd.log，字典序即时间序 */
    private static void sortByName(File[] fs) {
        for (int i = 1; i < fs.length; i++) {
            File key = fs[i];
            int j = i - 1;
            while (j >= 0 && fs[j].getName().compareTo(key.getName()) > 0) {
                fs[j + 1] = fs[j];
                j--;
            }
            fs[j + 1] = key;
        }
    }

    /** 最近 maxLines 行（跨天拼接，新的在后） */
    public static String tail(int maxLines) {
        if (dir == null) return "(日志目录不可用)";
        File[] fs = dir.listFiles();
        if (fs == null || fs.length == 0) return "(暂无日志)";
        sortByName(fs);
        ArrayList<File> list = new ArrayList<File>();
        for (int i = 0; i < fs.length; i++) {
            if (fs[i].isFile() && fs[i].length() > 0) list.add(fs[i]);
        }
        if (list.isEmpty()) return "(暂无日志)";
        StringBuilder out = new StringBuilder();
        int want = maxLines;
        for (int i = list.size() - 1; i >= 0 && want > 0; i--) {
            String body = readTail(list.get(i), 400 * 1024);
            if (body.length() == 0) continue;
            String[] ls = body.split("\n");
            int start = ls.length - want;
            if (start < 0) start = 0;
            StringBuilder part = new StringBuilder();
            for (int j = start; j < ls.length; j++) {
                part.append(ls[j]).append('\n');
            }
            if (out.length() > 0) out.insert(0, '\n');
            out.insert(0, part.toString());
            want -= (ls.length - start);
        }
        return out.toString();
    }

    /** 只读文件尾部若干字节，避免大文件占内存 */
    private static String readTail(File f, int maxBytes) {
        RandomAccessFile raf = null;
        try {
            long len = f.length();
            long from = len > maxBytes ? len - maxBytes : 0;
            raf = new RandomAccessFile(f, "r");
            raf.seek(from);
            byte[] buf = new byte[(int) (len - from)];
            raf.readFully(buf);
            String s = new String(buf, "UTF-8");
            if (from > 0) {
                int nl = s.indexOf('\n');
                if (nl >= 0 && nl + 1 < s.length()) s = s.substring(nl + 1);
            }
            return s;
        } catch (Throwable t) {
            return "";
        } finally {
            try { if (raf != null) raf.close(); } catch (Throwable ignored) { }
        }
    }
}
