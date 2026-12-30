package com.mibox.remote.tv;

import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;

public class Net {

    /** 指定网卡的 IPv4（没起来返回 null） */
    public static String ipOf(String name) {
        try {
            NetworkInterface ni = NetworkInterface.getByName(name);
            if (ni == null || !ni.isUp()) return null;
            Enumeration<InetAddress> as = ni.getInetAddresses();
            while (as.hasMoreElements()) {
                InetAddress a = as.nextElement();
                if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                    return a.getHostAddress();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 有线状态一句话 */
    public static String wired(Context ctx) {
        String ip = ipOf("eth0");
        return ip == null ? "有线 未连接" : "有线 " + ip;
    }

    /** 无线状态一句话 */
    public static String wifi(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            WifiInfo wi = wm.getConnectionInfo();
            String ssid = wi.getSSID();
            if (ssid != null && ssid.length() > 2) {
                if (ssid.startsWith("\"") && ssid.endsWith("\"")) {
                    ssid = ssid.substring(1, ssid.length() - 1);
                }
                String ip = ipOf("wlan0");
                return "无线 " + ssid + (ip == null ? "" : " " + ip);
            }
        } catch (Throwable ignored) {
        }
        return "无线 未连接";
    }

    /** 有线开关：直接 ifconfig eth0 up/down（走 root 桥） */
    public static boolean ethEnabled() {
        try {
            NetworkInterface ni = NetworkInterface.getByName("eth0");
            if (ni == null) return false;
            return ni.isUp();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean setEth(boolean up) {
        String r = Root.exec("ifconfig eth0 " + (up ? "up" : "down"), 8000);
        return r != null;
    }

    /** 无线开关 */
    public static boolean wlanOn(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            return wm.isWifiEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean setWlan(Context ctx, boolean on) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            return wm.setWifiEnabled(on);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 拿本机局域网 IP（优先无线） */
    public static String ip(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            WifiInfo wi = wm.getConnectionInfo();
            int i = wi.getIpAddress();
            if (i != 0) {
                return (i & 0xff) + "." + ((i >> 8) & 0xff) + "."
                        + ((i >> 16) & 0xff) + "." + ((i >> 24) & 0xff);
            }
        } catch (Throwable ignored) {
        }
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (ni.isLoopback() || !ni.isUp()) continue;
                Enumeration<InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    InetAddress a = as.nextElement();
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "127.0.0.1";
    }
}
