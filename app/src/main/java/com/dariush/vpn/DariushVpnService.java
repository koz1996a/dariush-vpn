package com.dariush.vpn;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

public class DariushVpnService extends VpnService {
    public static final String ACTION_STATUS = "com.dariush.vpn.STATUS";
    public static final String EXTRA_PROFILE = "profile";
    public static final String EXTRA_USERNAME = "username";
    public static final String EXTRA_PASSWORD = "password";
    private static final String CHANNEL_ID = "dariush_vpn";
    private static final int NOTIFICATION_ID = 4103;

    private Builder tunnelBuilder;

    @Override public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIFICATION_ID, notification("در حال آماده‌سازی OpenVPN…"));
        if (intent == null || intent.getStringExtra(EXTRA_PROFILE) == null) {
            publishStatus("پروفایل OpenVPN دریافت نشد");
            stopSelf();
            return START_NOT_STICKY;
        }
        String profile = intent.getStringExtra(EXTRA_PROFILE);
        String result = OpenVpnNative.start(profile, this,
                intent.getStringExtra(EXTRA_USERNAME), intent.getStringExtra(EXTRA_PASSWORD));
        if (!"OK".equals(result)) {
            publishStatus("شروع ناموفق: " + result);
            stopForeground(true);
            stopSelf();
        } else {
            publishStatus("در حال اتصال به سرور OpenVPN…");
        }
        return START_NOT_STICKY;
    }

    @Override public void onRevoke() {
        publishStatus("دسترسی VPN از طرف اندروید لغو شد");
        OpenVpnNative.stop();
        teardownTunnel();
        stopForeground(true);
        stopSelf();
        super.onRevoke();
    }

    @Override public void onDestroy() {
        OpenVpnNative.stop();
        teardownTunnel();
        stopForeground(true);
        super.onDestroy();
    }

    public synchronized boolean beginTunnel() {
        try {
            tunnelBuilder = new Builder();
            tunnelBuilder.setSession("Dariush OpenVPN");
            return true;
        } catch (RuntimeException e) {
            Log.e("DariushVPN", "Unable to create VPN builder", e);
            tunnelBuilder = null;
            return false;
        }
    }

    public synchronized boolean addTunnelAddress(String address, int prefix) {
        if (tunnelBuilder == null) return false;
        try { tunnelBuilder.addAddress(address, prefix); return true; }
        catch (RuntimeException e) { Log.e("DariushVPN", "addAddress failed", e); return false; }
    }

    public synchronized boolean addTunnelRoute(String address, int prefix) {
        if (tunnelBuilder == null) return false;
        try { tunnelBuilder.addRoute(address, prefix); return true; }
        catch (RuntimeException e) { Log.e("DariushVPN", "addRoute failed", e); return false; }
    }

    public synchronized boolean addTunnelDns(String address) {
        if (tunnelBuilder == null) return false;
        try { tunnelBuilder.addDnsServer(address); return true; }
        catch (RuntimeException e) { Log.e("DariushVPN", "addDnsServer failed", e); return false; }
    }

    public synchronized boolean setTunnelMtu(int mtu) {
        if (tunnelBuilder == null || mtu < 576 || mtu > 9000) return false;
        try { tunnelBuilder.setMtu(mtu); return true; }
        catch (RuntimeException e) { Log.e("DariushVPN", "setMtu failed", e); return false; }
    }

    public synchronized int establishTunnel() {
        if (tunnelBuilder == null) return -1;
        try {
            ParcelFileDescriptor descriptor = tunnelBuilder.establish();
            tunnelBuilder = null;
            return descriptor == null ? -1 : descriptor.detachFd();
        } catch (RuntimeException e) {
            Log.e("DariushVPN", "VPN tunnel establishment failed", e);
            tunnelBuilder = null;
            return -1;
        }
    }

    public synchronized void teardownTunnel() {
        tunnelBuilder = null;
    }

    public boolean protectTunnelSocket(int fd) {
        return protect(fd);
    }

    public void onNativeStatus(String message) {
        publishStatus(message);
    }

    public void onNativeStopped() {
        stopForeground(true);
        stopSelf();
    }

    private void publishStatus(String message) {
        Intent update = new Intent(ACTION_STATUS);
        update.setPackage(getPackageName());
        update.putExtra("message", message);
        sendBroadcast(update);
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, notification(message));
    }

    private Notification notification(String message) {
        Intent launch = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        if (Build.VERSION.SDK_INT >= 26) {
            return new Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle("Dariush VPN")
                    .setContentText(message)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentIntent(pending)
                    .setOngoing(true)
                    .build();
        }
        return new Notification.Builder(this)
                .setContentTitle("Dariush VPN")
                .setContentText(message)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentIntent(pending)
                .setOngoing(true)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Dariush VPN",
                    NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }
}
