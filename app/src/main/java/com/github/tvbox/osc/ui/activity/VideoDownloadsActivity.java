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
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.view.OneShotPreDrawListener;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.download.DownloadJob;
import com.github.tvbox.osc.download.DownloadRepository;
import com.github.tvbox.osc.download.DownloadStatus;
import com.github.tvbox.osc.download.VideoDownloadService;
import com.github.tvbox.osc.ui.dialog.DownloadConfirmDialog;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class VideoDownloadsActivity extends BaseActivity {
    private TvRecyclerView list;
    private View back;
    private TextView empty;
    private EditText search;
    private final HistoryAdapter adapter = new HistoryAdapter();
    private boolean readingHistory;
    private boolean refreshPending;
    private boolean removing;
    private RemovalFocus removalFocus;
    private final ExecutorService fileWorker = Executors.newSingleThreadExecutor();
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { render(); }
    };

    @Override protected int getLayoutResID() { return R.layout.activity_video_downloads; }

    @Override protected void init() {
        list = findViewById(R.id.download_list);
        list.setLayoutManager(new V7LinearLayoutManager(this, RecyclerView.VERTICAL, false));
        list.setFocusable(false);
        list.setItemAnimator(null);
        list.setAdapter(adapter);
        empty = findViewById(R.id.download_empty);
        search = findViewById(R.id.download_search);
        back = findViewById(R.id.download_back);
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

    private String query() {
        return search.getText().toString().trim().toLowerCase(Locale.ROOT);
    }

    private void render() {
        if (isFinishing() || isDestroyed()) return;
        if (readingHistory) {
            refreshPending = true;
            return;
        }
        readingHistory = true;
        String requestedQuery = query();
        fileWorker.execute(() -> {
            List<DownloadJob> jobs = DownloadRepository.get(this).list();
            List<DownloadJob> visible = new ArrayList<>();
            for (DownloadJob job : jobs) {
                if (job.request.title.toLowerCase(Locale.ROOT).contains(requestedQuery)) visible.add(job);
            }
            // Keep storage order for old records with unknown timestamps, newest entry first.
            Collections.reverse(visible);
            Collections.sort(visible, (first, second) -> Long.compare(second.downloadedAt, first.downloadedAt));
            runOnUiThread(() -> {
                readingHistory = false;
                if (isFinishing() || isDestroyed()) return;
                if (requestedQuery.equals(query())) {
                    adapter.submitList(visible, () -> {
                        if (!requestedQuery.equals(query()) || isFinishing() || isDestroyed()) return;
                        empty.setText(jobs.isEmpty() ? R.string.download_empty : R.string.download_no_matches);
                        empty.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
                        restoreRemovalFocus(requestedQuery);
                    });
                }
                if (refreshPending) {
                    refreshPending = false;
                    render();
                }
            });
        });
    }

    private void restoreRemovalFocus(String query) {
        RemovalFocus focus = removalFocus;
        if (focus == null) return;
        if (!focus.query.equals(query) || search.hasFocus()) {
            removalFocus = null;
            return;
        }
        if (adapter.positionOf(focus.id) != RecyclerView.NO_POSITION) return;
        removalFocus = null;
        if (adapter.getItemCount() == 0) {
            back.requestFocusFromTouch();
            return;
        }
        int position = Math.min(focus.position, adapter.getItemCount() - 1);
        String targetId = adapter.getCurrentList().get(position).request.id;
        if (focusRow(position)) return;
        list.scrollToPosition(position);
        OneShotPreDrawListener.add(list, () -> {
            if (focus.query.equals(query()) && !search.hasFocus()) focusRow(adapter.positionOf(targetId));
        });
    }

    private boolean focusRow(int position) {
        if (position == RecyclerView.NO_POSITION) return false;
        Row row = (Row) list.findViewHolderForAdapterPosition(position);
        if (row == null) return false;
        View action = row.primary.getVisibility() == View.VISIBLE ? row.primary : row.secondary;
        return action.requestFocusFromTouch();
    }

    private static final class RemovalFocus {
        final String id;
        final int position;
        final String query;

        RemovalFocus(String id, int position, String query) {
            this.id = id;
            this.position = position;
            this.query = query;
        }
    }

    private String metadata(DownloadJob job) {
        String time = getString(R.string.download_time_unknown);
        if (job.downloadedAt > 0) {
            Date date = new Date(job.downloadedAt);
            time = DateFormat.getDateFormat(this).format(date) + " " + DateFormat.getTimeFormat(this).format(date);
        }
        long bytes = job.status == DownloadStatus.COMPLETED ? job.mediaBytes : job.totalBytes;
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
        DownloadConfirmDialog dialog = new DownloadConfirmDialog(this, R.string.download_delete_title,
                getString(R.string.download_delete_message, job.request.title), R.string.download_delete_record,
                () -> remove(job, DownloadRepository.Removal.RECORD_ONLY));
        dialog.setAlternative(R.string.download_delete_files,
                () -> remove(job, DownloadRepository.Removal.RECORD_AND_FILES));
        dialog.show();
    }

    private void remove(DownloadJob job, DownloadRepository.Removal removal) {
        if (removing) return;
        removing = true;
        int position = adapter.positionOf(job.request.id);
        RemovalFocus focus = new RemovalFocus(job.request.id, position, query());
        fileWorker.execute(() -> {
            DownloadRepository.RemovalResult result = DownloadRepository.get(this).remove(job.request.id, removal);
            runOnUiThread(() -> {
                removing = false;
                if (isFinishing() || isDestroyed()) return;
                if (result == DownloadRepository.RemovalResult.REMOVED && position != RecyclerView.NO_POSITION) {
                    removalFocus = focus;
                }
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
        new DownloadConfirmDialog(this, R.string.download_cancel_title, getString(R.string.download_cancel_message),
                R.string.download_cancel_action, () -> command(job, VideoDownloadService.ACTION_CANCEL)).show();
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

    private static final DiffUtil.ItemCallback<DownloadJob> JOB_DIFF = new DiffUtil.ItemCallback<DownloadJob>() {
        @Override public boolean areItemsTheSame(@NonNull DownloadJob oldJob, @NonNull DownloadJob newJob) {
            return oldJob.request.id.equals(newJob.request.id);
        }

        @Override public boolean areContentsTheSame(@NonNull DownloadJob oldJob, @NonNull DownloadJob newJob) {
            return oldJob.status == newJob.status
                    && oldJob.bytesDownloaded == newJob.bytesDownloaded
                    && oldJob.totalBytes == newJob.totalBytes
                    && oldJob.mediaBytes == newJob.mediaBytes
                    && oldJob.downloadedAt == newJob.downloadedAt
                    && oldJob.request.title.equals(newJob.request.title)
                    && Objects.equals(oldJob.localResource, newJob.localResource)
                    && Objects.equals(oldJob.error, newJob.error);
        }
    };

    private final class HistoryAdapter extends ListAdapter<DownloadJob, Row> {
        HistoryAdapter() { super(JOB_DIFF); }

        @NonNull @Override public Row onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Row(getLayoutInflater().inflate(R.layout.item_video_download, parent, false));
        }

        @Override public void onBindViewHolder(@NonNull Row row, int position) {
            row.bind(getItem(position));
        }

        int positionOf(String id) {
            List<DownloadJob> jobs = getCurrentList();
            for (int index = 0; index < jobs.size(); index++) {
                if (jobs.get(index).request.id.equals(id)) return index;
            }
            return RecyclerView.NO_POSITION;
        }
    }

    private final class Row extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView metadata;
        final TextView status;
        final Button primary;
        final Button secondary;
        DownloadJob job;

        Row(View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.download_title);
            metadata = itemView.findViewById(R.id.download_metadata);
            status = itemView.findViewById(R.id.download_status);
            primary = itemView.findViewById(R.id.download_primary);
            secondary = itemView.findViewById(R.id.download_secondary);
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
