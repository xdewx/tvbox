package com.github.tvbox.osc.download;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.File;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;
import okhttp3.Response;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class DownloadHttpTest {
    @Test public void stripsPlaybackCredentialsOnCrossOriginRedirectButKeepsExplicitSafeHeaders() throws Exception {
        final AtomicReference<String> cookie = new AtomicReference<>();
        final AtomicReference<String> authorization = new AtomicReference<>();
        final AtomicReference<String> userAgent = new AtomicReference<>();
        final DownloadTestServer destination = new DownloadTestServer((path, headers) -> {
            cookie.set(headers.get("cookie"));
            authorization.set(headers.get("authorization"));
            userAgent.set(headers.get("user-agent"));
            return DownloadTestServer.Result.body(new byte[]{7});
        });
        DownloadTestServer source = new DownloadTestServer((path, headers) -> {
            Map<String, String> responseHeaders = new HashMap<>();
            responseHeaders.put("Location", "http://127.0.0.1:" + destination.port() + "/media");
            return new DownloadTestServer.Result(302, responseHeaders, new byte[0]);
        });
        Map<String, String> headers = new HashMap<>();
        headers.put("Cookie", "session=private");
        headers.put("Authorization", "Bearer private");
        headers.put("User-Agent", "TVBox-test");
        String url = "http://127.0.0.1:" + source.port() + "/redirect";
        try {
            Response response = DownloadHttp.execute(new OkHttpClient(), url, url, headers, Collections.<String, String>emptyMap());
            response.close();
            assertNull(cookie.get());
            assertNull(authorization.get());
            assertEquals("TVBox-test", userAgent.get());
        } finally { source.close(); destination.close(); }
    }
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void firstMediaRequestUsesCapturedHeadersOnlyAtTheirRecordedOrigin() throws Exception {
        AtomicReference<Map<String, String>> received = new AtomicReference<>();
        byte[] clip = FixtureProgress.media("red.mp4");
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            received.set(headers);
            return DownloadTestServer.Result.body(clip);
        })) {
            String url = "http://localhost:" + server.port() + "/clip.mp4";
            Map<String, String> headers = new HashMap<>();
            headers.put("Cookie", "fixture-media=blue");
            headers.put("Referer", "https://fixture.invalid/player");
            headers.put("User-Agent", "FixturePlayer");
            DownloadRequest media = DownloadRequest.fromPlayback("", "", "clip", url, headers, url);
            headers.put("Cookie", "fixture-page=red");
            DownloadRequest forwarded = DownloadRequest.fromPlayback("", "", "clip", url, headers, "https://fixture.invalid/parse");
            File target = folder.newFile();
            MediaDownloader.download(new OkHttpClient(), media.newJobRequest(), target, null, new FixtureProgress());
            assertEquals("fixture-media=blue", received.get().get("cookie"));
            assertEquals("https://fixture.invalid/player", received.get().get("referer"));
            com.google.gson.Gson gson = new com.google.gson.Gson();
            com.google.gson.JsonObject legacy = gson.toJsonTree(media).getAsJsonObject();
            legacy.remove("headerOrigin");
            for (DownloadRequest request : new DownloadRequest[]{forwarded, gson.fromJson(legacy, DownloadRequest.class)}) {
                MediaDownloader.download(new OkHttpClient(), request, target, null, new FixtureProgress());
                assertNull(received.get().get("range"));
                assertNull(received.get().get("cookie"));
                assertNull(received.get().get("referer"));
                assertEquals("FixturePlayer", received.get().get("user-agent"));
            }
        }
    }

    @Test public void playbackEntryDeclinesUnsupportedAddressesBeforeStartingService() {
        for (String url : new String[]{null, "data:application/dash+xml;base64,ZmFrZQ==", "file:///sample.mp4",
                "rtsp://fixture.invalid/clip", "http://127.0.0.1/proxy", "https://fixture.invalid/clip.mpd"}) {
            assertNull(DownloadRequest.fromPlayback("", "", "clip", url, null, url));
        }
    }
}
