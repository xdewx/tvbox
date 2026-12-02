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

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Call;
import okhttp3.OkHttpClient;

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
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicInteger pendingTasks = new AtomicInteger();
    private final Set<String> cancelledJobs = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final Gson gson = new Gson();
    private DownloadRepository repository;
    private volatile DownloadJob activeJob;
    private volatile Call activeCall;
    private volatile boolean pauseRequested;
    private volatile boolean cancelRequested;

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
        repository = new DownloadRepository(this);
        createChannel();
        startForeground(NOTIFICATION_ID, notification("正在准备下载"));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_PAUSE.equals(action)) {
            if (matchesActive(intent)) { pauseRequested = true; if (activeCall != null) activeCall.cancel(); }
        } else if (ACTION_CANCEL.equals(action)) {
            DownloadJob job = repository.find(intent.getStringExtra(EXTRA_ID));
            synchronized (this) {
                boolean active = matchesActive(intent);
                if (job != null && !active && job.status == DownloadStatus.QUEUED) cancelledJobs.add(job.request.id);
                if (active) { cancelRequested = true; if (activeCall != null) activeCall.cancel(); }
                else if (job != null && job.status != DownloadStatus.COMPLETED && job.status != DownloadStatus.CANCELLED) {
                    DownloadCancellation.cancel(job, repository.getJobDirectory(job.request.id));
                    repository.save(job);
                    broadcast();
                }
            }
        } else if (ACTION_RESUME.equals(action)) {
            DownloadJob job = repository.find(intent.getStringExtra(EXTRA_ID));
            if (job != null && (job.status == DownloadStatus.PAUSED || job.status == DownloadStatus.FAILED)) {
                job.transitionTo(DownloadStatus.QUEUED); job.error = null; repository.save(job); enqueue(job);
            }
        } else if (ACTION_START.equals(action)) {
            DownloadRequest request = gson.fromJson(intent.getStringExtra(EXTRA_REQUEST), DownloadRequest.class);
            if (request != null) { DownloadJob job = new DownloadJob(request); repository.save(job); enqueue(job); }
        }
        if (pendingTasks.get() == 0 && activeJob == null) {
            stopForeground(true);
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    private boolean matchesActive(Intent intent) {
        return activeJob != null && activeJob.request.id.equals(intent.getStringExtra(EXTRA_ID));
    }

    private void enqueue(final DownloadJob job) {
        pendingTasks.incrementAndGet();
        executor.execute(new Runnable() { @Override public void run() {
            if (cancelledJobs.contains(job.request.id) || DownloadCancellation.shouldSkipQueuedTask(job)) {
                cancelledJobs.remove(job.request.id);
                finishSkippedTask();
                return;
            }
            download(job);
        } });
    }

    private void finishSkippedTask() {
        pendingTasks.decrementAndGet();
        if (pendingTasks.get() == 0 && activeJob == null) { stopForeground(true); stopSelf(); }
    }

    private void download(DownloadJob job) {
        synchronized (this) {
            if (cancelledJobs.contains(job.request.id) || DownloadCancellation.shouldSkipQueuedTask(job)) {
                cancelledJobs.remove(job.request.id);
                finishSkippedTask();
                return;
            }
            activeJob = job; pauseRequested = false; cancelRequested = false;
            job.transitionTo(DownloadStatus.DOWNLOADING); repository.save(job); broadcast();
        }
        try {
            File directory = repository.getJobDirectory(job.request.id);
            File result;
            if (job.request.url.toLowerCase().contains(".m3u8")) {
                OkHttpClient client = new OkHttpClient.Builder().followRedirects(true).build();
                result = new HlsPlaylistDownloader(client, new HlsPlaylistDownloader.Progress() {
                    @Override public void onBytes(long bytes) { job.bytesDownloaded += bytes; repository.save(job); }
                    @Override public boolean isCancelled() { return pauseRequested || cancelRequested || Thread.currentThread().isInterrupted(); }
                }).download(job.request.url, job.request.headers, directory);
            } else {
                result = downloadMp4(job, new File(directory, "video.mp4"));
            }
            synchronized (this) {
                if (cancelRequested) { DownloadCancellation.cancel(job, directory); cancelledJobs.remove(job.request.id); }
                else if (pauseRequested) job.transitionTo(DownloadStatus.PAUSED);
                else { job.localResource = result.getAbsolutePath(); job.transitionTo(DownloadStatus.COMPLETED); }
                activeJob = null;
                activeCall = null;
            }
        } catch (Exception error) {
            synchronized (this) {
                if (cancelRequested) { DownloadCancellation.cancel(job, repository.getJobDirectory(job.request.id)); cancelledJobs.remove(job.request.id); }
                else if (pauseRequested || error instanceof InterruptedException) job.transitionTo(DownloadStatus.PAUSED);
                else { job.transitionTo(DownloadStatus.FAILED); job.error = userError(error); }
                activeJob = null;
                activeCall = null;
            }
        } finally {
            repository.save(job); broadcast();
            pendingTasks.decrementAndGet();
            if (pendingTasks.get() == 0) {
                stopForeground(true);
                stopSelf();
            } else {
                startForeground(NOTIFICATION_ID, notification("下载队列处理中"));
            }
        }
    }

    private File downloadMp4(DownloadJob job, File target) throws Exception {
        if (target.exists() && target.length() > 0 && job.validator == null) {
            target.delete(); job.bytesDownloaded = 0;
        }
        OkHttpClient client = new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build();
        return Mp4Downloader.download(client, job.request.url, job.request.headers, target, job.validator, new Mp4Downloader.Progress() {
            @Override public boolean isCancelled() { return pauseRequested || cancelRequested || Thread.currentThread().isInterrupted(); }
            @Override public void onProgress(long downloaded, long total) {
                job.bytesDownloaded = downloaded; job.totalBytes = total; repository.save(job);
            }
            @Override public void onValidator(String validator) { job.validator = validator; repository.save(job); }
            @Override public void onCall(Call call) { activeCall = call; }
        });
    }

    private String userError(Exception error) {
        String message = error.getMessage() == null ? "下载失败" : error.getMessage();
        if (message.toLowerCase().contains("space") || message.contains("空间")) return "设备可用空间不足";
        if (message.contains("HTTP 401") || message.contains("HTTP 403")) return "源站拒绝访问，播放地址可能已过期或当前账号无权限";
        if (error instanceof IOException) return "网络中断或源站连接失败，可重试下载";
        return message;
    }

    private void broadcast() { sendBroadcast(new Intent(ACTION_CHANGED)); }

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
        if (activeJob != null && activeJob.status == DownloadStatus.DOWNLOADING) {
            activeJob.status = DownloadStatus.PAUSED;
            activeJob.error = "下载服务中断，可继续下载";
            repository.save(activeJob);
        }
        executor.shutdownNow(); super.onDestroy();
    }
}
