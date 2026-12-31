package com.mibox.remote.sup;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;

/** 按天记日志到应用私有目录，只保留最近 7 天。
 *  写入走后台单线程队列：调用方（尤其 WS 鼠标线程、主线程）不做同步
 *  文件 IO，避免日志写盘在长滑中途造成周期卡顿。 */
public class Logx {

    private static File dir;
    private static final LinkedBlockingQueue<String> queue =
            new LinkedBlockingQueue<String>(512);
    private static volatile boolean writerStarted = false;
    private static volatile boolean writing = false;

    public static synchronized void init(Context ctx) {
        try {
            dir = new File(ctx.getFilesDir(), "logs");
            if (!dir.exists()) dir.mkdirs();
            prune();
            startWriter();
        } catch (Throwable ignored) {
        }
    }

    private static void startWriter() {
        if (writerStarted) return;
        writerStarted = true;
        Thread t = new Thread(new Runnable() {
            public void run() {
                while (true) {
                    try {
                        String line = queue.take();
                        writing = true;
                        try {
                            writeLine(line);
                            // 顺带把已排队的写完，减少开文件次数
                            String next;
                            while ((next = queue.poll()) != null) writeLine(next);
                        } finally {
                            writing = false;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    public static void i(String tag, String msg) {
        enqueue("I", tag, msg);
    }

    public static void d(String tag, String msg) {
        enqueue("D", tag, msg);
    }

    private static void enqueue(String level, String tag, String msg) {
        if (dir == null) return;
        try {
            String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
            // 队列满直接丢（日志不值得阻塞调用方）
            queue.offer(time + " " + level + "/" + tag + " " + msg + "\n");
        } catch (Throwable ignored) {
        }
    }

    private static void writeLine(String line) {
        if (dir == null) return;
        try {
            String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            File f = new File(dir, day + ".log");
            FileOutputStream fos = new FileOutputStream(f, true);
            fos.write(line.getBytes("UTF-8"));
            fos.close();
        } catch (Throwable ignored) {
        }
    }

    private static void prune() {
        try {
            File[] fs = dir.listFiles();
            if (fs == null) return;
            long cutoff = System.currentTimeMillis() - 7L * 24 * 3600 * 1000;
            for (int i = 0; i < fs.length; i++) {
                if (fs[i].lastModified() < cutoff) fs[i].delete();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 读今天日志尾部，最多 maxChars 字符。读前等队列写完（最多 800ms），
     *  保证刚记的日志能被复制到。 */
    public static String tail(int maxChars) {
        try {
            long deadline = System.currentTimeMillis() + 800;
            while ((!queue.isEmpty() || writing)
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            if (dir == null) return "";
            String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            File f = new File(dir, day + ".log");
            if (!f.exists()) return "";
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r");
            long len = raf.length();
            long start = Math.max(0, len - maxChars);
            raf.seek(start);
            byte[] buf = new byte[(int) (len - start)];
            raf.readFully(buf);
            raf.close();
            return new String(buf, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }
}
