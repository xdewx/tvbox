package com.github.tvbox.osc.download;

import java.io.File;

final class DownloadCancellation {
    private DownloadCancellation() { }

    static void cancel(DownloadJob job, File directory) {
        if (job.status != DownloadStatus.CANCELLED) job.transitionTo(DownloadStatus.CANCELLED);
        job.bytesDownloaded = 0;
        job.totalBytes = 0;
        job.validator = null;
        job.localResource = null;
        job.error = null;
        delete(directory);
    }

    static boolean shouldSkipQueuedTask(DownloadJob job) {
        return job.status == DownloadStatus.CANCELLED;
    }

    private static void delete(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }
}
