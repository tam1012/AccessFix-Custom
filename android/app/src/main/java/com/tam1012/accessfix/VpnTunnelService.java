package com.tam1012.accessfix;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import com.tam1012.accessfix.core.SocksProxy;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import hev.htproxy.TProxyService;

/**
 * Dùng chế độ VPN của Android để bắt lưu lượng của máy, rồi nộp từng kết nối vào trạm trung
 * chuyển nội bộ (SocksProxy). Không gửi dữ liệu đi đâu, không đổi IP.
 */
public class VpnTunnelService extends VpnService {

    static final String ACTION_START = "com.tam1012.accessfix.START";
    static final String ACTION_STOP = "com.tam1012.accessfix.STOP";
    static final String CHANNEL_ID = "service";

    private static final String TUN_IPV4 = "198.18.0.1";
    private static final String DNS_IPV4 = "198.18.0.2";
    private static final int TUN_MTU = 8500;
    private static final int NOTIFICATION_ID = 1;
    private static final String TAG = "AccessFix";

    private static volatile VpnTunnelService running;
    private static volatile String lastError = "";

    private volatile SocksProxy proxy;
    private ParcelFileDescriptor tun;
    private volatile boolean nativeRunning;
    private final Object lock = new Object();

    static VpnTunnelService running() {
        return running;
    }

    static String lastError() {
        return lastError;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = this;
        lastError = "";
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            shutdown();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        } else if (ACTION_START.equals(action)) {
            Notification notification = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            new Thread(this::startTunnel, "AccessFix-start").start();
        }
        return START_NOT_STICKY;
    }

    private void startTunnel() {
        synchronized (lock) {
            if (proxy != null) {
                return;
            }
            SocksProxy started = null;
            try {
                SocksProxy p = new SocksProxy(App.get().rules, App.get().resolver, App.get().protector());
                p.setSplitMode(Prefs.splitMode(this));
                int socksPort = p.start(1080, 16);
                started = p;

                Builder builder = new Builder();
                builder.setSession(getString(R.string.app_name));
                builder.setMtu(TUN_MTU);
                builder.addAddress(TUN_IPV4, 32);
                builder.addRoute("0.0.0.0", 0);
                builder.addDnsServer(DNS_IPV4);
                // Chính ứng dụng này đi trực tiếp, không vào đường hầm (tránh vòng lặp)
                builder.addDisallowedApplication(getPackageName());
                // Các ứng dụng anh chọn đi thẳng (ví dụ ngân hàng)
                for (String pkg : Prefs.bypassApps(this)) {
                    try {
                        builder.addDisallowedApplication(pkg);
                    } catch (PackageManager.NameNotFoundException ignored) {
                        // ứng dụng đã gỡ cài đặt
                    }
                }
                builder.setBlocking(false);
                tun = builder.establish();
                if (tun == null) {
                    throw new IOException(getString(R.string.error_vpn_refused));
                }

                File config = new File(getFilesDir(), "tunnel.yml");
                writeTunnelConfig(config, socksPort);
                nativeRunning = TProxyService.TProxyStartService(config.getAbsolutePath(), tun.getFd());
                if (!nativeRunning) {
                    throw new IOException(getString(R.string.error_tunnel_start));
                }
                // Bộ chuyển lưu lượng chạy ở luồng riêng: cho nó một nhịp rồi kiểm tra lại,
                // nếu nó đã tự dừng thì phải báo lỗi chứ không để VPN "bật" mà máy mất mạng.
                Thread.sleep(400);
                if (!TProxyService.TProxyIsRunning()) {
                    throw new IOException(getString(R.string.error_tunnel_start));
                }
                Log.i(TAG, "Đường hầm đang chạy, trạm trung chuyển ở cổng " + socksPort);
                proxy = p;
            } catch (Throwable e) {
                lastError = e.getMessage() == null ? e.toString() : e.getMessage();
                Log.e(TAG, "Không khởi động được đường hầm", e);
                if (started != null) {
                    started.stop();
                }
                shutdown();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
        }
    }

    private static void writeTunnelConfig(File file, int socksPort) throws IOException {
        String yaml = "tunnel:\n"
                + "  name: tun0\n"
                + "  mtu: " + TUN_MTU + "\n"
                + "  multi-queue: false\n"
                + "  ipv4: " + TUN_IPV4 + "\n"
                + "  icmp: 'off'\n"
                + "socks5:\n"
                + "  port: " + socksPort + "\n"
                + "  address: 127.0.0.1\n"
                + "  udp: 'udp'\n"
                + "mapdns:\n"
                + "  address: " + DNS_IPV4 + "\n"
                + "  port: 53\n"
                + "  network: 198.19.0.0\n"
                + "  netmask: 255.255.0.0\n"
                + "  cache-size: 8192\n"
                + "misc:\n"
                + "  log-level: warn\n";
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(yaml.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Dừng đường hầm và trạm trung chuyển; hệ thống tự trả cài đặt mạng về như cũ. */
    private void shutdown() {
        synchronized (lock) {
            if (nativeRunning) {
                nativeRunning = false;
                TProxyService.TProxyStopService();
            }
            SocksProxy p = proxy;
            proxy = null;
            if (p != null) {
                p.stop();
            }
            ParcelFileDescriptor fd = tun;
            tun = null;
            if (fd != null) {
                try {
                    fd.close();
                } catch (IOException ignored) {
                    // đã đóng
                }
            }
        }
    }

    @Override
    public void onRevoke() {
        shutdown();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        shutdown();
        if (running == this) {
            running = null;
        }
        super.onDestroy();
    }

    boolean isTunnelRunning() {
        return proxy != null;
    }

    SocksProxy proxy() {
        return proxy;
    }

    void setSplitMode(int mode) {
        SocksProxy p = proxy;
        if (p != null) {
            p.setSplitMode(mode);
        }
    }

    private Notification buildNotification() {
        PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 3,
                new Intent(this, VpnTunnelService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_shield)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_stat_shield),
                        getString(R.string.action_stop), stop).build())
                .build();
    }
}
