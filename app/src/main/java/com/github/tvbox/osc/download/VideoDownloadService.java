package com.github.tvbox.osc.download;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.ui.activity.VideoDownloadsActivity;
import com.google.gson.Gson;

public final class VideoDownloadService extends Service {
    public static final String ACTION_START = "download.start";
    public static final String ACTION_PAUSE = "download.pause";
    public static final String ACTION_RESUME = "download.resume";
    public static final String ACTION_CANCEL = "download.cancel";
    public static final String EXTRA_REQUEST = "request";
    public static final String EXTRA_ID = "id";
    public static final String ACTION_CHANGED = "com.github.tvbox.osc.DOWNLOAD_CHANGED";
    private static final String CHANNEL_ID = "video_downloads";
    private static final int NOTIFICATION_ID = 368;
    private DownloadQueue queue;
    private int lastStartId;

    public static void start(Context context, DownloadRequest request) {
        Intent intent = new Intent(context, VideoDownloadService.class).setAction(ACTION_START)
                .putExtra(EXTRA_REQUEST, new Gson().toJson(request));
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent); else context.startService(intent);
    }
    public static void command(Context context, String action, String id) {
        Intent intent = new Intent(context, VideoDownloadService.class).setAction(action).putExtra(EXTRA_ID, id);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent); else context.startService(intent);
    }

    @Override public void onCreate() {
        super.onCreate();
        android.os.Handler main = new android.os.Handler(getMainLooper());
        queue = new DownloadQueue(DownloadRepository.get(this), new DownloadQueue.Listener() {
            public void changed() { sendBroadcast(new Intent(ACTION_CHANGED).setPackage(getPackageName())); }
            public void idle() { main.post(() -> stopIfIdle()); }
        });
        createChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId = startId;
        startForeground(NOTIFICATION_ID, notification("下载队列处理中"));
        if (intent != null) {
            String action = intent.getAction();
            String id = intent.getStringExtra(EXTRA_ID);
            if (ACTION_PAUSE.equals(action)) queue.stop(id, false);
            else if (ACTION_CANCEL.equals(action)) queue.stop(id, true);
            else if (ACTION_RESUME.equals(action)) queue.resume(id);
            else if (ACTION_START.equals(action)) {
                DownloadRequest request = new Gson().fromJson(intent.getStringExtra(EXTRA_REQUEST), DownloadRequest.class);
                if (request != null) queue.start(request);
            }
        }
        stopIfIdle();
        return START_NOT_STICKY;
    }

    private void stopIfIdle() {
        if (queue.isIdle() && stopSelfResult(lastStartId)) stopForeground(true);
    }

    private Notification notification(String text) {
        Intent open = new Intent(this, VideoDownloadsActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open, Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return new NotificationCompat.Builder(this, CHANNEL_ID).setSmallIcon(R.drawable.app_icon).setContentTitle("视频下载")
                .setContentText(text).setContentIntent(pending).setOngoing(true).setCategory(NotificationCompat.CATEGORY_PROGRESS).build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "视频下载", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
        }
    }

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        queue.shutdown();
        super.onDestroy();
    }
}
