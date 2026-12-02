package com.github.tvbox.osc.download;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DownloadJobTest {
    @Test public void unknownTotalIsReportedAsIndeterminateInsteadOfZeroPercent() {
        DownloadJob job = new DownloadJob(new DownloadRequest("source", "media", "title", "https://example.test/video.m3u8", Collections.<String, String>emptyMap()));
        job.bytesDownloaded = 5 * 1024 * 1024;

        assertEquals(-1, job.getProgressPercent());
    }

    @Test public void allowsPauseAndResumeButKeepsCompletedTerminal() {
        DownloadJob job = new DownloadJob(new DownloadRequest("source", "media", "title", "https://example.test/video.mp4", Collections.<String, String>emptyMap()));
        assertTrue(job.canTransitionTo(DownloadStatus.DOWNLOADING));
        job.transitionTo(DownloadStatus.DOWNLOADING);
        job.transitionTo(DownloadStatus.PAUSED);
        assertEquals(DownloadStatus.PAUSED, job.status);
        job.transitionTo(DownloadStatus.QUEUED);
        job.transitionTo(DownloadStatus.DOWNLOADING);
        job.transitionTo(DownloadStatus.COMPLETED);
        assertFalse(job.canTransitionTo(DownloadStatus.QUEUED));
    }

    @Test public void rejectsNonHttpPlaybackAddress() {
        try {
            new DownloadRequest("", "", "", "file:///tmp/video.mp4", null);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("non-HTTP address must be rejected");
    }
}
