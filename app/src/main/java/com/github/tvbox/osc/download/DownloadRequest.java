package com.github.tvbox.osc.download;

import okhttp3.HttpUrl;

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
    public final String headerOrigin;

    public static DownloadRequest fromPlayback(String sourceId, String mediaId, String title, String url,
                                               Map<String, String> headers, String headerUrl) {
        HttpUrl media = url == null ? null : HttpUrl.parse(url);
        if (media == null || media.host().equals("127.0.0.1") || media.encodedPath().endsWith(".mpd")
                || "mpd".equals(media.queryParameter("type"))) return null;
        return new DownloadRequest(sourceId, mediaId, title, url, headers, headerUrl);
    }

    public DownloadRequest newJobRequest() {
        return new DownloadRequest(sourceId, mediaId, title, url, headers, headerOrigin);
    }

    public DownloadRequest(String sourceId, String mediaId, String title, String url, Map<String, String> headers) {
        this(sourceId, mediaId, title, url, headers, url);
    }

    public DownloadRequest(String sourceId, String mediaId, String title, String url,
                           Map<String, String> headers, String headerUrl) {
        HttpUrl media = url == null ? null : HttpUrl.parse(url);
        if (media == null) {
            throw new IllegalArgumentException("播放地址必须是 HTTP 或 HTTPS URL");
        }
        this.id = UUID.randomUUID().toString();
        this.sourceId = sourceId == null ? "" : sourceId;
        this.mediaId = mediaId == null ? "" : mediaId;
        this.title = title == null || title.trim().isEmpty() ? "视频" : title.trim();
        this.url = media.toString();
        HttpUrl owner = headerUrl == null ? null : HttpUrl.parse(headerUrl);
        this.headerOrigin = owner == null ? null : new HttpUrl.Builder().scheme(owner.scheme()).host(owner.host()).port(owner.port()).build().toString();
        this.headers = Collections.unmodifiableMap(headers == null ? new HashMap<String, String>() : new HashMap<>(headers));
    }
}
