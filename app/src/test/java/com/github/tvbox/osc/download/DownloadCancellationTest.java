package com.github.tvbox.osc.download;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DownloadCancellationTest {
    @Test public void cancellingQueuedOrPausedJobDeletesPartialFilesAndClearsPersistedProgress() throws Exception {
        File directory = Files.createTempDirectory("download-cancel").toFile();
        File partial = new File(directory, "segment-00001.ts");
        Files.write(partial.toPath(), new byte[]{1, 2, 3});
        DownloadJob job = new DownloadJob(new DownloadRequest("source", "media", "title", "https://example.test/video.mp4", Collections.<String, String>emptyMap()));
        job.status = DownloadStatus.PAUSED;
        job.bytesDownloaded = 3;
        job.totalBytes = 10;
        job.validator = "etag";
        job.localResource = partial.getAbsolutePath();

        DownloadCancellation.cancel(job, directory);

        assertEquals(DownloadStatus.CANCELLED, job.status);
        assertEquals(0, job.bytesDownloaded);
        assertEquals(0, job.totalBytes);
        assertNull(job.validator);
        assertNull(job.localResource);
        assertFalse(partial.exists());
        assertTrue(DownloadCancellation.shouldSkipQueuedTask(job));
        directory.delete();
    }

    @Test public void cancelledQueuedJobIsRecognizedAsNotRunnable() {
        DownloadJob job = new DownloadJob(new DownloadRequest("source", "media", "title", "https://example.test/video.mp4", Collections.<String, String>emptyMap()));
        DownloadCancellation.cancel(job, null);
        assertTrue(DownloadCancellation.shouldSkipQueuedTask(job));
    }
}
