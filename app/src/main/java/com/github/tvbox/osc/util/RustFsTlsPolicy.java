package com.github.tvbox.osc.util;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/** Limits optional certificate relaxation to public RustFS source definitions. */
public final class RustFsTlsPolicy {
    public static final String HOST = "lgs-rustfs.self-hosted.top";
    private static final Pattern SOURCE_PATH = Pattern.compile("^/tvbox/sources/[A-Za-z0-9._/-]+$");

    private RustFsTlsPolicy() {
    }

    public static boolean allowsRelaxedTls(String url, boolean enabled) {
        if (!enabled || url == null) return false;
        try {
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || !HOST.equalsIgnoreCase(uri.getHost())
                    || (uri.getPort() != -1 && uri.getPort() != 443)
                    || uri.getUserInfo() != null
                    || uri.getFragment() != null) return false;

            String path = uri.getRawPath();
            if (path == null || !SOURCE_PATH.matcher(path).matches()
                    || path.contains("/../") || path.endsWith("/..")
                    || path.contains("/./") || path.endsWith("/.")) return false;
            String lowerPath = path.toLowerCase(Locale.ROOT);
            return lowerPath.endsWith(".json") || lowerPath.endsWith(".js");
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}
