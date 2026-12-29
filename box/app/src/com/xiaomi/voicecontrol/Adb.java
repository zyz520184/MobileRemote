package com.xiaomi.voicecontrol;

import android.content.Context;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.zip.CRC32;

/**
 * 极简 ADB 客户端：连本机 127.0.0.1:5555，用来注入按键。
 * 用的是电脑上已授权的 adb 私钥，所以不需要在电视上点"允许调试"。
 */
public class Adb {

    private static final int A_CNXN = 0x4e584e43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;

    private static Adb instance;

    /** 最后一次失败原因，供网页显示 */
    public static volatile String lastError = "not-tried";

    private Socket sock;
    private DataInputStream in;
    private DataOutputStream out;
    private PrivateKey key;
    private Context ctx;
    private int nextId = 1;
    private static volatile long retryAfter = 0;
    private final Object lock = new Object();

    public static synchronized Adb get(Context ctx) {
        if (instance == null) {
            instance = new Adb();
            instance.key = loadKey(ctx);
        }
        instance.ctx = ctx.getApplicationContext();
        return instance;
    }

    private static PrivateKey loadKey(Context ctx) {
        try {
            InputStream is = ctx.getAssets().open("adbkey");
            byte[] buf = new byte[is.available()];
            int n = 0, r;
            while (n < buf.length && (r = is.read(buf, n, buf.length - n)) > 0) n += r;
            is.close();
            return KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(buf));
        } catch (Throwable t) {
            return null;
        }
    }

    private void write(int cmd, int a0, int a1, byte[] data) throws IOException {
        int len = data == null ? 0 : data.length;
        CRC32 crc = new CRC32();
        if (data != null && len > 0) crc.update(data, 0, len);
        out.writeInt(Integer.reverseBytes(cmd));
        out.writeInt(Integer.reverseBytes(a0));
        out.writeInt(Integer.reverseBytes(a1));
        out.writeInt(Integer.reverseBytes(len));
        out.writeInt(Integer.reverseBytes((int) crc.getValue()));
        out.writeInt(Integer.reverseBytes(cmd ^ 0xffffffff));
        if (len > 0) out.write(data);
        out.flush();
    }

    private static class Pkt {
        int cmd, a0, a1, len;
        byte[] data;
    }

    private Pkt read() throws IOException {
        Pkt p = new Pkt();
        p.cmd = Integer.reverseBytes(in.readInt());
        p.a0 = Integer.reverseBytes(in.readInt());
        p.a1 = Integer.reverseBytes(in.readInt());
        p.len = Integer.reverseBytes(in.readInt());
        in.readInt();
        in.readInt();
        if (p.len > 0 && p.len < 1024 * 1024) {
            p.data = new byte[p.len];
            in.readFully(p.data);
        } else {
            p.data = new byte[0];
        }
        return p;
    }

    private void connect() throws IOException {
        if (System.currentTimeMillis() < retryAfter) {
            throw new IOException("adbd 正被别的 adb 占用");
        }
        try {
            handshake("127.0.0.1");
        } catch (IOException e) {
            retryAfter = System.currentTimeMillis() + 20000;
            try { if (sock != null) sock.close(); } catch (Throwable ignored) { }
            sock = null;
            throw e;
        }
    }

    private void handshake(String host) throws IOException {
        sock = new Socket();
        sock.connect(new InetSocketAddress(host, 5555), 1500);
        sock.setTcpNoDelay(true);
        sock.setSoTimeout(1500);
        in = new DataInputStream(sock.getInputStream());
        out = new DataOutputStream(sock.getOutputStream());
        write(A_CNXN, 0x01000000, 256 * 1024, "host::\u0000".getBytes("UTF-8"));
        StringBuilder trace = new StringBuilder("trace[" + host + "]:");
        try {
            for (int i = 0; i < 5; i++) {
                Pkt p = read();
                trace.append(String.format(" %x/%d", p.cmd, p.a0));
                if (p.cmd == A_CNXN) {
                    lastError = "ok " + trace;
                    retryAfter = 0;
                    return;
                }
                if (p.cmd == A_AUTH && p.a0 == 1) {
                    if (key == null) throw new IOException("没有可用密钥");
                    Signature sg = Signature.getInstance("SHA1withRSA");
                    sg.initSign(key);
                    sg.update(p.data);
                    write(A_AUTH, 2, 0, sg.sign());
                } else if (p.cmd == A_AUTH) {
                    throw new IOException("需要授权");
                }
            }
            throw new IOException("握手失败");
        } catch (Exception e) {
            lastError = String.valueOf(e) + " | " + trace + " | key=" + (key != null);
            throw new IOException(String.valueOf(e));
        }
    }

    /** 执行一条 shell 命令，返回输出（失败抛异常） */
    public String shell(String cmd) throws IOException {
        synchronized (lock) {
            try {
                if (sock == null || sock.isClosed() || out == null) connect();
                int lid = nextId++;
                int rid = 0;
                write(A_OPEN, lid, 0, ("shell:" + cmd + "\u0000").getBytes("UTF-8"));
                byte[] payload = ("\u0000" + cmd + "\n").getBytes("UTF-8");
                boolean opened = false;
                StringBuilder sb = new StringBuilder();
                for (int guard = 0; guard < 200; guard++) {
                    Pkt p = read();
                    if (p.cmd == A_OKAY) {
                        rid = p.a1;
                        if (!opened) {
                            write(A_WRTE, lid, rid, payload);
                            opened = true;
                        }
                    } else if (p.cmd == A_WRTE) {
                        sb.append(new String(p.data, "UTF-8"));
                        write(A_OKAY, lid, p.a0, null);
                    } else if (p.cmd == A_CLSE) {
                        String outv = sb.toString();
                        try { sock.close(); } catch (Throwable ignored) { }
                        sock = null;
                        return outv;
                    }
                }
                return sb.toString();
            } catch (IOException e) {
                if (lastError == null || lastError.indexOf("trace:") < 0) {
                    lastError = String.valueOf(e);
                }
                try { if (sock != null) sock.close(); } catch (Throwable ignored) { }
                sock = null;
                throw e;
            } catch (Throwable t) {
                lastError = String.valueOf(t);
                try { if (sock != null) sock.close(); } catch (Throwable ignored) { }
                sock = null;
                throw new IOException(String.valueOf(t));
            }
        }
    }

    public boolean key(int code) {
        try {
            shell("input keyevent " + code);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean text(String text) {
        try {
            String esc = text.replace("\\", "\\\\").replace("'", "'\\''").replace(" ", "%s");
            shell("input text '" + esc + "'");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean alive() {
        try {
            String r = shell("echo ping");
            if (r != null && r.indexOf("ping") >= 0) {
                lastError = "ok";
                return true;
            }
            lastError = "empty:" + r;
            return false;
        } catch (Throwable t) {
            return false;
        }
    }
}
