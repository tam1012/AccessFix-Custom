package com.tam1012.accessfix.core;

/** Kết quả đo thử một trang (dùng cho nút "Kiểm tra vượt chặn"). */
public final class DomainTestResult {
    public boolean success;
    public String domain = "";
    public String ip = "";
    public long elapsedMs;
    public String message = "";
}
