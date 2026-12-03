package com.github.tvbox.osc.download;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import okhttp3.HttpUrl;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Executes download requests while keeping playback credentials on their original origin. */
final class DownloadHttp {
    private static final int MAX_REDIRECTS = 10;
    private static final Set<String> SAFE_CROSS_ORIGIN_HEADERS = new HashSet<>(Arrays.asList(
            "accept", "accept-language", "user-agent", "range", "if-range"));

    private DownloadHttp() { }

    interface CallObserver { void onCall(Call call); }

    static Response execute(OkHttpClient client, String url, String trustedUrl,
                            Map<String, String> playbackHeaders, Map<String, String> requestHeaders) throws IOException {
        return execute(client, url, trustedUrl, playbackHeaders, requestHeaders, null);
    }

    static Response execute(OkHttpClient client, String url, String trustedUrl,
                            Map<String, String> playbackHeaders, Map<String, String> requestHeaders,
                            CallObserver observer) throws IOException {
        HttpUrl trusted = trustedUrl == null ? null : HttpUrl.parse(trustedUrl);
        HttpUrl current = HttpUrl.parse(url);
        if (current == null) throw new IOException("下载地址无效");
        OkHttpClient noRedirect = client.newBuilder().followRedirects(false).followSslRedirects(false).build();
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            Request.Builder builder = new Request.Builder().url(current).get();
            applyHeaders(builder, playbackHeaders, trusted, current);
            // A playback engine can request just a probe or an encoded response.
            builder.removeHeader("Range").removeHeader("If-Range").header("Accept-Encoding", "identity");
            applyHeaders(builder, requestHeaders, trusted, current);
            Call call = noRedirect.newCall(builder.build());
            if (observer != null) observer.onCall(call);
            Response response;
            try { response = call.execute(); }
            catch (IOException error) { if (observer != null) observer.onCall(null); throw error; }
            if (!isRedirect(response.code())) return response;
            String location = response.header("Location");
            response.close();
            if (location == null || redirects == MAX_REDIRECTS) throw new IOException("下载重定向无效或过多");
            HttpUrl redirected = current.resolve(location);
            if (redirected == null || !("http".equals(redirected.scheme()) || "https".equals(redirected.scheme()))) {
                throw new IOException("下载重定向目标无效");
            }
            current = redirected;
        }
        throw new IOException("下载重定向无效或过多");
    }

    private static void applyHeaders(Request.Builder builder, Map<String, String> headers, HttpUrl trusted, HttpUrl target) {
        if (headers == null) return;
        boolean sameOrigin = trusted != null && sameOrigin(trusted, target);
        for (Map.Entry<String, String> header : headers.entrySet()) {
            String name = header.getKey();
            if (name == null || header.getValue() == null) continue;
            String normalized = name.toLowerCase(java.util.Locale.US);
            if (sameOrigin || SAFE_CROSS_ORIGIN_HEADERS.contains(normalized)) builder.header(name, header.getValue());
        }
    }

    private static boolean sameOrigin(HttpUrl left, HttpUrl right) {
        return left.scheme().equalsIgnoreCase(right.scheme()) && left.host().equalsIgnoreCase(right.host())
                && left.port() == right.port();
    }

    private static boolean isRedirect(int code) {
        return code == 300 || code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }
}
