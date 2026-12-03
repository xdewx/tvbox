package com.github.tvbox.osc.download;

interface DownloadProgress extends DownloadHttp.CallObserver {
    boolean isCancelled();
    void onProgress(long downloaded, long total);
    void onHlsBytesReceived(long count);
    void onValidator(String validator);
}
