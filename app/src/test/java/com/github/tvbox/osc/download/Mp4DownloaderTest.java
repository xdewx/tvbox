package com.github.tvbox.osc.download;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import okhttp3.OkHttpClient;
import okhttp3.Call;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class Mp4DownloaderTest {
    @Test public void followsPartialContentRangesUntilTheTrustedTotalIsDownloaded() throws Exception {
        final byte[] media = new byte[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        final List<String> ranges = new ArrayList<>();
        DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            String range = headers.get("range");
            ranges.add(range);
            int start = range == null ? 0 : Integer.parseInt(range.substring("bytes=".length(), range.length() - 1));
            int end = Math.min(start + 3, media.length - 1);
            byte[] chunk = java.util.Arrays.copyOfRange(media, start, end + 1);
            java.util.Map<String, String> responseHeaders = new java.util.HashMap<>();
            responseHeaders.put("Content-Range", "bytes " + start + "-" + end + "/" + media.length);
            responseHeaders.put("ETag", "\"stable\"");
            return new DownloadTestServer.Result(206, responseHeaders, chunk);
        });
        File target = Files.createTempFile("mp4-range", ".mp4").toFile();
        try {
            Files.write(target.toPath(), new byte[]{0, 1});
            Mp4Downloader.download(new OkHttpClient(), "http://127.0.0.1:" + server.port() + "/video.mp4",
                    Collections.<String, String>emptyMap(), target, "\"stable\"", new Mp4Downloader.Progress() {
                        @Override public boolean isCancelled() { return false; }
                        @Override public void onProgress(long downloaded, long total) { }
                        @Override public void onValidator(String validator) { }
                        @Override public void onCall(Call call) { }
                    });
            assertArrayEquals(media, Files.readAllBytes(target.toPath()));
            assertEquals(java.util.Arrays.asList("bytes=2-", "bytes=6-", "bytes=10-"), ranges);
        } finally { server.close(); target.delete(); }
    }

    @Test public void discardsPartialFileAndRestartsWhenServerReturnsAChangedValidatorFor206() throws Exception {
        final byte[] changedVersion = new byte[]{9, 8, 7, 6, 5, 4};
        final List<String> ranges = new ArrayList<>();
        final List<String> ifRanges = new ArrayList<>();
        DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            String range = headers.get("range");
            ranges.add(range);
            ifRanges.add(headers.get("if-range"));
            java.util.Map<String, String> responseHeaders = new java.util.HashMap<>();
            responseHeaders.put("ETag", "\"v2\"");
            if (range != null) {
                responseHeaders.put("Content-Range", "bytes 2-5/6");
                return new DownloadTestServer.Result(206, responseHeaders, new byte[]{7, 6, 5, 4});
            }
            return new DownloadTestServer.Result(200, responseHeaders, changedVersion);
        });
        File target = Files.createTempFile("mp4-validator", ".mp4").toFile();
        try {
            Files.write(target.toPath(), new byte[]{1, 2});
            Mp4Downloader.download(new OkHttpClient(), "http://127.0.0.1:" + server.port() + "/video.mp4",
                    Collections.<String, String>emptyMap(), target, "\"v1\"", new Mp4Downloader.Progress() {
                        @Override public boolean isCancelled() { return false; }
                        @Override public void onProgress(long downloaded, long total) { }
                        @Override public void onValidator(String validator) { }
                        @Override public void onCall(Call call) { }
                    });

            assertArrayEquals(changedVersion, Files.readAllBytes(target.toPath()));
            assertEquals(2, ranges.size());
            assertEquals("bytes=2-", ranges.get(0));
            assertNull(ranges.get(1));
            assertEquals("\"v1\"", ifRanges.get(0));
            assertNull(ifRanges.get(1));
        } finally { server.close(); target.delete(); }
    }

    @Test public void clearsRestartedPrefixWhenValidatorKeepsChanging() throws Exception {
        final int[] requestCount = {0};
        DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            int request = requestCount[0]++;
            java.util.Map<String, String> responseHeaders = new java.util.HashMap<>();
            if (request == 0) {
                responseHeaders.put("ETag", "\"v2\"");
                responseHeaders.put("Content-Range", "bytes 2-3/6");
                return new DownloadTestServer.Result(206, responseHeaders, new byte[]{3, 4});
            }
            if (request == 1) {
                responseHeaders.put("ETag", "\"v2\"");
                responseHeaders.put("Content-Range", "bytes 0-1/6");
                return new DownloadTestServer.Result(206, responseHeaders, new byte[]{9, 8});
            }
            responseHeaders.put("ETag", "\"v3\"");
            responseHeaders.put("Content-Range", "bytes 2-5/6");
            return new DownloadTestServer.Result(206, responseHeaders, new byte[]{7, 6, 5, 4});
        });
        File target = Files.createTempFile("mp4-changing-validator", ".mp4").toFile();
        try {
            Files.write(target.toPath(), new byte[]{1, 2});
            try {
                Mp4Downloader.download(new OkHttpClient(), "http://127.0.0.1:" + server.port() + "/video.mp4",
                        Collections.<String, String>emptyMap(), target, "\"v1\"", new Mp4Downloader.Progress() {
                            @Override public boolean isCancelled() { return false; }
                            @Override public void onProgress(long downloaded, long total) { }
                            @Override public void onValidator(String validator) { }
                            @Override public void onCall(Call call) { }
                        });
                throw new AssertionError("Expected changing validator to stop the download");
            } catch (java.io.IOException expected) {
                assertEquals("源站续传验证信息持续变化，已停止下载", expected.getMessage());
            }

            assertEquals(0, target.length());
            assertEquals(3, requestCount[0]);
        } finally { server.close(); target.delete(); }
    }
}
