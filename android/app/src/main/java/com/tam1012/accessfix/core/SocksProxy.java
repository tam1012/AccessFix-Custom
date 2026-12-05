package com.tam1012.accessfix.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Trạm trung chuyển nội bộ (giao thức SOCKS5, chỉ lắng nghe trên 127.0.0.1).
 * Đường hầm VPN nộp từng kết nối vào đây kèm tên trang; trạm quyết định trang nào
 * đi qua bộ chẻ gói (DoH + thử lần lượt các IP + chẻ ClientHello), trang nào đi thẳng.
 * Đây là phần tương đương SplitProxyEngine của bản AccessFix Windows.
 */
public final class SocksProxy {

    private static final byte[] LOOPBACK = {127, 0, 0, 1};
    private static final int CONNECT_TIMEOUT_MS = 3500;
    private static final int DIRECT_TIMEOUT_MS = 8000;
    private static final int HELLO_TIMEOUT_MS = 15000;
    private static final int FIRST_BUF = 65536;
    private static final int UDP_IDLE_MS = 60000;
    private static final int UDP_MAX_ENTRIES = 256;

    private final DomainRules rules;
    private final DohResolver resolver;
    private final SocketProtector protector;

    private volatile int splitMode = TlsSplitter.MODE_BOTH;
    private volatile boolean running;
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private Thread acceptThread;

    private final Set<Socket> openSockets = ConcurrentHashMap.newKeySet();
    private final AtomicInteger active = new AtomicInteger();
    private final AtomicLong total = new AtomicLong();
    private final AtomicLong splitCount = new AtomicLong();
    private final AtomicLong udpBlocked = new AtomicLong();
    private volatile String lastHost = "";
    private volatile String lastError = "";

    public SocksProxy(DomainRules rules, DohResolver resolver, SocketProtector protector) {
        this.rules = rules;
        this.resolver = resolver;
        this.protector = protector == null ? SocketProtector.NONE : protector;
    }

    public void setSplitMode(int mode) {
        splitMode = mode;
    }

    public int getSplitMode() {
        return splitMode;
    }

    public boolean isRunning() {
        return running;
    }

    public long getTotalConnections() {
        return total.get();
    }

    public int getActiveConnections() {
        return active.get();
    }

    public long getSplitConnections() {
        return splitCount.get();
    }

    public long getUdpBlocked() {
        return udpBlocked.get();
    }

    public String getLastHost() {
        return lastHost;
    }

    public String getLastError() {
        return lastError;
    }

