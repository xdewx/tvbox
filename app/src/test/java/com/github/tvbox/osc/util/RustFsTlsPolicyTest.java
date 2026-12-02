package com.github.tvbox.osc.util;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RustFsTlsPolicyTest {
    @Test
    public void relaxedTlsRequiresExplicitOptInAndRustFsSourceFile() {
        String jsonUrl = "https://lgs-rustfs.self-hosted.top/tvbox/sources/tvbox-51cg.json";
        String jsUrl = "https://lgs-rustfs.self-hosted.top/tvbox/sources/51cg.js";

        assertFalse(RustFsTlsPolicy.allowsRelaxedTls(jsonUrl, false));
        assertTrue(RustFsTlsPolicy.allowsRelaxedTls(jsonUrl, true));
        assertTrue(RustFsTlsPolicy.allowsRelaxedTls(jsUrl, true));
        assertFalse(RustFsTlsPolicy.allowsRelaxedTls("https://example.com/tvbox/sources/a.js", true));
        assertFalse(RustFsTlsPolicy.allowsRelaxedTls("https://lgs-rustfs.self-hosted.top/tvbox/other/a.js", true));
        assertFalse(RustFsTlsPolicy.allowsRelaxedTls("https://lgs-rustfs.self-hosted.top/tvbox/sources/a.m3u8", true));
        assertFalse(RustFsTlsPolicy.allowsRelaxedTls("https://lgs-rustfs.self-hosted.top.evil.example/tvbox/sources/a.js", true));
        assertFalse(RustFsTlsPolicy.allowsRelaxedTls("https://lgs-rustfs.self-hosted.top:8443/tvbox/sources/a.js", true));
        assertFalse(RustFsTlsPolicy.allowsRelaxedTls("https://lgs-rustfs.self-hosted.top/tvbox/sources/../private.js", true));
        assertFalse(RustFsTlsPolicy.allowsRelaxedTls("http://lgs-rustfs.self-hosted.top/tvbox/sources/a.js", true));
    }
}
