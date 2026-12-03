package com.github.tvbox.osc.download;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

import okhttp3.OkHttpClient;
import okhttp3.Response;
import okio.ByteString;

final class MediaDownloader {
    private static final ByteString HLS = ByteString.encodeUtf8("#EXTM3U");
    private static final ByteString FTYP = ByteString.encodeUtf8("ftyp");

    private MediaDownloader() { }

    static File download(OkHttpClient client, DownloadRequest request, File target, String validator,
                         DownloadProgress progress) throws Exception {
        Mp4Downloader mp4 = new Mp4Downloader(target, validator, progress);
        try {
            while (true) {
                try (Response response = mp4.open(client, request)) {
                    if (response.code() != 416 || !mp4.hasPrefix()) {
                        if (!response.isSuccessful() || response.body() == null) throw new IOException("源站返回 HTTP " + response.code());
                        if (isPlaylist(response, mp4.hasPrefix())) {
                            if (target.exists() && !target.delete()) throw new IOException("无法清理旧的下载文件");
                            if (validator != null || mp4.hasPrefix()) progress.onValidator(null);
                            return new HlsPlaylistDownloader(client, request, progress).download(response, target.getParentFile());
                        }
                    }
                    if (mp4.write(response)) return target;
                }
            }
        } finally {
            progress.onCall(null);
        }
    }

    private static boolean isPlaylist(Response response, boolean hasPrefix) throws IOException {
        String type = response.header("Content-Type", "").toLowerCase(Locale.US).split(";", 2)[0].trim();
        String path = response.request().url().encodedPath().toLowerCase(Locale.US);
        if (type.contains("mpegurl") || response.body().source().rangeEquals(0, HLS)) return true;
        if (type.equals("video/mp4") || type.equals("application/mp4")) return false;
        boolean generic = type.isEmpty() || type.equals("application/octet-stream") || type.equals("binary/octet-stream");
        if (generic && (response.body().source().rangeEquals(4, FTYP) || path.endsWith(".mp4")
                || (hasPrefix && response.code() == 206))) return false;
        if (path.endsWith(".m3u8")) return true;
        throw new IllegalArgumentException("当前媒体格式不支持离线保存");
    }
}
