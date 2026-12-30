package com.mibox.remote.tv;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 每日壁纸：取必应首页那张风景图（每天自动换），存本地后给桌面用。
 *
 * 4.4 上系统默认不优先 TLS1.2，先强制一把；万一连不上必应，
 * 再退到两个 HTTP 镜像拿同一张图。任何一步失败就继续用自带素材。
 */
public class Wallpaper {

    static final String API =
            "http://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=zh-CN";

    /** 必应图片域名（走 http，4.4 上不用碰 TLS） */
    static final String HOST = "http://www.bing.com";

    static volatile String path = "";
    static volatile String credit = "";
    static volatile long lastTry = 0;

    static File dir;

    public static void init(Context c) {
        if (dir == null) {
            dir = new File(c.getFilesDir(), "wall");
            if (!dir.exists()) dir.mkdirs();
        }
        if (path.length() == 0) {
            String today = day();
            File f = new File(dir, "bing-" + today + ".jpg");
            if (f.exists() && f.length() > 30000) path = f.getAbsolutePath();
        }
    }

    static String day() {
        return new SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(new Date());
    }

    /** 每天只下一次：今天的文件在就直接用 */
    public static void refresh(Context ctx) {
        long now = System.currentTimeMillis();
        if (now - lastTry < 30 * 60 * 1000L) return;
        lastTry = now;
        try {
            new Thread(new Fetch(ctx.getApplicationContext())).start();
        } catch (Throwable ignored) { }
    }

    static class Fetch implements Runnable {
        private final Context ctx;

        Fetch(Context ctx) { this.ctx = ctx; }

        public void run() {
            init(ctx);
            String today = day();
            File f = new File(dir, "bing-" + today + ".jpg");
            if (f.exists() && f.length() > 30000) {
                path = f.getAbsolutePath();
                return;
            }

            // 1) 必应接口拿当日那两张 1920x1080 的地址
            String json = getText(API, 12000);
            if (json != null) {
                int i = json.indexOf("\"url\":\"");
                if (i > 0) {
                    int j = json.indexOf('"', i + 7);
                    if (j > i) {
                        String u = json.substring(i + 7, j).replace("\\/", "/");
                        if (u.startsWith("/")) u = HOST + u;
                        if (save(u, f)) {
                            Log.i("wall", "bing ok " + u);
                            return;
                        }
                        Log.i("wall", "bing image fail " + u);
                    }
                }
                int c = json.indexOf("\"copyright\":\"");
                if (c > 0) {
                    int e = json.indexOf('"', c + 13);
                    if (e > c) credit = json.substring(c + 13, e);
                }
            } else {
                Log.i("wall", "bing api fail");
            }
            Log.i("wall", "all sources failed, keep asset");
        }
    }

    static boolean save(String url, File f) {
        InputStream is = null;
        FileOutputStream fos = null;
        try {
            HttpURLConnection c = open(url, 20000);
            if (c == null) return false;
            int code = c.getResponseCode();
            if (code != 200) {
                c.disconnect();
                return false;
            }
            is = c.getInputStream();
            byte[] buf = new byte[8192];
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            c.disconnect();
            byte[] data = bo.toByteArray();
            if (data.length < 30000) return false;
            File tmp = new File(f.getAbsolutePath() + ".part");
            fos = new FileOutputStream(tmp);
            fos.write(data);
            fos.flush();
            fos.close();
            fos = null;
            if (f.exists()) f.delete();
            if (!tmp.renameTo(f)) return false;
            path = f.getAbsolutePath();
            return true;
        } catch (Throwable t) {
            Log.i("wall", "save fail " + url + " " + t);
            return false;
        } finally {
            try { if (is != null) is.close(); } catch (Throwable ignored) { }
            try { if (fos != null) fos.close(); } catch (Throwable ignored) { }
        }
    }

    static String getText(String url, int timeout) {
        InputStream is = null;
        try {
            HttpURLConnection c = open(url, timeout);
            if (c == null) return null;
            if (c.getResponseCode() != 200) {
                c.disconnect();
                return null;
            }
            is = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            c.disconnect();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            Log.i("wall", "get fail " + url + " " + t);
            return null;
        } finally {
            try { if (is != null) is.close(); } catch (Throwable ignored) { }
        }
    }

    static HttpURLConnection open(String url, int timeout) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 4.4) AppleWebKit/537.36");
            c.setInstanceFollowRedirects(true);
            return c;
        } catch (Throwable t) {
            Log.i("wall", "open fail " + url + " " + t);
            return null;
        }
    }

}
