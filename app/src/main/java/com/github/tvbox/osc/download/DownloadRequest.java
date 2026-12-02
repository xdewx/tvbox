package com.github.tvbox.osc.download;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class DownloadRequest {
    public final String id;
    public final String sourceId;
    public final String mediaId;
    public final String title;
    public final String url;
    public final Map<String, String> headers;

    public DownloadRequest(String sourceId, String mediaId, String title, String url, Map<String, String> headers) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            throw new IllegalArgumentException("播放地址必须是 HTTP 或 HTTPS URL");
        }
        this.id = UUID.randomUUID().toString();
        this.sourceId = sourceId == null ? "" : sourceId;
        this.mediaId = mediaId == null ? "" : mediaId;
        this.title = title == null || title.trim().isEmpty() ? "视频" : title.trim();
        this.url = url.trim();
        this.headers = Collections.unmodifiableMap(headers == null ? new HashMap<String, String>() : new HashMap<>(headers));
    }
}
