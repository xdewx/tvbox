package com.github.tvbox.osc.download;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.OkHttpClient;

/** Commands, worker handoff and terminal writes share the queue lock. Each execution owns its calls. */
final class DownloadQueue {
    interface Listener {
        void changed();
        void idle();
    }

    private final Map<String, Task> tasks = new HashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final OkHttpClient client = new OkHttpClient();
    private final DownloadRepository repository;
    private final Listener listener;

    DownloadQueue(DownloadRepository repository, Listener listener) {
        this.repository = repository;
        this.listener = listener;
    }

    synchronized void start(DownloadRequest request) {
        if (repository.find(request.id) == null) enqueue(new DownloadJob(request));
    }

    synchronized void resume(String id) {
        synchronized (repository) {
            DownloadJob job = repository.find(id);
            if (job == null || tasks.containsKey(id) || !job.canTransitionTo(DownloadStatus.QUEUED)
                    || job.status == DownloadStatus.QUEUED) return;
            if (job.status == DownloadStatus.NEEDS_REDOWNLOAD) {
                job.localResource = null;
                job.bytesDownloaded = 0;
                job.totalBytes = 0;
                job.mediaBytes = 0;
            }
            job.transitionTo(DownloadStatus.QUEUED);
            job.error = null;
            enqueue(job);
        }
    }

    private void enqueue(DownloadJob job) {
        Task task = new Task(job);
        repository.save(job);
        tasks.put(job.request.id, task);
        listener.changed();
        worker.execute(task);
    }

    synchronized void stop(String id, boolean cancel) {
        Task task = tasks.get(id);
        if (task != null && task.job.status == DownloadStatus.DOWNLOADING) {
            task.stopRequested = true;
            task.cancelRequested |= cancel;
            if (task.call != null) task.call.cancel();
            return;
        }
        synchronized (repository) {
            DownloadJob job = task == null ? repository.find(id) : task.job;
            if (job == null || job.status == DownloadStatus.COMPLETED || job.status == DownloadStatus.CANCELLED) return;
            if (cancel) DownloadCancellation.cancel(job, repository.getJobDirectory(id));
            else if (job.status == DownloadStatus.QUEUED) job.transitionTo(DownloadStatus.PAUSED);
            else return;
            tasks.remove(id);
            repository.save(job);
        }
        listener.changed();
        if (tasks.isEmpty()) listener.idle();
    }

    synchronized boolean isIdle() { return tasks.isEmpty(); }

    synchronized void shutdown() {
        for (String id : new java.util.ArrayList<>(tasks.keySet())) stop(id, false);
        worker.shutdown();
    }

    private final class Task implements Runnable, DownloadProgress {
        final DownloadJob job;
        Call call;
        volatile boolean stopRequested;
        boolean cancelRequested;
        long lastUpdate;
        boolean published;
        long playlistMediaBytes;

        Task(DownloadJob job) { this.job = job; }

        @Override public void run() {
            String id = job.request.id;
            synchronized (DownloadQueue.this) {
                if (tasks.get(id) != this) return;
                job.transitionTo(DownloadStatus.DOWNLOADING);
                repository.save(job);
                listener.changed();
            }
            File directory = repository.getJobDirectory(id);
            File result = null;
            Exception failure = null;
            try {
                result = MediaDownloader.download(client, job.request, new File(directory, "video.mp4"), job.validator, this);
            } catch (Exception error) {
                failure = error;
            }
            synchronized (DownloadQueue.this) {
                if (cancelRequested) DownloadCancellation.cancel(job, directory);
                else if (stopRequested) job.transitionTo(DownloadStatus.PAUSED);
                else if (failure != null) {
                    job.transitionTo(DownloadStatus.FAILED);
                    job.error = userError(failure);
                } else {
                    job.localResource = result.getAbsolutePath();
                    job.downloadedAt = System.currentTimeMillis();
                    job.mediaBytes = playlistMediaBytes > 0 ? playlistMediaBytes : result.length();
                    job.transitionTo(DownloadStatus.COMPLETED);
                }
                repository.save(job);
                tasks.remove(id);
                listener.changed();
                if (tasks.isEmpty()) listener.idle();
            }
        }

        @Override public void onCall(Call next) {
            synchronized (DownloadQueue.this) {
                call = next;
                if (next != null && stopRequested) next.cancel();
            }
        }

        @Override public boolean isCancelled() { return stopRequested; }

        @Override public void onValidator(String validator) {
            job.validator = validator;
            repository.save(job, true);
        }

        @Override public void onHlsBytesReceived(long count) {
            playlistMediaBytes += count;
            // HLS restarts from the first segment, so only this attempt counts.
            onProgress(playlistMediaBytes, -1);
        }

        @Override public void onProgress(long bytes, long total) {
            job.bytesDownloaded = bytes;
            job.totalBytes = total;
            long now = System.nanoTime();
            if (published && now - lastUpdate < TimeUnit.MILLISECONDS.toNanos(500)) return;
            published = true;
            lastUpdate = now;
            repository.save(job);
            listener.changed();
        }
    }

    private static String userError(Exception error) {
        String message = error.getMessage() == null ? "下载失败" : error.getMessage();
        if (message.toLowerCase(java.util.Locale.US).contains("space") || message.contains("空间")) return "设备可用空间不足";
        if (message.contains("HTTP 401") || message.contains("HTTP 403")) return "源站拒绝访问，播放地址可能已过期或当前账号无权限";
        if (error instanceof IOException && !message.startsWith("源站") && !message.startsWith("下载") && !message.startsWith("HLS")) {
            return "网络中断或源站连接失败，可重试下载";
        }
        return message;
    }
}
