package com.tam1012.accessfix.core;

import java.net.InetAddress;
import java.util.List;

/**
 * Chạy thử lõi AccessFix ngay trên máy tính (không cần điện thoại):
 * hỏi IP sạch qua DoH, rồi bắt tay TLS với từng chế độ chẻ. mode 0 = không chẻ (để so sánh).
 * Chạy: java -cp out com.tam1012.accessfix.core.SelfTest linkedin.com quora.com ...
 */
public class SelfTest {
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("hex")) {
            byte[] hello = TlsProbe.buildClientHello(args[1]);
            StringBuilder sb = new StringBuilder();
            for (byte b : hello) {
                sb.append(String.format("%02x", b & 0xff));
            }
            System.out.println("do dai=" + hello.length + " (goi noi chu " + (((hello[3] & 0xff) << 8) | (hello[4] & 0xff))
                    + ", bat tay " + (((hello[9] & 0xff) << 16) | ((hello[10] & 0xff) << 8) | (hello[11] & 0xff)) + ")");
            int[] nl = new int[1];
            int off = TlsSplitter.findSniOffset(hello, hello.length, nl);
            System.out.println("SNI tai " + off + " dai " + nl[0] + " = " + TlsSplitter.findSni(hello, hello.length));
            System.out.println(sb);
            return;
        }
        DomainRules rules = new DomainRules();
        DohResolver resolver = new DohResolver(SocketProtector.NONE);
        SocksProxy proxy = new SocksProxy(rules, resolver, SocketProtector.NONE);
        int repeat = Integer.getInteger("repeat", 1);
        int ok = 0;
        int total = 0;
        for (String d : args) {
            String norm = DomainRules.normalize(d);
            if (norm == null) {
                System.out.println("== " + d + " : ten mien khong hop le");
                continue;
            }
            System.out.println("== " + norm);
            long t0 = System.nanoTime();
            List<InetAddress> ips = resolver.resolve(norm);
            long ms = (System.nanoTime() - t0) / 1000000L;
            System.out.println("   DoH -> " + (ips.isEmpty() ? "KHONG phan giai duoc" : ips.toString()) + " (" + ms + " ms)");
            if (repeat <= 1) {
                for (int mode : new int[]{0, 3, 2, 4}) {
                    DomainTestResult r = proxy.testDomain(norm, mode);
                    total++;
                    if (r.success && mode != 0) {
                        ok++;
                    }
                    System.out.println(String.format("   che do %d: %-10s | %s", mode,
                            r.success ? "THANH CONG" : "that bai", r.message));
                }
            } else {
                int[] pass = new int[5];
                long[][] time = new long[5][repeat];
                for (int i = 0; i < repeat; i++) {
                    for (int mode : new int[]{0, 4, 2, 3}) {
                        DomainTestResult r = proxy.testDomain(norm, mode);
                        if (r.success) {
                            pass[mode]++;
                        }
                        time[mode][i] = r.elapsedMs;
                        total++;
                        if (r.success && mode != 0) {
                            ok++;
                        }
                    }
                }
                for (int mode : new int[]{0, 2, 3, 4}) {
                    StringBuilder ts = new StringBuilder();
                    for (long v : time[mode]) {
                        ts.append(v).append("ms ");
                    }
                    System.out.println(String.format("   che do %d (%s): qua %d/%d   [%s]", mode,
                            mode == 0 ? "khong che" : mode == 3 ? "cat dau + giua ten" : mode == 2 ? "cat dau" : "cat truoc ten",
                            pass[mode], repeat, ts.toString().trim()));
                }
            }
        }
        proxy.stop();
        System.out.println("== KET QUA: " + ok + "/" + total + " luot do thanh cong (tinh ca luot 'khong che')");

        // Kiểm nhanh proxy SOCKS5 thật: CONNECT theo tên + CONNECT theo IP + kênh UDP
        try {
            int port = proxy.start(18090, 1);
            java.net.Socket c = new java.net.Socket("127.0.0.1", port);
            c.setSoTimeout(15000);
            java.io.InputStream in = c.getInputStream();
            java.io.OutputStream out = c.getOutputStream();
            out.write(new byte[]{5, 1, 0});
            out.flush();
            System.out.println("== SOCKS greeting -> " + in.read() + " " + in.read());
            String probe = DomainRules.normalize("example.com");
            byte[] n = probe.getBytes("US-ASCII");
            byte[] req = new byte[7 + n.length];
            req[0] = 5; req[1] = 1; req[3] = 3; req[4] = (byte) n.length;
            System.arraycopy(n, 0, req, 5, n.length);
            req[5 + n.length] = 0; req[6 + n.length] = (byte) 80;
            out.write(req);
            out.flush();
            byte[] rep = new byte[10];
            new java.io.DataInputStream(in).readFully(rep);
            System.out.println("== SOCKS CONNECT " + probe + ":80 -> rep=" + rep[1]);
            out.write(("GET / HTTP/1.1\r\nHost: " + probe + "\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
            out.flush();
            byte[] buf = new byte[64];
            int got = in.read(buf);
            System.out.println("== HTTP qua proxy: " + (got > 0 ? new String(buf, 0, Math.min(got, 40), "US-ASCII").replace("\r\n", " ") : "khong co phan hoi"));
            c.close();
        } catch (Exception e) {
            System.out.println("== SOCKS kiem that bai: " + e);
        }

        // Kenh UDP: xin mot cong chuyen tiep, gui mot truy van DNS qua do, cho cau tra loi
        try (java.net.Socket c = new java.net.Socket("127.0.0.1", proxy.start(18090, 1))) {
            c.setSoTimeout(8000);
            java.io.InputStream in = c.getInputStream();
            java.io.OutputStream out = c.getOutputStream();
            out.write(new byte[]{5, 1, 0});
            out.flush();
            if (in.read() != 5 || in.read() != 0) {
                throw new IllegalStateException("loi chao SOCKS o kenh UDP");
            }
            out.write(new byte[]{5, 3, 0, 1, 127, 0, 0, 1, 0, 0});
            out.flush();
            byte[] rep = new byte[10];
            new java.io.DataInputStream(in).readFully(rep);
            int relayPort = ((rep[8] & 0xff) << 8) | (rep[9] & 0xff);
            System.out.println("== UDP ASSOCIATE -> rep=" + rep[1] + " relay=127.0.0.1:" + relayPort);

            try (java.net.DatagramSocket u = new java.net.DatagramSocket()) {
                u.connect(java.net.InetAddress.getByName("127.0.0.1"), relayPort);
                u.setSoTimeout(5000);
                byte[] dns = {0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0, 7, 'e', 'x', 'a', 'm', 'p', 'l', 'e',
                        3, 'c', 'o', 'm', 0, 0, 1, 0, 1};
                byte[] pkt = new byte[10 + dns.length];
                pkt[3] = 1;
                pkt[4] = 8;
                pkt[5] = 8;
                pkt[6] = 8;
                pkt[7] = 8;
                pkt[9] = 53;
                System.arraycopy(dns, 0, pkt, 10, dns.length);
                u.send(new java.net.DatagramPacket(pkt, pkt.length));
                byte[] rb = new byte[2048];
                java.net.DatagramPacket rp = new java.net.DatagramPacket(rb, rb.length);
                u.receive(rp);
                boolean dnsOk = rp.getLength() > 12 && rb[3] == 1 && rb[10] == 0x12 && rb[11] == 0x34
                        && (rb[13] & 0x80) != 0;
                System.out.println("== DNS qua UDP relay (8.8.8.8:53): " + (dnsOk ? "THANH CONG" : "SAI dinh dang")
                        + " (" + rp.getLength() + " byte ve)");

                long before = proxy.getUdpBlocked();
                byte[] q = {0, 0, 0, 1, 1, 1, 1, 1, 1, (byte) 0xBB, 1, 2, 3, 4};
                u.send(new java.net.DatagramPacket(q, q.length));
                u.setSoTimeout(1200);
                boolean blocked;
                try {
                    u.receive(new java.net.DatagramPacket(new byte[64], 64));
                    blocked = false;
                } catch (java.net.SocketTimeoutException e) {
                    blocked = true;
                }
                System.out.println("== UDP toi cong 443 bi chan: "
                        + (blocked && proxy.getUdpBlocked() == before + 1 ? "DUNG" : "SAI"));
            }
        } catch (Exception e) {
            System.out.println("== UDP kiem that bai: " + e);
        }
        proxy.stop();
        System.out.println("== stats: tong=" + proxy.getTotalConnections() + " da che=" + proxy.getSplitConnections()
                + " udp443daChan=" + proxy.getUdpBlocked() + " loiGanNhat='" + proxy.getLastError() + "'");
    }
}
