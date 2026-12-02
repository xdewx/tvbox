package com.github.tvbox.osc.download;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class HlsPlaylistDownloader {
    interface Progress { void onBytes(long bytes); boolean isCancelled(); }
    private static final Pattern URI_ATTRIBUTE = Pattern.compile("URI=\"([^\"]+)\"");
    private final OkHttpClient client;
    private final Progress progress;
    private String trustedUrl;

    HlsPlaylistDownloader(OkHttpClient client, Progress progress) {
        this.client = client;
        this.progress = progress;
    }

    File download(String url, java.util.Map<String, String> headers, File directory) throws Exception {
        trustedUrl = url;
        Playlist fetched = fetchText(url, headers);
        String playlist = fetched.text;
        url = fetched.url;
        if (!playlist.startsWith("#EXTM3U")) throw new IllegalArgumentException("播放列表格式无效");
        if (playlist.contains("#EXT-X-SESSION-KEY") && !playlist.contains("METHOD=NONE")) {
            throw new IllegalArgumentException("不支持该 HLS 会话加密方式");
        }
        if (hasIndependentAudio(playlist)) {
            throw new IllegalArgumentException("暂不支持独立音轨的 HLS 播放列表");
        }
        if (playlist.contains("#EXT-X-STREAM-INF")) {
            String variant = chooseVariant(playlist);
            if (variant == null) throw new IllegalArgumentException("主播放列表没有可用的视频清晰度");
            url = URI.create(url).resolve(variant).toString();
            fetched = fetchText(url, headers);
            playlist = fetched.text;
            url = fetched.url;
        }
        String[] lines = playlist.replace("\r", "").split("\n", -1);
        List<String> output = new ArrayList<>();
        int segment = 0;
        int keyNumber = 0;
        boolean mediaSegment = false;
        for (String line : lines) {
            if (progress.isCancelled()) throw new InterruptedException("下载已取消");
            String trimmed = line.trim();
            if (trimmed.isEmpty()) { output.add(line); continue; }
            if (!trimmed.startsWith("#")) {
                if (!mediaSegment) {
                    String target = URI.create(url).resolve(trimmed).toString();
                    File file = new File(directory, String.format(Locale.US, "segment-%05d.ts", segment++));
                    transfer(target, headers, file);
                    output.add(file.getName());
                    mediaSegment = true;
                }
                continue;
            }
            if (trimmed.startsWith("#EXT-X-BYTERANGE")) {
                throw new IllegalArgumentException("暂不支持包含 BYTERANGE 的 HLS 片段");
            }
            if (trimmed.startsWith("#EXT-X-KEY")) {
                String method = attribute(trimmed, "METHOD");
                if (method != null && !"AES-128".equals(method) && !"NONE".equals(method)) {
                    throw new IllegalArgumentException("该 HLS 加密方式不可离线保存（仅支持 AES-128）");
                }
                String keyUri = attribute(trimmed, "URI");
                if (keyUri != null) {
                    File keyFile = new File(directory, String.format(Locale.US, "hls-key-%03d.bin", keyNumber++));
                    transfer(URI.create(url).resolve(keyUri).toString(), headers, keyFile);
                    if (keyFile.length() != 16) throw new IllegalArgumentException("HLS AES-128 密钥长度无效");
                    output.add(trimmed.replace("URI=\"" + keyUri + "\"", "URI=\"" + keyFile.getName() + "\""));
                } else output.add(line);
                continue;
            }
            if (trimmed.startsWith("#EXT-X-MAP")) {
                String mapUri = attribute(trimmed, "URI");
                if (mapUri != null) {
                    File mapFile = new File(directory, "hls-init.bin");
                    transfer(URI.create(url).resolve(mapUri).toString(), headers, mapFile);
                    output.add(trimmed.replace("URI=\"" + mapUri + "\"", "URI=\"" + mapFile.getName() + "\""));
                    continue;
                }
            }
            output.add(line);
            if (trimmed.startsWith("#EXTINF")) mediaSegment = false;
        }
        File localPlaylist = new File(directory, "index.m3u8");
        FileOutputStream out = new FileOutputStream(localPlaylist);
        try { out.write(join(output).getBytes(StandardCharsets.UTF_8)); } finally { out.close(); }
        return localPlaylist;
    }

    private Playlist fetchText(String url, java.util.Map<String, String> headers) throws Exception {
        Response response = execute(url, headers);
        try {
            if (!response.isSuccessful() || response.body() == null) throw new IllegalStateException("源站返回 HTTP " + response.code());
            BufferedReader reader = new BufferedReader(new InputStreamReader(response.body().byteStream(), StandardCharsets.UTF_8));
            StringBuilder text = new StringBuilder(); String line;
            while ((line = reader.readLine()) != null) text.append(line).append('\n');
            return new Playlist(text.toString(), response.request().url().toString());
        } finally { response.close(); }
    }

    private void transfer(String url, java.util.Map<String, String> headers, File target) throws Exception {
        Response response = execute(url, headers);
        try {
            if (!response.isSuccessful() || response.body() == null) throw new IllegalStateException("源站返回 HTTP " + response.code());
            InputStream in = response.body().byteStream(); FileOutputStream out = new FileOutputStream(target);
            try {
                byte[] buffer = new byte[32768]; int count;
                while ((count = in.read(buffer)) != -1) {
                    if (progress.isCancelled()) throw new InterruptedException("下载已取消");
                    out.write(buffer, 0, count); progress.onBytes(count);
                }
            } finally { out.close(); }
        } finally { response.close(); }
    }

    private Response execute(String url, java.util.Map<String, String> headers) throws Exception {
        return DownloadHttp.execute(client, url, trustedUrl, headers, null);
    }

    private boolean hasIndependentAudio(String playlist) {
        for (String line : playlist.replace("\r", "").split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#EXT-X-MEDIA:") && "AUDIO".equals(attribute(trimmed, "TYPE"))
                    && attribute(trimmed, "URI") != null) return true;
        }
        return false;
    }

    private String chooseVariant(String playlist) {
        String selected = null; long maxBandwidth = -1; long pendingBandwidth = 0;
        for (String line : playlist.replace("\r", "").split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#EXT-X-STREAM-INF")) {
                Matcher match = Pattern.compile("BANDWIDTH=(\\d+)").matcher(trimmed);
                pendingBandwidth = match.find() ? Long.parseLong(match.group(1)) : 0;
            } else if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                if (pendingBandwidth > maxBandwidth) { maxBandwidth = pendingBandwidth; selected = trimmed; }
            }
        }
        return selected;
    }

    private String attribute(String line, String name) {
        Matcher matcher = URI_ATTRIBUTE.matcher(line);
        if ("URI".equals(name)) return matcher.find() ? matcher.group(1) : null;
        Matcher value = Pattern.compile(name + "=([^,]+)").matcher(line);
        return value.find() ? value.group(1).replace("\"", "") : null;
    }

    private String join(List<String> lines) { StringBuilder result = new StringBuilder(); for (String line : lines) result.append(line).append('\n'); return result.toString(); }

    private static final class Playlist {
        final String text;
        final String url;
        Playlist(String text, String url) { this.text = text; this.url = url; }
    }
}
