package com.github.tvbox.osc.download;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Call;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class Mp4Downloader {
    interface Progress {
        boolean isCancelled();
        void onProgress(long downloaded, long total);
        void onValidator(String validator);
        void onCall(Call call);
    }
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");

    private Mp4Downloader() { }

    static File download(OkHttpClient client, String url, Map<String, String> headers, File target,
                         String validator, Progress progress) throws Exception {
        long existing = target.isFile() ? target.length() : 0;
        long total = -1;
        boolean overwrite = existing == 0;
        boolean restartedFromZero = false;
        while (true) {
            String requestedValidator = existing > 0 ? validator : null;
            Map<String, String> transferHeaders = new java.util.HashMap<>();
            if (requestedValidator != null) {
                transferHeaders.put("Range", "bytes=" + existing + "-");
                transferHeaders.put("If-Range", requestedValidator);
            }
            Response response = DownloadHttp.execute(client, url, url, headers, transferHeaders,
                    new DownloadHttp.CallObserver() { @Override public void onCall(Call call) { progress.onCall(call); } });
            try {
                if (response.code() == 416 && existing > 0) {
                    target.delete();
                    existing = 0;
                    overwrite = true;
                    validator = null;
                    continue;
                }
                ResponseBody body = response.body();
                if (!response.isSuccessful() || body == null) throw new IOException("源站返回 HTTP " + response.code());
                String responseValidator = responseValidator(response);
                if (response.code() == 206 && existing > 0 && requestedValidator != null
                        && !requestedValidator.equals(responseValidator)) {
                    target.delete();
                    existing = 0;
                    total = -1;
                    overwrite = true;
                    validator = null;
                    progress.onValidator(null);
                    progress.onProgress(0, 0);
                    if (restartedFromZero) throw new IOException("源站续传验证信息持续变化，已停止下载");
                    restartedFromZero = true;
                    continue;
                }
                long start;
                long end;
                if (response.code() == 206) {
                    long[] range = parseRange(response.header("Content-Range"));
                    start = range[0]; end = range[1];
                    long responseTotal = range[2];
                    if (start != existing || end < start || end >= responseTotal) throw new IOException("源站返回了不匹配的下载范围");
                    if (total >= 0 && total != responseTotal) throw new IOException("视频总长度在续传期间发生变化");
                    total = responseTotal;
                    long expected = end - start + 1;
                    if (body.contentLength() != expected) throw new IOException("下载区间长度与响应内容不一致");
                } else if (response.code() == 200) {
                    if (existing > 0) { existing = 0; overwrite = true; }
                    start = 0;
                    end = body.contentLength() - 1;
                    total = body.contentLength();
                    if (total < 0) throw new IOException("源站未提供可信的视频总长度");
                } else {
                    throw new IOException("源站返回了不支持的下载响应");
                }
                if (responseValidator != null) { validator = responseValidator; progress.onValidator(validator); }
                File parent = target.getParentFile();
                if (parent != null && parent.getUsableSpace() < total - existing) throw new IOException("设备可用空间不足");
                long expectedBytes = end - start + 1;
                long received = 0;
                InputStream input = body.byteStream();
                FileOutputStream output = new FileOutputStream(target, !overwrite);
                try {
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (progress.isCancelled()) throw new InterruptedException("下载已暂停或取消");
                        output.write(buffer, 0, count);
                        received += count;
                        existing += count;
                        progress.onProgress(existing, total);
                    }
                } finally { output.close(); }
                if (received != expectedBytes || existing != end + 1) throw new IOException("下载区间内容不完整");
                overwrite = false;
            } finally { response.close(); progress.onCall(null); }
            if (existing == total) {
                if (target.length() != total) throw new IOException("视频文件长度校验失败");
                return target;
            }
            if (existing > total) throw new IOException("视频文件超过源站声明的总长度");
        }
    }

    private static String responseValidator(Response response) {
        String etag = response.header("ETag");
        return etag == null ? response.header("Last-Modified") : etag;
    }

    private static long[] parseRange(String value) throws IOException {
        if (value == null) throw new IOException("源站未声明下载范围");
        Matcher matcher = CONTENT_RANGE.matcher(value);
        if (!matcher.matches()) throw new IOException("源站返回了无效的下载范围");
        try {
            long start = Long.parseLong(matcher.group(1));
            long end = Long.parseLong(matcher.group(2));
            long total = Long.parseLong(matcher.group(3));
            if (total <= 0 || end < start || end >= total) throw new IOException("源站返回了无效的下载范围");
            return new long[]{start, end, total};
        } catch (NumberFormatException error) { throw new IOException("源站返回了无效的下载范围"); }
    }
}
