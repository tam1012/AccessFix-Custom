package com.tam1012.accessfix.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Hỏi địa chỉ IP của trang qua đường mã hóa HTTPS (DoH) thẳng tới Cloudflare và Google,
 * để nhà mạng không đưa IP rác, mà không cần đổi DNS của máy.
 * Cùng cách làm với bản AccessFix Windows (SplitProxyEngine.ResolveSafeAll).
 */
public final class DohResolver {

    private static final class Endpoint {
        final String host;
        final String path;

        Endpoint(String host, String path) {
            this.host = host;
            this.path = path;
        }
    }

    private static final Endpoint[] ENDPOINTS = new Endpoint[]{
            new Endpoint("1.1.1.1", "/dns-query"),
            new Endpoint("8.8.8.8", "/resolve"),
            new Endpoint("cloudflare-dns.com", "/dns-query"),
            new Endpoint("dns.google", "/resolve"),
    };

    private static final int CONNECT_TIMEOUT_MS = 2800;
    private static final int READ_TIMEOUT_MS = 2800;
    private static final long TTL_NS = 900L * 1000L * 1000L * 1000L; // 15 phút

    private static final class CacheItem {
        final List<InetAddress> ips = new ArrayList<>();
        long expireAtNs;
    }

    private final ConcurrentHashMap<String, CacheItem> cache = new ConcurrentHashMap<>();
    private final SocketProtector protector;

    public DohResolver(SocketProtector protector) {
        this.protector = protector == null ? SocketProtector.NONE : protector;
    }

    public void clearCache() {
        cache.clear();
    }

    /** Có phải địa chỉ IPv4 dùng được ra Internet (không phải địa chỉ nội bộ). */
    public static boolean isUsablePublicIpv4(InetAddress ip) {
        if (ip == null || ip.getAddress().length != 4) {
            return false;
        }
        byte[] b = ip.getAddress();
        if (b[0] == 0 || b[0] == 10 || b[0] == 127) {
            return false;
        }
        if ((b[0] & 0xff) == 169 && (b[1] & 0xff) == 254) {
            return false;
        }
        if ((b[0] & 0xff) == 172 && (b[1] & 0xff) >= 16 && (b[1] & 0xff) <= 31) {
            return false;
        }
        if ((b[0] & 0xff) == 192 && (b[1] & 0xff) == 168) {
            return false;
        }
        return true;
    }

    /**
     * Phân giải tên miền thành danh sách IPv4. Thử DoH trước, chỉ khi mọi kênh DoH đều lỗi
     * mới hỏi DNS của máy. Danh sách rỗng nghĩa là không phân giải được.
     */
    public List<InetAddress> resolve(String host) {
        if (host == null) {
            return Collections.emptyList();
        }
        host = host.trim();
        if (host.isEmpty()) {
            return Collections.emptyList();
        }
        // Đầu vào đã là địa chỉ IP thì dùng luôn, không cần hỏi ai (khác với bản .NET,
        // ở Java getByName với tên miền sẽ tự tra DNS nên phải kiểm bằng mẫu trước)
        if (isIpLiteral(host)) {
            try {
                List<InetAddress> one = new ArrayList<>();
                one.add(InetAddress.getByName(host));
                return one;
            } catch (Exception ignored) {
                return Collections.emptyList();
            }
        }

        long now = System.nanoTime();
        CacheItem cached = cache.get(host);
        if (cached != null) {
            synchronized (cached) {
                if (now < cached.expireAtNs && !cached.ips.isEmpty()) {
                    return new ArrayList<>(cached.ips);
                }
            }
        }

        List<InetAddress> resolved = new ArrayList<>();
        for (Endpoint ep : ENDPOINTS) {
            if (!resolved.isEmpty()) {
                break;
            }
            try {
                String json = httpsGet(ep, host);
                parseIps(json, resolved);
            } catch (Exception ignored) {
                // thử kênh kế tiếp
            }
        }

        if (resolved.isEmpty()) {
            try {
                InetAddress[] sys = InetAddress.getAllByName(host);
                for (InetAddress a : sys) {
                    if (isUsablePublicIpv4(a) && !resolved.contains(a)) {
                        resolved.add(a);
                    }
                }
            } catch (Exception ignored) {
                // mất mạng tạm thời
            }
        }

        if (!resolved.isEmpty()) {
            CacheItem item = new CacheItem();
            item.ips.addAll(resolved);
            item.expireAtNs = now + TTL_NS;
            cache.put(host, item);
            return new ArrayList<>(resolved);
        }

        // Nếu mất mạng tạm thời, dùng lại cache cũ nếu có
        if (cached != null) {
            synchronized (cached) {
                if (!cached.ips.isEmpty()) {
                    return new ArrayList<>(cached.ips);
                }
            }
        }
        return Collections.emptyList();
    }

