package com.github.tvbox.osc.util.parser;
import android.util.Base64;
import com.github.catvod.crawler.SpiderDebug;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;

import okhttp3.Call;
import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 并发解析，直到获得第一个结果
 */
public class JsonParallel {

    private final OkHttpClient client = new OkHttpClient();
    private final Set<Call> calls = new HashSet<>();
    private boolean cancelled;

    JSONObject parse(LinkedHashMap<String, String> parsers, String url) {
        if (parsers.isEmpty()) return new JSONObject();
        ExecutorService workers = Executors.newFixedThreadPool(Math.min(5, parsers.size()));
        CompletionService<JSONObject> results = new ExecutorCompletionService<>(workers);
        try {
            for (Map.Entry<String, String> parser : parsers.entrySet()) {
                results.submit(() -> parseOne(parser.getKey(), parser.getValue(), url));
            }
            for (int index = 0; index < parsers.size(); index++) {
                JSONObject result = results.take().get();
                if (result != null) return result;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException failed) {
            SpiderDebug.log(failed);
        } finally {
            cancel();
            workers.shutdownNow();
        }
        return new JSONObject();
    }

    private JSONObject parseOne(String parserName, String parserUrl, String videoUrl) {
        try {
            HashMap<String, String> headers = getReqHeader(parserUrl);
            Request request = new Request.Builder()
                    .url(headers.remove("url") + videoUrl)
                    .headers(Headers.of(headers))
                    .build();
            Call call = client.newCall(request);
            synchronized (this) {
                if (cancelled) return null;
                calls.add(call);
            }
            try (Response response = call.execute()) {
                if (!response.isSuccessful() || response.body() == null) return null;
                JSONObject result = Utils.jsonParse(videoUrl, response.body().string());
                if (result != null) result.put("jxFrom", parserName);
                return result;
            } finally {
                synchronized (this) {
                    calls.remove(call);
                }
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    synchronized void cancel() {
        cancelled = true;
        for (Call call : calls) call.cancel();
    }

    public static HashMap<String, String> getReqHeader(String url) {
        HashMap<String, String> reqHeaders = new HashMap<>();
        reqHeaders.put("url", url);
        if (url.contains("cat_ext")) {
            try {
                int start = url.indexOf("cat_ext=");
                int end = url.indexOf("&", start);
                String ext = url.substring(start + 8, end);
                ext = new String(Base64.decode(ext, Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP));
                String newUrl = url.substring(0, start) + url.substring(end + 1);
                JSONObject jsonObject = new JSONObject(ext);
                if (jsonObject.has("header")) {
                    JSONObject headerJson = jsonObject.optJSONObject("header");
                    Iterator<String> keys = headerJson.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        reqHeaders.put(key, headerJson.optString(key, ""));
                    }
                }
                reqHeaders.put("url", newUrl);
            } catch (Throwable th) {

            }
        }
        return reqHeaders;
    }
}
