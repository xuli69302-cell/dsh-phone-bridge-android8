package com.dsh.phonebridge27;

import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** DSH phone bridge v1 wire protocol (DSHP). */
final class Protocol {
    static final byte[] MAGIC = {'D', 'S', 'H', 'P'};
    static final int VERSION = 1;
    static final int HEADER_LEN = 19;
    static final int MAX_FRAME = 8 * 1024 * 1024;
    static final int TYPE_HELLO = 1;
    static final int TYPE_CHALLENGE = 2;
    static final int TYPE_AUTH = 3;
    static final int TYPE_OK = 4;
    static final int TYPE_CMD = 5;
    static final int TYPE_RESULT = 6;
    static final int TYPE_EVENT = 7;
    static final int FLAG_ENCRYPTED = 1;
    private static final byte[] EC_PREFIX = hex("3059301306072a8648ce3d020106082a8648ce3d030107034200");
    private static final SecureRandom RNG = new SecureRandom();

    private Protocol() {}

    static byte[] random(int n) {
        byte[] b = new byte[n];
        RNG.nextBytes(b);
        return b;
    }

    static String b64u(byte[] b) {
        return Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }

    static byte[] unb64u(String s) {
        return Base64.decode(s, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    static String utf8(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    static byte[] sha256(byte[] b) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(b);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static byte[] pbkdf2(String password, byte[] salt, int iterations, int length) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, length * 8);
            SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return f.generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static byte[] hkdf(byte[] ikm, byte[] salt, String info, int len) {
        byte[] prk = hmac(salt.length == 0 ? new byte[32] : salt, ikm);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] prev = new byte[0];
        byte[] infoBytes = utf8(info);
        int counter = 1;
        while (out.size() < len) {
            ByteArrayOutputStream input = new ByteArrayOutputStream();
            input.write(prev, 0, prev.length);
            input.write(infoBytes, 0, infoBytes.length);
            input.write(counter++);
            prev = hmac(prk, input.toByteArray());
            out.write(prev, 0, prev.length);
        }
        return Arrays.copyOf(out.toByteArray(), len);
    }

    static KeyPair genEcdh() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(new ECGenParameterSpec("secp256r1"), RNG);
            return kpg.generateKeyPair();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** Raw uncompressed P-256 public key: 0x04 || X(32) || Y(32). */
    static byte[] rawPublic(KeyPair kp) {
        java.security.interfaces.ECPublicKey pub = (java.security.interfaces.ECPublicKey) kp.getPublic();
        ByteArrayOutputStream out = new ByteArrayOutputStream(65);
        out.write(4);
        writePadded(out, pub.getW().getAffineX().toByteArray(), 32);
        writePadded(out, pub.getW().getAffineY().toByteArray(), 32);
        return out.toByteArray();
    }

    private static void writePadded(ByteArrayOutputStream out, byte[] src, int size) {
        if (src.length > size) {
            out.write(src, src.length - size, size);
        } else {
            for (int i = src.length; i < size; i++) out.write(0);
            out.write(src, 0, src.length);
        }
    }

    static byte[] ecdh(PrivateKey priv, byte[] peerRaw) {
        try {
            if (peerRaw.length != 65 || peerRaw[0] != 4) {
                throw new IllegalArgumentException("bad P-256 public key");
            }
            byte[] der = new byte[EC_PREFIX.length + peerRaw.length];
            System.arraycopy(EC_PREFIX, 0, der, 0, EC_PREFIX.length);
            System.arraycopy(peerRaw, 0, der, EC_PREFIX.length, peerRaw.length);
            PublicKey pub = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
            javax.crypto.KeyAgreement ka = javax.crypto.KeyAgreement.getInstance("ECDH");
            ka.init(priv);
            ka.doPhase(pub, true);
            return ka.generateSecret();
        } catch (Exception e) {
            throw new RuntimeException("ECDH failed: " + e.getMessage(), e);
        }
    }

    static byte[] frame(byte[] payload, int type, int flags, long seq) {
        ByteBuffer buf = ByteBuffer.allocate(HEADER_LEN + payload.length);
        buf.put(MAGIC);
        buf.put((byte) VERSION);
        buf.put((byte) type);
        buf.put((byte) flags);
        buf.putLong(seq);
        buf.putInt(payload.length);
        buf.put(payload);
        return buf.array();
    }

    static final class Frame {
        final int type;
        final int flags;
        final long seq;
        final byte[] payload;
        final byte[] header;
        Frame(int type, int flags, long seq, byte[] payload, byte[] header) {
            this.type = type;
            this.flags = flags;
            this.seq = seq;
            this.payload = payload;
            this.header = header;
        }
    }

    static Frame readFrame(java.io.InputStream in) throws java.io.IOException {
        byte[] head = readExact(in, HEADER_LEN);
        if (!Arrays.equals(Arrays.copyOf(head, 4), MAGIC)) {
            throw new java.io.IOException("bad magic");
        }
        if ((head[4] & 0xff) != VERSION) {
            throw new java.io.IOException("bad version");
        }
        int type = head[5] & 0xff;
        int flags = head[6] & 0xff;
        long seq = ByteBuffer.wrap(head, 7, 8).getLong();
        int len = ByteBuffer.wrap(head, 15, 4).getInt();
        if (len < 0 || len > MAX_FRAME) {
            throw new java.io.IOException("bad frame length: " + len);
        }
        return new Frame(type, flags, seq, readExact(in, len), head);
    }

    private static byte[] readExact(java.io.InputStream in, int n) throws java.io.IOException {
        byte[] out = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(out, off, n - off);
            if (r < 0) throw new java.io.EOFException("unexpected EOF");
            off += r;
        }
        return out;
    }

