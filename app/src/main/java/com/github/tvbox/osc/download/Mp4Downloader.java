package com.github.tvbox.osc.download;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class Mp4Downloader {
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");

    private final File target;
    private final DownloadProgress progress;
    private String validator;
    private long offset;
    private long total = -1;
    private boolean restarted;

    Mp4Downloader(File target, String validator, DownloadProgress progress) {
        this.target = target;
        this.validator = validator != null && validator.startsWith("W/") ? null : validator;
        this.offset = this.validator == null ? 0 : target.length();
        this.progress = progress;
    }

    boolean hasPrefix() { return offset > 0; }

    Response open(OkHttpClient client, DownloadRequest request) throws IOException {
        Map<String, String> range = new HashMap<>();
        if (offset > 0 && validator != null) {
            range.put("Range", "bytes=" + offset + "-");
            range.put("If-Range", validator);
        }
        return DownloadHttp.execute(client, request.url, request.headerOrigin, request.headers, range, progress);
    }

    boolean write(Response response) throws Exception {
        ResponseBody body = response.body();
        String version = response.header("ETag");
        if (version == null || version.startsWith("W/")) version = response.header("Last-Modified");
        boolean changed = response.code() == 206 && offset > 0 && !validator.equals(version);
        if (offset > 0 && (response.code() == 416 || changed)) {
            // Retire the old bytes before associating this file with a different version.
            try (FileOutputStream truncated = new FileOutputStream(target)) { }
            progress.onValidator(null);
            progress.onProgress(0, 0);
            validator = null;
            total = -1;
            offset = 0;
            if (restarted) throw new IOException("源站续传验证信息持续变化，已停止下载");
            restarted = true;
            return false;
        }
        if (body == null || !response.isSuccessful()) throw new IOException("源站返回 HTTP " + response.code());
        long expected;
        if (response.code() == 206) {
            long[] range = parseRange(response.header("Content-Range"));
            if (range[0] != offset || (total >= 0 && total != range[2])) throw new IOException("源站返回了不匹配的下载范围");
            total = range[2];
            expected = range[1] - range[0] + 1;
            if (body.contentLength() >= 0 && body.contentLength() != expected) throw new IOException("下载区间长度与响应内容不一致");
            if (offset + expected < total && version == null) throw new IOException("分段响应缺少续传验证信息");
        } else if (response.code() == 200) {
            offset = 0;
            total = expected = body.contentLength();
            if (total <= 0) throw new IOException("源站未提供可信的视频总长度");
        } else throw new IOException("源站返回了不支持的下载响应");

        try (FileOutputStream output = new FileOutputStream(target, offset > 0)) {
            // Opening without append has truncated the previous version. Save the new
            // validator (including null) before writing the first byte of this version.
            if (offset == 0) {
                progress.onValidator(version);
                progress.onProgress(0, total);
            }
            validator = version;
            File parent = target.getParentFile();
            if (parent != null && parent.getUsableSpace() < total - offset) throw new IOException("设备可用空间不足");
            InputStream input = body.byteStream();
            byte[] buffer = new byte[64 * 1024];
            long remaining = expected;
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (progress.isCancelled()) throw new InterruptedException("下载已暂停或取消");
                if (count > remaining) throw new IOException("下载区间超过声明长度");
                output.write(buffer, 0, count);
                remaining -= count;
                offset += count;
                progress.onProgress(offset, total);
            }
            if (remaining != 0) throw new IOException("下载区间内容不完整");
        }
        if (offset != total) return false;
        if (target.length() != total) throw new IOException("视频文件长度校验失败");
        return true;
    }

    private static long[] parseRange(String value) throws IOException {
        Matcher matcher = CONTENT_RANGE.matcher(value == null ? "" : value);
        if (!matcher.matches()) throw new IOException("源站返回了无效的下载范围");
        try {
            long start = Long.parseLong(matcher.group(1));
            long end = Long.parseLong(matcher.group(2));
            long total = Long.parseLong(matcher.group(3));
            if (end >= start && end < total) return new long[]{start, end, total};
        } catch (NumberFormatException ignored) { }
        throw new IOException("源站返回了无效的下载范围");
    }
}