    /** IP này nối được: đưa lên đầu danh sách để lần sau thử trước. */
    public void promote(String host, InetAddress ip) {
        CacheItem item = cache.get(host);
        if (item == null) {
            return;
        }
        synchronized (item) {
            if (item.ips.size() > 1 && item.ips.remove(ip)) {
                item.ips.add(0, ip);
            }
        }
    }

    /** IP này không nối được: đẩy xuống cuối danh sách. */
    public void invalidate(String host, InetAddress ip) {
        CacheItem item = cache.get(host);
        if (item == null) {
            return;
        }
        synchronized (item) {
            if (item.ips.size() > 1 && item.ips.remove(ip)) {
                item.ips.add(ip);
            }
        }
    }

    /** Lấy danh sách IP đang có trong cache (không hỏi thêm), để thử lần lượt. */
    public List<InetAddress> cached(String host) {
        CacheItem item = cache.get(host);
        if (item == null) {
            return Collections.emptyList();
        }
        synchronized (item) {
            return new ArrayList<>(item.ips);
        }
    }

    private static void parseIps(String json, List<InetAddress> out) {
        if (json == null) {
            return;
        }
        int idx = json.indexOf("\"data\"");
        while (idx >= 0) {
            int colon = json.indexOf(':', idx + 6);
            if (colon < 0) {
                break;
            }
            int q1 = json.indexOf('"', colon + 1);
            if (q1 < 0) {
                break;
            }
            int q2 = json.indexOf('"', q1 + 1);
            if (q2 < 0) {
                break;
            }
            String ipStr = json.substring(q1 + 1, q2).trim();
            try {
                InetAddress parsed = InetAddress.getByName(ipStr);
                if (ipStr.matches("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}") && isUsablePublicIpv4(parsed)
                        && !out.contains(parsed)) {
                    out.add(parsed);
                }
            } catch (Exception ignored) {
                // không phải IP
            }
            idx = json.indexOf("\"data\"", q2 + 1);
        }
    }

    private String httpsGet(Endpoint ep, String name) throws IOException {
        InetAddress address = InetAddress.getByName(ep.host);
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket socket = (SSLSocket) factory.createSocket();
        try {
            protector.protect(socket);
            socket.connect(new InetSocketAddress(address, 443), CONNECT_TIMEOUT_MS);
            SSLParameters params = socket.getSSLParameters();
            if (!isIpLiteral(ep.host)) {
                params.setServerNames(Collections.<javax.net.ssl.SNIServerName>singletonList(
                        new SNIHostName(ep.host)));
            }
            socket.setSSLParameters(params);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            socket.startHandshake();

            String request = "GET " + ep.path + "?name=" + URLEncoder.encode(name, "UTF-8") + "&type=A HTTP/1.1\r\n"
                    + "Host: " + ep.host + "\r\n"
                    + "Accept: application/dns-json\r\n"
                    + "User-Agent: AccessFix/1.0\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();

            InputStream in = socket.getInputStream();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0 && raw.size() < 256 * 1024) {
                raw.write(buf, 0, n);
            }
            byte[] all = raw.toByteArray();
            int headerEnd = findHeaderEnd(all);
            if (headerEnd < 0) {
                throw new IOException("Phản hồi HTTP không đầy đủ");
            }
            String headers = new String(all, 0, headerEnd, StandardCharsets.ISO_8859_1)
                    .toLowerCase(Locale.ROOT);
            int status = parseStatus(headers);
            if (status != 200) {
                throw new IOException("HTTP " + status);
            }
            int bodyStart = headerEnd + 4;
            if (headers.contains("transfer-encoding: chunked")) {
                decodeChunked(all, bodyStart, body);
            } else {
                body.write(all, bodyStart, all.length - bodyStart);
            }
            return new String(body.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
                // không có gì để làm
            }
        }
    }

    static boolean isIpLiteral(String s) {
        return s != null && s.matches("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
    }

    private static int findHeaderEnd(byte[] b) {
        for (int i = 0; i + 3 < b.length; i++) {
            if (b[i] == 13 && b[i + 1] == 10 && b[i + 2] == 13 && b[i + 3] == 10) {
                return i;
            }
        }
        return -1;
    }

    private static int parseStatus(String headers) {
        try {
            String first = headers.split("\n")[0].trim();
            return Integer.parseInt(first.split(" ")[1]);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static void decodeChunked(byte[] all, int start, ByteArrayOutputStream out) throws IOException {
        int pos = start;
        while (pos < all.length) {
            int lineEnd = pos;
            while (lineEnd + 1 < all.length && !(all[lineEnd] == 13 && all[lineEnd + 1] == 10)) {
                lineEnd++;
            }
            int size = Integer.parseInt(new String(all, pos, lineEnd - pos, StandardCharsets.ISO_8859_1).trim(), 16);
            if (size == 0) {
                return;
            }
            pos = lineEnd + 2;
            if (pos + size > all.length) {
                throw new IOException("Chunk không đầy đủ");
            }
            out.write(all, pos, size);
            pos += size + 2;
        }
    }
}
