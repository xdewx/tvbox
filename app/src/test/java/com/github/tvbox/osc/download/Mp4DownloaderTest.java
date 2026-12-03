package com.github.tvbox.osc.download;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;

import okhttp3.OkHttpClient;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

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
            MediaDownloader.download(new OkHttpClient(), server.request("/video.mp4"), target, "\"stable\"", new FixtureProgress());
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
            MediaDownloader.download(new OkHttpClient(), server.request("/video.mp4"), target, "\"v1\"", new FixtureProgress());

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
                MediaDownloader.download(new OkHttpClient(), server.request("/video.mp4"), target, "\"v1\"", new FixtureProgress());
                throw new AssertionError("Expected changing validator to stop the download");
            } catch (java.io.IOException expected) {
                assertEquals("源站续传验证信息持续变化，已停止下载", expected.getMessage());
            }

            assertEquals(0, target.length());
            assertEquals(3, requestCount[0]);
        } finally { server.close(); target.delete(); }
    }

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void retriesChangedVersionAfterFullResponseRunsOutOfSpace() throws Exception {
        byte[] old = FixtureProgress.media("blue.mp4");
        byte[] current = FixtureProgress.media("red.mp4");
        int cut = old.length / 2;
        File target = folder.newFile("video.mp4");
        Files.write(target.toPath(), Arrays.copyOf(old, cut));
        File noSpace = new File(target.getPath()) {
            @Override public File getParentFile() {
                return new File(folder.getRoot().getPath()) {
                    @Override public long getUsableSpace() { return 0; }
                };
            }
        };
        List<String> ifRanges = new ArrayList<>();
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            String ifRange = headers.get("if-range");
            ifRanges.add(ifRange);
            Map<String, String> reply = new HashMap<>();
            reply.put("ETag", "\"red\"");
            if ("\"red\"".equals(ifRange) && headers.containsKey("range")) {
                reply.put("Content-Range", "bytes " + cut + "-" + (current.length - 1) + "/" + current.length);
                return new DownloadTestServer.Result(206, reply, Arrays.copyOfRange(current, cut, current.length));
            }
            return new DownloadTestServer.Result(200, reply, current);
        })) {
            FixtureProgress progress = new FixtureProgress();
            DownloadRequest request = server.request("/clip.mp4");
            IOException full = assertThrows(IOException.class, () ->
                    MediaDownloader.download(new OkHttpClient(), request, noSpace, "\"blue\"", progress));
            assertEquals("设备可用空间不足", full.getMessage());
            MediaDownloader.download(new OkHttpClient(), request, target, progress.validator, progress);
            assertArrayEquals(current, Files.readAllBytes(target.toPath()));
            assertEquals(Arrays.asList("\"blue\"", null), ifRanges);
        }
    }

    @Test public void validatesChunked206AgainstContentRangeAndActualBytes() throws Exception {
        byte[] clip = FixtureProgress.media("blue.mp4");
        int cut = 1024;
        byte[] tail = Arrays.copyOfRange(clip, cut, clip.length);
        File target = folder.newFile("clip.mp4");
        Map<String, String> headers = new HashMap<>();
        headers.put("Transfer-Encoding", "chunked");
        headers.put("ETag", "\"chunked\"");
        headers.put("Content-Range", "bytes " + cut + "-" + (clip.length - 1) + "/" + clip.length);
        try (DownloadTestServer server = new DownloadTestServer((path, request) -> {
            if (!("bytes=" + cut + "-").equals(request.get("range"))) return new DownloadTestServer.Result(400, Collections.emptyMap(), new byte[0]);
            return new DownloadTestServer.Result(206, headers, path.startsWith("/short")
                    ? Arrays.copyOf(tail, tail.length - 1) : tail);
        })) {
            Files.write(target.toPath(), Arrays.copyOf(clip, cut));
            assertThrows(IOException.class, () -> MediaDownloader.download(new OkHttpClient(), server.request("/short.mp4"),
                    target, "\"chunked\"", new FixtureProgress()));
            Files.write(target.toPath(), Arrays.copyOf(clip, cut));
            MediaDownloader.download(new OkHttpClient(), server.request("/clip.mp4"), target, "\"chunked\"", new FixtureProgress());
            assertArrayEquals(clip, Files.readAllBytes(target.toPath()));
        }
    }
}
