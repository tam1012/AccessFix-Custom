package com.tam1012.accessfix.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Đo thử một trang: gửi gói bắt tay TLS chuẩn có kèm tên trang (chẻ hoặc không chẻ),
 * rồi chờ máy chủ trả lời. Bị nhà mạng chặn thì sẽ không thấy máy chủ trả lời gì.
 */
final class TlsProbe {

    private static final SecureRandom RANDOM = new SecureRandom();

    private TlsProbe() {
    }

    /** Trả về mô tả kết quả; ném IOException nếu không nhận được câu trả lời hợp lệ từ máy chủ. */
    static String probe(Socket tcp, String host, int mode, int timeoutMs) throws IOException {
        byte[] hello = buildClientHello(host);
        OutputStream out = tcp.getOutputStream();
        if (mode == 0) {
            out.write(hello);
            out.flush();
        } else {
            TlsSplitter.sendSplit(out, hello, hello.length, mode);
        }
        tcp.setSoTimeout(timeoutMs);
        InputStream in = tcp.getInputStream();
        byte[] h = new byte[5];
        readFully(in, h);
        int type = h[0] & 0xff;
        int len = ((h[1] & 0xff) << 8) | (h[2] & 0xff);
        if ((type != 0x16 && type != 0x15) || len <= 0 || len > 18432) {
            throw new IOException("Máy chủ trả lời không phải TLS (byte đầu 0x"
                    + Integer.toHexString(type) + ")");
        }
        if (type == 0x15 && len >= 2) {
            byte[] a = new byte[2];
            readFully(in, a);
            return "Đã tới được máy chủ (máy chủ từ chối bắt tay thử, mã " + (a[1] & 0xff) + ")";
        }
        if (type == 0x15) {
            return "Đã tới được máy chủ (máy chủ từ chối bắt tay thử)";
        }
        return "Vượt chặn OK";
    }

    static byte[] buildClientHello(String host) {
        byte[] name = host.getBytes(StandardCharsets.US_ASCII);
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);

        ByteArrayOutputStream ext = new ByteArrayOutputStream();
        // server_name: tên trang nằm ở gần đầu gói
        byte[] sni = new byte[5 + name.length];
        int listLen = 3 + name.length;
        sni[0] = (byte) (listLen >> 8);
        sni[1] = (byte) listLen;
        sni[2] = 0; // loại: tên máy chủ
        sni[3] = (byte) (name.length >> 8);
        sni[4] = (byte) name.length;
        System.arraycopy(name, 0, sni, 5, name.length);
        ext.write(0);
        ext.write(0);
        ext.write((sni.length >> 8) & 0xff);
        ext.write(sni.length & 0xff);
        ext.write(sni, 0, sni.length);
        // supported_versions: TLS 1.3
        byte[] versions = {0, 43, 0, 4, 0, 2, 3, 4};
        ext.write(versions, 0, versions.length);
        // psk_key_exchange_modes
        byte[] pskModes = {0, 45, 0, 2, 1, 1};
        ext.write(pskModes, 0, pskModes.length);
        // supported_groups: x25519
        byte[] groups = {0, 10, 0, 2, 0, 29};
        ext.write(groups, 0, groups.length);
        // key_share: x25519
        byte[] key = x25519PublicKey();
        byte[] share = new byte[42];
        share[1] = 51;
        share[3] = 0x26; // độ dài phần dữ liệu = 38
        share[5] = 0x24; // danh sách khóa = 36
        share[7] = 0x1d; // nhóm x25519
        share[9] = 0x20; // khóa 32 byte
        System.arraycopy(key, 0, share, 10, 32);
        ext.write(share, 0, share.length);
        // signature_algorithms
        byte[] sig = {0, 13, 0, 6, 0, 4, 4, 3, 8, 4};
        ext.write(sig, 0, sig.length);
        byte[] extBytes = ext.toByteArray();

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(3);
        body.write(3);
        body.write(random, 0, 32);
        body.write(32);
        body.write(random, 0, 32);
        byte[] ciphers = {0, 10, 0x13, 0x01, 0x13, 0x02, 0x13, 0x03, (byte) 0xC0, 0x2F, (byte) 0xC0, 0x2B};
        body.write(ciphers, 0, ciphers.length);
        body.write(1);
        body.write(0);
        body.write((extBytes.length >> 8) & 0xff);
        body.write(extBytes.length & 0xff);
        body.write(extBytes, 0, extBytes.length);
        byte[] bodyBytes = body.toByteArray();

        ByteArrayOutputStream handshake = new ByteArrayOutputStream();
        handshake.write(1);
        writeUInt24(handshake, bodyBytes.length);
        handshake.write(bodyBytes, 0, bodyBytes.length);
        byte[] hsBytes = handshake.toByteArray();

        ByteArrayOutputStream record = new ByteArrayOutputStream();
        record.write(0x16);
        record.write(3);
        record.write(1);
        record.write((hsBytes.length >> 8) & 0xff);
        record.write(hsBytes.length & 0xff);
        record.write(hsBytes, 0, hsBytes.length);
        return record.toByteArray();
    }

    private static byte[] x25519PublicKey() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("X25519");
            byte[] encoded = kpg.generateKeyPair().getPublic().getEncoded();
            return Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
        } catch (Exception e) {
            byte[] key = new byte[32];
            RANDOM.nextBytes(key);
            return key;
        }
    }

    private static void writeUInt24(ByteArrayOutputStream out, int v) {
        out.write((v >> 16) & 0xff);
        out.write((v >> 8) & 0xff);
        out.write(v & 0xff);
    }

    private static void readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n <= 0) {
                throw new IOException("Máy chủ ngắt kết nối trước khi trả lời");
            }
            off += n;
        }
    }
}
