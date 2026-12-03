package com.github.tvbox.osc.ui.activity;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.download.DownloadJob;
import com.github.tvbox.osc.download.DownloadRepository;
import com.github.tvbox.osc.download.DownloadStatus;
import com.github.tvbox.osc.download.VideoDownloadService;

public final class VideoDownloadsActivity extends BaseActivity {
    private LinearLayout list;
    private final java.util.Map<String, TextView> details = new java.util.HashMap<>();
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { render(); }
    };

    @Override protected int getLayoutResID() { return R.layout.activity_video_downloads; }
    @Override protected void init() {
        list = findViewById(R.id.download_list);
        findViewById(R.id.download_back).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { finish(); }
        });
        render();
    }
    @Override protected void onResume() {
        super.onResume();
        registerReceiver(changes, new IntentFilter(VideoDownloadService.ACTION_CHANGED));
        render();
    }
    @Override protected void onPause() { unregisterReceiver(changes); super.onPause(); }

    private void render() {
        if (list == null) return;
        java.util.List<DownloadJob> jobs = DownloadRepository.get(this).list();
        // Progress updates must preserve the focused TV remote button.
        if (!jobs.isEmpty() && details.size() == jobs.size()) {
            boolean sameActions = true;
            for (DownloadJob job : jobs) {
                TextView detail = details.get(job.request.id);
                if (detail == null || detail.getTag() != job.status) { sameActions = false; break; }
                detail.setText(status(job));
            }
            if (sameActions) return;
        }
        details.clear();
        list.removeAllViews();
        if (jobs.isEmpty()) {
            TextView empty = new TextView(this); empty.setText("暂无下载内容"); empty.setTextColor(Color.WHITE); empty.setTextSize(22);
            empty.setGravity(Gravity.CENTER); list.addView(empty); return;
        }
        for (final DownloadJob job : jobs) {
            LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.VERTICAL); row.setPadding(24, 16, 24, 16);
            TextView title = new TextView(this); title.setText(job.request.title); title.setTextColor(Color.WHITE); title.setTextSize(20);
            row.addView(title);
            TextView detail = new TextView(this); detail.setText(status(job)); detail.setTextColor(0xffcccccc); detail.setTextSize(16); row.addView(detail);
            detail.setTag(job.status);
            details.put(job.request.id, detail);
            LinearLayout actions = new LinearLayout(this); actions.setOrientation(LinearLayout.HORIZONTAL);
            if (job.status == DownloadStatus.COMPLETED) {
                addButton(actions, "播放", new Runnable() { @Override public void run() { open(job); } });
            } else if (job.status == DownloadStatus.NEEDS_REDOWNLOAD) {
                addButton(actions, "重新下载", () -> VideoDownloadService.command(this, VideoDownloadService.ACTION_RESUME, job.request.id));
            } else if (job.status == DownloadStatus.DOWNLOADING || job.status == DownloadStatus.QUEUED) {
                addButton(actions, "暂停", new Runnable() { @Override public void run() { VideoDownloadService.command(VideoDownloadsActivity.this, VideoDownloadService.ACTION_PAUSE, job.request.id); } });
                addButton(actions, "取消", new Runnable() { @Override public void run() { VideoDownloadService.command(VideoDownloadsActivity.this, VideoDownloadService.ACTION_CANCEL, job.request.id); } });
            } else if (job.status == DownloadStatus.PAUSED || job.status == DownloadStatus.FAILED) {
                addButton(actions, job.status == DownloadStatus.PAUSED ? "继续" : "重试", new Runnable() { @Override public void run() { VideoDownloadService.command(VideoDownloadsActivity.this, VideoDownloadService.ACTION_RESUME, job.request.id); } });
                addButton(actions, "取消", new Runnable() { @Override public void run() { VideoDownloadService.command(VideoDownloadsActivity.this, VideoDownloadService.ACTION_CANCEL, job.request.id); } });
            }
            row.addView(actions); list.addView(row);
        }
    }

    private String status(DownloadJob job) {
        switch (job.status) {
            case QUEUED: return "排队中";
            case DOWNLOADING:
                int progressPercent = job.getProgressPercent();
                String received = "已接收 " + android.text.format.Formatter.formatShortFileSize(this, job.bytesDownloaded);
                return progressPercent < 0 ? "下载中 · " + received : progressPercent + "% · " + received;
            case PAUSED: return "已暂停 · " + android.text.format.Formatter.formatShortFileSize(this, job.bytesDownloaded);
            case NEEDS_REDOWNLOAD: return "旧版离线文件损坏，可重新下载";
            case COMPLETED: return "已完成 · 保存供离线播放";
            case CANCELLED: return "已取消";
            case FAILED: return "失败：" + (job.error == null ? "下载失败" : job.error);
            default: return "";
        }
    }

    private void addButton(LinearLayout parent, String label, final Runnable action) {
        Button button = new Button(this); button.setText(label); button.setFocusable(true);
        button.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View view) { action.run(); render(); } });
        parent.addView(button);
    }

    private void open(DownloadJob job) {
        Intent intent = new Intent(this, OfflinePlaybackActivity.class).putExtra(OfflinePlaybackActivity.EXTRA_PATH, job.localResource)
                .putExtra(OfflinePlaybackActivity.EXTRA_TITLE, job.request.title);
        startActivity(intent);
    }
}
