package com.tam1012.accessfix.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Danh sách tên miền cần vượt chặn. Chỉ những tên trong danh sách (và các tên con
 * của chúng) mới đi qua bộ chẻ gói; mọi trang khác đi thẳng.
 */
public final class DomainRules {

    private volatile List<String> rules = Collections.emptyList();

    public void setRules(List<String> domains) {
        List<String> out = new ArrayList<>();
        if (domains != null) {
            for (String d : domains) {
                String n = normalize(d);
                if (n != null && !out.contains(n)) {
                    out.add(n);
                }
            }
        }
        Collections.sort(out);
        rules = out;
    }

    public List<String> getRules() {
        return rules;
    }

    /** Khớp khi host bằng đúng tên miền, hoặc là tên con (ví dụ www.linkedin.com khớp linkedin.com). */
    public boolean matches(String host) {
        if (host == null) {
            return false;
        }
        String h = host.trim().toLowerCase(Locale.ROOT);
        while (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        for (String r : rules) {
            if (h.equals(r) || h.endsWith("." + r)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Chuẩn hoá đầu vào người dùng: chấp nhận tên miền hoặc nguyên đường link,
     * trả về tên miền gốc (linkedin.com) hoặc null nếu không hợp lệ.
     */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);

        int scheme = s.indexOf("://");
        if (scheme >= 0) {
            s = s.substring(scheme + 3);
        }
        int slash = indexOfAny(s, "/?#");
        if (slash >= 0) {
            s = s.substring(0, slash);
        }
        int at = s.lastIndexOf('@');
        if (at >= 0) {
            s = s.substring(at + 1);
        }
        int colon = s.indexOf(':');
        if (colon >= 0) {
            s = s.substring(0, colon);
        }
        while (s.startsWith("*.")) {
            s = s.substring(2);
        }
        while (s.startsWith(".")) {
            s = s.substring(1);
        }
        // Bỏ www. để bao phủ cả tên gốc lẫn mọi tên con
        if (s.startsWith("www.") && s.length() > 4 && s.substring(4).contains(".")) {
            s = s.substring(4);
        }
        s = s.replaceAll("^\\.+", "").replaceAll("\\.+$", "");
        if (s.isEmpty() || !s.contains(".")) {
            return null;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '.';
            if (!ok) {
                return null;
            }
        }
        if (s.contains("..")) {
            return null;
        }
        return s;
    }

    private static int indexOfAny(String s, String chars) {
        int best = -1;
        for (int i = 0; i < chars.length(); i++) {
            int p = s.indexOf(chars.charAt(i));
            if (p >= 0 && (best < 0 || p < best)) {
                best = p;
            }
        }
        return best;
    }
}
