package com.github.tvbox.osc.util.parser;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SuperParse {
    private static final Map<String, List<String>> webParsers = new ConcurrentHashMap<>();

    private final String sessionId = UUID.randomUUID().toString();
    private final JsonParallel jsonParallel = new JsonParallel();
    private final LinkedHashMap<String, String> jsonParsers = new LinkedHashMap<>();
    private boolean cancelled;

    public JSONObject prepare(LinkedHashMap<String, HashMap<String, String>> parsers, String flag, String url) {
        List<String> matching = new ArrayList<>();
        for (Map.Entry<String, HashMap<String, String>> parser : parsers.entrySet()) {
            HashMap<String, String> config = parser.getValue();
            if (config != null && ("0".equals(config.get("type")) || "1".equals(config.get("type")))
                    && matchesFlag(config.get("ext"), flag)) matching.add(parser.getKey());
        }

        List<String> web = new ArrayList<>();
        for (String name : matching.isEmpty() ? parsers.keySet() : matching) {
            HashMap<String, String> parser = parsers.get(name);
            if (parser == null || parser.get("url") == null) continue;
            if ("0".equals(parser.get("type"))) web.add(parser.get("url"));
            if ("1".equals(parser.get("type")) && parser.get("ext") != null) {
                jsonParsers.put(name, mixUrl(parser.get("url"), parser.get("ext")));
            }
        }

        synchronized (this) {
            if (web.isEmpty() || cancelled) return new JSONObject();
            try {
                JSONObject result = new JSONObject();
                result.put("url", "proxy://go=SuperParse&flag=" + sessionId + "&url=" + Base64.encodeToString(
                        url.getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP));
                result.put("parse", 1);
                result.put("ua", Utils.UaWinChrome);
                webParsers.put(sessionId, web);
                return result;
            } catch (JSONException ignored) {
                return new JSONObject();
            }
        }
    }

    private static boolean matchesFlag(String ext, String flag) {
        if (ext == null || ext.isEmpty()) return false;
        try {
            JSONArray flags = new JSONObject(ext).optJSONArray("flag");
            if (flags == null) return false;
            for (int index = 0; index < flags.length(); index++) {
                if (flag.equals(flags.optString(index))) return true;
            }
        } catch (JSONException ignored) {
            return false;
        }
        return false;
    }

    public JSONObject parseJson(String url) {
        return jsonParallel.parse(jsonParsers, url);
    }

    public synchronized void cancel() {
        cancelled = true;
        webParsers.remove(sessionId);
        jsonParallel.cancel();
    }

    private static String mixUrl(String url, String ext) {
        if (ext.trim().length() > 0) {
            int idx = url.indexOf("?");
            if (idx > 0) {
                return url.substring(0, idx + 1) + "cat_ext=" + Base64.encodeToString(ext.getBytes(), Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP) + "&" + url.substring(idx + 1);
            }
        }
        return url;
    }

    public static Object[] loadHtml(String flag, String url) {
        try {
            url = new String(Base64.decode(url, Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP), "UTF-8");
            String html = "\n" +
                    "<!doctype html>\n" +
                    "<html>\n" +
                    "<head>\n" +
                    "<title>解析</title>\n" +
                    "<meta http-equiv=\"Content-Type\" content=\"text/html; charset=utf-8\" />\n" +
                    "<meta http-equiv=\"X-UA-Compatible\" content=\"IE=EmulateIE10\" />\n" +
                    "<meta name=\"renderer\" content=\"webkit|ie-comp|ie-stand\">\n" +
                    "<meta name=\"viewport\" content=\"width=device-width\">\n" +
                    "</head>\n" +
                    "<body>\n" +
                    "<script>\n" +
                    "var apiArray=[#jxs#];\n" +
                    "var urlPs=\"#url#\";\n" +
                    "var iframeHtml=\"\";\n" +
                    "for(var i=0;i<apiArray.length;i++){\n" +
                    "var URL=apiArray[i]+urlPs;\n" +
                    "iframeHtml=iframeHtml+\"<iframe sandbox='allow-scripts allow-same-origin allow-forms' frameborder='0' allowfullscreen='true' webkitallowfullscreen='true' mozallowfullscreen='true' src=\"+URL+\"></iframe>\";\n" +
                    "}\n" +
                    "document.write(iframeHtml);\n" +
                    "</script>\n" +
                    "</body>\n" +
                    "</html>";

            StringBuilder jxs = new StringBuilder();
            List<String> jxUrls = flag == null ? null : webParsers.get(flag);
            if (jxUrls != null) {
                for (int i = 0; i < jxUrls.size(); i++) {
                    jxs.append("\"");
                    jxs.append(jxUrls.get(i));
                    jxs.append("\"");
                    if (i < jxUrls.size() - 1) {
                        jxs.append(",");
                    }
                }
            }
            html = html.replace("#url#", url).replace("#jxs#", jxs.toString());
            Object[] result = new Object[3];
            result[0] = 200;
            result[1] = "text/html; charset=\"UTF-8\"";
            ByteArrayInputStream baos = new ByteArrayInputStream(html.toString().getBytes("UTF-8"));
            result[2] = baos;
            return result;
        } catch (Throwable th) {
            th.printStackTrace();
        }
        return null;
    }
}
