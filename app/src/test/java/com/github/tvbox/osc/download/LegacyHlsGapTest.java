package com.github.tvbox.osc.download;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class LegacyHlsGapTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private Path index;
    private String json;
    private String originalIndex;
    private final List<String> expectedFrames = new ArrayList<>();
    private final DownloadRepository.Metadata metadata = new DownloadRepository.Metadata() {
        public String read() { return json; }
        public void write(String value, boolean durable) { json = value; }
    };

    // 4f59f1a9 downloaded three one-second TS segments with a 204 for the middle URI.
    // The reference hashes are frames 0..7 and 16..23 from the original 24-frame clip.
    @Before public void restoreOldDownload() throws Exception {
        Gson gson = new Gson();
        String fixture = new String(FixtureProgress.media("legacy-gap/capture.json"), StandardCharsets.UTF_8);
        JsonObject capture = gson.fromJson(fixture, JsonObject.class);
        JsonObject record = capture.getAsJsonObject("record");
        Path directory = files.newFolder(record.getAsJsonObject("request").get("id").getAsString()).toPath();
        index = directory.resolve("index.m3u8");
        record.addProperty("localResource", index.toString());
        JsonArray jobs = new JsonArray();
        jobs.add(record);
        json = gson.toJson(jobs);
        originalIndex = capture.get("index").getAsString();
        Files.write(index, originalIndex.getBytes(StandardCharsets.UTF_8));
        for (String name : new String[]{"segment-00000.ts", "segment-00002.ts"}) {
            Files.write(directory.resolve(name), FixtureProgress.media("legacy-gap/" + name));
        }
        Files.createFile(directory.resolve("segment-00001.ts"));
        for (JsonElement hash : capture.getAsJsonArray("frameSha256")) expectedFrames.add(hash.getAsString());
    }

    private DownloadJob open() {
        return new DownloadRepository(metadata, files.getRoot()).list().get(0);
    }

    private String openPlayable() {
        DownloadJob job = open();
        assertEquals(DownloadStatus.COMPLETED, job.status);
        assertEquals(index.toString(), job.toOfflineMedia().localResource);
        return job.toOfflineMedia().localResource;
    }

    @Test public void emptyGapKeepsOriginalPlaybackPathAcrossTwoOpens() throws Exception {
        openPlayable();
        openPlayable();
        assertEquals(originalIndex, new String(Files.readAllBytes(index), StandardCharsets.UTF_8));
    }

    @Test public void absentGapFileAlsoKeepsOriginalPlaybackPath() throws Exception {
        Files.delete(index.resolveSibling("segment-00001.ts"));
        openPlayable();
    }

    @Test public void nextOrdinarySegmentIsStillRequired() throws Exception {
        Files.delete(index.resolveSibling("segment-00002.ts"));
        assertEquals(DownloadStatus.NEEDS_REDOWNLOAD, open().status);
    }

    @Test public void similarTagDoesNotExcuseAnEmptyOrdinarySegment() throws Exception {
        Files.write(index, originalIndex.replace("#EXT-X-GAP", "#EXT-X-GAP-UNKNOWN").getBytes(StandardCharsets.UTF_8));
        assertEquals(DownloadStatus.NEEDS_REDOWNLOAD, open().status);
    }

    @Test public void gapDoesNotExcuseKeyOrMapOrGetConsumedByTheirTags() throws Exception {
        String fresh = json;
        String withResources = originalIndex.replace("#EXT-X-GAP\n", "#EXT-X-GAP\n"
                + "#EXT-X-KEY:METHOD=AES-128,URI=\"hls-key-000.bin\"\n"
                + "#EXT-X-MAP:URI=\"hls-init.bin\"\n");
        Files.write(index, withResources.getBytes(StandardCharsets.UTF_8));
        Path key = index.resolveSibling("hls-key-000.bin");
        Path map = index.resolveSibling("hls-init.bin");
        Files.write(key, new byte[16]);
        Files.write(map, new byte[]{1});
        openPlayable();

        json = fresh;
        Files.delete(key);
        assertEquals(DownloadStatus.NEEDS_REDOWNLOAD, open().status);

        json = fresh;
        Files.write(key, new byte[16]);
        Files.write(map, new byte[0]);
        assertEquals(DownloadStatus.NEEDS_REDOWNLOAD, open().status);
    }

    @Test public void bothOpensDecodeAllSixteenSourceFramesOffline() throws Exception {
        assertEquals(16, expectedFrames.size());
        for (int attempt = 0; attempt < 2; attempt++) {
            String path = openPlayable();
            Path output = files.newFile().toPath();
            Process process;
            try {
                process = new ProcessBuilder("ffmpeg", "-nostdin", "-v", "error", "-protocol_whitelist", "file",
                        "-i", path, "-map", "0:v:0", "-vsync", "0", "-f", "framehash", "-hash", "sha256", "-")
                        .redirectErrorStream(true).redirectOutput(output.toFile()).start();
            } catch (IOException unavailable) {
                Assume.assumeNoException("Host FFmpeg required for frame decoding", unavailable);
                return;
            }
            try {
                assertTrue("FFmpeg timed out", process.waitFor(15, TimeUnit.SECONDS));
                assertEquals("FFmpeg failed", 0, process.exitValue());
            } finally {
                if (process.isAlive()) process.destroyForcibly().waitFor();
            }
            List<String> decoded = new ArrayList<>();
            for (String line : Files.readAllLines(output, StandardCharsets.UTF_8)) {
                if (line.startsWith("0,")) decoded.add(line.substring(line.lastIndexOf(',') + 1).trim());
            }
            assertEquals(expectedFrames, decoded);
        }
    }
}
