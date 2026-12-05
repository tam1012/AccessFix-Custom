package com.tam1012.accessfix;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Lưu cài đặt của ứng dụng: danh sách tên miền, chế độ chẻ, ứng dụng đi thẳng. */
final class Prefs {

    static final class Entry {
        String domain;
        boolean enabled;
        String group;

        Entry(String domain, boolean enabled, String group) {
            this.domain = domain;
            this.enabled = enabled;
            this.group = group;
        }
    }

    /** Danh sách mặc định lần đầu mở: giống với bản Windows. Người dùng tự thêm trang khác trong ứng dụng. */
    private static final String[][] DEFAULTS = {
            {"linkedin.com", "LinkedIn"},
            {"licdn.com", "LinkedIn (Ảnh/CSS/JS)"},
            {"lnkd.in", "LinkedIn (Link rút gọn)"},
            {"quora.com", "Quora"},
            {"quoracdn.net", "Quora (Ảnh/CDN)"},
    };

    /** Các nút thêm nhanh, giống bản Windows. */
    static final Object[][] QUICK_PRESETS = {
            {"+ LinkedIn", "LinkedIn", "linkedin.com", "licdn.com", "lnkd.in"},
            {"+ Quora", "Quora", "quora.com", "quoracdn.net"},
            {"+ Medium", "Medium", "medium.com", "miro.medium.com"},
            {"+ Reddit", "Reddit", "reddit.com", "redd.it", "redditmedia.com", "redditstatic.com"},
            {"+ BBC", "BBC", "bbc.com", "bbc.co.uk", "bbci.co.uk"},
            {"+ Telegram", "Telegram", "telegram.org", "t.me", "telesco.pe"},
            {"+ Discord", "Discord", "discord.com", "discordapp.com", "discordapp.net", "discord.gg"},
    };

    private static final String FILE = "accessfix";
    private static final String KEY_DOMAINS = "domains";
    private static final String KEY_SPLIT_MODE = "splitMode";
    private static final String KEY_BYPASS_APPS = "bypassApps";
    private static final String KEY_INITIALIZED = "initialized";

    private Prefs() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static void initIfNeeded(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean(KEY_INITIALIZED, false)) {
            return;
        }
        List<Entry> defaults = new ArrayList<>();
        for (String[] d : DEFAULTS) {
            defaults.add(new Entry(d[0], true, d[1]));
        }
        p.edit()
                .putString(KEY_DOMAINS, toJson(defaults))
                .putInt(KEY_SPLIT_MODE, 3)
                .putBoolean(KEY_INITIALIZED, true)
                .apply();
    }

    static List<Entry> domains(Context c) {
        List<Entry> out = new ArrayList<>();
        String json = prefs(c).getString(KEY_DOMAINS, "[]");
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Entry(o.getString("d"), o.getBoolean("on"), o.optString("g", "")));
            }
        } catch (Exception ignored) {
            // Dữ liệu hướng dẫn hỏng: dùng danh sách rỗng
        }
        return out;
    }

    static void saveDomains(Context c, List<Entry> entries) {
        prefs(c).edit().putString(KEY_DOMAINS, toJson(entries)).apply();
    }

    static List<String> enabledDomains(Context c) {
        List<String> out = new ArrayList<>();
        for (Entry e : domains(c)) {
            if (e.enabled) {
                out.add(e.domain);
            }
        }
        return out;
    }

    static int splitMode(Context c) {
        return prefs(c).getInt(KEY_SPLIT_MODE, 3);
    }

    static void saveSplitMode(Context c, int mode) {
        prefs(c).edit().putInt(KEY_SPLIT_MODE, mode).apply();
    }

    static Set<String> bypassApps(Context c) {
        return prefs(c).getStringSet(KEY_BYPASS_APPS, new HashSet<String>());
    }

    static void saveBypassApps(Context c, Set<String> packages) {
        prefs(c).edit().putStringSet(KEY_BYPASS_APPS, new HashSet<>(packages)).apply();
    }

    private static String toJson(List<Entry> entries) {
        JSONArray arr = new JSONArray();
        try {
            for (Entry e : entries) {
                JSONObject o = new JSONObject();
                o.put("d", e.domain);
                o.put("on", e.enabled);
                o.put("g", e.group == null ? "" : e.group);
                arr.put(o);
            }
        } catch (Exception ignored) {
            // JSONObject chỉ ném lỗi khi giá trị không hợp lệ (NaN, vô cùng) - không xảy ra ở đây
        }
        return arr.toString();
    }
}
