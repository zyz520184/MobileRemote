package com.mibox.remote.tv;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 桌面天气：用本机公网 IP 定位到城市（ip-api，国内可直连），
 * 再按经纬度取 open-meteo 的实时天气。两个接口都走普通 HTTP，
 * 老 4.4 固件没有 TLS1.2 也能用，而且都不要 key。
 */
public class Weather {

    public static volatile String line = "";
    public static volatile String city = "";
    static volatile long lastTry = 0;
    static volatile long lastOk = 0;

    public static void refresh(Context ctx) {
        long now = System.currentTimeMillis();
        // 还没拿到过天气就每分钟重试，拿到之后半小时一更新
        long gap = line != null && line.length() > 0 ? 30 * 60 * 1000L : 60 * 1000L;
        if (now - lastTry < gap) return;
        lastTry = now;
        try {
            new Thread(new Fetch(ctx.getApplicationContext())).start();
        } catch (Throwable ignored) { }
    }

    /** 换了城市就清掉，等下一次刷新 */
    public static void clear() {
        line = "";
        city = "";
        lastTry = 0;
    }

    static class Fetch implements Runnable {
        private final Context ctx;

        Fetch(Context ctx) { this.ctx = ctx; }

        public void run() {
            try {
                // 设置里手动选了城市就用它，否则按公网 IP 定位
                String preset = null;
                double lat = 0, lon = 0;
                String c = "";
                try {
                    android.content.SharedPreferences sp =
                            ctx.getSharedPreferences("mr", Context.MODE_PRIVATE);
                    preset = sp.getString("city", "");
                    lat = sp.getFloat("lat", 0f);
                    lon = sp.getFloat("lon", 0f);
                } catch (Throwable ignored) { }

                if (preset == null || preset.length() == 0) {
                    String geo = get("http://ip-api.com/json/?lang=zh-CN&fields=status,lat,lon,city");
                    if (geo == null) { Log.d("weather", "geo null"); return; }
                    lat = num(geo, "\"lat\"");
                    lon = num(geo, "\"lon\"");
                    c = str(geo, "\"city\"");
                } else {
                    c = preset;
                }
                if (lat == 0 || lon == 0) { Log.d("weather", "latlon 0"); return; }

                String w = get("http://api.open-meteo.com/v1/forecast?latitude=" + lat
                        + "&longitude=" + lon
                        + "&current=temperature_2m,weather_code"
                        + "&daily=temperature_2m_max,temperature_2m_min"
                        + "&timezone=Asia%2FShanghai&forecast_days=1");
                if (w == null) { Log.d("weather", "weather null"); return; }

                int cur = w.indexOf("\"current\":");
                if (cur < 0) { Log.d("weather", "no current: " + w); return; }
                String curPart = w.substring(cur);
                int temp = (int) Math.round(num(curPart, "\"temperature_2m\""));
                int code = (int) num(curPart, "\"weather_code\"");

                String range = "";
                int di = w.indexOf("\"daily\":");
                if (di > 0) {
                    String dp = w.substring(di);
                    int hi = (int) Math.round(num(dp, "\"temperature_2m_max\""));
                    int lo = (int) Math.round(num(dp, "\"temperature_2m_min\""));
                    range = " " + lo + "~" + hi + "℃";
                }

                city = c;
                line = c + " · " + desc(code) + " " + temp + "℃" + range;
                lastOk = System.currentTimeMillis();
                Log.d("weather", line);
            } catch (Throwable t) {
                Log.d("weather", "fail " + t);
            }
        }
    }

    static String get(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "MobileRemote/1.8");
            int code = c.getResponseCode();
            if (code != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 从 JSON 里抠数字：先找 key，再找后面的冒号，取到 , 或 } 或 ] 为止 */
    static double num(String s, String key) {
        int i = s.indexOf(key);
        if (i < 0) return 0;
        int j = s.indexOf(':', i + key.length());
        if (j < 0) return 0;
        int k = j + 1;
        while (k < s.length()) {
            char ch = s.charAt(k);
            if (ch == ' ' || ch == '[' || ch == '\n' || ch == '\r') k++;
            else break;
        }
        int e = k;
        while (e < s.length()) {
            char ch = s.charAt(e);
            if (ch == ',' || ch == '}' || ch == ']' || ch == ' ') break;
            e++;
        }
        try {
            return Double.parseDouble(s.substring(k, e));
        } catch (Throwable t) {
            return 0;
        }
    }

    static String str(String s, String key) {
        int i = s.indexOf(key);
        if (i < 0) return "";
        int j = s.indexOf('"', i + key.length() + 1);
        if (j < 0) return "";
        int e = s.indexOf('"', j + 1);
        if (e < 0) return "";
        return s.substring(j + 1, e);
    }

    static String desc(int code) {
        if (code == 0) return "晴";
        if (code == 1) return "晴间多云";
        if (code == 2) return "多云";
        if (code == 3) return "阴";
        if (code == 45 || code == 48) return "雾";
        if (code >= 51 && code <= 55) return "毛毛雨";
        if (code == 56 || code == 57) return "冻雨";
        if (code >= 61 && code <= 65) return "雨";
        if (code == 66 || code == 67) return "冻雨";
        if (code >= 71 && code <= 75) return "雪";
        if (code == 77) return "雪粒";
        if (code >= 80 && code <= 82) return "阵雨";
        if (code == 85 || code == 86) return "阵雪";
        if (code == 95) return "雷阵雨";
        if (code == 96 || code == 99) return "雷阵雨伴冰雹";
        return "未知";
    }
}

