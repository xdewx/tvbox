package com.github.tvbox.osc.download;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Response;

final class HlsPlaylistDownloader {
    private static final Pattern URI_ATTRIBUTE = Pattern.compile("URI=\"([^\"]+)\"");
    private final OkHttpClient client;
    private final DownloadRequest request;
    private final DownloadProgress progress;

    HlsPlaylistDownloader(OkHttpClient client, DownloadRequest request, DownloadProgress progress) {
        this.client = client;
        this.request = request;
        this.progress = progress;
    }

    File download(Response first, File directory) throws Exception {
        progress.onHlsBytesReceived(0);
        Playlist fetched;
        if (first.code() == 206) {
            first.close();
            fetched = fetchText(request.url);
        } else {
            fetched = readPlaylist(first);
            first.close();
        }
        String playlist = fetched.text;
        String url = fetched.url;
        if (playlist.contains("#EXT-X-SESSION-KEY")) {
            throw new IllegalArgumentException("不支持该 HLS 会话加密方式");
        }
        if (hasIndependentAudio(playlist)) {
            throw new IllegalArgumentException("暂不支持独立音轨的 HLS 播放列表");
        }
        if (playlist.contains("#EXT-X-STREAM-INF")) {
            String variant = chooseVariant(playlist);
            if (variant == null) throw new IllegalArgumentException("主播放列表没有可用的视频清晰度");
            url = URI.create(url).resolve(variant).toString();
            fetched = fetchText(url);
            playlist = fetched.text;
            url = fetched.url;
            if (playlist.contains("#EXT-X-STREAM-INF") || playlist.contains("#EXT-X-MEDIA:")) {
                throw new IllegalArgumentException("变体没有提供媒体播放列表");
            }
        }
        String[] lines = playlist.replace("\r", "").split("\n", -1);
        List<String> output = new ArrayList<>();
        int segment = 0;
        int keyNumber = 0;
        int mapNumber = 0;
        boolean awaitingSegment = false;
        for (String line : lines) {
            if (progress.isCancelled()) throw new InterruptedException("下载已取消");
            String trimmed = line.trim();
            if (trimmed.isEmpty()) { output.add(line); continue; }
            if (!trimmed.startsWith("#")) {
                if (!awaitingSegment) throw new IllegalArgumentException("HLS 片段缺少 EXTINF");
                String name = String.format(Locale.US, "segment-%05d.%s", segment++, mapNumber == 0 ? "ts" : "m4s");
                File file = new File(directory, name);
                transfer(URI.create(url).resolve(trimmed).toString(), file);
                output.add(file.getName());
                awaitingSegment = false;
                continue;
            }
            if (trimmed.startsWith("#EXT-X-BYTERANGE")) {
                throw new IllegalArgumentException("暂不支持包含 BYTERANGE 的 HLS 片段");
            }
            if (trimmed.startsWith("#EXT-X-KEY:")) {
                String method = attribute(trimmed, "METHOD");
                if (!"AES-128".equals(method) && !"NONE".equals(method)) {
                    throw new IllegalArgumentException("该 HLS 加密方式不可离线保存（仅支持 AES-128）");
                }
                String keyUri = attribute(trimmed, "URI");
                String format = attribute(trimmed, "KEYFORMAT");
                if (format != null && !"identity".equals(format)) throw new IllegalArgumentException("不支持该 HLS 密钥格式");
                if ("AES-128".equals(method) && keyUri == null) throw new IllegalArgumentException("缺少 HLS 密钥地址");
                if (keyUri != null) {
                    File keyFile = new File(directory, String.format(Locale.US, "hls-key-%03d.bin", keyNumber++));
                    transfer(URI.create(url).resolve(keyUri).toString(), keyFile);
                    if (keyFile.length() != 16) throw new IllegalArgumentException("HLS AES-128 密钥长度无效");
                    output.add(trimmed.replace("URI=\"" + keyUri + "\"", "URI=\"" + keyFile.getName() + "\""));
                } else output.add(line);
                continue;
            }
            if (trimmed.startsWith("#EXT-X-MAP")) {
                String mapUri = attribute(trimmed, "URI");
                if (mapUri == null || attribute(trimmed, "BYTERANGE") != null) throw new IllegalArgumentException("不支持该 HLS 初始化段");
                File mapFile = new File(directory, String.format(Locale.US, "hls-init-%03d.mp4", mapNumber++));
                transfer(URI.create(url).resolve(mapUri).toString(), mapFile);
                output.add(trimmed.replace("URI=\"" + mapUri + "\"", "URI=\"" + mapFile.getName() + "\""));
                continue;
            }
            if (URI_ATTRIBUTE.matcher(trimmed).find() || trimmed.startsWith("#EXT-X-GAP")) {
                throw new IllegalArgumentException("播放列表包含暂不支持的离线资源");
            }
            if (trimmed.startsWith("#EXTINF:")) {
                if (awaitingSegment) throw new IllegalArgumentException("HLS 片段缺少地址");
                awaitingSegment = true;
            }
            output.add(line);
        }
        if (awaitingSegment || segment == 0) throw new IllegalArgumentException("播放列表缺少完整的媒体片段");
        if (!output.contains("#EXT-X-ENDLIST")) output.add("#EXT-X-ENDLIST");
        File localPlaylist = new File(directory, "index.m3u8");
        FileOutputStream out = new FileOutputStream(localPlaylist);
        try { out.write(join(output).getBytes(StandardCharsets.UTF_8)); } finally { out.close(); }
        return localPlaylist;
    }

    private Playlist fetchText(String url) throws Exception {
        try (Response response = execute(url)) {
            return readPlaylist(response);
        }
    }

    private Playlist readPlaylist(Response response) throws IOException {
        requireFullBody(response);
        BufferedReader reader = new BufferedReader(new InputStreamReader(response.body().byteStream(), StandardCharsets.UTF_8));
        StringBuilder text = new StringBuilder();
        String line = reader.readLine();
        if (!"#EXTM3U".equals(line)) throw new IllegalArgumentException("播放列表格式无效");
        do {
            text.append(line).append('\n');
        } while ((line = reader.readLine()) != null);
        return new Playlist(text.toString(), response.request().url().toString());
    }

    private void transfer(String url, File target) throws Exception {
        try (Response response = execute(url)) {
            requireFullBody(response);
            InputStream in = response.body().byteStream();
            try (FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[32768];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (progress.isCancelled()) throw new InterruptedException("下载已取消");
                    out.write(buffer, 0, count);
                }
            }
            long expected = response.body().contentLength();
            long received = target.length();
            if (received == 0 || (expected >= 0 && received != expected)) {
                throw new IOException("HLS 资源为空或不完整");
            }
            progress.onHlsBytesReceived(received);
        }
    }

    private static void requireFullBody(Response response) throws IOException {
        if (response.code() != 200 || response.body() == null) throw new IOException("源站返回 HTTP " + response.code());
    }

    private Response execute(String url) throws IOException {
        return DownloadHttp.execute(client, url, request.headerOrigin, request.headers, null, progress);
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
