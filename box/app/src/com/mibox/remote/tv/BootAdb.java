package com.mibox.remote.tv;

/**
 * 开机补两件事（跑在独立线程，别卡主线程）：
 * 1) 重新打开 ADB 网络调试（5555），不然重启后就没法远程维护了；
 * 2) 把 DNS（/system/etc/resolv.conf）补回来 —— MyDouyin 靠它解析域名。
 */
public class BootAdb implements Runnable {

    private final android.content.Context ctx;

    public BootAdb(android.content.Context c) {
        ctx = c;
    }

    public void run() {
        try {
            // root 桥要等 init 起来，最多等 30 秒
            for (int i = 0; i < 20; i++) {
                if (Root.available()) break;
                Thread.sleep(1500);
            }
            if (!Root.available()) {
                Log.i("boot", "root 桥没起来，跳过 adb/dns 修复");
                return;
            }
            String port = Root.exec("setprop service.adb.tcp.port 5555; stop adbd; start adbd; "
                    + "sleep 1; getprop service.adb.tcp.port", 20000);
            Log.i("boot", "adb 5555 -> " + (port == null ? Root.lastError : port.trim()));

            // 每次开机都重写一遍，反正就三行，省得判断出错
            String w = Root.exec("mount -o remount,rw /system; "
                    + "echo 'nameserver 223.5.5.5' > /system/etc/resolv.conf; "
                    + "echo 'nameserver 119.29.29.29' >> /system/etc/resolv.conf; "
                    + "echo 'nameserver 192.168.3.1' >> /system/etc/resolv.conf; "
                    + "chmod 644 /system/etc/resolv.conf; mount -o remount,ro /system; "
                    + "cat /system/etc/resolv.conf", 20000);
            Log.i("boot", "补 DNS -> " + (w == null ? Root.lastError : w.trim()));
        } catch (Throwable t) {
            Log.i("boot", "开机补丁失败 " + t);
        }
    }
}
