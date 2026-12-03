package com.github.tvbox.osc.download;

public final class OfflineMedia {
    public final String id;
    public final String title;
    public final String localResource;
    public final String originalUrl;

    OfflineMedia(String id, String title, String localResource, String originalUrl) {
        this.id = id;
        this.title = title;
        this.localResource = localResource;
        this.originalUrl = originalUrl;
    }
}
