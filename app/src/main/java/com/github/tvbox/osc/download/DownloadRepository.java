package com.github.tvbox.osc.download;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class DownloadRepository {
    public enum Removal {
        RECORD_ONLY, RECORD_AND_FILES
    }

    public enum RemovalResult {
        REMOVED, ACTIVE, FILE_DELETE_FAILED
    }

    private static final String PREFS = "video_downloads";
    private static final String JOBS = "jobs";
    interface Metadata {
        String read();
        void write(String json, boolean durable);
    }
    private final Metadata metadata;
    private final Gson gson = new Gson();
    private final File root;
    private static DownloadRepository instance;

    public static synchronized DownloadRepository get(Context context) {
        if (instance == null) {
            Context app = context.getApplicationContext();
            SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            instance = new DownloadRepository(new Metadata() {
                public String read() { return prefs.getString(JOBS, "[]"); }
                public void write(String json, boolean durable) {
                    SharedPreferences.Editor edit = prefs.edit().putString(JOBS, json);
                    if (durable) {
                        if (!edit.commit()) throw new IllegalStateException("无法保存续传验证信息");
                    } else edit.apply();
                }
            }, new File(app.getFilesDir(), "offline_media"));
        }
        return instance;
    }

    DownloadRepository(Metadata metadata, File root) {
        this.metadata = metadata;
        this.root = root;
        restoreJobs();
    }

    public synchronized List<DownloadJob> list() {
        List<DownloadJob> jobs = new ArrayList<>();
        for (JsonElement record : readRecords()) {
            DownloadJob job = readJob(record);
            if (job != null) jobs.add(job);
        }
        return jobs;
    }

    private JsonArray readRecords() {
        JsonArray records = gson.fromJson(metadata.read(), JsonArray.class);
        return records == null ? new JsonArray() : records;
    }

    private DownloadJob readJob(JsonElement record) {
        if (!record.isJsonObject()) return null;
        try {
            DownloadJob job = gson.fromJson(record, DownloadJob.class);
            if (job.status != null && job.request != null && job.request.id != null && job.request.title != null) {
                return job;
            }
        } catch (JsonParseException ignored) {
            // Preserve records this version cannot read in the stored array.
        }
        return null;
    }

    public synchronized DownloadJob find(String id) {
        for (DownloadJob job : list()) if (job.request.id.equals(id)) return job;
        return null;
    }

    public void save(DownloadJob updated) { save(updated, false); }

    synchronized void save(DownloadJob updated, boolean durable) {
        JsonArray records = readRecords();
        JsonElement replacement = gson.toJsonTree(updated);
        for (int index = 0; index < records.size(); index++) {
            DownloadJob job = readJob(records.get(index));
            if (job != null && job.request.id.equals(updated.request.id)) {
                records.set(index, replacement);
                metadata.write(gson.toJson(records), durable);
                return;
            }
        }
        records.add(replacement);
        metadata.write(gson.toJson(records), durable);
    }

    public synchronized RemovalResult remove(String id, Removal removal) {
        JsonArray records = readRecords();
        for (int index = 0; index < records.size(); index++) {
            DownloadJob job = readJob(records.get(index));
            if (job == null || !job.request.id.equals(id)) continue;
            if (job.isActive()) return RemovalResult.ACTIVE;
            if (removal == Removal.RECORD_AND_FILES && !deleteJobFiles(job)) {
                return RemovalResult.FILE_DELETE_FAILED;
            }
            records.remove(index);
            metadata.write(gson.toJson(records), false);
            break;
        }
        return RemovalResult.REMOVED;
    }

    private boolean deleteJobFiles(DownloadJob job) {
        try {
            File canonicalRoot = new File(root.getParentFile().getCanonicalFile(), root.getName());
            if (!canonicalRoot.equals(root.getCanonicalFile())) return false;
            File directory = new File(canonicalRoot, job.request.id);
            if (!canonicalRoot.equals(directory.getParentFile()) || !directory.equals(directory.getCanonicalFile())) {
                return false;
            }
            // Each job owns a directory. For HLS it also holds the playlist, segments and keys.
            if (job.localResource != null && !job.localResource.isEmpty()) {
                File recorded = new File(job.localResource);
                File expected = new File(directory, recorded.getName());
                if (!expected.equals(recorded.getCanonicalFile())) return false;
            }
            if (!canonicalRoot.exists()) return true;
            String[] entries = canonicalRoot.list();
            if (entries == null) return false;
            for (String entry : entries) {
                if (entry.equals(directory.getName())) return deleteTree(directory);
            }
            return true;
        } catch (IOException | SecurityException ignored) {
            return false;
        }
    }

    private boolean deleteTree(File file) throws IOException {
        // Refuse to follow links, even to another download inside the app's private directory.
        if (!file.equals(file.getCanonicalFile())) return false;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) return false;
            for (File child : children) {
                if (!deleteTree(child)) return false;
            }
        }
        return file.delete();
    }

    private synchronized void restoreJobs() {
        JsonArray records = readRecords();
        boolean writeBack = false;
        for (int index = 0; index < records.size(); index++) {
            JsonElement original = records.get(index);
            if (!original.isJsonObject()) continue;
            JsonObject candidate = original.getAsJsonObject().deepCopy();
            boolean changed = restoreReleaseRecordKeys(candidate);
            DownloadJob job = readJob(candidate);
            if (job == null) continue;
            if (job.localResource != null && !job.localResource.isEmpty()
                    && (job.downloadedAt == 0 || job.mediaBytes == 0 && job.status == DownloadStatus.COMPLETED)) {
                File file = new File(job.localResource);
                if (file.isFile()) {
                    if (job.downloadedAt == 0) {
                        job.downloadedAt = file.lastModified();
                        changed |= job.downloadedAt > 0;
                    }
                    if (job.mediaBytes == 0 && job.status == DownloadStatus.COMPLETED) {
                        job.mediaBytes = offlineMediaBytes(job, file);
                        changed |= job.mediaBytes > 0;
                    }
                }
            }
            if (job.fileStateVersion < DownloadJob.CURRENT_FILE_STATE_VERSION) {
                if (job.request.headerOrigin == null) {
                    // Legacy validators could describe a different representation than the on-disk prefix.
                    job.validator = null;
                    if (job.status == DownloadStatus.COMPLETED && LegacyDownloadFiles.isDamaged(job, root)) {
                        job.status = DownloadStatus.NEEDS_REDOWNLOAD;
                    }
                }
                job.fileStateVersion = DownloadJob.CURRENT_FILE_STATE_VERSION;
                changed = true;
            }
            if (job.isActive()) {
                job.status = DownloadStatus.PAUSED;
                job.error = "应用关闭后下载中断，可继续下载";
                changed = true;
            }
            if (changed) {
                records.set(index, gson.toJsonTree(job));
                writeBack = true;
            }
        }
        if (writeBack) metadata.write(gson.toJson(records), false);
    }

    private static boolean restoreReleaseRecordKeys(JsonObject job) {
        if (job.has("request")) return false;
        // The R8 mappings for 4f59f1a9 and 2bd374fc used the following field names.
        if (job.has("a") && job.get("a").isJsonObject()) {
            renameReleaseKeys(job, "request", "status", "bytesDownloaded", "totalBytes", "localResource",
                    "error", "validator");
            renameReleaseKeys(job.getAsJsonObject("request"), "id", "title", "url", "headers");
            JsonElement status = job.get("status");
            if (status != null && status.isJsonPrimitive() && status.getAsJsonPrimitive().isNumber()) {
                // R8 unboxed the six enum constants in 4f59f1a9. Zero encoded null.
                DownloadStatus decoded = decodeOldReleaseStatus(status.getAsString());
                if (decoded != null) job.addProperty("status", decoded.name());
            }
            return true;
        }
        if (job.has("b") && job.get("b").isJsonObject()) {
            renameReleaseKeys(job, "fileStateVersion", "request", "status", "bytesDownloaded", "totalBytes",
                    "localResource", "error", "validator");
            renameReleaseKeys(job.getAsJsonObject("request"), "id", "sourceId", "mediaId", "title", "url",
                    "headers", "headerOrigin");
            return true;
        }
        return false;
    }

    private static DownloadStatus decodeOldReleaseStatus(String code) {
        switch (code) {
            case "1": return DownloadStatus.QUEUED;
            case "2": return DownloadStatus.DOWNLOADING;
            case "3": return DownloadStatus.PAUSED;
            case "4": return DownloadStatus.COMPLETED;
            case "5": return DownloadStatus.FAILED;
            case "6": return DownloadStatus.CANCELLED;
            default: return null;
        }
    }

    private static void renameReleaseKeys(JsonObject object, String... names) {
        for (int index = 0; index < names.length; index++) {
            JsonElement value = object.remove(String.valueOf((char) ('a' + index)));
            if (value != null) object.add(names[index], value);
        }
    }

    private long offlineMediaBytes(DownloadJob job, File entry) {
        File directory = new File(root, job.request.id);
        if (!new File(directory, "index.m3u8").equals(entry)) return entry.length();
        long bytes = 0;
        File[] files = directory.listFiles();
        if (files == null) return 0;
        for (File file : files) {
            if (file.isFile() && !file.equals(entry)) bytes += file.length();
        }
        return bytes;
    }

    public File getJobDirectory(String id) {
        File directory = new File(root, id);
        if (!directory.exists()) directory.mkdirs();
        return directory;
    }

    public File getRoot() { return root; }
}
