package com.watch.nativesettings;

import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * 「无线通道（App 服务端）」——真 adbd 未监听 TCP 时，由应用自己监听 5555，
 * 让 PC 端可以 `adb connect 手表IP:5555`（不插线、不重启、不需要 root）。
 *
 * 支持：shell:&lt;命令&gt;（以应用身份执行）、sync:（push/pull）、tcp:&lt;端口&gt;（forward）
 * 不支持：exec:/log:/reverse:（直接关闭通道）
 *
 * 注意：这不是真 adbd —— shell 跑在应用 UID 下，`adb install` 不会直接装包
 * （可 push 到 /sdcard 后在手表上点安装）。真 adbd 在监听时本服务会自动让位。
 */
final class MiniAdb {

    private static final String TAG = "NsxMiniAdb";

    private static final int CMD_CNXN = 0x4e584e43;
    private static final int CMD_OPEN = 0x4e45504f;
    private static final int CMD_OKAY = 0x59414b4f;
    private static final int CMD_CLSE = 0x45534c43;
    private static final int CMD_WRTE = 0x45545257;
    private static final int VERSION = 0x01000001;
    private static final int MAX_DATA = 4096;

    private static final int ID_STAT = 0x54415453; // MKID('S','T','A','T')
    private static final int ID_LIST = 0x5453494c; // MKID('L','I','S','T')
    private static final int ID_SEND = 0x444e4553; // MKID('S','E','N','D')
    private static final int ID_RECV = 0x56434552; // MKID('R','E','C','V')
    private static final int ID_DATA = 0x41544144; // MKID('D','A','T','A')
    private static final int ID_DONE = 0x454e4f44; // MKID('D','O','N','E')
    private static final int ID_OKAY = 0x59414b4f; // MKID('O','K','A','Y')
    private static final int ID_FAIL = 0x4c494146; // MKID('F','A','I','L')
    private static final int ID_QUIT = 0x54495551; // MKID('Q','U','I','T')

    interface Sink {
        void line(String s);
    }

    private static volatile MiniAdb sInstance;
    private static volatile String sBaseDir;
    static volatile android.content.Context sAppContext;

    static void setContext(android.content.Context c) {
        sAppContext = c;
    }

    private final Sink log;
    private final int port;
    private ServerSocket server;
    private volatile boolean running;

    private MiniAdb(int port, Sink log) {
        this.port = port;
        this.log = log;
    }

    static void setBaseDir(String dir) {
        sBaseDir = dir;
    }

    /** /app 别名对应的真实目录（外部私有目录，失败则内部目录）。 */
    static java.io.File baseDirFile(android.content.Context ctx) {
        java.io.File ext = ctx.getExternalFilesDir(null);
        if (ext != null) {
            return ext;
        }
        return new java.io.File(ctx.getFilesDir(), "base");
    }

    private static String resolvePath(String p) {
        if (p != null && p.startsWith("/app")) {
            String base = sBaseDir;
            if (base == null) {
                return p;
            }
            return base + p.substring(4);
        }
        return p;
    }

    static boolean isRunning() {
        MiniAdb m = sInstance;
        return m != null && m.running;
    }

    static int runningPort() {
        MiniAdb m = sInstance;
        return (m != null && m.running) ? m.port : -1;
    }

