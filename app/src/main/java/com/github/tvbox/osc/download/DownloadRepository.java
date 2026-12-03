package com.github.tvbox.osc.download;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

public final class DownloadRepository {
    private static final String PREFS = "video_downloads";
    private static final String JOBS = "jobs";
    interface Metadata {
        String read();
        void write(String json, boolean durable);
    }
    private final Metadata metadata;
    private final Gson gson = new Gson();
    private final Type listType = new TypeToken<ArrayList<DownloadJob>>() {}.getType();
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
        String json = metadata.read();
        List<DownloadJob> jobs = gson.fromJson(json, listType);
        return jobs == null ? new ArrayList<DownloadJob>() : jobs;
    }

    public synchronized DownloadJob find(String id) {
        for (DownloadJob job : list()) if (job.request.id.equals(id)) return job;
        return null;
    }

    public void save(DownloadJob updated) { save(updated, false); }

    synchronized void save(DownloadJob updated, boolean durable) {
        List<DownloadJob> jobs = list();
        boolean found = false;
        for (int i = 0; i < jobs.size(); i++) {
            if (jobs.get(i).request.id.equals(updated.request.id)) {
                jobs.set(i, updated);
                found = true;
                break;
            }
        }
        if (!found) jobs.add(updated);
        metadata.write(gson.toJson(jobs, listType), durable);
    }

    private synchronized void restoreJobs() {
        List<DownloadJob> jobs = list();
        boolean changed = false;
        for (DownloadJob job : jobs) {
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
            if (job.status == DownloadStatus.DOWNLOADING || job.status == DownloadStatus.QUEUED) {
                job.status = DownloadStatus.PAUSED;
                job.error = "应用关闭后下载中断，可继续下载";
                changed = true;
            }
        }
        if (changed) metadata.write(gson.toJson(jobs, listType), false);
    }

    public File getJobDirectory(String id) {
        File directory = new File(root, id);
        if (!directory.exists()) directory.mkdirs();
        return directory;
    }

    public File getRoot() { return root; }
}
