package com.github.tvbox.osc.download;

import org.junit.Test;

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
}
