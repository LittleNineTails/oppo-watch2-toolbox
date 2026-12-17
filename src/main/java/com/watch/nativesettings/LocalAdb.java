package com.watch.nativesettings;

import android.util.Log;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** 极简本机 ADB 客户端：连接 127.0.0.1:PORT，用应用自有密钥认证并执行 shell 命令。 */
final class LocalAdb {

    private static final String TAG = "NativeSettings";
    /** 依次尝试的端口：标准 5555、OPPO 工程模式 6776。 */
    static final int[] PORTS = {5555, 6776};

    private static final int CMD_CNXN = 0x4e584e43;
    private static final int CMD_AUTH = 0x48545541;
    private static final int CMD_OPEN = 0x4e45504f;
    private static final int CMD_OKAY = 0x59414b4f;
    private static final int CMD_CLSE = 0x45534c43;
    private static final int CMD_WRTE = 0x45545257;
    private static final int AUTH_TOKEN = 1;
    private static final int AUTH_SIGNATURE = 2;
    private static final int AUTH_RSAPUBLICKEY = 3;
    private static final int MAX_DATA = 256 * 1024;
    private static final int VERSION = 0x01000001;

    private final int port;
    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private int pendingLen;
    private int pendingCmd;
    private int pendingArg0;

    private LocalAdb(int port) {
        this.port = port;
    }

    /** 第一个在监听的本机端口；都没监听返回 -1。 */
    static int listeningPort() {
        for (int p : PORTS) {
            if (isListening(p)) {
                return p;
            }
        }
        return -1;
    }

    static boolean isListening() {
        return listeningPort() > 0;
    }

    /** 指定端口是否在监听。 */
    static boolean isListening(int port) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress("127.0.0.1", port), 600);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** 运行 shell 命令（自动挑选在监听的端口）；失败返回 null。 */
    static String runShell(String command) {
        int p = listeningPort();
        if (p <= 0) {
            return null;
        }
        return runShell(p, command);
    }

    /** 在指定端口运行 shell 命令；成功返回输出（可能为空串），失败返回 null。 */
    static String runShell(int port, String command) {
        LocalAdb adb = new LocalAdb(port);
        try {
            return adb.exec(command);
        } catch (Exception e) {
            Log.i(TAG, "localAdb(" + port + "): FAIL " + e);
            return null;
        } finally {
            adb.close();
        }
    }

    private String exec(String command) throws Exception {
        socket = new Socket();
        socket.connect(new InetSocketAddress("127.0.0.1", port), 4000);
        socket.setSoTimeout(180000);
        in = socket.getInputStream();
        out = socket.getOutputStream();
        Log.i(TAG, "localAdb(" + port + "): connected");

        send(CMD_CNXN, VERSION, MAX_DATA, bytes("host::local\u0000"));

        int attempt = 0;
        int localId = 1;
        StringBuilder output = new StringBuilder();
        long deadline = System.currentTimeMillis() + 180000;

        while (System.currentTimeMillis() < deadline) {
            int[] h = readHeader();
            if (h == null) {
                Log.i(TAG, "localAdb: stream closed");
                break;
            }
            int cmd = h[0];
            int arg0 = h[1];
            int arg1 = h[2];
            byte[] data = readPayload();
            Log.i(TAG, "localAdb: recv cmd=" + Integer.toHexString(cmd) + " arg0=" + arg0
                    + " arg1=" + arg1 + " len=" + (data == null ? -1 : data.length));

            if (cmd == CMD_AUTH) {
                if (arg0 == AUTH_TOKEN && data != null) {
                    if (attempt == 0) {
                        attempt = 1;
                        byte[] sig = AdbKeyUtil.sign(data);
                        if (sig != null) {
                            send(CMD_AUTH, AUTH_SIGNATURE, 0, sig);
                        } else {
                            Log.i(TAG, "localAdb: sign fail");
                            break;
                        }
                    } else if (attempt == 1) {
                        attempt = 2;
                        byte[] blob = AdbKeyUtil.publicKeyPayload();
                        if (blob != null) {
                            Log.i(TAG, "localAdb: pubkey sent, wait for user confirm");
                            send(CMD_AUTH, AUTH_RSAPUBLICKEY, 0, blob);
                        } else {
                            break;
                        }
                    }
                }
            } else if (cmd == CMD_CNXN) {
                Log.i(TAG, "localAdb: auth OK, open shell");
                send(CMD_OPEN, localId, 0, bytes("shell:" + command + "\u0000"));
            } else if (cmd == CMD_WRTE) {
                if (data != null) {
                    output.append(new String(data));
                    send(CMD_OKAY, localId, arg0, null);
                }
            } else if (cmd == CMD_CLSE) {
                Log.i(TAG, "localAdb: done, out=" + output);
                break;
            }
        }
        return output.toString();
    }

    private void send(int cmd, int arg0, int arg1, byte[] payload) throws Exception {
        int len = payload == null ? 0 : payload.length;
        ByteBuffer h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(cmd);
        h.putInt(arg0);
        h.putInt(arg1);
        h.putInt(len);
        h.putInt(checksum(payload));
        h.putInt(cmd ^ 0xffffffff);
        out.write(h.array());
        if (len > 0) {
            out.write(payload);
        }
        out.flush();
    }

    private int[] readHeader() throws Exception {
        byte[] h = new byte[24];
        int got = 0;
        while (got < 24) {
            int r = in.read(h, got, 24 - got);
            if (r < 0) {
                return null;
            }
            got += r;
        }
        ByteBuffer bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        pendingCmd = bb.getInt();
        pendingArg0 = bb.getInt();
        int arg1 = bb.getInt();
        pendingLen = bb.getInt();
        bb.getInt();
        int magic = bb.getInt();
        if (magic != (pendingCmd ^ 0xffffffff)) {
            throw new Exception("bad magic");
        }
        return new int[]{pendingCmd, pendingArg0, arg1};
    }

    private byte[] readPayload() throws Exception {
        if (pendingLen <= 0) {
            return null;
        }
        byte[] p = new byte[pendingLen];
        int got = 0;
        while (got < pendingLen) {
            int r = in.read(p, got, pendingLen - got);
            if (r < 0) {
                throw new Exception("eof");
            }
            got += r;
        }
        return p;
    }

    private static int checksum(byte[] data) {
        if (data == null) {
            return 0;
        }
        int sum = 0;
        for (byte b : data) {
            sum += (b & 0xff);
        }
        return sum;
    }

    private static byte[] bytes(String s) {
        try {
            return s.getBytes("UTF-8");
        } catch (Exception e) {
            return s.getBytes();
        }
    }

    private void close() {
        try {
            socket.close();
        } catch (Exception ignored) {
        }
    }
}
