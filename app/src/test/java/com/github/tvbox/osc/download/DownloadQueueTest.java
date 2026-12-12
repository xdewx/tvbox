package com.github.tvbox.osc.download;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class DownloadQueueTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private final DownloadRepository.Metadata metadata = new DownloadRepository.Metadata() {
        private String json = "[]";
        public String read() { return json; }
        public void write(String value, boolean durable) { json = value; }
    };
    private final LinkedBlockingQueue<Boolean> changes = new LinkedBlockingQueue<>();
    private final DownloadQueue.Listener listener = new DownloadQueue.Listener() {
        public void changed() { changes.add(true); }
        public void idle() { }
    };
    private DownloadQueue queue;
    private DownloadRepository repository;

    private void openQueue() {
        repository = new DownloadRepository(metadata, folder.getRoot());
        queue = new DownloadQueue(repository, listener);
    }

    @After public void closeQueue() { if (queue != null) queue.shutdown(); }

    private DownloadJob await(DownloadRequest request, DownloadStatus status) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (true) {
            DownloadJob job = repository.find(request.id);
            if (job != null && job.status == status) return job;
            if (changes.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) == null) {
                throw new AssertionError("Expected " + status + ", last observed " + (job == null ? "missing" : job.status));
            }
        }
    }

    @Test public void recoversBothOrphanedStatesAndResumesOncePerJob() throws Exception {
        byte[] clip = FixtureProgress.media("blue.mp4");
        AtomicInteger requests = new AtomicInteger();
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            requests.incrementAndGet();
            return DownloadTestServer.Result.body(clip);
        })) {
            DownloadRequest active = server.request("/active.mp4");
            DownloadRequest queued = server.request("/queued.mp4");
            DownloadRepository beforeExit = new DownloadRepository(metadata, folder.getRoot());
            DownloadJob old = new DownloadJob(active);
            old.transitionTo(DownloadStatus.DOWNLOADING);
            beforeExit.save(old);
            beforeExit.save(new DownloadJob(queued));
            openQueue();
            for (DownloadRequest request : new DownloadRequest[]{active, queued}) {
                assertEquals(DownloadStatus.PAUSED, repository.find(request.id).status);
                queue.resume(request.id);
                queue.resume(request.id);
                DownloadJob done = await(request, DownloadStatus.COMPLETED);
                assertArrayEquals(clip, Files.readAllBytes(new File(done.localResource).toPath()));
            }
            assertEquals(2, requests.get());
            assertEquals(DownloadStatus.COMPLETED, new DownloadRepository(metadata, folder.getRoot()).find(active.id).status);
        }
    }

    @Test public void pausesBlockedChildPlaylistAndIgnoresStalePauseAfterHandoff() throws Exception {
        verifyTargetedStop(false);
    }

    @Test public void cancelsBlockedSegmentAndIgnoresStaleCancelAfterHandoff() throws Exception {
        verifyTargetedStop(true);
    }

    private void verifyTargetedStop(boolean cancel) throws Exception {
        byte[] clip = FixtureProgress.media("red.mp4");
        CountDownLatch stalled = new CountDownLatch(1);
        CountDownLatch releaseStalled = new CountDownLatch(1);
        CountDownLatch nextStarted = new CountDownLatch(1);
        CountDownLatch releaseNext = new CountDownLatch(1);
        AtomicInteger removedRequests = new AtomicInteger();
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            if (path.equals("/playlist")) {
                String value = cancel ? "#EXTM3U\n#EXTINF:1,\nslow\n" : "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nslow\n";
                return DownloadTestServer.Result.body(value.getBytes(StandardCharsets.UTF_8));
            }
            if (path.equals("/slow")) {
                stalled.countDown();
                releaseStalled.await(8, TimeUnit.SECONDS);
            } else if (path.equals("/next.mp4")) {
                nextStarted.countDown();
                releaseNext.await(8, TimeUnit.SECONDS);
            } else removedRequests.incrementAndGet();
            return DownloadTestServer.Result.body(clip);
        })) {
            openQueue();
            DownloadRequest active = server.request("/playlist");
            DownloadRequest removed = server.request("/removed.mp4");
            DownloadRequest next = server.request("/next.mp4");
            queue.start(active);
            assertTrue(stalled.await(3, TimeUnit.SECONDS));
            queue.start(removed);
            queue.start(next);
            queue.stop(removed.id, true);
            queue.stop(next.id, false);
            assertEquals(DownloadStatus.PAUSED, repository.find(next.id).status);
            queue.resume(next.id);
            queue.stop(active.id, cancel);
            assertTrue("worker must hand off while server is still blocked", nextStarted.await(3, TimeUnit.SECONDS));
            DownloadStatus stopped = cancel ? DownloadStatus.CANCELLED : DownloadStatus.PAUSED;
            assertEquals(stopped, repository.find(active.id).status);
            queue.stop(active.id, cancel);
            queue.stop(removed.id, true);
            releaseNext.countDown();
            DownloadJob done = await(next, DownloadStatus.COMPLETED);
            assertArrayEquals(clip, Files.readAllBytes(new File(done.localResource).toPath()));
            assertEquals(stopped, repository.find(active.id).status);
            assertEquals(0, removedRequests.get());
            assertEquals(DownloadStatus.CANCELLED, repository.find(removed.id).status);
            if (cancel) assertFalse(new File(folder.getRoot(), active.id).exists());
        } finally {
            releaseStalled.countDown();
            releaseNext.countDown();
        }
    }

    @Test public void broadcastsPersistedProgressWhileHlsIsStillDownloading() throws Exception {
        CountDownLatch lastSegment = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        byte[] fragment = new byte[256 * 1024];
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            if (path.equals("/play")) return DownloadTestServer.Result.body(
                    "#EXTM3U\n#EXTINF:1,\nfirst\n#EXTINF:1,\nlast\n".getBytes(StandardCharsets.UTF_8));
            if (path.equals("/first")) Thread.sleep(600);
            else {
                lastSegment.countDown();
                release.await(5, TimeUnit.SECONDS);
            }
            return DownloadTestServer.Result.body(fragment);
        })) {
            openQueue();
            DownloadRequest request = server.request("/play");
            queue.start(request);
            assertTrue(lastSegment.await(3, TimeUnit.SECONDS));
            DownloadJob partial = repository.find(request.id);
            assertEquals(DownloadStatus.DOWNLOADING, partial.status);
            assertTrue(partial.bytesDownloaded > 0);
            assertEquals(-1, partial.getProgressPercent());
            // queued, downloading, initial size and one throttled mid-transfer update.
            assertTrue(changes.size() >= 4 && changes.size() < fragment.length / 32768);
            release.countDown();
            assertEquals(fragment.length * 2L, await(request, DownloadStatus.COMPLETED).bytesDownloaded);
        } finally { release.countDown(); }
    }

    @Test public void restartsHlsProgressAfterTwoPausesAndStoresFinalMediaSize() throws Exception {
        byte[] fragment = new byte[4096];
        CountDownLatch[] stalled = {new CountDownLatch(1), new CountDownLatch(1)};
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();
        byte[] playlist = ("#EXTM3U\n#EXTINF:1,\nfirst.ts\n#EXTINF:1,\nsecond.ts\n"
                + "#EXTINF:1,\nthird.ts\n#EXT-X-ENDLIST\n").getBytes(StandardCharsets.UTF_8);
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            if (path.equals("/play")) {
                attempts.incrementAndGet();
                return DownloadTestServer.Result.body(playlist);
            }
            int attempt = attempts.get();
            if ((attempt == 1 && path.equals("/second.ts")) || (attempt == 2 && path.equals("/third.ts"))) {
                stalled[attempt - 1].countDown();
                release.await(5, TimeUnit.SECONDS);
            }
            return DownloadTestServer.Result.body(fragment);
        })) {
            openQueue();
            DownloadRequest request = server.request("/play");
            queue.start(request);
            for (int pass = 0; pass < stalled.length; pass++) {
                assertTrue(stalled[pass].await(3, TimeUnit.SECONDS));
                queue.stop(request.id, false);
                DownloadJob paused = await(request, DownloadStatus.PAUSED);
                assertEquals((pass + 1) * (long) fragment.length, paused.bytesDownloaded);
                assertEquals(-1, paused.getProgressPercent());
                assertEquals(0, paused.mediaBytes);
                queue.resume(request.id);
            }
            DownloadJob done = await(request, DownloadStatus.COMPLETED);
            assertEquals(3, attempts.get());
            assertEquals(fragment.length * 3L, done.bytesDownloaded);
            assertEquals(fragment.length * 3L, done.mediaBytes);
            for (int index = 0; index < 3; index++) {
                File file = new File(new File(done.localResource).getParentFile(),
                        String.format(java.util.Locale.ROOT, "segment-%05d.ts", index));
                assertEquals(fragment.length, file.length());
            }
        } finally { release.countDown(); }
    }

    @Test public void publishesKnownMp4ProgressBeforeLastRangeCompletes() throws Exception {
        byte[] clip = FixtureProgress.media("blue.mp4");
        CountDownLatch lastRange = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (DownloadTestServer server = new DownloadTestServer((path, headers) -> {
            String range = headers.get("range");
            int offset = range == null ? 0 : Integer.parseInt(range.substring(6, range.length() - 1));
            if (offset == 512) Thread.sleep(600);
            if (offset == 1024) {
                lastRange.countDown();
                release.await(5, TimeUnit.SECONDS);
            }
            int end = offset >= 1024 ? clip.length : offset + 512;
            java.util.Map<String, String> reply = new java.util.HashMap<>();
            reply.put("ETag", "\"fixture\"");
            reply.put("Content-Range", "bytes " + offset + "-" + (end - 1) + "/" + clip.length);
            return new DownloadTestServer.Result(206, reply, java.util.Arrays.copyOfRange(clip, offset, end));
        })) {
            openQueue();
            DownloadRequest request = server.request("/clip.mp4");
            queue.start(request);
            assertTrue(lastRange.await(3, TimeUnit.SECONDS));
            DownloadJob partial = repository.find(request.id);
            assertEquals(DownloadStatus.DOWNLOADING, partial.status);
            assertEquals(1024, partial.bytesDownloaded);
            assertEquals(clip.length, partial.totalBytes);
            assertTrue(partial.getProgressPercent() > 0 && partial.getProgressPercent() < 100);
            assertTrue(changes.size() >= 4);
            release.countDown();
            DownloadJob done = await(request, DownloadStatus.COMPLETED);
            assertArrayEquals(clip, Files.readAllBytes(new File(done.localResource).toPath()));
        } finally { release.countDown(); }
    }
}
