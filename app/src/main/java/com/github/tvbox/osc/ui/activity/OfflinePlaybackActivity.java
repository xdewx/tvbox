package com.github.tvbox.osc.ui.activity;

import android.net.Uri;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.BaseActivity;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.upstream.DefaultDataSourceFactory;
import com.google.android.exoplayer2.util.Util;
import com.google.android.exoplayer2.ui.PlayerView;

import java.io.File;

public final class OfflinePlaybackActivity extends BaseActivity {
    public static final String EXTRA_PATH = "path";
    public static final String EXTRA_TITLE = "title";
    private SimpleExoPlayer player;
    private PlayerView playerView;

    @Override protected int getLayoutResID() { return R.layout.activity_offline_playback; }
    @Override protected void init() {
        playerView = findViewById(R.id.offline_player_view);
        String path = getIntent().getStringExtra(EXTRA_PATH);
        if (path == null || !new File(path).isFile()) { finish(); return; }
        playerView.setControllerVisibilityListener((visibility) -> {
            if (getSupportActionBar() != null) getSupportActionBar().setTitle(getIntent().getStringExtra(EXTRA_TITLE));
        });
        player = new SimpleExoPlayer.Builder(this).build();
        playerView.setPlayer(player);
        Uri uri = Uri.fromFile(new File(path));
        DefaultDataSourceFactory dataSource = new DefaultDataSourceFactory(this, Util.getUserAgent(this, getString(R.string.app_name)));
        MediaSource source = path.toLowerCase().endsWith(".m3u8")
                ? new HlsMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(uri))
                : new ProgressiveMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(uri));
        player.setMediaSource(source); player.prepare(); player.setPlayWhenReady(true);
    }

    @Override protected void onDestroy() {
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }
}
