package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityOfflinePlayerBinding;
import com.fongmi.android.tv.offline.OfflineStore;
import com.fongmi.android.tv.offline.OfflineVideo;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.utils.Prefers;

/**
 * 离线全屏播放：只从离线 SimpleCache 读取，上游直连故意失败，断网/源站删档都不影响已缓存内容。
 */
public class OfflinePlaybackActivity extends BaseActivity implements Player.Listener {

    private static final String EXTRA_VIDEO = "offline_video";
    private static final String POSITION_PREFIX = "offline_position_";

    private ActivityOfflinePlayerBinding mBinding;
    private ExoPlayer mPlayer;
    private OfflineVideo mVideo;

    public static void start(Context context, OfflineVideo video) {
        if (video == null) return;
        Intent intent = new Intent(context, OfflinePlaybackActivity.class);
        intent.putExtra(EXTRA_VIDEO, video.toJson());
        if (!(context instanceof android.app.Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityOfflinePlayerBinding.inflate(getLayoutInflater());
    }

    @Override
    protected boolean customWall() {
        return false;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Util.hideSystemUI(this);
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mVideo = OfflineVideo.from(getIntent().getStringExtra(EXTRA_VIDEO));
        if (mVideo == null || mVideo.getUrl().isEmpty()) {
            finish();
            return;
        }
        mBinding.title.setText(mVideo.getDisplayTitle());
        mBinding.back.setOnClickListener(v -> finish());
        mPlayer = new ExoPlayer.Builder(this).build();
        mPlayer.addListener(this);
        mBinding.player.setPlayer(mPlayer);
        MediaItem item = new MediaItem.Builder()
                .setUri(Uri.parse(mVideo.getUrl()))
                .setMimeType(mVideo.getMimeType())
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(mVideo.getDisplayTitle()).build())
                .build();
        MediaSource source = OfflineStore.offlineMediaSourceFactory().createMediaSource(item);
        mPlayer.setMediaSource(source);
        long position = Prefers.getLong(POSITION_PREFIX + mVideo.getId(), 0L);
        if (position > 0) mPlayer.seekTo(position);
        mPlayer.prepare();
        mPlayer.setPlayWhenReady(true);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && mPlayer != null) Util.hideSystemUI(this);
    }

    @Override
    public void onPlaybackStateChanged(int playbackState) {
        if (playbackState == Player.STATE_ENDED) {
            Prefers.put(POSITION_PREFIX + mVideo.getId(), 0L);
        }
    }

    @Override
    public void onPlayerError(@NonNull PlaybackException error) {
        Notify.show(R.string.offline_play_fail);
    }

    @Override
    protected void onStop() {
        savePosition();
        super.onStop();
    }

    private void savePosition() {
        if (mPlayer == null || mVideo == null) return;
        try {
            long position = mPlayer.getCurrentPosition();
            long duration = mPlayer.getDuration();
            if (position > 0 && duration > 0 && position < duration - 2000) {
                Prefers.put(POSITION_PREFIX + mVideo.getId(), position);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        if (mPlayer != null) {
            mPlayer.removeListener(this);
            mBinding.player.setPlayer(null);
            mPlayer.release();
            mPlayer = null;
        }
        super.onDestroy();
    }
}
