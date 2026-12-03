package com.github.tvbox.osc.download;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import okhttp3.OkHttpClient;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class HlsPlaylistDownloaderTest {
    @Test public void downloadsSelectedMediaPlaylistWithRelativeSegmentsAndAesKey() throws Exception {
        byte[] transportStream = FixtureProgress.media("blue.ts");
        byte[] key = "FixtureKey123456".getBytes(StandardCharsets.US_ASCII);
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding");
        javax.crypto.spec.SecretKeySpec keySpec = new javax.crypto.spec.SecretKeySpec(key, "AES");
        javax.crypto.spec.IvParameterSpec iv = new javax.crypto.spec.IvParameterSpec(new byte[16]);
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, keySpec, iv);
        byte[] segment = cipher.doFinal(transportStream);
        Map<String, byte[]> responses = new HashMap<>();
        responses.put("/master.m3u8", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nmedia/low.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=900\nmedia/high.m3u8\n".getBytes(StandardCharsets.UTF_8));
        responses.put("/media/high.m3u8", "#EXTM3U\n#EXT-X-TARGETDURATION:8\n#EXT-X-KEY:METHOD=AES-128,URI=\"../keys/key.bin\"\n#EXTINF:8,\nsegments/one.ts\n#EXT-X-ENDLIST\n".getBytes(StandardCharsets.UTF_8));
        responses.put("/keys/key.bin", key);
        responses.put("/media/segments/one.ts", segment);
        DownloadTestServer server = new DownloadTestServer((path, headers) -> DownloadTestServer.Result.body(responses.get(path)));
        File directory = Files.createTempDirectory("hls-download-test").toFile();
        try {
            File playlist = download("http://127.0.0.1:" + server.port() + "/master.m3u8", Collections.<String, String>emptyMap(), directory);
            String local = new String(Files.readAllBytes(playlist.toPath()), StandardCharsets.UTF_8);
            assertTrue(local.contains("URI=\"hls-key-000.bin\""));
            assertTrue(local.contains("segment-00000.ts"));
            byte[] localKey = Files.readAllBytes(new File(directory, "hls-key-000.bin").toPath());
            byte[] localSegment = Files.readAllBytes(new File(directory, "segment-00000.ts").toPath());
            assertArrayEquals(key, localKey);
            assertArrayEquals(segment, localSegment);
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, new javax.crypto.spec.SecretKeySpec(localKey, "AES"), iv);
            assertArrayEquals(transportStream, cipher.doFinal(localSegment));
        } finally {
            server.close();
            delete(directory);
        }
    }

    @Test public void rejectsIndependentAudioDeclaredByMasterPlaylistBeforeChoosingVariant() throws Exception {
        Map<String, byte[]> responses = new HashMap<>();
        responses.put("/master.m3u8", ("#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"audio\",NAME=\"English\",URI=\"audio.m3u8\"\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=900,AUDIO=\"audio\"\nvideo.m3u8\n").getBytes(StandardCharsets.UTF_8));
        DownloadTestServer server = new DownloadTestServer((path, headers) -> DownloadTestServer.Result.body(responses.get(path)));
        File directory = Files.createTempDirectory("hls-audio-test").toFile();
        try {
            try {
                download("http://127.0.0.1:" + server.port() + "/master.m3u8", Collections.<String, String>emptyMap(), directory);
                fail("independent audio must be rejected before selecting a variant");
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("独立音轨"));
            }
            assertTrue("no variant request or output should be created", !new File(directory, "index.m3u8").exists());
        } finally { server.close(); delete(directory); }
    }

    @Test public void stripsPlaybackCredentialsFromCrossOriginPlaylistMapKeyAndSegment() throws Exception {
        final java.util.List<String> requested = new java.util.ArrayList<>();
        final java.util.List<String> leakedHeaders = new java.util.ArrayList<>();
        final java.util.concurrent.atomic.AtomicInteger mediaServerPort = new java.util.concurrent.atomic.AtomicInteger();
        final DownloadTestServer mediaServer = new DownloadTestServer((path, headers) -> {
            requested.add(path);
            if (headers.containsKey("referer")) leakedHeaders.add("referer");
            if (headers.containsKey("cookie")) leakedHeaders.add("cookie");
            if (headers.containsKey("authorization")) leakedHeaders.add("authorization");
            if ("/media.m3u8".equals(path)) return DownloadTestServer.Result.body(
                    ("#EXTM3U\n#EXT-X-MAP:URI=\"init\"\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:1,\nhttp://127.0.0.1:" + mediaServerPort.get() + "/segment.ts\n#EXT-X-ENDLIST\n").getBytes(StandardCharsets.UTF_8));
            return DownloadTestServer.Result.body(path.equals("/key") ? new byte[16] : new byte[]{1, 2, 3});
        });
        mediaServerPort.set(mediaServer.port());
        DownloadTestServer masterServer = new DownloadTestServer((path, headers) -> DownloadTestServer.Result.body(
                ("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nhttp://127.0.0.1:" + mediaServer.port() + "/media.m3u8\n").getBytes(StandardCharsets.UTF_8)));
        File directory = Files.createTempDirectory("hls-origin-test").toFile();
        Map<String, String> playbackHeaders = new HashMap<>();
        playbackHeaders.put("Referer", "https://fixture.invalid/player");
        playbackHeaders.put("Cookie", "fixture-sid=blue");
        playbackHeaders.put("Authorization", "Fixture test-only");
        try {
            download("http://127.0.0.1:" + masterServer.port() + "/master.m3u8", playbackHeaders, directory);
            assertEquals(java.util.Arrays.asList("/media.m3u8", "/init", "/key", "/segment.ts"), requested);
            assertTrue("playback credentials must not leave the trusted origin", leakedHeaders.isEmpty());
        } finally { masterServer.close(); mediaServer.close(); delete(directory); }
    }


    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void localizesBothMapsAndFragmentsOfExtensionlessPlaylistByteForByte() throws Exception {
        Map<String, byte[]> bodies = new HashMap<>();
        for (String color : new String[]{"blue", "red"}) {
            byte[] clip = FixtureProgress.media(color + ".mp4");
            java.nio.ByteBuffer boxes = java.nio.ByteBuffer.wrap(clip);
            int start = 0;
            while (boxes.getInt(start + 4) != 0x6d6f6f66) start += boxes.getInt(start); // moof
            bodies.put("/" + color + ".mp4", java.util.Arrays.copyOf(clip, start));
            bodies.put("/" + color + ".m4s", java.util.Arrays.copyOfRange(clip, start, clip.length));
        }
        String manifest = "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:1\n"
                + "#EXT-X-MAP:URI=\"blue.mp4\"\n#EXTINF:1,\nblue.m4s\n#EXT-X-DISCONTINUITY\n"
                + "#EXT-X-MAP:URI=\"red.mp4\"\n#EXTINF:1,\nred.m4s\n#EXT-X-ENDLIST\n";
        File directory = folder.newFolder();
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            if (path.equals("/play")) return new DownloadTestServer.Result(200,
                    Collections.singletonMap("Content-Type", "application/vnd.apple.mpegurl"), manifest.getBytes(StandardCharsets.UTF_8));
            return DownloadTestServer.Result.body(bodies.get(path));
        })) {
            File index = MediaDownloader.download(new OkHttpClient(), server.request("/play"), new File(directory, "video.mp4"), null, new FixtureProgress());
            int maps = 0;
            int segments = 0;
            for (String line : Files.readAllLines(index.toPath(), StandardCharsets.UTF_8)) {
                if (line.startsWith("#EXT-X-MAP:")) {
                    String name = line.split("\"")[1];
                    assertArrayEquals(bodies.get(maps++ == 0 ? "/blue.mp4" : "/red.mp4"), Files.readAllBytes(new File(directory, name).toPath()));
                } else if (!line.isEmpty() && !line.startsWith("#")) {
                    assertArrayEquals(bodies.get(segments++ == 0 ? "/blue.m4s" : "/red.m4s"), Files.readAllBytes(new File(directory, line).toPath()));
                }
            }
            assertEquals(2, maps);
            assertEquals(2, segments);
            assertFalse(new File(directory, "video.mp4").exists());
        }
    }

    @Test public void rejectsEmptyChildAndMissingOrEmptyMandatoryResources() throws Exception {
        for (String broken : new String[]{"empty-child", "no-segments", "empty-map", "204-segment", "empty-segment", "short-key"}) {
            File directory = folder.newFolder(broken);
            try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
                String text;
                if (path.equals("/master")) text = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000\nchild\n";
                else if (path.equals("/child")) {
                    if (broken.equals("empty-child")) text = "";
                    else if (broken.equals("no-segments")) text = "#EXTM3U\n#EXT-X-ENDLIST\n";
                    else text = "#EXTM3U\n" + (broken.equals("empty-map") ? "#EXT-X-MAP:URI=\"init\"\n" : "")
                            + (broken.equals("short-key") ? "#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n" : "")
                            + "#EXTINF:1,\nsegment\n#EXT-X-ENDLIST\n";
                } else {
                    if (path.equals("/key")) return DownloadTestServer.Result.body(new byte[1]);
                    return new DownloadTestServer.Result(broken.equals("204-segment") ? 204 : 200, Collections.emptyMap(), new byte[0]);
                }
                return DownloadTestServer.Result.body(text.getBytes(StandardCharsets.UTF_8));
            })) {
                assertThrows(broken, Exception.class, () -> MediaDownloader.download(new OkHttpClient(), server.request("/master"),
                        new File(directory, "video.mp4"), null, new FixtureProgress()));
                assertFalse(broken, new File(directory, "index.m3u8").exists());
            }
        }
    }

    private static File download(String url, Map<String, String> headers, File directory) throws Exception {
        DownloadRequest request = new DownloadRequest("", "", "fixture", url, headers);
        return MediaDownloader.download(new OkHttpClient(), request, new File(directory, "video.mp4"), null, new FixtureProgress());
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }
}
