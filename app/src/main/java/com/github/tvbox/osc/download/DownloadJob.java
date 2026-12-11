package com.github.tvbox.osc.download;

public final class DownloadJob {
    // Absent (zero) in the original SharedPreferences JSON.
    static final int CURRENT_FILE_STATE_VERSION = 1;
    int fileStateVersion;
    public final DownloadRequest request;
    public DownloadStatus status;
    public long bytesDownloaded;
    public long totalBytes;
    public long downloadedAt;
    public long mediaBytes;
    public String localResource;
    public String error;
    public String validator;

    public DownloadJob(DownloadRequest request) {
        this.fileStateVersion = CURRENT_FILE_STATE_VERSION;
        this.request = request;
        this.status = DownloadStatus.QUEUED;
        this.downloadedAt = System.currentTimeMillis();
    }

    public int getProgressPercent() {
        if (totalBytes <= 0) return -1;
        return (int) Math.min(100, bytesDownloaded * 100 / totalBytes);
    }

    public boolean canTransitionTo(DownloadStatus next) {
        if (status == next) return true;
        switch (status) {
            case QUEUED: return next == DownloadStatus.DOWNLOADING || next == DownloadStatus.PAUSED || next == DownloadStatus.CANCELLED || next == DownloadStatus.FAILED;
            case DOWNLOADING: return next == DownloadStatus.PAUSED || next == DownloadStatus.COMPLETED || next == DownloadStatus.FAILED || next == DownloadStatus.CANCELLED;
            case PAUSED: return next == DownloadStatus.QUEUED || next == DownloadStatus.DOWNLOADING || next == DownloadStatus.CANCELLED || next == DownloadStatus.FAILED;
            case NEEDS_REDOWNLOAD:
            case FAILED: return next == DownloadStatus.QUEUED || next == DownloadStatus.CANCELLED;
            default: return false;
        }
    }

    public boolean isActive() {
        return status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING;
    }

    public void transitionTo(DownloadStatus next) {
        if (!canTransitionTo(next)) throw new IllegalStateException("不允许的下载状态变更: " + status + " -> " + next);
        status = next;
    }

    public OfflineMedia toOfflineMedia() {
        if (status != DownloadStatus.COMPLETED || localResource == null) return null;
        return new OfflineMedia(request.id, request.title, localResource, request.url);
    }
}