    /** Mở trạm trung chuyển, trả về cổng đang dùng. */
    public synchronized int start(int preferredPort, int attempts) throws IOException {
        if (running) {
            return serverSocket.getLocalPort();
        }
        IOException lastFailure = null;
        for (int p = preferredPort; p < preferredPort + attempts; p++) {
            try {
                ServerSocket candidate = new ServerSocket();
                candidate.bind(new InetSocketAddress(InetAddress.getByAddress(LOOPBACK), p), 256);
                serverSocket = candidate;
                break;
            } catch (IOException e) {
                lastFailure = e;
            }
        }
        if (serverSocket == null) {
            throw lastFailure != null ? lastFailure : new IOException("Không mở được cổng nội bộ");
        }
        pool = Executors.newCachedThreadPool(new ThreadFactory() {
            private final AtomicInteger seq = new AtomicInteger();

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "AccessFix-conn-" + seq.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
        running = true;
        acceptThread = new Thread(this::acceptLoop, "AccessFix-socks-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return serverSocket.getLocalPort();
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
                // đã đóng
            }
            serverSocket = null;
        }
        for (Socket s : openSockets) {
            closeQuietly(s);
        }
        openSockets.clear();
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                try {
                    pool.execute(() -> handleClient(client));
                    openSockets.add(client);
                } catch (RuntimeException e) {
                    closeQuietly(client); // đã dừng trong lúc đang nhận kết nối
                }
            } catch (IOException | RuntimeException e) {
                if (running) {
                    lastError = "Chờ kết nối lỗi: " + e.getMessage();
                }
            }
        }
    }

    /**
     * Đo thử một trang: hỏi IP sạch, nối tới trang, chẻ gói bắt tay theo chế độ chosen
     * và xem bắt tay TLS có hoàn tất không. mode = 0 nghĩa là không chẻ (để so sánh).
     */
    public DomainTestResult testDomain(String domainInput, int mode) {
        String norm = DomainRules.normalize(domainInput);
        DomainTestResult r = new DomainTestResult();
        r.domain = norm == null ? String.valueOf(domainInput) : norm;
        if (norm == null) {
            r.message = "Tên miền không hợp lệ";
            return r;
        }
        List<String> candidates = probeHosts(norm);
        DomainTestResult lastFailure = null;
        for (String host : candidates) {
            long start = System.nanoTime();
            List<InetAddress> ips = resolver.resolve(host);
            if (ips.isEmpty()) {
                lastFailure = failure(r.domain, "", start, "Không phân giải được địa chỉ IP (DoH)");
                continue;
            }
            Socket tcp = null;
            try {
                tcp = connectWithFailover(host, 443);
                if (tcp == null) {
                    lastFailure = failure(r.domain, ips.get(0).getHostAddress(), start,
                            "Không nối được tới cổng 443 (" + ips.get(0).getHostAddress() + ") - có thể bị chặn IP");
                    continue;
                }
                InetAddress connectedIp = ((InetSocketAddress) tcp.getRemoteSocketAddress()).getAddress();
                String verdict = TlsProbe.probe(tcp, host, mode, 4500);
                r.success = true;
                r.ip = connectedIp.getHostAddress();
                r.elapsedMs = (System.nanoTime() - start) / 1000000L;
                r.message = (mode == 0 ? "Nối được KHÔNG chẻ" : verdict) + " (" + r.elapsedMs
                        + " ms, IP " + r.ip + ")";
                return r;
            } catch (IOException | RuntimeException e) {
                lastFailure = failure(r.domain, ips.get(0).getHostAddress(), start,
                        "Lỗi bắt tay TLS: " + shortError(e));
            } finally {
                openSockets.remove(tcp);
                closeQuietly(tcp);
            }
        }
        return lastFailure != null ? lastFailure : r;
    }

    private static DomainTestResult failure(String domain, String ip, long start, String message) {
        DomainTestResult r = new DomainTestResult();
        r.domain = domain;
        r.ip = ip;
        r.elapsedMs = (System.nanoTime() - start) / 1000000L;
        r.message = message;
        return r;
    }

    /** Một số trang cần thử thêm địa chỉ con của ảnh/CDN mới thuyết phục. */
    private static List<String> probeHosts(String norm) {
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        if (norm.equals("licdn.com")) {
            list.add("static.licdn.com");
        } else if (norm.equals("quoracdn.net")) {
            list.add("qph.cf2.quoracdn.net");
        } else if (norm.equals("steamstatic.com")) {
            list.add("shared.akamai.steamstatic.com");
        } else if (norm.equals("bbci.co.uk")) {
            list.add("ichef.bbci.co.uk");
        } else if (norm.equals("discordapp.net")) {
            list.add("media.discordapp.net");
        } else if (norm.equals("redditmedia.com")) {
            list.add("styles.redditmedia.com");
        }
        list.add(norm);
        if (!norm.startsWith("www.")) {
            list.add("www." + norm);
        }
        return list;
    }

    private static final class Target {
        String host;
        boolean byName;
        InetAddress ip;
        int port;
    }

    private void handleClient(Socket client) {
        boolean counted = false;
        try {
            client.setTcpNoDelay(true);
            client.setKeepAlive(true);
            InputStream in = client.getInputStream();
            OutputStream out = client.getOutputStream();

            int ver = in.read();
            int nmethods = in.read();
            if (ver != 5 || nmethods <= 0) {
                return;
            }
            boolean noAuth = false;
            for (int i = 0; i < nmethods; i++) {
                if (in.read() == 0) {
                    noAuth = true;
                }
            }
            if (!noAuth) {
                out.write(new byte[]{5, (byte) 0xFF});
                out.flush();
                return;
            }
            out.write(new byte[]{5, 0});
            out.flush();

            if (in.read() != 5) {
                return;
            }
            int cmd = in.read();
            in.read(); // byte dự phòng
            int atype = in.read();
            if (cmd == 3) {
                skipAddress(in, atype);
            } else if (cmd == 1) {
                Target target = readTarget(in, atype);
                if (target == null) {
                    writeReply(out, 8);
                    return;
                }
                counted = true;
                active.incrementAndGet();
                handleConnect(client, in, out, target);
                return;
            } else {
                skipAddress(in, atype);
                writeReply(out, 7);
                return;
            }
            counted = true;
            active.incrementAndGet();
            handleUdpAssociate(client, in, out);
        } catch (IOException | RuntimeException e) {
            if (running) {
                lastError = shortError(e);
            }
        } finally {
            if (counted) {
                active.decrementAndGet();
            }
            openSockets.remove(client);
            closeQuietly(client);
        }
    }

    private static void skipAddress(InputStream in, int atype) throws IOException {
        if (atype == 1) {
            in.read(new byte[4]);
        } else if (atype == 3) {
            int len = in.read();
            if (len > 0) {
                in.read(new byte[len]);
            }
            in.read(new byte[2]);
        } else if (atype == 4) {
            in.read(new byte[16]);
        }
        if (atype == 1) {
            in.read(new byte[2]);
        }
    }

    private static void readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n <= 0) {
                throw new IOException("Kết nối đã đóng giữa chừng");
            }
            off += n;
        }
    }

    private static Target readTarget(InputStream in, int atype) throws IOException {
        Target t = new Target();
        if (atype == 1) {
            byte[] a = new byte[4];
            readFully(in, a);
            t.ip = InetAddress.getByAddress(a);
        } else if (atype == 3) {
            int len = in.read();
            if (len <= 0) {
                return null;
            }
            byte[] a = new byte[len];
            readFully(in, a);
            t.host = new String(a, StandardCharsets.US_ASCII);
            t.byName = true;
        } else if (atype == 4) {
            byte[] a = new byte[16];
            readFully(in, a);
            t.ip = InetAddress.getByAddress(a);
        } else {
            return null;
        }
        byte[] p = new byte[2];
        readFully(in, p);
        t.port = ((p[0] & 0xff) << 8) | (p[1] & 0xff);
        return t;
    }

    private void handleConnect(Socket client, InputStream in, OutputStream out, Target t) throws IOException {
        total.incrementAndGet();
        lastHost = t.byName ? t.host : t.ip.getHostAddress();

        Socket server;
        boolean split = false;
        byte[] first = new byte[FIRST_BUF];
        int firstLen = 0;
        boolean haveFirst = false;

        if (t.byName) {
            // Có tên trang: quyết định ngay, giống bản Windows
            split = rules.matches(t.host);
            server = split ? connectWithFailover(t.host, t.port) : connectDirect(t.host, t.port);
            if (server == null) {
                writeReply(out, 5);
                return;
            }
            writeReply(out, 0);
            firstLen = readFirst(client, in, first);
            if (firstLen <= 0) {
                closeQuietly(server);
                return;
            }
            haveFirst = true;
        } else {
            // Đích là địa chỉ IP (trình duyệt tự hỏi DNS riêng nên không có tên).
            // Trả lời thành công trước, đọc gói bắt tay để lấy tên trang từ SNI rồi mới quyết định.
            writeReply(out, 0);
            if (t.port == 443) {
                firstLen = readFirst(client, in, first);
                if (firstLen <= 0) {
                    return;
                }
                haveFirst = true;
                String sni = TlsSplitter.findSni(first, firstLen);
                split = sni != null && rules.matches(sni);
                if (split) {
                    lastHost = sni;
                    server = connectIpThenDoh(t.ip, sni, t.port);
                } else {
                    server = connectDirect(t.ip, t.port);
                }
            } else {
                server = connectDirect(t.ip, t.port);
            }
            if (server == null) {
                return; // đã báo thành công trước, chỉ còn cách ngắt kết nối
            }
        }

        if (split) {
            splitCount.incrementAndGet();
        }
        server.setTcpNoDelay(true);
        server.setKeepAlive(true);
        OutputStream serverOut = server.getOutputStream();
        InputStream serverIn = server.getInputStream();
        if (haveFirst) {
            if (split && TlsSplitter.isTlsHandshake(first, firstLen)) {
                TlsSplitter.sendSplit(serverOut, first, firstLen, splitMode);
            } else {
                serverOut.write(first, 0, firstLen);
                serverOut.flush();
            }
        }
        pump(client, in, server, serverIn, serverOut);
    }

    /** Đọc gói đầu tiên của trình duyệt; nếu là bản ghi TLS thì đọc cho trọn bản ghi đó. */
    private int readFirst(Socket client, InputStream in, byte[] buf) throws IOException {
        client.setSoTimeout(HELLO_TIMEOUT_MS);
        try {
            int n = in.read(buf, 0, buf.length);
            if (n <= 0) {
                return -1;
            }
            if (buf[0] == 0x16 && n >= 5) {
                int recordTotal = 5 + (((buf[3] & 0xff) << 8) | (buf[4] & 0xff));
                if (recordTotal > buf.length) {
                    recordTotal = buf.length;
                }
                while (n < recordTotal) {
                    int m = in.read(buf, n, recordTotal - n);
                    if (m <= 0) {
                        break;
                    }
                    n += m;
                }
            }
            return n;
        } finally {
            try {
                client.setSoTimeout(0);
            } catch (IOException ignored) {
                // socket đã đóng
            }
        }
    }

    private void pump(Socket client, InputStream clientIn, Socket server, InputStream serverIn,
                      OutputStream serverOut) {
        Thread back = new Thread(() -> copy(serverIn, client), "AccessFix-reply");
        back.setDaemon(true);
        back.start();
        copy(clientIn, server);
        try {
            back.join(3000);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        closeQuietly(client);
        closeQuietly(server);
    }

    private static void copy(InputStream from, Socket to) {
        byte[] buf = new byte[32768];
        try {
            OutputStream out = to.getOutputStream();
            int n;
            while ((n = from.read(buf)) > 0) {
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
            // một trong hai phía đã ngắt
        }
        try {
            to.shutdownOutput();
        } catch (IOException ignored) {
            // đã đóng
        }
    }

    private Socket createSocket() throws IOException {
        Socket s = new Socket();
        protector.protect(s);
        openSockets.add(s);
        return s;
    }

    /** Nối tới trang bằng IP sạch lấy từ DoH, thử lần lượt từng IP (chống treo). */
    private Socket connectWithFailover(String host, int port) {
        List<InetAddress> ips = resolver.resolve(host);
        for (InetAddress ip : ips) {
            Socket s = null;
            try {
                s = createSocket();
                s.connect(new InetSocketAddress(ip, port), CONNECT_TIMEOUT_MS);
                resolver.promote(host, ip);
                return s;
            } catch (IOException e) {
                if (s != null) {
                    openSockets.remove(s);
                    closeQuietly(s);
                }
                resolver.invalidate(host, ip);
            }
        }
        return null;
    }

    /** Thử IP mà trình duyệt đã chọn trước; không được thì hỏi DoH theo tên trang. */
    private Socket connectIpThenDoh(InetAddress ip, String sni, int port) {
        Socket s = null;
        try {
            s = createSocket();
            s.connect(new InetSocketAddress(ip, port), CONNECT_TIMEOUT_MS);
            return s;
        } catch (IOException e) {
            if (s != null) {
                openSockets.remove(s);
                closeQuietly(s);
            }
        }
        return sni != null ? connectWithFailover(sni, port) : null;
    }

    private Socket connectDirect(String host, int port) {
        Socket s = null;
        try {
            s = createSocket();
            s.connect(new InetSocketAddress(host, port), DIRECT_TIMEOUT_MS);
            return s;
        } catch (IOException e) {
            if (s != null) {
                openSockets.remove(s);
                closeQuietly(s);
            }
            return null;
        }
    }

    private Socket connectDirect(InetAddress ip, int port) {
        Socket s = null;
        try {
            s = createSocket();
            s.connect(new InetSocketAddress(ip, port), DIRECT_TIMEOUT_MS);
            return s;
        } catch (IOException e) {
            if (s != null) {
                openSockets.remove(s);
                closeQuietly(s);
            }
            return null;
        }
    }

    private static void writeReply(OutputStream out, int rep) throws IOException {
        out.write(new byte[]{5, (byte) rep, 0, 1, 0, 0, 0, 0, 0, 0});
        out.flush();
    }

    private static void writeReply(OutputStream out, int rep, int boundPort) throws IOException {
        out.write(new byte[]{5, (byte) rep, 0, 1, 127, 0, 0, 1,
                (byte) (boundPort >> 8), (byte) boundPort});
        out.flush();
    }

    // ===== UDP (DNS và các gói không kết nối) =====

    private void handleUdpAssociate(Socket client, InputStream in, OutputStream out) throws IOException {
        DatagramSocket relay = new DatagramSocket(null);
        protector.protect(relay);
        relay.bind(new InetSocketAddress(InetAddress.getByAddress(LOOPBACK), 0));
        relay.setSoTimeout(30000);
        writeReply(out, 0, relay.getLocalPort());
        total.incrementAndGet();
        UdpRelay udp = new UdpRelay(relay);
        Thread t = new Thread(udp, "AccessFix-udp-relay");
        t.setDaemon(true);
        t.start();
        try {
            // Kết nối điều khiển này giữ mở trong suốt vòng đời kênh UDP; đóng là hết.
            while (in.read() != -1) {
                // bỏ qua dữ liệu lạ
            }
        } catch (IOException ignored) {
            // đường hầm đã đóng
        } finally {
            udp.shutdown();
        }
    }

    private static final class NatEntry {
        final DatagramSocket upstream;
        final InetSocketAddress client;
        volatile long lastActive;

        NatEntry(DatagramSocket upstream, InetSocketAddress client) {
            this.upstream = upstream;
            this.client = client;
        }
    }

    /** Chuyển tiếp gói UDP theo giao thức SOCKS5 (hev-socks5-tunnel nộp gói có kèm địa chỉ đích). */
    private final class UdpRelay implements Runnable {
        private final DatagramSocket relay;
        private final ConcurrentHashMap<String, NatEntry> table = new ConcurrentHashMap<>();
        private volatile boolean closed;

        UdpRelay(DatagramSocket relay) {
            this.relay = relay;
        }

        @Override
        public void run() {
            byte[] buf = new byte[65535];
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            while (!closed) {
                try {
                    relay.receive(packet);
                } catch (SocketTimeoutException e) {
                    expire();
                    continue;
                } catch (IOException e) {
                    break;
                }
                if (closed) {
                    break;
                }
                int n = packet.getLength();
                if (n < 5 || (buf[2] & 0xff) != 0) {
                    continue; // không ghép mảnh
                }
                int atype = buf[3] & 0xff;
                int pos;
                String host = null;
                InetAddress ip = null;
                try {
                    if (atype == 1) {
                        if (n < 10) {
                            continue;
                        }
                        ip = InetAddress.getByAddress(Arrays.copyOfRange(buf, 4, 8));
                        pos = 8;
                    } else if (atype == 3) {
                        int len = buf[4] & 0xff;
                        if (len == 0 || n < 5 + len + 2) {
                            continue;
                        }
                        host = new String(buf, 5, len, StandardCharsets.US_ASCII);
                        pos = 5 + len;
                    } else if (atype == 4) {
                        if (n < 22) {
                            continue;
                        }
                        ip = InetAddress.getByAddress(Arrays.copyOfRange(buf, 4, 20));
                        pos = 20;
                    } else {
                        continue;
                    }
                    int dstPort = ((buf[pos] & 0xff) << 8) | (buf[pos + 1] & 0xff);
                    pos += 2;
                    if (dstPort == 443) {
                        // Chặn QUIC (HTTP/3) để trình duyệt dùng đường TCP - nơi bộ chẻ gói phát huy.
                        udpBlocked.incrementAndGet();
                        continue;
                    }
                    InetSocketAddress clientAddr = (InetSocketAddress) packet.getSocketAddress();
                    String key = clientAddr.getPort() + "|" + (host != null ? host : ip.getHostAddress())
                            + "|" + dstPort;
                    NatEntry entry = table.get(key);
                    if (entry == null) {
                        InetAddress dstIp = ip;
                        if (dstIp == null) {
                            List<InetAddress> l = resolver.resolve(host);
                            if (l.isEmpty()) {
                                continue;
                            }
                            dstIp = l.get(0);
                        }
                        if (table.size() >= UDP_MAX_ENTRIES) {
                            expire();
                            if (table.size() >= UDP_MAX_ENTRIES) {
                                continue;
                            }
                        }
                        DatagramSocket up = new DatagramSocket(null);
                        protector.protect(up);
                        up.bind(new InetSocketAddress(0));
                        up.connect(dstIp, dstPort);
                        up.setSoTimeout(30000);
                        entry = new NatEntry(up, clientAddr);
                        table.put(key, entry);
                        NatEntry finalEntry = entry;
                        pool.execute(() -> readUpstream(finalEntry));
                    }
                    entry.lastActive = System.currentTimeMillis();
                    entry.upstream.send(new DatagramPacket(buf, pos, n - pos));
                } catch (IOException | RuntimeException e) {
                    // bỏ gói này
                }
            }
            shutdown();
        }

        private void readUpstream(NatEntry entry) {
            byte[] buf = new byte[32768];
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            while (!closed) {
                try {
                    entry.upstream.receive(packet);
                } catch (SocketTimeoutException e) {
                    if (System.currentTimeMillis() - entry.lastActive > UDP_IDLE_MS) {
                        break;
                    }
                    continue;
                } catch (IOException e) {
                    break;
                }
                int len = packet.getLength();
                InetAddress src = packet.getAddress();
                if (closed || src == null || src.getAddress().length != 4) {
                    continue;
                }
                int srcPort = packet.getPort();
                byte[] outPkt = new byte[10 + len];
                outPkt[3] = 1;
                System.arraycopy(src.getAddress(), 0, outPkt, 4, 4);
                outPkt[8] = (byte) (srcPort >> 8);
                outPkt[9] = (byte) srcPort;
                System.arraycopy(buf, 0, outPkt, 10, len);
                try {
                    relay.send(new DatagramPacket(outPkt, outPkt.length, entry.client));
                } catch (IOException e) {
                    break;
                }
                entry.lastActive = System.currentTimeMillis();
            }
            closeQuietly(entry.upstream);
            table.values().remove(entry);
        }

        private void expire() {
            long now = System.currentTimeMillis();
            for (NatEntry e : table.values()) {
                if (now - e.lastActive > UDP_IDLE_MS) {
                    closeQuietly(e.upstream);
                    table.values().remove(e);
                }
            }
        }

        void shutdown() {
            closed = true;
            for (NatEntry e : table.values()) {
                closeQuietly(e.upstream);
            }
            table.clear();
            closeQuietly(relay);
        }
    }

    private static String shortError(Exception e) {
        String m = e.getMessage();
        String name = e.getClass().getSimpleName();
        return m == null || m.isEmpty() ? name : name + ": " + m;
    }

    static void closeQuietly(Socket s) {
        if (s == null) {
            return;
        }
        try {
            s.close();
        } catch (IOException ignored) {
            // đã đóng
        }
    }

    static void closeQuietly(DatagramSocket s) {
        if (s == null) {
            return;
        }
        try {
            s.close();
        } catch (RuntimeException ignored) {
            // đã đóng
        }
    }
}
