package com.tam1012.accessfix;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;

import com.tam1012.accessfix.core.DomainRules;
import com.tam1012.accessfix.core.DohResolver;
import com.tam1012.accessfix.core.SocketProtector;

import java.net.DatagramSocket;
import java.net.Socket;

/** Giữ các đối tượng dùng chung toàn ứng dụng: danh sách tên miền và bộ hỏi IP sạch. */
public class App extends Application {

    private static App instance;

    final DomainRules rules = new DomainRules();

    /** Socket mở ra ngoài phải được "protect" khi VPN đang chạy, không thì bị hút ngược vào đường hầm. */
    final SocketProtector vpnProtector = new SocketProtector() {
        @Override
        public void protect(Socket socket) {
            VpnTunnelService svc = VpnTunnelService.running();
            if (svc != null) {
                svc.protect(socket);
            }
        }

        @Override
        public void protect(DatagramSocket socket) {
            VpnTunnelService svc = VpnTunnelService.running();
            if (svc != null) {
                svc.protect(socket);
            }
        }
    };

    final DohResolver resolver = new DohResolver(vpnProtector);

    static App get() {
        return instance;
    }

    SocketProtector protector() {
        return vpnProtector;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        Prefs.initIfNeeded(this);
        rules.setRules(Prefs.enabledDomains(this));

        NotificationChannel channel = new NotificationChannel(VpnTunnelService.CHANNEL_ID,
                getString(R.string.channel_service), NotificationManager.IMPORTANCE_LOW);
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
    }
}
