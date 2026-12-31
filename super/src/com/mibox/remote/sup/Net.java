package com.mibox.remote.sup;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;

public class Net {

    /** 本机局域网 IPv4，拿不到返回 127.0.0.1 */
    public static String ip(Context ctx) {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            int v = wm.getConnectionInfo().getIpAddress();
            if (v != 0) {
                return (v & 0xff) + "." + ((v >> 8) & 0xff) + "."
                        + ((v >> 16) & 0xff) + "." + ((v >> 24) & 0xff);
            }
        } catch (Throwable ignored) {
        }
        return "127.0.0.1";
    }
}
