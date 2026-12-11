package com.github.tvbox.osc.download;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class LegacyDownloadTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private final Gson gson = new Gson();
    private final JsonArray records = new JsonArray();
    private final List<Long> savedBytes = new ArrayList<>();
    private final List<Map<String, String>> requests = Collections.synchronizedList(new ArrayList<>());
    private final LinkedBlockingQueue<Boolean> changes = new LinkedBlockingQueue<>();
    private String json;
    private final DownloadRepository.Metadata metadata = new DownloadRepository.Metadata() {
        public String read() { return json; }
        public void write(String value, boolean durable) {
            json = value;
            JsonArray jobs = gson.fromJson(value, JsonArray.class);
            savedBytes.add(jobs.get(0).getAsJsonObject().get("bytesDownloaded").getAsLong());
        }
    };
    private DownloadRepository repository;
    private DownloadQueue queue;

    // Serialized by Gson using DownloadJob and DownloadRequest compiled from 4f59f1a9.
    // Relocate only the fixture host and private media directory to this test's machine.
    private DownloadJob load(String name, DownloadTestServer server) throws Exception {
        try (InputStreamReader reader = new InputStreamReader(getClass().getResourceAsStream("/download/legacy-jobs.json"),
                StandardCharsets.UTF_8)) {
            for (JsonElement item : gson.fromJson(reader, JsonArray.class)) {
                JsonObject record = item.getAsJsonObject();
                JsonObject request = record.getAsJsonObject("request");
                if (!name.equals(request.get("mediaId").getAsString())) continue;
                assertFalse(request.has("headerOrigin"));
                request.addProperty("url", server.request("/" + name).url);
                File dir = files.newFolder(request.get("id").getAsString());
                if (record.has("localResource")) {
                    String basename = new File(record.get("localResource").getAsString()).getName();
                    record.addProperty("localResource", new File(dir, basename).getAbsolutePath());
                }
                records.add(record);
                json = gson.toJson(records);
                return gson.fromJson(record, DownloadJob.class);
            }
        }
        throw new AssertionError("Missing legacy fixture " + name);
    }

    private void restart() {
        if (queue != null) queue.shutdown();
        repository = new DownloadRepository(metadata, files.getRoot());
        queue = new DownloadQueue(repository, new DownloadQueue.Listener() {
            public void changed() { changes.add(true); }
            public void idle() { }
        });
    }

    @After public void close() { if (queue != null) queue.shutdown(); }

    private DownloadJob await(String id, DownloadStatus wanted) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (true) {
            DownloadJob job = repository.find(id);
            if (job.status == wanted) return job;
            if (changes.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) == null) {
                throw new AssertionError(job.status + " (expected " + wanted + ")");
            }
        }
    }

    private void checkHeaders() {
        assertFalse(requests.isEmpty());
        for (Map<String, String> headers : requests) {
            assertNull(headers.get("cookie"));
            assertNull(headers.get("referer"));
            assertEquals("LegacyFixture", headers.get("user-agent"));
        }
    }

    @Test public void migratedMp4ReusesOnlyTheNewPrefixAcrossAnotherInterruption() throws Exception {
        byte[] media = FixtureProgress.media("red.mp4");
        int cut = 1024;
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            requests.add(headers);
            int number = calls.incrementAndGet();
            if (number == 2) {
                blocked.countDown();
                release.await(8, TimeUnit.SECONDS);
            }
            // An erroneous full retry gets a valid full response, so also assert the wire ranges.
            if (number > 1 && !headers.containsKey("range")) return DownloadTestServer.Result.body(media);
            int start = number == 1 ? 0 : cut;
            int end = number == 1 ? cut : media.length;
            Map<String, String> response = new HashMap<>();
            response.put("ETag", "\"fixture-red\"");
            response.put("Content-Range", "bytes " + start + "-" + (end - 1) + "/" + media.length);
            return new DownloadTestServer.Result(206, response, Arrays.copyOfRange(media, start, end));
        })) {
            DownloadJob old = load("partial.mp4", server);
            String id = old.request.id;
            File video = new File(new File(files.getRoot(), id), "video.mp4");
            Files.write(video.toPath(), new byte[4096]);
            restart();
            queue.resume(id);
            assertTrue(blocked.await(4, TimeUnit.SECONDS));
            queue.stop(id, false);
            DownloadJob paused = await(id, DownloadStatus.PAUSED);
            assertEquals(cut, paused.bytesDownloaded);
            assertEquals("\"fixture-red\"", paused.validator);
            assertArrayEquals(Arrays.copyOf(media, cut), Files.readAllBytes(video.toPath()));
            restart();
            queue.resume(id);
            DownloadJob completed = await(id, DownloadStatus.COMPLETED);
            assertNull(completed.request.headerOrigin);
            assertArrayEquals(media, Files.readAllBytes(video.toPath()));
            assertEquals(3, calls.get());
            assertNull(requests.get(0).get("range"));
            assertNull(requests.get(0).get("if-range"));
            for (int i = 1; i < 3; i++) {
                assertEquals("bytes=1024-", requests.get(i).get("range"));
                assertEquals("\"fixture-red\"", requests.get(i).get("if-range"));
            }
            checkHeaders();
        } finally { release.countDown(); }
    }

    @Test public void firstHlsRetryAdds6976ToPersisted4096() throws Exception {
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            requests.add(headers);
            return DownloadTestServer.Result.body(path.endsWith(".m3u8") ? playlist("clip.ts") : new byte[6976]);
        })) {
            String id = load("partial.m3u8", server).request.id;
            restart();
            queue.resume(id);
            DownloadJob done = await(id, DownloadStatus.COMPLETED);
            assertEquals(11072, done.bytesDownloaded);
            assertEquals(6976, done.mediaBytes);
            assertEquals(4096L, savedBytes.get(0).longValue());
            assertFalse(savedBytes.contains(0L));
            checkHeaders();
        }
    }

    @Test public void pausedLegacyPlaylistRetainsItsReceivedBytes() throws Exception {
        verifyHlsRetry(true);
    }

    @Test public void failedPlaylistCountsRepeatedSegmentBytesAfterRestart() throws Exception {
        verifyHlsRetry(false);
    }

    private void verifyHlsRetry(boolean pause) throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            requests.add(headers);
            if (path.endsWith(".m3u8")) {
                attempts.incrementAndGet();
                return DownloadTestServer.Result.body(playlist("one.ts", "two.ts"));
            }
            if (attempts.get() == 1 && pause && path.equals("/two.ts")) {
                blocked.countDown();
                release.await(8, TimeUnit.SECONDS);
            }
            if (attempts.get() == 1 && !pause && path.equals("/two.ts")) {
                return new DownloadTestServer.Result(503, Collections.emptyMap(), new byte[0]);
            }
            return DownloadTestServer.Result.body(new byte[path.equals("/one.ts") ? 3072 : 3904]);
        })) {
            String id = load(pause ? "partial.m3u8" : "failed.m3u8", server).request.id;
            restart();
            queue.resume(id);
            if (pause) {
                assertTrue(blocked.await(4, TimeUnit.SECONDS));
                queue.stop(id, false);
            }
            long beforeRetry = 4096 + 3072;
            DownloadJob stopped = await(id, pause ? DownloadStatus.PAUSED : DownloadStatus.FAILED);
            assertEquals(beforeRetry, stopped.bytesDownloaded);
            restart();
            queue.resume(id);
            DownloadJob done = await(id, DownloadStatus.COMPLETED);
            assertEquals(beforeRetry + 6976, done.bytesDownloaded);
            assertEquals(-1, done.getProgressPercent());
            long last = 4096;
            for (long saved : savedBytes) {
                assertTrue(saved + " after " + last, saved >= last);
                last = saved;
            }
            checkHeaders();
        } finally { release.countDown(); }
    }

    private static byte[] playlist(String... segments) {
        StringBuilder result = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:1\n");
        for (String segment : segments) result.append("#EXTINF:1,\n").append(segment).append('\n');
        return result.append("#EXT-X-ENDLIST\n").toString().getBytes(StandardCharsets.UTF_8);
    }

    @Test public void repairsOnlyConfirmedBrokenCompletionsOnManualRetry() throws Exception {
        byte[] ts = FixtureProgress.media("blue.ts");
        byte[] mp4 = FixtureProgress.media("blue.mp4");
        byte[] index = playlist("segment-00000.ts");
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            requests.add(headers);
            return DownloadTestServer.Result.body(path.endsWith(".ts") ? ts : index);
        })) {
            DownloadJob validMp4 = load("valid.mp4", server);
            DownloadJob validHls = load("valid.m3u8", server);
            DownloadJob mislabeled = load("disguised", server);
            DownloadJob empty = load("empty.m3u8", server);
            Files.write(new File(validMp4.localResource).toPath(), mp4);
            File validIndex = new File(validHls.localResource);
            Files.write(validIndex.toPath(), index);
            Files.write(new File(validIndex.getParentFile(), "segment-00000.ts").toPath(), ts);
            Files.write(new File(mislabeled.localResource).toPath(), index);
            Files.write(new File(empty.localResource).toPath(), playlist());
            restart();
            for (DownloadJob valid : Arrays.asList(validMp4, validHls)) {
                DownloadJob saved = repository.find(valid.request.id);
                assertEquals(valid.localResource, saved.toOfflineMedia().localResource);
                queue.resume(valid.request.id);
            }
            for (DownloadJob broken : Arrays.asList(empty, mislabeled)) {
                DownloadJob saved = repository.find(broken.request.id);
                assertEquals(DownloadStatus.NEEDS_REDOWNLOAD, saved.status);
                assertNull(saved.toOfflineMedia());
            }
            assertTrue(requests.isEmpty());
            restart();
            for (DownloadJob broken : Arrays.asList(empty, mislabeled)) {
                queue.resume(broken.request.id);
                queue.resume(broken.request.id);
                File repaired = new File(await(broken.request.id, DownloadStatus.COMPLETED).toOfflineMedia().localResource);
                assertEquals("index.m3u8", repaired.getName());
                assertArrayEquals(ts, Files.readAllBytes(new File(repaired.getParentFile(), "segment-00000.ts").toPath()));
            }
            assertEquals(4, requests.size());
            assertArrayEquals(mp4, Files.readAllBytes(new File(validMp4.localResource).toPath()));
            assertArrayEquals(index, Files.readAllBytes(validIndex.toPath()));
            checkHeaders();
        }
    }
}
