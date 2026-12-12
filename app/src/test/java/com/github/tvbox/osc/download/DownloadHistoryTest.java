package com.github.tvbox.osc.download;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;

import static com.github.tvbox.osc.download.DownloadRepository.Removal.RECORD_AND_FILES;
import static com.github.tvbox.osc.download.DownloadRepository.Removal.RECORD_ONLY;
import static com.github.tvbox.osc.download.DownloadRepository.RemovalResult.ACTIVE;
import static com.github.tvbox.osc.download.DownloadRepository.RemovalResult.FILE_DELETE_FAILED;
import static com.github.tvbox.osc.download.DownloadRepository.RemovalResult.REMOVED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DownloadHistoryTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private String json = "[]";
    private final DownloadRepository.Metadata metadata = new DownloadRepository.Metadata() {
        @Override public String read() { return json; }
        @Override public void write(String value, boolean durable) { json = value; }
    };

    @Test public void recordOnlyKeepsTheDownloadedFile() throws Exception {
        DownloadRepository repository = new DownloadRepository(metadata, files.getRoot());
        DownloadJob job = completed(repository, "video.mp4");
        assertEquals(REMOVED, repository.remove(job.request.id, RECORD_ONLY));
        assertNull(new DownloadRepository(metadata, files.getRoot()).find(job.request.id));
        assertTrue(new File(job.localResource).isFile());
    }

    @Test public void deletingHlsFilesDoesNotTouchOtherDownloads() throws Exception {
        DownloadRepository repository = new DownloadRepository(metadata, files.getRoot());
        DownloadJob hls = completed(repository, "index.m3u8");
        File hlsDirectory = new File(hls.localResource).getParentFile();
        assertTrue(new File(hlsDirectory, "segment-00000.ts").createNewFile());
        assertTrue(new File(hlsDirectory, "hls-key-001.bin").createNewFile());
        DownloadJob mp4 = completed(repository, "video.mp4");

        assertEquals(REMOVED, repository.remove(hls.request.id, RECORD_AND_FILES));
        assertFalse(hlsDirectory.exists());
        assertNull(repository.find(hls.request.id));
        assertTrue(new File(mp4.localResource).exists());
        assertNotNull(repository.find(mp4.request.id));
    }

    @Test public void missingFilesStillAllowHistoryRemoval() {
        DownloadRepository repository = new DownloadRepository(metadata, files.getRoot());
        DownloadJob job = newJob();
        job.status = DownloadStatus.COMPLETED;
        File directory = new File(files.getRoot(), job.request.id);
        job.localResource = new File(directory, "video.mp4").getAbsolutePath();
        repository.save(job);

        assertEquals(REMOVED, repository.remove(job.request.id, RECORD_AND_FILES));
        assertNull(repository.find(job.request.id));
        assertFalse(directory.exists());
    }

    @Test public void failedDeletionKeepsHistoryAndDoesNotFollowLinks() throws Exception {
        DownloadRepository repository = new DownloadRepository(metadata, files.newFolder());
        DownloadJob job = newJob();
        job.status = DownloadStatus.PAUSED;
        repository.save(job);
        File directory = repository.getJobDirectory(job.request.id);
        File unrelated = files.newFile("unrelated.mp4");
        File link = new File(directory, "video.mp4");
        Files.createSymbolicLink(link.toPath(), unrelated.toPath());

        assertEquals(FILE_DELETE_FAILED, repository.remove(job.request.id, RECORD_AND_FILES));
        assertNotNull(repository.find(job.request.id));
        assertTrue(unrelated.isFile());
        assertTrue(Files.isSymbolicLink(link.toPath()));
    }

    @Test public void activeJobRejectsBothDeletionChoices() throws Exception {
        DownloadRepository repository = new DownloadRepository(metadata, files.getRoot());
        DownloadJob job = newJob();
        repository.save(job);

        assertEquals(ACTIVE, repository.remove(job.request.id, RECORD_ONLY));
        assertEquals(ACTIVE, repository.remove(job.request.id, RECORD_AND_FILES));
        assertNotNull(repository.find(job.request.id));
    }

    @Test public void olderRecordUsesFileTimestampAndSizeWhenAvailable() throws Exception {
        DownloadRepository repository = new DownloadRepository(metadata, files.getRoot());
        DownloadJob job = completed(repository, "video.mp4");
        File video = new File(job.localResource);
        long timestamp = 1_700_000_000_000L;
        assertTrue(video.setLastModified(timestamp));

        Gson gson = new Gson();
        JsonObject legacy = gson.toJsonTree(job).getAsJsonObject();
        legacy.remove("downloadedAt");
        legacy.remove("bytesDownloaded");
        json = gson.toJson(Collections.singletonList(legacy));
        DownloadJob restored = new DownloadRepository(metadata, files.getRoot()).find(job.request.id);
        assertEquals(timestamp, restored.downloadedAt);
        assertEquals(video.length(), restored.mediaBytes);
    }

    @Test public void restoresAndRewritesBothObfuscatedReleaseFormats() {
        json = "[{\"a\":{\"a\":\"old\",\"b\":\"Old release\",\"c\":\"https://example.test/old.mp4\",\"d\":{}},"
                + "\"b\":\"PAUSED\",\"c\":30,\"d\":60},"
                + "{\"a\":1,\"b\":{\"a\":\"recent\",\"b\":\"fixture\",\"c\":\"episode\",\"d\":\"Recent release\","
                + "\"e\":\"https://example.test/new.mp4\",\"f\":{},\"g\":\"https://example.test/\"},"
                + "\"c\":\"PAUSED\",\"d\":100,\"e\":200}]";
        DownloadRepository repository = new DownloadRepository(metadata, files.getRoot());
        DownloadJob old = repository.find("old");
        DownloadJob recent = repository.find("recent");

        assertEquals("Old release", old.request.title);
        assertEquals(DownloadStatus.PAUSED, old.status);
        assertEquals(30, old.bytesDownloaded);
        assertEquals("Recent release", recent.request.title);
        assertEquals("episode", recent.request.mediaId);
        assertEquals("https://example.test/", recent.request.headerOrigin);
        assertEquals(100, recent.bytesDownloaded);
        assertEquals(2, repository.list().size());
        assertTrue(json.contains("\"request\""));
        assertFalse(json.contains("\"a\":"));
    }

    @Test public void restoresOldDexNumericStatusesAndPersistsThemAcrossRestarts() throws Exception {
        Gson gson = new Gson();
        JsonArray records = new JsonArray();
        for (int code = 1; code <= 6; code++) records.add(oldReleaseRecord("old-" + code, code));
        File media = new File(files.newFolder("old-4"), "video.mp4");
        Files.write(media.toPath(), new byte[16]);
        records.get(3).getAsJsonObject().addProperty("e", media.getAbsolutePath());
        json = gson.toJson(records);
        DownloadStatus[] expected = {DownloadStatus.PAUSED, DownloadStatus.PAUSED, DownloadStatus.PAUSED,
                DownloadStatus.COMPLETED, DownloadStatus.FAILED, DownloadStatus.CANCELLED};

        for (int launch = 0; launch < 2; launch++) {
            DownloadRepository repository = new DownloadRepository(metadata, files.getRoot());
            for (int i = 0; i < expected.length; i++) {
                assertEquals("Launch " + launch + ", code " + (i + 1), expected[i],
                        repository.find("old-" + (i + 1)).status);
            }
            assertEquals(16, repository.find("old-4").mediaBytes);
            assertTrue(json.contains("\"status\":\"COMPLETED\""));
        }
    }

    @Test public void leavesUnknownStatusUnchangedDuringMigrationAndLaterWrites() {
        Gson gson = new Gson();
        JsonArray records = new JsonArray();
        JsonObject unknown = oldReleaseRecord("unknown", 99);
        records.add(unknown);
        records.add(oldReleaseRecord("known", 3));
        json = gson.toJson(records);
        DownloadRepository repository = new DownloadRepository(metadata, files.getRoot());
        assertEquals(1, repository.list().size());
        assertEquals(unknown, gson.fromJson(json, JsonArray.class).get(0));
        repository.save(newJob());
        assertEquals(unknown, gson.fromJson(json, JsonArray.class).get(0));
        assertEquals(REMOVED, repository.remove("known", RECORD_ONLY));
        assertEquals(unknown, gson.fromJson(json, JsonArray.class).get(0));
    }

    private JsonObject oldReleaseRecord(String id, int status) {
        JsonObject request = new JsonObject();
        request.addProperty("a", id);
        request.addProperty("b", "Video " + id);
        request.addProperty("c", "https://example.test/video.mp4");
        request.add("d", new JsonObject());
        JsonObject record = new JsonObject();
        record.add("a", request);
        record.addProperty("b", status);
        return record;
    }

    private DownloadJob newJob() {
        return new DownloadJob(new DownloadRequest("fixture", "episode", "Example Video", "https://example.test/media", null));
    }

    private DownloadJob completed(DownloadRepository repository, String name) throws Exception {
        DownloadJob job = newJob();
        job.status = DownloadStatus.COMPLETED;
        File file = new File(repository.getJobDirectory(job.request.id), name);
        Files.write(file.toPath(), new byte[]{0, 1, 2});
        job.localResource = file.getAbsolutePath();
        repository.save(job);
        return job;
    }
}
