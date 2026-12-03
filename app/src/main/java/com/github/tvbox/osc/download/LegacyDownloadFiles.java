package com.github.tvbox.osc.download;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recognizes unusable artifacts written by the original offline downloader. */
final class LegacyDownloadFiles {
    private static final byte[] PLAYLIST_HEADER = "#EXTM3U".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern OLD_RESOURCE = Pattern.compile("segment-[0-9]+\\.ts|hls-key-[0-9]+\\.bin|hls-init\\.bin");
    private static final Pattern URI = Pattern.compile("[:,]URI=\"([^\"]+)\"");

    private LegacyDownloadFiles() { }

    static boolean isDamaged(DownloadJob job, File root) {
        if (job.localResource == null) return true;
        File entry = new File(job.localResource);
        File directory = new File(root, job.request.id);
        boolean mp4 = new File(directory, "video.mp4").equals(entry);
        if (!mp4 && !new File(directory, "index.m3u8").equals(entry)) return false;
        if (!entry.isFile() || entry.length() == 0) return true;
        try (FileInputStream input = new FileInputStream(entry)) {
            if (mp4) {
                if (entry.length() < PLAYLIST_HEADER.length) return true;
                byte[] prefix = new byte[PLAYLIST_HEADER.length];
                new DataInputStream(input).readFully(prefix);
                if (!Arrays.equals(prefix, PLAYLIST_HEADER)) return false;
                int end = input.read();
                return end == -1 || end == '\r' || end == '\n';
            }
            return damagedPlaylist(new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8)), directory);
        } catch (IOException unavailable) {
            // A transient read error does not establish that the user's copy is corrupt.
            return false;
        }
    }

    private static boolean damagedPlaylist(BufferedReader reader, File directory) throws IOException {
        String header = reader.readLine();
        if (header != null && header.startsWith("\uFEFF")) header = header.substring(1);
        while (header != null && header.trim().isEmpty()) header = reader.readLine();
        if (header == null || !"#EXTM3U".equals(header.trim())) return true;
        boolean hasSegment = false;
        boolean nextSegmentIsGap = false;
        String line;
        while ((line = reader.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            if (!line.startsWith("#")) {
                hasSegment = true;
                if (!nextSegmentIsGap && missingOrEmpty(directory, line)) return true;
                nextSegmentIsGap = false;
            } else if (line.equals("#EXT-X-GAP")) {
                nextSegmentIsGap = true;
            } else if (line.startsWith("#EXT-X-MAP:") || line.startsWith("#EXT-X-KEY:")) {
                Matcher uri = URI.matcher(line);
                if (uri.find() && missingOrEmpty(directory, uri.group(1))) return true;
            }
        }
        return !hasSegment;
    }

    private static boolean missingOrEmpty(File directory, String name) {
        // Old generated indexes refer to flat sibling names. Leave unfamiliar layouts alone.
        if (!OLD_RESOURCE.matcher(name).matches()) return false;
        File resource = new File(directory, name);
        return !resource.isFile() || resource.length() == 0;
    }
}
