package com.github.tvbox.osc.download;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import okhttp3.OkHttpClient;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class HlsPlaylistDownloaderTest {
    @Test public void downloadsSelectedMediaPlaylistWithRelativeSegmentsAndAesKey() throws Exception {
        final byte[] segment = new byte[]{1, 2, 3, 4};
        final byte[] key = new byte[16];
        Map<String, byte[]> responses = new HashMap<>();
        responses.put("/master.m3u8", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nmedia/low.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=900\nmedia/high.m3u8\n".getBytes(StandardCharsets.UTF_8));
        responses.put("/media/high.m3u8", "#EXTM3U\n#EXT-X-TARGETDURATION:8\n#EXT-X-KEY:METHOD=AES-128,URI=\"../keys/key.bin\"\n#EXTINF:8,\nsegments/one.ts\n#EXT-X-ENDLIST\n".getBytes(StandardCharsets.UTF_8));
        responses.put("/keys/key.bin", key);
        responses.put("/media/segments/one.ts", segment);
        FixtureServer server = new FixtureServer(responses);
        File directory = Files.createTempDirectory("hls-download-test").toFile();
        try {
            HlsPlaylistDownloader downloader = new HlsPlaylistDownloader(new OkHttpClient(), new HlsPlaylistDownloader.Progress() {
                @Override public void onBytes(long bytes) { }
                @Override public boolean isCancelled() { return false; }
            });
            File playlist = downloader.download("http://127.0.0.1:" + server.port() + "/master.m3u8", Collections.<String, String>emptyMap(), directory);
            String local = new String(Files.readAllBytes(playlist.toPath()), StandardCharsets.UTF_8);
            assertTrue(local.contains("URI=\"hls-key-000.bin\""));
            assertTrue(local.contains("segment-00000.ts"));
            assertEquals(16, new File(directory, "hls-key-000.bin").length());
            assertEquals(4, new File(directory, "segment-00000.ts").length());
        } finally {
            server.close();
            delete(directory);
        }
    }

    @Test public void rejectsIndependentAudioDeclaredByMasterPlaylistBeforeChoosingVariant() throws Exception {
        Map<String, byte[]> responses = new HashMap<>();
        responses.put("/master.m3u8", ("#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"audio\",NAME=\"English\",URI=\"audio.m3u8\"\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=900,AUDIO=\"audio\"\nvideo.m3u8\n").getBytes(StandardCharsets.UTF_8));
        FixtureServer server = new FixtureServer(responses);
        File directory = Files.createTempDirectory("hls-audio-test").toFile();
        try {
            HlsPlaylistDownloader downloader = new HlsPlaylistDownloader(new OkHttpClient(), new HlsPlaylistDownloader.Progress() {
                @Override public void onBytes(long bytes) { }
                @Override public boolean isCancelled() { return false; }
            });
            try {
                downloader.download("http://127.0.0.1:" + server.port() + "/master.m3u8", Collections.<String, String>emptyMap(), directory);
                fail("independent audio must be rejected before selecting a variant");
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("独立音轨"));
            }
            assertTrue("no variant request or output should be created", !new File(directory, "index.m3u8").exists());
        } finally { server.close(); delete(directory); }
    }

    @Test public void stripsPlaybackCredentialsFromCrossOriginVariantAndSegmentRequests() throws Exception {
        final java.util.List<String> leakedHeaders = new java.util.ArrayList<>();
        final java.util.concurrent.atomic.AtomicInteger mediaServerPort = new java.util.concurrent.atomic.AtomicInteger();
        final DownloadTestServer mediaServer = new DownloadTestServer((path, headers) -> {
            if (headers.containsKey("cookie")) leakedHeaders.add("cookie");
            if (headers.containsKey("authorization")) leakedHeaders.add("authorization");
            if ("/media.m3u8".equals(path)) return DownloadTestServer.Result.body(
                    ("#EXTM3U\n#EXTINF:1,\nhttp://127.0.0.1:" + mediaServerPort.get() + "/segment.ts\n#EXT-X-ENDLIST\n").getBytes(StandardCharsets.UTF_8));
            return DownloadTestServer.Result.body(new byte[]{1, 2, 3});
        });
        mediaServerPort.set(mediaServer.port());
        DownloadTestServer masterServer = new DownloadTestServer((path, headers) -> DownloadTestServer.Result.body(
                ("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nhttp://127.0.0.1:" + mediaServer.port() + "/media.m3u8\n").getBytes(StandardCharsets.UTF_8)));
        File directory = Files.createTempDirectory("hls-origin-test").toFile();
        Map<String, String> playbackHeaders = new HashMap<>();
        playbackHeaders.put("Cookie", "session=private");
        playbackHeaders.put("Authorization", "Bearer private");
        try {
            HlsPlaylistDownloader downloader = new HlsPlaylistDownloader(new OkHttpClient(), new HlsPlaylistDownloader.Progress() {
                @Override public void onBytes(long bytes) { }
                @Override public boolean isCancelled() { return false; }
            });
            downloader.download("http://127.0.0.1:" + masterServer.port() + "/master.m3u8", playbackHeaders, directory);
            assertTrue("cross-origin variant and segment requests must both be made", new File(directory, "segment-00000.ts").exists());
            assertTrue("playback credentials must not leave the trusted origin", leakedHeaders.isEmpty());
        } finally { masterServer.close(); mediaServer.close(); delete(directory); }
    }


    private static final class FixtureServer implements Closeable {
        private final ServerSocket socket;
        private final Map<String, byte[]> responses;
        private volatile boolean running = true;
        FixtureServer(Map<String, byte[]> responses) throws Exception {
            this.responses = responses;
            socket = new ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"));
            Thread worker = new Thread(new Runnable() {
                @Override public void run() {
                    while (running) {
                        try {
                            Socket client = socket.accept();
                            BufferedReader input = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
                            String first = input.readLine();
                            String line;
                            while ((line = input.readLine()) != null && !line.isEmpty()) { }
                            String path = first == null ? "" : first.split(" ")[1];
                            byte[] body = FixtureServer.this.responses.get(path);
                            if (body == null) body = new byte[0];
                            OutputStream output = client.getOutputStream();
                            output.write(("HTTP/1.1 200 OK\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            output.write(body); output.flush(); client.close();
                        } catch (Exception ignored) { if (running) throw new RuntimeException(ignored); }
                    }
                }
            });
            worker.setDaemon(true); worker.start();
        }
        int port() { return socket.getLocalPort(); }
        @Override public void close() throws java.io.IOException { running = false; socket.close(); }
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }
}