    /** 启动；返回 null 表示成功，否则返回错误信息。 */
    static synchronized String start(int port, Sink log) {
        if (isRunning() && runningPort() == port) {
            return null;
        }
        stop();
        MiniAdb m = new MiniAdb(port, log);
        try {
            m.server = new ServerSocket();
            m.server.setReuseAddress(true);
            m.server.bind(new InetSocketAddress(port), 8);
        } catch (Throwable t) {
            try {
                if (m.server != null) {
                    m.server.close();
                }
            } catch (Throwable ignored) {
            }
            return String.valueOf(t);
        }
        m.running = true;
        sInstance = m;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                m.acceptLoop();
            }
        }, "nsx-mini-adb");
        t.setDaemon(true);
        t.start();
        if (log != null) {
            log.line("App 服务端已监听 :" + port);
        }
        Log.i(TAG, "mini adb started on " + port);
        return null;
    }

    static synchronized void stop() {
        MiniAdb m = sInstance;
        sInstance = null;
        if (m == null) {
            return;
        }
        m.running = false;
        try {
            m.server.close();
        } catch (Throwable ignored) {
        }
        Log.i(TAG, "mini adb stopped");
    }

    private void acceptLoop() {
        while (running) {
            Socket s;
            try {
                s = server.accept();
                s.setTcpNoDelay(true);
            } catch (Throwable t) {
                if (running) {
                    Log.i(TAG, "accept: " + t);
                }
                continue;
            }
            final Socket fs = s;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        new Conn(fs).run();
                    } catch (Throwable t) {
                        Log.i(TAG, "conn: " + t);
                    } finally {
                        try {
                            fs.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }, "nsx-mini-adb-conn").start();
        }
    }

    // ------------------------------------------------------------------

    private final class Conn {
        private final Socket sock;
        private final InputStream in;
        private final OutputStream out;
        private final Object writeLock = new Object();
        private int nextLocalId = 1;
        private int syncOurId = -1;
        private int syncHostId = -1;
        private final List<Channel> channels = new ArrayList<Channel>();

        Conn(Socket s) throws IOException {
            this.sock = s;
            this.in = s.getInputStream();
            this.out = s.getOutputStream();
        }

        void run() throws Exception {
            // 真 adbd 若在 6776 监听（用户插线执行过一次 adb tcpip 6776），
            // 就把 5555 收到的连接原样代理过去 —— PC 端只需记住 5555 一个端口。
            try {
                Socket real = new Socket();
                real.connect(new InetSocketAddress("127.0.0.1", 6776), 800);
                Log.i(TAG, "5555 -> 6776 代理（真 adbd）");
                proxyBidi(sock, real);
                return;
            } catch (Throwable ignored) {
                // 真 adbd 不在，走自带服务端
            }
            byte[] hdr = new byte[24];
            if (!readFully(hdr, 24)) {
                return;
            }
            ByteBuffer bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
            int cmd = bb.getInt();
            int len = bb.getInt(12);
            byte[] payload = new byte[Math.max(0, len)];
            if (len > 0 && !readFully(payload, len)) {
                return;
            }
            if (cmd != CMD_CNXN) {
                return;
            }
            // 直接回 CNXN（不做密钥授权）→  PC 端视为已授权设备
            send(CMD_CNXN, VERSION, MAX_DATA,
                    bytes("device::ro.product.model=OW20W3;features=shell_v2"));

            while (running && !sock.isClosed()) {
                byte[] h = new byte[24];
                if (!readFully(h, 24)) {
                    return;
                }
                ByteBuffer hb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
                int c = hb.getInt();
                int a0 = hb.getInt();
                int a1 = hb.getInt();
                int dl = hb.getInt();
                byte[] d = new byte[Math.max(0, dl)];
                if (dl > 0 && !readFully(d, dl)) {
                    return;
                }
                if (c == CMD_OPEN) {
                    String service = cstr(d);
                    if (service.startsWith("sync:")) {
                        int ourId = nextLocalId++;
                        syncOurId = ourId;
                        syncHostId = a0;
                        send(CMD_OKAY, ourId, a0, null);
                        Log.i(TAG, "文件同步通道已打开（adb push/pull）");
                        try {
                            sock.setSoTimeout(30000);
                        } catch (Throwable ignored) {
                        }
                        rawSync(ourId, a0);
                        try {
                            sock.setSoTimeout(0);
                        } catch (Throwable ignored) {
                        }
                        // 等 host 读完最后的响应再关，否则会被 RST 丢掉
                        try {
                            Thread.sleep(500);
                        } catch (InterruptedException ignored) {
                        }
                        return;
                    }
                    Log.i(TAG, "打开服务：" + service);
                    handleOpen(a0, service);
                } else if (c == CMD_WRTE) {
                    Log.i(TAG, "wrte a0=" + a0 + " a1=" + a1 + " len=" + dl);
                    send(CMD_OKAY, a1, a0, null);
                    Channel ch = channel(a0);
                    if (ch != null && d.length > 0) {
                        ch.feed(d);
                    }
                } else if (c == CMD_CLSE) {
                    Channel ch = channel(a0);
                    if (ch != null) {
                        ch.close();
                    }
                }
            }
        }

        /** 把两条 socket 原样对接（用于代理到真 adbd）。 */
        private void proxyBidi(final Socket a, final Socket b) {
            Thread t1 = new Thread(new Runnable() {
                @Override
                public void run() {
                    pumpSocket(a, b);
                }
            });
            t1.setDaemon(true);
            t1.start();
            pumpSocket(b, a);
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
            }
        }

        private void pumpSocket(Socket from, Socket to) {
            try {
                InputStream is = from.getInputStream();
                OutputStream os = to.getOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    os.flush();
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    to.shutdownOutput();
                } catch (Throwable ignored) {
                }
            }
        }
        /** shell: / tcp: 通道（仍走 ADB 包） */
        private void handleOpen(int hostId, String service) {
            final int localId = nextLocalId++;
            try {
                if (service.startsWith("shell,v2,") || service.startsWith("shell:")) {
                    boolean v2 = service.startsWith("shell,v2,");
                    int ci = service.indexOf(':');
                    String scmd = ci >= 0 ? service.substring(ci + 1) : "";
                    send(CMD_OKAY, localId, hostId, null);
                    startShell(localId, hostId, scmd, v2);
                } else if (service.startsWith("shell,")) {
                    int ci = service.indexOf(':');
                    send(CMD_OKAY, localId, hostId, null);
                    startShell(localId, hostId, ci >= 0 ? service.substring(ci + 1) : "", false);
                } else if (service.startsWith("tcp:")) {
                    Socket target = new Socket();
                    target.connect(new InetSocketAddress("127.0.0.1",
                            Integer.parseInt(service.substring(4).trim())), 3000);
                    send(CMD_OKAY, localId, hostId, null);
                    startProxy(localId, hostId, target);
                } else {
                    send(CMD_CLSE, localId, hostId, null);
                }
            } catch (Throwable t) {
                Log.i(TAG, "open " + service + " fail: " + t);
                try {
                    send(CMD_CLSE, localId, hostId, null);
                } catch (Throwable ignored) {
                }
            }
        }

        private synchronized Channel channel(int remoteId) {
            for (Channel c : channels) {
                if (c.remoteId == remoteId) {
                    return c;
                }
            }
            return null;
        }

        private synchronized void addChannel(Channel c) {
            channels.add(c);
        }

        private synchronized void removeChannel(Channel c) {
            channels.remove(c);
        }

        // ---------------- shell ----------------

        private void startShell(final int localId, final int hostId, final String cmd, final boolean v2) {
            final Channel ch = new Channel(localId, hostId);
            ch.v2 = v2;
            addChannel(ch);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Process p = null;
                    try {
                        if (cmd.startsWith("miniadb-")) {
                            runMiniCommand(ch, cmd);
                            return;
                        }
                        String realCmd = cmd;
                        if (sBaseDir != null && realCmd.contains("/app")) {
                            realCmd = realCmd.replace("/app", sBaseDir);
                        }
                        Log.i(TAG, "shell: " + realCmd);
                        p = Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", realCmd});
                        ch.attachProcess(p);
                        final Process fp = p;
                        Thread err = new Thread(new Runnable() {
                            @Override
                            public void run() {
                                pump(fp.getErrorStream(), ch);
                            }
                        });
                        err.setDaemon(true);
                        err.start();
                        pump(p.getInputStream(), ch);
                        p.waitFor();
                        err.join(1500);
                    } catch (Throwable t) {
                        ch.write(bytes("mini-adb: " + t + "\n"));
                    } finally {
                        ch.finish();
                    }
                }
            }, "nsx-shell").start();
        }

        /** 自定义文件命令：miniadb-push / -pull / -install / -ls（跑在应用进程内）。 */
        private void runMiniCommand(Channel ch, String cmd) {
            try {
                String[] a = cmd.trim().split(" ");
                String op = a[0];
                if (op.equals("miniadb-push") && a.length >= 3) {
                    String path = resolvePath(a[1]);
                    int size = Integer.parseInt(a[2]);
                    byte[] data = ch.readIncoming(size, 60000);
                    if (data == null) {
                        ch.write(bytes("FAIL: 没有收到文件数据\r\n"));
                        ch.finish();
                        return;
                    }
                    File f = new File(path);
                    File parent = f.getParentFile();
                    if (parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }
                    FileOutputStream os = new FileOutputStream(f);
                    os.write(data);
                    os.close();
                    ch.write(bytes("OK: 已写入 " + f.getAbsolutePath() + " （" + data.length + " 字节）\r\n"));
                } else if (op.equals("miniadb-put") && a.length >= 4) {
                    // base64 分片写入：miniadb-put <路径> <偏移> <base64>
                    String path = resolvePath(a[1]);
                    long off;
                    try {
                        off = Long.parseLong(a[2]);
                    } catch (Throwable tt) {
                        ch.write(bytes("FAIL: 偏移不对\r\n"));
                        ch.finish();
                        return;
                    }
                    byte[] data = android.util.Base64.decode(a[3], android.util.Base64.DEFAULT);
                    File f = new File(path);
                    File parent = f.getParentFile();
                    if (parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }
                    java.io.RandomAccessFile raf;
                    if (off == 0) {
                        raf = new java.io.RandomAccessFile(f, "rw");
                        raf.setLength(0);
                    } else {
                        raf = new java.io.RandomAccessFile(f, "rw");
                    }
                    raf.seek(off);
                    raf.write(data);
                    long newsize = raf.length();
                    raf.close();
                    ch.write(bytes("OK " + off + "+" + data.length + " size=" + newsize + "\r\n"));
                } else if (op.equals("miniadb-pull") && a.length >= 2) {
                    File f = new File(resolvePath(a[1]));
                    if (!f.exists()) {
                        ch.write(bytes("FAIL: 文件不存在 " + f.getAbsolutePath() + "\r\n"));
                    } else {
                        ch.write(bytes("SIZE " + f.length() + "\r\n"));
                        FileInputStream is = new FileInputStream(f);
                        byte[] buf = new byte[48];
                        int n;
                        StringBuilder sb = new StringBuilder();
                        while ((n = is.read(buf)) > 0) {
                            sb.append(android.util.Base64.encodeToString(
                                    java.util.Arrays.copyOf(buf, n), android.util.Base64.NO_WRAP));
                            if (sb.length() >= 4000) {
                                ch.write(bytes(sb.toString() + "\r\n"));
                                sb.setLength(0);
                            }
                        }
                        is.close();
                        if (sb.length() > 0) {
                            ch.write(bytes(sb.toString() + "\r\n"));
                        }
                        ch.write(bytes("END\r\n"));
                    }
                } else if (op.equals("miniadb-install") && a.length >= 2) {
                    File f = new File(resolvePath(a[1]));
                    if (!f.exists()) {
                        ch.write(bytes("FAIL: 文件不存在 " + f.getAbsolutePath() + "\r\n"));
                    } else {
                        android.content.Intent i = new android.content.Intent(
                                android.content.Intent.ACTION_VIEW);
                        android.net.Uri u;
                        try {
                            java.io.File base = baseDirFile(sAppContext);
                            String rel = (base != null
                                    && f.getAbsolutePath().startsWith(base.getAbsolutePath()))
                                    ? f.getAbsolutePath().substring(base.getAbsolutePath().length())
                                    : null;
                            u = rel != null
                                    ? android.net.Uri.parse("content://" + NsxFileProvider.AUTHORITY
                                            + android.net.Uri.encode(rel, "/"))
                                    : android.net.Uri.fromFile(f);
                        } catch (Throwable tt2) {
                            u = android.net.Uri.fromFile(f);
                        }
                        i.setDataAndType(u, "application/vnd.android.package-archive");
                        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                | android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        try {
                            sAppContext.startActivity(i);
                            ch.write(bytes("OK: 已在手表上打开安装界面，请在手表上点“安装”\r\n"));
                        } catch (Throwable tt) {
                            ch.write(bytes("FAIL: 打不开安装界面 " + tt + "\r\n"));
                        }
                    }
                } else if (op.equals("miniadb-logcat")) {
                    int lines = 200;
                    if (a.length >= 2) {
                        try {
                            lines = Integer.parseInt(a[1]);
                        } catch (Throwable tt) {
                            lines = 200;
                        }
                    }
                    Process lp = Runtime.getRuntime().exec(new String[]{"/system/bin/logcat", "-d", "-t", String.valueOf(lines), "-v", "time"});
                    java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(lp.getInputStream()));
                    String ln;
                    int cnt = 0;
                    while ((ln = br.readLine()) != null) {
                        ch.write(bytes(ln + "\r\n"));
                        cnt++;
                        if (cnt > 5000) {
                            break;
                        }
                    }
                    br.close();
                    lp.destroy();
                    ch.write(bytes("END\r\n"));
                } else if (op.equals("miniadb-ls")) {
                    File d = new File(resolvePath(a.length >= 2 ? a[1] : "/app"));
                    File[] kids = d.listFiles();
                    if (kids == null) {
                        ch.write(bytes("FAIL: 无法列出 " + d.getAbsolutePath() + "\r\n"));
                    } else {
                        for (File k : kids) {
                            ch.write(bytes((k.isDirectory() ? "D " : "F ") + k.length()
                                    + "  " + k.getName() + "\r\n"));
                        }
                        ch.write(bytes("END\r\n"));
                    }
                } else {
                    ch.write(bytes("FAIL: 未知命令（可用：miniadb-push / -pull / -install / -ls / -logcat）\r\n"));
                }
            } catch (Throwable t2) {
                try {
                    ch.write(bytes("FAIL: " + t2 + "\r\n"));
                } catch (Throwable ignored) {
                }
            } finally {
                ch.finish();
            }
        }
        private void pump(InputStream is, Channel ch) {
            byte[] buf = new byte[2048];
            try {
                int n;
                while ((n = is.read(buf)) > 0) {
                    ch.write(buf, n);
                }
            } catch (Throwable ignored) {
            }
        }

        // ---------------- tcp 代理（adb forward） ----------------

        private void startProxy(final int localId, final int hostId, final Socket target)
                throws IOException {
            final Channel ch = new Channel(localId, hostId);
            addChannel(ch);
            ch.attachSocket(target);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] buf = new byte[4096];
                    try {
                        InputStream tis = target.getInputStream();
                        int n;
                        while ((n = tis.read(buf)) > 0) {
                            ch.write(buf, n);
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        ch.finish();
                    }
                }
            }, "nsx-proxy").start();
        }

        // ---------------- sync（裸流） ----------------

        /** 同步流读取器：自动兼容「裸流」与「WRTE 包裹」两种到达方式。 */
        private final class SyncStream {
            private byte[] buf = new byte[8192];
            private int len;
            private final int ourId;
            private final int hostId;
            private boolean wrapped = true;

            SyncStream(int ourId, int hostId) {
                this.ourId = ourId;
                this.hostId = hostId;
            }

            boolean fill(int n) throws IOException {
                while (len < n) {
                    byte[] peek = new byte[4];
                    if (!readFully(peek, 4)) {
                        return false;
                    }
                    append(peek, 4);
                    wrapped = peek[0] == 'W' && peek[1] == 'R' && peek[2] == 'T' && peek[3] == 'E';
                    if (wrapped) {
                        if (len < 24) {
                            byte[] rest = new byte[24 - len];
                            if (!readFully(rest, rest.length)) {
                                return false;
                            }
                            append(rest, rest.length);
                        }
                        ByteBuffer hb = ByteBuffer.wrap(buf, 0, 24).order(ByteOrder.LITTLE_ENDIAN);
                        int cmd = hb.getInt();
                        int dl = hb.getInt(12);
                        consume(24);
                        if (cmd != CMD_WRTE) {
                            return false;
                        }
                        byte[] d = new byte[Math.max(0, dl)];
                        if (dl > 0 && !readFully(d, dl)) {
                            return false;
                        }
                        send(CMD_OKAY, ourId, hostId, null);
                        if (d.length > 0) {
                            int hn = Math.min(60, d.length);
                            StringBuilder hx = new StringBuilder();
                            for (int qi = 0; qi < hn; qi++) {
                                hx.append(String.format("%02x ", d[qi]));
                            }
                            Log.i(TAG, "sync frame payload(" + d.length + ")=" + hx);
                        }
                        append(d, d.length);
                    } else {
                        int need = Math.max(n, len + 1) - len;
                        byte[] d = new byte[need];
                        if (!readFully(d, need)) {
                            return false;
                        }
                        append(d, need);
                    }
                }
                return true;
            }

            private void append(byte[] d, int n) {
                if (len + n > buf.length) {
                    byte[] nb = new byte[Math.max(buf.length * 2, len + n)];
                    System.arraycopy(buf, 0, nb, 0, len);
                    buf = nb;
                }
                System.arraycopy(d, 0, buf, len, n);
                len += n;
            }

            /** 同步协议的 id 是 ASCII 顺序（等价于大端），长度等数字是小端。 */
            int readInt() {
                int v = ByteBuffer.wrap(buf, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                consume(4);
                return v;
            }

            int readLen() {
                int v = ByteBuffer.wrap(buf, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                consume(4);
                return v;
            }

            byte[] readBytes(int n) {
                byte[] out = new byte[n];
                System.arraycopy(buf, 0, out, 0, n);
                consume(n);
                return out;
            }

            void consume(int n) {
                if (n >= len) {
                    len = 0;
                } else {
                    System.arraycopy(buf, n, buf, 0, len - n);
                    len -= n;
                }
            }
        }

        private void rawSync(int ourId, int hostId) throws IOException {
            final SyncStream ss = new SyncStream(ourId, hostId);
            while (true) {
                if (!ss.fill(8)) {
                    return;
                }
                int id = ss.readInt();
                int len = ss.readLen();
                Log.i(TAG, "sync id=0x" + Integer.toHexString(id) + " len=" + len);
                if (id == ID_QUIT) {
                    return;
                }
                byte[] payload = new byte[0];
                if (len > 0) {
                    if (!ss.fill(len)) {
                        return;
                    }
                    payload = ss.readBytes(len);
                }
                if (id == ID_STAT) {
                    File f = new File(resolvePath(cstr(payload)));
                    // v1 协议下 host 收到 STAT 的 FAIL 会直接致命退出，所以不存在的路径
                    // 也要回一个全 0 的“合成 stat”（mode=0 → 不是目录 → host 会继续推文件）
                    syncIdOnly(ID_STAT);
                    if (f.exists()) {
                        writeInt(modeOf(f));
                        writeInt((int) f.length());
                        writeInt((int) (f.lastModified() / 1000));
                    } else {
                        writeInt(0);
                        writeInt(0);
                        writeInt(0);
                    }
                } else if (id == ID_LIST) {
                    File dir = new File(resolvePath(cstr(payload)));
                    File[] kids = dir.isDirectory() ? dir.listFiles() : null;
                    if (kids == null) {
                        syncFail("list failed: " + dir);
                    } else {
                        for (File k : kids) {
                            byte[] name = bytes(k.getName());
                            syncIdOnly(ID_DONE);
                            writeInt(modeOf(k));
                            writeInt((int) k.length());
                            writeInt((int) (k.lastModified() / 1000));
                            writeInt(name.length);
                            writeRaw(name);
                        }
                        syncHeader(ID_DONE, 0);
                    }
                } else if (id == ID_SEND) {
                    if (!ss.fill(4)) {
                        return;
                    }
                    ss.readBytes(4); // mode
                    String path = cstr(payload);
                    Log.i(TAG, "写入文件：" + path);
                    File f = new File(resolvePath(path));
                    File parent = f.getParentFile();
                    if (parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }
                    FileOutputStream os = new FileOutputStream(f);
                    boolean ok = true;
                    while (true) {
                        if (!ss.fill(8)) {
                            ok = false;
                            break;
                        }
                        int id2 = ss.readInt();
                        int len2 = ss.readLen();
                        if (id2 == ID_DATA) {
                            if (len2 > 0 && !ss.fill(len2)) {
                                ok = false;
                                break;
                            }
                            if (len2 > 0) {
                                os.write(ss.readBytes(len2));
                            }
                        } else if (id2 == ID_DONE) {
                            ss.fill(4);
                            ss.readBytes(4); // mtime
                            break;
                        } else {
                            ok = false;
                            break;
                        }
                    }
                    try {
                        os.close();
                    } catch (Throwable ignored) {
                    }
                    if (ok) {
                        syncHeader(ID_OKAY, 0);
                    } else {
                        syncFail("write failed: " + f);
                    }
                } else if (id == ID_RECV) {
                    File f = new File(resolvePath(cstr(payload)));
                    if (!f.exists() || f.isDirectory()) {
                        syncFail("recv failed: " + f);
                    } else {
                        FileInputStream is = new FileInputStream(f);
                        byte[] buf = new byte[60 * 1024];
                        int n;
                        while ((n = is.read(buf)) > 0) {
                            syncHeader(ID_DATA, n);
                            writeRaw(n == buf.length ? buf : java.util.Arrays.copyOf(buf, n));
                        }
                        is.close();
                        syncHeader(ID_DONE, 0);
                        writeInt((int) (f.lastModified() / 1000));
                    }
                } else {
                    Log.i(TAG, "sync unknown id=0x" + Integer.toHexString(id) + " len=" + len + " data=" + (payload.length > 60 ? java.util.Arrays.toString(java.util.Arrays.copyOf(payload, 60)) : java.util.Arrays.toString(payload)));
                    syncFail("unknown sync id");
                }
            }
        }
        private void syncIdOnly(int id) throws IOException {
            ByteBuffer b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
            b.putInt(id);
            writeRaw(b.array());
        }

        private void syncHeader(int id, int len) throws IOException {
            ByteBuffer b = ByteBuffer.allocate(8);
            b.order(ByteOrder.LITTLE_ENDIAN).putInt(id);
            b.putInt(len);
            writeRaw(b.array());
        }

        private void syncFail(String msg) throws IOException {
            byte[] m = bytes(msg);
            syncHeader(ID_FAIL, m.length);
            writeRaw(m);
        }

        private void writeInt(int v) throws IOException {
            ByteBuffer b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
            b.putInt(v);
            writeRaw(b.array());
        }

        private int modeOf(File f) {
            return f.isDirectory() ? 0040755 : 0100644;
        }

        // ---------------- 底层 ----------------

        private String cstr(byte[] p) {
            int z = 0;
            while (z < p.length && p[z] != 0) {
                z++;
            }
            return str(java.util.Arrays.copyOf(p, z));
        }

        private void writeRaw(byte[] d) throws IOException {
            if (syncOurId >= 0) {
                int off = 0;
                while (off < d.length) {
                    int n = Math.min(MAX_DATA, d.length - off);
                    byte[] chunk = (off == 0 && n == d.length) ? d
                            : java.util.Arrays.copyOfRange(d, off, off + n);
                    send(CMD_WRTE, syncOurId, syncHostId, chunk);
                    off += n;
                }
                return;
            }
            synchronized (writeLock) {
                out.write(d);
                out.flush();
            }
        }

        private void send(int cmd, int a0, int a1, byte[] data) throws IOException {
            int len = data == null ? 0 : data.length;
            ByteBuffer h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
            h.putInt(cmd);
            h.putInt(a0);
            h.putInt(a1);
            h.putInt(len);
            h.putInt(sum(data));
            h.putInt(cmd ^ 0xffffffff);
            synchronized (writeLock) {
                out.write(h.array());
                if (len > 0) {
                    out.write(data);
                }
                out.flush();
            }
        }

        private boolean readFully(byte[] buf, int len) {
            int got = 0;
            while (got < len) {
                int r;
                try {
                    r = in.read(buf, got, len - got);
                } catch (IOException e) {
                    return false;
                }
                if (r < 0) {
                    return false;
                }
                got += r;
            }
            return true;
        }

        /** shell / tcp 通道。 */
        private final class Channel {
            final int localId;
            final int remoteId;
            private OutputStream sink;
            private Process process;
            private volatile boolean closed;
            private boolean stdinClosed;
            boolean v2;
            private final java.io.ByteArrayOutputStream v2Parse = new java.io.ByteArrayOutputStream();
            private final java.io.ByteArrayOutputStream pending = new java.io.ByteArrayOutputStream();
            private final java.io.ByteArrayOutputStream inBuf = new java.io.ByteArrayOutputStream();

            /** 等 PC 侧送来 n 个字节（文件上传用）；超时返回 null。 */
            byte[] readIncoming(int n, long timeoutMs) {
                long deadline = System.currentTimeMillis() + timeoutMs;
                while (System.currentTimeMillis() < deadline) {
                    synchronized (inBuf) {
                        if (inBuf.size() >= n) {
                            byte[] all = inBuf.toByteArray();
                            inBuf.reset();
                            if (all.length > n) {
                                inBuf.write(all, n, all.length - n);
                            }
                            return java.util.Arrays.copyOf(all, n);
                        }
                    }
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException ignored) {
                    }
                }
                return null;
            }

            Channel(int localId, int remoteId) {
                this.localId = localId;
                this.remoteId = remoteId;
            }

            void attachProcess(Process p) {
                this.process = p;
                this.sink = p.getOutputStream();
                try {
                    if (pending.size() > 0) {
                        sink.write(pending.toByteArray());
                        sink.flush();
                    }
                    if (stdinClosed) {
                        sink.close();
                    }
                } catch (Throwable ignored) {
                }
            }

            void attachSocket(Socket s) throws IOException {
                this.sink = s.getOutputStream();
            }

            /** 收到 PC 侧数据：v2 通道按 shell 协议拆包，否则原样处理。 */
            void feed(byte[] d) {
                if (!v2) {
                    onData(d);
                    return;
                }
                try {
                    synchronized (v2Parse) {
                        v2Parse.write(d);
                    }
                    while (true) {
                        byte[] all;
                        synchronized (v2Parse) {
                            all = v2Parse.toByteArray();
                        }
                        if (all.length < 5) {
                            return;
                        }
                        int id = all[0] & 0xff;
                        int n = (all[1] & 0xff) | ((all[2] & 0xff) << 8)
                                | ((all[3] & 0xff) << 16) | ((all[4] & 0xff) << 24);
                        if (all.length < 5 + n) {
                            return;
                        }
                        byte[] payload = java.util.Arrays.copyOfRange(all, 5, 5 + n);
                        synchronized (v2Parse) {
                            v2Parse.reset();
                            if (all.length > 5 + n) {
                                v2Parse.write(all, 5 + n, all.length - 5 - n);
                            }
                        }
                        if (id == 0) {
                            onData(payload);
                        } else if (id == 4) {
                            stdinClosed = true;
                            try {
                                if (sink != null) {
                                    sink.close();
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            /** PC 侧发来的字节 → 进程 stdin / 目标 socket。 */
            void onData(byte[] d) {
                synchronized (inBuf) {
                    try {
                        inBuf.write(d);
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    if (sink != null) {
                        sink.write(d);
                        sink.flush();
                    } else {
                        pending.write(d);
                    }
                } catch (Throwable ignored) {
                }
            }

            /** 手表侧 → PC（分块，限速 4KB）。 */
            void write(byte[] data, int len) {
                try {
                    int off = 0;
                    while (off < len && !closed) {
                        int n = Math.min(v2 ? (MAX_DATA - 5) : MAX_DATA, len - off);
                        byte[] chunk;
                        if (v2) {
                            chunk = new byte[n + 5];
                            chunk[0] = 1; // STDOUT
                            chunk[1] = (byte) (n & 0xff);
                            chunk[2] = (byte) ((n >> 8) & 0xff);
                            chunk[3] = (byte) ((n >> 16) & 0xff);
                            chunk[4] = (byte) ((n >> 24) & 0xff);
                            System.arraycopy(data, off, chunk, 5, n);
                        } else {
                            chunk = java.util.Arrays.copyOfRange(data, off, off + n);
                        }
                        send(CMD_WRTE, localId, remoteId, chunk);
                        off += n;
                    }
                } catch (Throwable t) {
                    Log.i(TAG, "channel write: " + t);
                }
            }

            void write(byte[] data) {
                write(data, data.length);
            }

            void finish() {
                if (closed) {
                    return;
                }
                closed = true;
                if (v2) {
                    try {
                        send(CMD_WRTE, localId, remoteId, new byte[]{3, 4, 0, 0, 0, 0, 0, 0, 0});
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    send(CMD_CLSE, localId, remoteId, null);
                } catch (Throwable ignored) {
                }
                if (process != null) {
                    try {
                        process.destroy();
                    } catch (Throwable ignored) {
                    }
                }
                removeChannel(this);
            }

            /** host 关闭通道（= 它的 stdin 结束了）：关掉子进程 stdin，但继续把输出送完。 */
            void close() {
                stdinClosed = true;
                try {
                    if (sink != null) {
                        sink.close();
                    }
                } catch (Throwable ignored) {
                }
                if (process == null) {
                    closed = true;
                    removeChannel(this);
                }
            }
        }
    }

    private static int sum(byte[] data) {
        if (data == null) {
            return 0;
        }
        int s = 0;
        for (byte b : data) {
            s += (b & 0xff);
        }
        return s;
    }

    private static byte[] bytes(String s) {
        try {
            return s.getBytes("UTF-8");
        } catch (Throwable t) {
            return s.getBytes();
        }
    }

    private static String str(byte[] b) {
        try {
            return new String(b, "UTF-8");
        } catch (Throwable t) {
            return new String(b);
        }
    }
}
