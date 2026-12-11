package com.github.tvbox.osc.ui.activity;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.download.DownloadJob;
import com.github.tvbox.osc.download.DownloadRepository;
import com.github.tvbox.osc.download.DownloadStatus;
import com.github.tvbox.osc.download.VideoDownloadService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class VideoDownloadsActivity extends BaseActivity {
    private LinearLayout list;
    private TextView empty;
    private EditText search;
    private DownloadRepository repository;
    private boolean removing;
    private final Map<String, Row> rows = new HashMap<>();
    private final ExecutorService fileWorker = Executors.newSingleThreadExecutor();
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { render(); }
    };

    @Override protected int getLayoutResID() { return R.layout.activity_video_downloads; }

    @Override protected void init() {
        repository = DownloadRepository.get(this);
        list = findViewById(R.id.download_list);
        empty = findViewById(R.id.download_empty);
        search = findViewById(R.id.download_search);
        View back = findViewById(R.id.download_back);
        back.setOnClickListener(view -> finish());
        back.requestFocus();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { render(); }
            @Override public void afterTextChanged(Editable text) { }
        });
    }

    @Override protected void onResume() {
        super.onResume();
        registerReceiver(changes, new IntentFilter(VideoDownloadService.ACTION_CHANGED));
        render();
    }

    @Override protected void onPause() {
        unregisterReceiver(changes);
        super.onPause();
    }

    @Override protected void onDestroy() {
        fileWorker.shutdown();
        super.onDestroy();
    }

    private void render() {
        List<DownloadJob> jobs = repository.list();
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<DownloadJob> visible = new ArrayList<>();
        for (DownloadJob job : jobs) {
            if (job.request.title.toLowerCase(Locale.ROOT).contains(query)) visible.add(job);
        }
        // Keep storage order for old records with unknown timestamps, newest entry first.
        Collections.reverse(visible);
        Collections.sort(visible, (first, second) -> Long.compare(second.downloadedAt, first.downloadedAt));
        empty.setText(jobs.isEmpty() ? R.string.download_empty : R.string.download_no_matches);
        empty.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);

        Set<String> ids = new HashSet<>();
        for (DownloadJob job : visible) ids.add(job.request.id);
        // Progress changes should preserve the focused remote-control button.
        for (int index = list.getChildCount() - 1; index >= 0; index--) {
            View item = list.getChildAt(index);
            if (!ids.contains(item.getTag())) {
                rows.remove(item.getTag());
                list.removeViewAt(index);
            }
        }
        for (int index = 0; index < visible.size(); index++) {
            DownloadJob job = visible.get(index);
            String id = job.request.id;
            Row row = rows.get(id);
            if (row == null) {
                row = new Row();
                row.view.setTag(id);
                rows.put(id, row);
                list.addView(row.view, index);
            } else if (list.getChildAt(index) != row.view) {
                View focused = row.view.findFocus();
                list.removeView(row.view);
                list.addView(row.view, index);
                if (focused != null) focused.requestFocus();
            }
            row.bind(job);
        }
    }

    private String metadata(DownloadJob job) {
        String time = getString(R.string.download_time_unknown);
        if (job.downloadedAt > 0) {
            Date date = new Date(job.downloadedAt);
            time = DateFormat.getDateFormat(this).format(date) + " " + DateFormat.getTimeFormat(this).format(date);
        }
        long bytes = job.status == DownloadStatus.COMPLETED ? job.mediaBytes : job.totalBytes;
        if (bytes <= 0) bytes = job.bytesDownloaded;
        String size = bytes > 0 ? Formatter.formatShortFileSize(this, bytes) : getString(R.string.download_size_unknown);
        return getString(R.string.download_metadata, time, size);
    }

    private String status(DownloadJob job) {
        switch (job.status) {
            case QUEUED: return getString(R.string.download_status_queued);
            case DOWNLOADING:
                int progress = job.getProgressPercent();
                String received = Formatter.formatShortFileSize(this, job.bytesDownloaded);
                return progress < 0 ? getString(R.string.download_status_progress_unknown, received)
                        : getString(R.string.download_status_progress, progress, received);
            case PAUSED: return getString(R.string.download_status_paused);
            case NEEDS_REDOWNLOAD: return getString(R.string.download_status_redownload);
            case COMPLETED: return getString(R.string.download_status_completed);
            case CANCELLED: return getString(R.string.download_status_cancelled);
            case FAILED: return getString(R.string.download_status_failed,
                    job.error == null ? getString(R.string.download_failed) : job.error);
            default: return "";
        }
    }

    private void confirmRemoval(DownloadJob job) {
        if (removing) return;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.download_delete_title)
                .setMessage(getString(R.string.download_delete_message, job.request.title))
                .setNeutralButton(android.R.string.cancel, null)
                .setNegativeButton(R.string.download_delete_record, (ignored, which) ->
                        remove(job, DownloadRepository.Removal.RECORD_ONLY))
                .setPositiveButton(R.string.download_delete_files, (ignored, which) ->
                        remove(job, DownloadRepository.Removal.RECORD_AND_FILES))
                .show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).requestFocus();
    }

    private void remove(DownloadJob job, DownloadRepository.Removal removal) {
        if (removing) return;
        removing = true;
        fileWorker.execute(() -> {
            DownloadRepository.RemovalResult result = repository.remove(job.request.id, removal);
            runOnUiThread(() -> {
                removing = false;
                if (isFinishing() || isDestroyed()) return;
                render();
                if (result == DownloadRepository.RemovalResult.FILE_DELETE_FAILED) {
                    Toast.makeText(this, R.string.download_delete_failed, Toast.LENGTH_LONG).show();
                } else if (result == DownloadRepository.RemovalResult.ACTIVE) {
                    Toast.makeText(this, R.string.download_delete_active, Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void confirmCancel(DownloadJob job) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.download_cancel_title)
                .setMessage(R.string.download_cancel_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.download_cancel_action,
                        (ignored, which) -> command(job, VideoDownloadService.ACTION_CANCEL))
                .show();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
    }

    private void command(DownloadJob job, String action) {
        VideoDownloadService.command(this, action, job.request.id);
    }

    private void open(DownloadJob job) {
        Intent intent = new Intent(this, OfflinePlaybackActivity.class)
                .putExtra(OfflinePlaybackActivity.EXTRA_PATH, job.localResource)
                .putExtra(OfflinePlaybackActivity.EXTRA_TITLE, job.request.title);
        startActivity(intent);
    }

    private final class Row {
        final View view = getLayoutInflater().inflate(R.layout.item_video_download, list, false);
        final TextView title = view.findViewById(R.id.download_title);
        final TextView metadata = view.findViewById(R.id.download_metadata);
        final TextView status = view.findViewById(R.id.download_status);
        final Button primary = view.findViewById(R.id.download_primary);
        final Button secondary = view.findViewById(R.id.download_secondary);
        DownloadJob job;

        Row() {
            primary.setOnClickListener(view -> {
                if (job.isActive()) command(job, VideoDownloadService.ACTION_PAUSE);
                else if (job.status == DownloadStatus.COMPLETED) open(job);
                else command(job, VideoDownloadService.ACTION_RESUME);
            });
            secondary.setOnClickListener(view -> {
                if (job.isActive()) confirmCancel(job);
                else confirmRemoval(job);
            });
        }

        void bind(DownloadJob updated) {
            job = updated;
            title.setText(job.request.title);
            metadata.setText(metadata(job));
            status.setText(status(job));
            int action = primaryAction(job);
            primary.setVisibility(action == 0 ? View.GONE : View.VISIBLE);
            if (action != 0) primary.setText(action);
            secondary.setText(job.isActive() ? R.string.download_cancel_title : R.string.download_delete_action);
        }

        private int primaryAction(DownloadJob job) {
            switch (job.status) {
                case QUEUED:
                case DOWNLOADING: return R.string.download_pause;
                case PAUSED: return R.string.download_resume;
                case FAILED: return R.string.download_retry;
                case NEEDS_REDOWNLOAD: return R.string.download_redownload;
                case COMPLETED: return R.string.download_play;
                default: return 0;
            }
        }
    }
}
