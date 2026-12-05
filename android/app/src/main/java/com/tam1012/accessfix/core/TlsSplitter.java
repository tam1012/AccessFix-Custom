package com.tam1012.accessfix.core;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Tìm và chẻ gói bắt tay TLS (ClientHello) thành nhiều mảnh, để bộ lọc của nhà mạng
 * không ghép được tên trang nằm trong trường SNI.
 *
 * Cùng cách làm với bản AccessFix Windows (SplitProxyEngine.SendSplitStatic).
 */
public final class TlsSplitter {

    /** Chế độ chẻ, giống bản Windows: 2 = cắt sau byte đầu; 4 = cắt ngay trước tên trang; 3 = cả hai. */
    public static final int MODE_FIRST_BYTE = 2;
    public static final int MODE_BOTH = 3;
    public static final int MODE_BEFORE_SNI = 4;

    private TlsSplitter() {
    }

    /** true nếu byte đầu của luồng là bản ghi TLS (0x16) và kiểu là bắt tay (0x01). */
    public static boolean isTlsHandshake(byte[] d, int len) {
        return len >= 5 && d[0] == 0x16 && d[5] == 0x01;
    }

    /** Trả về tên trang trong trường SNI, hoặc null nếu không đọc được. */
    public static String findSni(byte[] d, int len) {
        int[] nameLen = new int[1];
        int off = findSniOffset(d, len, nameLen);
        if (off <= 0) {
            return null;
        }
        return new String(d, off, nameLen[0], java.nio.charset.StandardCharsets.US_ASCII);
    }

    /**
     * Vị trí bắt đầu của tên trang trong ClientHello (tính theo byte), hoặc -1 nếu không có.
     * nameLen[0] nhận độ dài của tên.
     */
    public static int findSniOffset(byte[] d, int len, int[] nameLen) {
        nameLen[0] = 0;
        try {
            if (len < 43 || d[0] != 0x16 || d[5] != 0x01) {
                return -1;
            }
            int p = 5 + 4 + 2 + 32; // header bản ghi + chiều dài bắt tay + phiên + ngẫu nhiên
            if (p >= len) {
                return -1;
            }
            p += 1 + (d[p] & 0xff); // Session ID
            if (p + 2 > len) {
                return -1;
            }
            p += 2 + (((d[p] & 0xff) << 8) | (d[p + 1] & 0xff)); // Cipher Suites
            if (p + 1 > len) {
                return -1;
            }
            p += 1 + (d[p] & 0xff); // Compression Methods
            if (p + 2 > len) {
                return -1;
            }
            int extEnd = p + 2 + (((d[p] & 0xff) << 8) | (d[p + 1] & 0xff));
            p += 2;
            while (p + 4 <= extEnd && p + 4 <= len) {
                int extType = ((d[p] & 0xff) << 8) | (d[p + 1] & 0xff);
                int extLen = ((d[p + 2] & 0xff) << 8) | (d[p + 3] & 0xff);
                if (extType == 0) { // server_name
                    int q = p + 4 + 2 + 1;
                    if (q + 2 <= len) {
                        int nl = ((d[q] & 0xff) << 8) | (d[q + 1] & 0xff);
                        if (nl > 0 && q + 2 + nl <= len) {
                            nameLen[0] = nl;
                            return q + 2;
                        }
                    }
                    return -1;
                }
                p += 4 + extLen;
            }
        } catch (RuntimeException e) {
            return -1;
        }
        return -1;
    }

    /**
     * Gửi gói đầu tiên ra ngoài, chẻ thành 2 mảnh (chế độ 2 hoặc 4) hoặc 3 mảnh (chế độ 3),
     * giữa các mảnh nghỉ một nhịp để chúng đi thành các gói riêng.
     */
    public static void sendSplit(OutputStream out, byte[] d, int len, int mode) throws IOException {
        int[] nameLen = new int[1];
        int sniOffset = findSniOffset(d, len, nameLen);

        int mid = (sniOffset > 0 && nameLen[0] > 1) ? (sniOffset + nameLen[0] / 2) : Math.min(2, len - 1);
        int first = (sniOffset > 0) ? (sniOffset + 1) : 1;

        int[] cuts;
        if (mode == MODE_FIRST_BYTE) {
            cuts = new int[]{1};
        } else if (mode == MODE_BEFORE_SNI) {
            cuts = new int[]{first};
        } else {
            cuts = new int[]{1, mid};
        }

        int pos = 0;
        for (int c : cuts) {
            if (c <= pos || c >= len) {
                continue;
            }
            out.write(d, pos, c - pos);
            out.flush();
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            pos = c;
        }
        if (pos < len) {
            out.write(d, pos, len - pos);
            out.flush();
        }
    }
}
