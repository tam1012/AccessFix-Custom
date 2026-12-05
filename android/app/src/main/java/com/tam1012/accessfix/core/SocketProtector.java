package com.tam1012.accessfix.core;

import java.net.DatagramSocket;
import java.net.Socket;

/**
 * Cho phép giữ socket ra ngoài không bị hút ngược vào đường hầm VPN.
 * Trên Android: gọi VpnService.protect(). Trên máy tính: không làm gì.
 */
public interface SocketProtector {
    SocketProtector NONE = new SocketProtector() {
    };

    default void protect(Socket socket) {
    }

    default void protect(DatagramSocket socket) {
    }
}