    static byte[] seal(byte[] plain, byte[] key, byte[] header, long seq) {
        try {
            byte[] nonce = new byte[12];
            ByteBuffer.wrap(nonce).putLong(4, seq);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce), RNG);
            c.updateAAD(header);
            return c.doFinal(plain);
        } catch (Exception e) {
            throw new RuntimeException("seal failed: " + e.getMessage(), e);
        }
    }

    static byte[] open(byte[] cipher, byte[] header, byte[] key, long seq) {
        try {
            byte[] nonce = new byte[12];
            ByteBuffer.wrap(nonce).putLong(4, seq);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            c.updateAAD(header);
            return c.doFinal(cipher);
        } catch (Exception e) {
            throw new RuntimeException("open failed: " + e.getMessage(), e);
        }
    }

    static final class Session {
        final byte[] key;
        final byte[] proofC;
        final byte[] proofS;
        Session(byte[] key, byte[] proofC, byte[] proofS) {
            this.key = key;
            this.proofC = proofC;
            this.proofS = proofS;
        }
    }

    static Session derive(String deviceId, byte[] nonceC, byte[] nonceS, byte[] psk,
                          byte[] deviceKey, byte[] salt, PrivateKey clientPriv,
                          byte[] serverPub, String mode) {
        byte[] shared = ecdh(clientPriv, serverPub);
        ByteArrayOutputStream ikm = new ByteArrayOutputStream();
        ikm.write(shared, 0, shared.length);
        ikm.write(psk, 0, psk.length);
        ikm.write(deviceKey, 0, deviceKey.length);
        ByteArrayOutputStream saltRaw = new ByteArrayOutputStream();
        saltRaw.write(salt, 0, salt.length);
        saltRaw.write(nonceC, 0, nonceC.length);
        saltRaw.write(nonceS, 0, nonceS.length);
        byte[] salt2 = sha256(saltRaw.toByteArray());
        byte[] key = hkdf(ikm.toByteArray(), salt2, "dsh-phone-v1", 32);
        String transcript = String.join("|",
                "dsh-phone-v1", deviceId, b64u(nonceC), b64u(nonceS), mode);
        byte[] proofC = hmac(key, utf8(transcript + "|C"));
        byte[] proofS = hmac(key, utf8(transcript + "|S"));
        return new Session(key, proofC, proofS);
    }
}