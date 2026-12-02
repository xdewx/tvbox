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
    private final SharedPreferences preferences;
    private final Gson gson = new Gson();
    private final Type listType = new TypeToken<ArrayList<DownloadJob>>() {}.getType();
    private final File root;
    private static boolean processInitialized;

    public DownloadRepository(Context context) {
        Context app = context.getApplicationContext();
        preferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        root = new File(app.getFilesDir(), "offline_media");
        if (!root.exists()) root.mkdirs();
        synchronized (DownloadRepository.class) {
            if (!processInitialized) {
                normalizeInterruptedJobs();
                processInitialized = true;
            }
        }
    }

    public synchronized List<DownloadJob> list() {
        String json = preferences.getString(JOBS, "[]");
        List<DownloadJob> jobs = gson.fromJson(json, listType);
        return jobs == null ? new ArrayList<DownloadJob>() : jobs;
    }

    public synchronized DownloadJob find(String id) {
        for (DownloadJob job : list()) if (job.request.id.equals(id)) return job;
        return null;
    }

    public synchronized void save(DownloadJob updated) {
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
        preferences.edit().putString(JOBS, gson.toJson(jobs, listType)).apply();
    }

    private synchronized void normalizeInterruptedJobs() {
        List<DownloadJob> jobs = list();
        boolean changed = false;
        for (DownloadJob job : jobs) {
            if (job.status == DownloadStatus.DOWNLOADING) {
                job.status = DownloadStatus.PAUSED;
                job.error = "应用关闭后下载中断，可继续下载";
                changed = true;
            }
        }
        if (changed) preferences.edit().putString(JOBS, gson.toJson(jobs, listType)).apply();
    }

    public File getJobDirectory(String id) {
        File directory = new File(root, id);
        if (!directory.exists()) directory.mkdirs();
        return directory;
    }

    public File getRoot() { return root; }
}
