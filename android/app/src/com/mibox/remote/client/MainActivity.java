package com.mibox.remote.client;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 手机遥控客户端壳：只做一件事——把盒子上跑的网页装进一个原生窗口里 */
public class MainActivity extends Activity {

    static final String SP = "cfg";
    static final String K_URL = "url";
    static final int REQ_FILE = 1001;
    static final int REQ_PERM = 1002;
    static final int PORT = 8080;

    WebView web;
    SharedPreferences sp;
    Handler ui = new Handler(Looper.getMainLooper());
    ValueCallback<Uri[]> fileCb;
    ExecutorService pool = Executors.newFixedThreadPool(12);
    String target = "";
    boolean fromSetup = false;
    boolean scanning = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sp = getSharedPreferences(SP, Context.MODE_PRIVATE);
        web = new WebView(this);
        web.setBackgroundColor(0xFF0B0E13);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setAllowFileAccess(true);
        web.addJavascriptInterface(new Bridge(this), "Shell");
        web.setWebViewClient(new Client(this));
        web.setWebChromeClient(new Chrome(this));
        setContentView(web);
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 33) {
            try {
                if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_PERM);
                }
            } catch (Throwable ignored) {
            }
        }
        String u = sp.getString(K_URL, "");
        if (u.length() == 0) {
            openSetup("");
        } else {
            load(u);
        }
    }

    static String norm(String raw) {
        String u = raw == null ? "" : raw.trim();
        if (u.length() == 0) return "";
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://" + u;
        String rest = u.substring(u.indexOf("//") + 2);
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        if (host.indexOf(':') < 0) host = host + ":" + PORT;
        String tail = slash < 0 ? "/" : rest.substring(slash);
        return "http://" + host + tail;
    }

    void load(String raw) {
        String u = norm(raw);
        if (u.length() == 0) {
            openSetup("请输入盒子地址");
            return;
        }
        target = u;
        fromSetup = false;
        sp.edit().putString(K_URL, u).apply();
        web.loadUrl(u);
    }

    void openSetup(String err) {
        fromSetup = true;
        String q = "file:///android_asset/setup.html";
        if (err != null && err.length() > 0) q = q + "?err=" + android.net.Uri.encode(err);
        web.loadUrl(q);
    }

    void onScanDone(List<String> hits) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < hits.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(hits.get(i)).append('"');
        }
        sb.append(']');
        web.post(new EvalTask(this, "window.onScanResult&&onScanResult(" + sb.toString() + ")"));
    }

    void onScanDone(List<String> hits, int tried, int tcp) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < hits.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(hits.get(i)).append('"');
        }
        sb.append(']');
        String js = "window.onScanResult&&onScanResult(" + sb.toString() + "," + tried + "," + tcp + ")";
        web.post(new EvalTask(this, js));
    }

    void startScan() {
        if (scanning) return;
        String prefix = localPrefix();
        if (prefix == null) {
            onScanDone(new ArrayList<String>());
            return;
        }
        scanning = true;
        List<String> hits = Collections.synchronizedList(new ArrayList<String>());
        ScanJob job = new ScanJob(this, prefix, hits);
        pool.execute(job);
    }

    String localPrefix() {
        String ip = nicIp();
        if (ip == null) ip = wifiIp();
        if (ip == null) return null;
        int dot = ip.lastIndexOf('.');
        if (dot <= 0) return null;
        return ip.substring(0, dot + 1);
    }

    /** 直接遍历网卡取本机 IPv4，比 WifiManager 稳（盒子/电视上后者常返回 0） */
    static String nicIp() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> en = java.net.NetworkInterface.getNetworkInterfaces();
            while (en.hasMoreElements()) {
                java.net.NetworkInterface ni = en.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                java.util.Enumeration<java.net.InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    java.net.InetAddress a = as.nextElement();
                    if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress()) {
                        String h = a.getHostAddress();
                        if (h != null && h.indexOf('.') > 0 && !h.startsWith("127.")) return h;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    String wifiIp() {        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            int ip = wm.getConnectionInfo().getIpAddress();
            if (ip != 0) {
                String s = (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "." + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF);
                return s;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK) {
            if (fromSetup) {
                finish();
                return true;
            }
            if (web.canGoBack()) {
                web.goBack();
            } else {
                openSetup("按返回键回到连接页");
            }
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_FILE) {
            ValueCallback<Uri[]> cb = fileCb;
            fileCb = null;
            if (cb != null) {
                cb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            }
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override
    protected void onDestroy() {
        try {
            pool.shutdownNow();
        } catch (Throwable ignored) {
        }
        web.destroy();
        super.onDestroy();
    }

    // ---------- 静态内部类（javac+d8 环境下禁止匿名内部类） ----------

    static class Bridge {
        MainActivity a;

        Bridge(MainActivity x) {
            a = x;
        }

        @JavascriptInterface
        public String current() {
            return a.sp.getString(K_URL, "");
        }

        @JavascriptInterface
        public void save(String u) {
            a.ui.post(new SaveTask(a, u));
        }

        @JavascriptInterface
        public void scan() {
            a.ui.post(new ScanStartTask(a));
        }

        @JavascriptInterface
        public void forget() {
            a.sp.edit().remove(K_URL).apply();
        }

        @JavascriptInterface
        public void exit() {
            a.ui.post(new ExitTask(a));
        }

        @JavascriptInterface
        public String net() {
            String n = nicIp();
            String w = a.wifiIp();
            return "nic=" + (n == null ? "-" : n) + " wifi=" + (w == null ? "-" : w);
        }
    }

    static class SaveTask implements Runnable {
        MainActivity a;
        String u;

        SaveTask(MainActivity x, String url) {
            a = x;
            u = url;
        }

        public void run() {
            a.load(u);
        }
    }

    static class ScanStartTask implements Runnable {
        MainActivity a;

        ScanStartTask(MainActivity x) {
            a = x;
        }

        public void run() {
            a.startScan();
        }
    }

    static class ExitTask implements Runnable {
        MainActivity a;

        ExitTask(MainActivity x) {
            a = x;
        }

        public void run() {
            a.finish();
        }
    }

    static class EvalTask implements Runnable {
        MainActivity a;
        String js;

        EvalTask(MainActivity x, String code) {
            a = x;
            js = code;
        }

        public void run() {
            try {
                a.web.evaluateJavascript(js, null);
            } catch (Throwable ignored) {
            }
        }
    }

    static class Client extends WebViewClient {
        MainActivity a;

        Client(MainActivity x) {
            a = x;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView v, String url) {
            return false;
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
            if (req != null && req.isForMainFrame()) {
                a.openSetup("连不上 " + (a.target.length() > 0 ? a.target : "盒子"));
            }
        }

        @Override
        public void onReceivedError(WebView v, int code, String desc, String failing) {
            if (Build.VERSION.SDK_INT < 23) {
                if (failing != null && failing.startsWith("http")) {
                    a.openSetup("连不上 " + a.target);
                }
            }
        }

        @Override
        public void onPageFinished(WebView v, String url) {
            a.ui.postDelayed(new ScrollTopTask(a), 120);
        }
    }

    static class ScrollTopTask implements Runnable {
        MainActivity a;

        ScrollTopTask(MainActivity x) {
            a = x;
        }

        public void run() {
            try {
                a.web.evaluateJavascript("try{window.scrollTo(0,0)}catch(e){}", null);
            } catch (Throwable ignored) {
            }
        }
    }

    static class Chrome extends WebChromeClient {
        MainActivity a;

        Chrome(MainActivity x) {
            a = x;
        }

        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            if (a.fileCb != null) {
                a.fileCb.onReceiveValue(null);
                a.fileCb = null;
            }
            a.fileCb = cb;
            try {
                a.startActivityForResult(p.createIntent(), REQ_FILE);
                return true;
            } catch (Throwable t) {
                a.fileCb = null;
                return false;
            }
        }
    }

    /** 网段扫描：并发探测本机 /24 网段的 8080 端口 */
    static class ScanJob implements Runnable {
        MainActivity a;
        String prefix;
        List<String> hits;

        ScanJob(MainActivity x, String p, List<String> h) {
            a = x;
            prefix = p;
            hits = h;
        }

        public void run() {
            ExecutorService sub = Executors.newFixedThreadPool(16);
            List<String> found = Collections.synchronizedList(new ArrayList<String>());
            java.util.concurrent.atomic.AtomicInteger done = new java.util.concurrent.atomic.AtomicInteger(0);
            java.util.concurrent.atomic.AtomicInteger open = new java.util.concurrent.atomic.AtomicInteger(0);
            for (int i = 1; i <= 254; i++) {
                sub.execute(new Probe(prefix + i, found, done, open));
            }
            sub.shutdown();
            while (!sub.isTerminated()) {
                try {
                    Thread.sleep(120);
                } catch (InterruptedException e) {
                    break;
                }
            }
            List<String> list = new ArrayList<String>(found);
            IpCmp.sort(list);
            hits.clear();
            hits.addAll(list);
            a.scanning = false;
            a.ui.post(new ScanDoneTask(a, list, done.get(), open.get()));
        }
    }

    static class ScanDoneTask implements Runnable {
        MainActivity a;
        List<String> list;
        int tried;
        int tcp;

        ScanDoneTask(MainActivity x, List<String> l, int t, int c) {
            a = x;
            list = l;
            tried = t;
            tcp = c;
        }

        public void run() {
            a.onScanDone(list, tried, tcp);
        }
    }

    static class IpCmp {
        static void sort(List<String> list) {
            for (int i = 1; i < list.size(); i++) {
                String v = list.get(i);
                int j = i - 1;
                while (j >= 0 && last(list.get(j)) > last(v)) {
                    list.set(j + 1, list.get(j));
                    j--;
                }
                list.set(j + 1, v);
            }
        }

        static int last(String ip) {
            try {
                return Integer.parseInt(ip.substring(ip.lastIndexOf('.') + 1));
            } catch (Throwable t) {
                return 0;
            }
        }
    }

    static class Probe implements Runnable {
        String ip;
        List<String> found;
        java.util.concurrent.atomic.AtomicInteger done;
        java.util.concurrent.atomic.AtomicInteger open;

        Probe(String i, List<String> f, java.util.concurrent.atomic.AtomicInteger d, java.util.concurrent.atomic.AtomicInteger o) {
            ip = i;
            found = f;
            done = d;
            open = o;
        }

        public void run() {
            Socket s = null;
            try {
                s = new Socket();
                s.connect(new InetSocketAddress(ip, PORT), 400);
                open.incrementAndGet();
                s.setSoTimeout(900);
                try {
                    String req = "GET /status HTTP/1.1\r\nHost: " + ip + ":" + PORT + "\r\nConnection: close\r\n\r\n";
                    s.getOutputStream().write(req.getBytes("UTF-8"));
                    s.getOutputStream().flush();
                    BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
                    String line = br.readLine();
                    if (line != null && line.indexOf(" 200") > 0) {
                        found.add(ip);
                    } else {
                        found.add(ip);
                    }
                } catch (Throwable inner) {
                    found.add(ip);
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    if (s != null) s.close();
                } catch (Throwable ignored) {
                }
                done.incrementAndGet();
            }
        }
    }
}
