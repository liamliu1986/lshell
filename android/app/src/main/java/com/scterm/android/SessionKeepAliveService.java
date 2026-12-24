package com.scterm.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Short-lived foreground service started right before opening the system file
 * picker / save dialog for SFTP upload or download. Keeping the process in the
 * foreground prevents Android from freezing it while DocumentsUI is on top, so
 * the SSH session (and its keep-alive packets) stay alive until the user picks
 * a file or a save location.
 */
public class SessionKeepAliveService extends Service {

    private static final String CHANNEL_ID = "scterm_session_keepalive";
    private static final int NOTIFICATION_ID = 1001;

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "SSH 会话保活", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("选择文件或保存位置时保持 SSH 连接");
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID);
        builder.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Smartchat Term")
                .setContentText("正在保持 SSH 会话…")
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE);
        Notification notification = builder.build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
