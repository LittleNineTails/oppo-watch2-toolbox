package com.watch.nativesettings;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;

/** 应用自带的 ADB 密钥（首次使用生成，存于应用私有目录）。 */
final class AdbKeyUtil {

    private static final String TAG = "NativeSettings";
    private static PrivateKey sPriv;
    private static PublicKey sPub;

    static synchronized void ensure(Context ctx) {
        load(ctx);
    }

    static synchronized byte[] sign(byte[] token) {
        if (sPriv == null) {
            return null;
        }
        try {
            Signature sig = Signature.getInstance("SHA1withRSA");
            sig.initSign(sPriv);
            sig.update(token);
            return sig.sign();
        } catch (Exception e) {
            Log.i(TAG, "key: sign FAIL " + e);
            return null;
        }
    }

    /** AUTH RSAPUBLICKEY 负载：base64(adb 公钥结构) + "\0"。 */
    static synchronized byte[] publicKeyPayload() {
        if (sPub == null) {
            return null;
        }
        try {
            RSAPublicKey pub = (RSAPublicKey) sPub;
            BigInteger n = pub.getModulus();
            BigInteger e = pub.getPublicExponent();
            BigInteger two32 = BigInteger.ONE.shiftLeft(32);
            BigInteger inv = n.mod(two32).modInverse(two32);
            long n0inv = inv.negate().mod(two32).longValue();
            byte[] mod = littleEndian(n, 256);
            byte[] rr = littleEndian(BigInteger.ONE.shiftLeft(4096).mod(n), 256);
            ByteBuffer bb = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
            bb.putInt(524);
            bb.putInt((int) n0inv);
            bb.put(mod);
            bb.put(rr);
            bb.putInt(e.intValue());
            String b64 = Base64.encodeToString(bb.array(), Base64.NO_WRAP);
            return (b64 + "\u0000").getBytes("UTF-8");
        } catch (Exception ex) {
            Log.i(TAG, "key: blob FAIL " + ex);
            return null;
        }
    }

    private static byte[] littleEndian(BigInteger v, int size) {
        byte[] be = v.toByteArray();
        byte[] out = new byte[size];
        int start = 0;
        while (start < be.length - 1 && be[start] == 0) {
            start++;
        }
        int len = be.length - start;
        for (int i = 0; i < len && i < size; i++) {
            out[i] = be[be.length - 1 - i];
        }
        return out;
    }

    private static synchronized void load(Context ctx) {
        if (sPriv != null) {
            return;
        }
        try {
            File f = new File(ctx.getFilesDir(), "adbkey.pk8");
            if (f.exists()) {
                byte[] der = readAll(f);
                KeyFactory kf = KeyFactory.getInstance("RSA");
                sPriv = kf.generatePrivate(new PKCS8EncodedKeySpec(der));
                RSAPrivateCrtKey crt = (RSAPrivateCrtKey) sPriv;
                sPub = kf.generatePublic(new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
                Log.i(TAG, "key: loaded");
                return;
            }
        } catch (Exception e) {
            Log.i(TAG, "key: load FAIL " + e);
        }
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair kp = kpg.generateKeyPair();
            sPriv = kp.getPrivate();
            sPub = kp.getPublic();
            writeAll(new File(ctx.getFilesDir(), "adbkey.pk8"), sPriv.getEncoded());
            Log.i(TAG, "key: generated");
        } catch (Exception e) {
            Log.i(TAG, "key: gen FAIL " + e);
        }
    }

    private static byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[(int) f.length()];
            int got = 0;
            while (got < b.length) {
                int r = in.read(b, got, b.length - got);
                if (r < 0) {
                    break;
                }
                got += r;
            }
            return b;
        } finally {
            in.close();
        }
    }

    private static void writeAll(File f, byte[] data) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(data);
        } finally {
            out.close();
        }
    }
}