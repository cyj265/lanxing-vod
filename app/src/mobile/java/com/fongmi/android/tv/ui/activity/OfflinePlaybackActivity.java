package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.ui.TimeBar;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityOfflinePlayerBinding;
import com.fongmi.android.tv.offline.OfflineStore;
import com.fongmi.android.tv.offline.OfflineVideo;
import com.fongmi.android.tv.playback.PlaybackAction;
import com.fongmi.android.tv.playback.PlaybackOrientation;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.SpeedSetting;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.CustomKeyDown;
import com.fongmi.android.tv.ui.dialog.GlassAlertDialogBuilder;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.utils.Prefers;

import java.util.ArrayList;
import java.util.List;

/**
 * 离线全屏播放：只从离线 SimpleCache 读取，上游直连故意失败，断网/源站删档都不影响已缓存内容。
 * 控制层复用在线 ViewControlVod / ViewWidgetVod / ViewProgress，保持全屏、锁屏、进度拖动、
 * 倍速、缩放、轨道、重播/循环、信息及手势 OSD 与在线播放器一致。
 */
public class OfflinePlaybackActivity extends BaseActivity implements Player.Listener, CustomKeyDown.Listener {

    private static final String EXTRA_VIDEO = "offline_video";
    private static final String POSITION_PREFIX = "offline_position_";
    private static final long CONTROL_HIDE_DELAY_MS = 3000L;

    private ActivityOfflinePlayerBinding mBinding;
    private ExoPlayer mPlayer;
    private OfflineVideo mVideo;
    private CustomKeyDown mKeyDown;
    private final Runnable hideControlTask = this::hideControl;

    private boolean fullscreen;
    private boolean lock;
    private boolean rotate;
    private boolean portraitVideo;
    private int scale;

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
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mVideo = OfflineVideo.from(getIntent().getStringExtra(EXTRA_VIDEO));
        if (mVideo == null || mVideo.getUrl().isEmpty()) {
            finish();
            return;
        }
        initControl();
        initPlayer();
    }

    private void initControl() {
        mBinding.control.getRoot().setVisibility(View.GONE);
        hideOnlineOnlyControls();
        mBinding.control.title.setText(mVideo.getDisplayTitle());
        mBinding.control.title.setVisibility(View.VISIBLE);
        mBinding.control.title.setSelected(true);
        mBinding.control.back.setOnClickListener(v -> finish());
        mBinding.control.info.setOnClickListener(v -> onInfo());
        mBinding.control.play.setOnClickListener(v -> checkPlay());
        mBinding.control.right.lock.setOnClickListener(v -> onLock());
        mBinding.control.right.rotate.setOnClickListener(v -> onRotate());
        mBinding.control.action.speed.setOnClickListener(v -> onSpeed());
        mBinding.control.action.speed.setOnLongClickListener(v -> onSpeedLong());
        mBinding.control.action.scale.setOnClickListener(v -> onScale());
        mBinding.control.action.replay.setOnClickListener(v -> onReplay());
        mBinding.control.action.repeat.setOnClickListener(v -> onRepeat());
        mBinding.control.action.reset.setOnClickListener(v -> onReset());
        mBinding.control.action.text.setOnClickListener(this::onTrack);
        mBinding.control.action.audio.setOnClickListener(this::onTrack);
        mBinding.control.action.video.setOnClickListener(this::onTrack);
        mBinding.control.seek.getTimeBar().addListener(new TimeBar.OnScrubListener() {
            @Override
            public void onScrubStart(@NonNull TimeBar timeBar, long position) {
                showControl();
            }

            @Override
            public void onScrubMove(@NonNull TimeBar timeBar, long position) {
                showControl();
            }

            @Override
            public void onScrubStop(@NonNull TimeBar timeBar, long position, boolean canceled) {
                if (!canceled && mPlayer != null) {
                    mPlayer.seekTo(position);
                    mPlayer.play();
                }
                showControl();
            }
        });
        mKeyDown = CustomKeyDown.create(this, mBinding.player);
        mBinding.player.setOnTouchListener((v, event) -> mKeyDown.onTouchEvent(event));
        scale = PlayerSetting.getScale();
        applyScale();
        checkRepeatImg();
        showControl();
    }

    /** 在线专属、离线无数据源的入口隐藏，其余与在线控制条保持一致 */
    private void hideOnlineOnlyControls() {
        mBinding.control.osd.setVisibility(View.GONE);
        mBinding.control.cast.setVisibility(View.GONE);
        mBinding.control.danmaku.setVisibility(View.GONE);
        mBinding.control.prev.setVisibility(View.GONE);
        mBinding.control.next.setVisibility(View.GONE);
        View action = mBinding.control.action.getRoot();
        int[] hide = {R.id.episodes, R.id.cache, R.id.qualityPick, R.id.parse, R.id.player,
                R.id.decode, R.id.danmaku, R.id.edition, R.id.chapter, R.id.opening, R.id.ending};
        for (int id : hide) {
            View child = action.findViewById(id);
            if (child != null) child.setVisibility(View.GONE);
        }
    }

    private void initPlayer() {
        mPlayer = new ExoPlayer.Builder(this).build();
        mPlayer.addListener(this);
        mBinding.player.setPlayer(mPlayer);
        mPlayer.setPlaybackParameters(new PlaybackParameters(SpeedSetting.getPlayback()));
        MediaItem item = new MediaItem.Builder()
                .setUri(Uri.parse(mVideo.getUrl()))
                .setMimeType(mVideo.getMimeType())
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(mVideo.getDisplayTitle()).build())
                .build();
        MediaSource source = OfflineStore.offlineMediaSourceFactory().createMediaSource(item);
        mPlayer.setMediaSource(source);
        mBinding.control.seek.setPlayer(mPlayer);
        long position = Prefers.getLong(POSITION_PREFIX + mVideo.getId(), 0L);
        if (position > 0) mPlayer.seekTo(position);
        mPlayer.prepare();
        mPlayer.setPlayWhenReady(true);
    }

    private void showControl() {
        if (mBinding == null) return;
        App.removeCallbacks(hideControlTask);
        mBinding.control.right.lock.setVisibility(fullscreen ? View.VISIBLE : View.GONE);
        mBinding.control.right.lock.setImageResource(lock ? R.drawable.ic_control_lock_on : R.drawable.ic_control_lock_off);
        mBinding.control.right.rotate.setVisibility(lock ? View.GONE : View.VISIBLE);
        mBinding.control.right.rotate.setImageResource(fullscreen ? R.drawable.ic_control_fullscreen_exit : R.drawable.ic_control_fullscreen);
        mBinding.control.top.setVisibility(lock ? View.GONE : View.VISIBLE);
        mBinding.control.back.setVisibility(lock ? View.GONE : View.VISIBLE);
        mBinding.control.center.setVisibility(lock ? View.GONE : View.VISIBLE);
        mBinding.control.bottom.setVisibility(lock ? View.GONE : View.VISIBLE);
        mBinding.control.getRoot().setVisibility(View.VISIBLE);
        mBinding.control.getRoot().animate().cancel();
        mBinding.control.getRoot().setAlpha(0f);
        mBinding.control.getRoot().animate().alpha(1f).setDuration(200).start();
        App.post(hideControlTask, CONTROL_HIDE_DELAY_MS);
    }

    private void hideControl() {
        App.removeCallbacks(hideControlTask);
        if (mBinding == null) return;
        View root = mBinding.control.getRoot();
        if (root.getVisibility() == View.GONE) return;
        root.animate().cancel();
        root.animate().alpha(0f).setDuration(180).withEndAction(() -> {
            if (root.getParent() != null) root.setVisibility(View.GONE);
            root.setAlpha(1f);
        }).start();
        hideOsd();
    }

    private void hideOsd() {
        mBinding.widget.seek.setVisibility(View.GONE);
        mBinding.widget.bright.setVisibility(View.GONE);
        mBinding.widget.volume.setVisibility(View.GONE);
        PlaybackAction.hideSpeedHint(mBinding.widget.message);
    }

    private void hideProgress() {
        mBinding.progress.getRoot().setVisibility(View.GONE);
    }

    private void checkPlay() {
        showControl();
        if (mPlayer == null) return;
        if (mPlayer.isPlaying()) mPlayer.pause();
        else mPlayer.play();
    }

    private void onLock() {
        lock = !lock;
        mKeyDown.setLock(lock);
        setRequestedOrientation(lock ? PlaybackOrientation.getLockOrientation(this, true, rotate) : getFullscreenOrientation());
        showControl();
    }

    private void onRotate() {
        if (fullscreen) exitFullscreen();
        else enterFullscreen();
    }

    private int getFullscreenOrientation() {
        if (!fullscreen) return ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT;
        return portraitVideo ? ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
    }

    private void enterFullscreen() {
        if (fullscreen) return;
        fullscreen = true;
        rotate = portraitVideo;
        Util.toggleFullscreen(this, true);
        setRequestedOrientation(getFullscreenOrientation());
        mKeyDown.resetScale();
        showControl();
    }

    private void exitFullscreen() {
        if (!fullscreen) return;
        fullscreen = false;
        rotate = false;
        Util.toggleFullscreen(this, false);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT);
        mKeyDown.resetScale();
        showControl();
    }

    private void onSpeed() {
        if (mPlayer == null) return;
        float current = mPlayer.getPlaybackParameters().speed;
        float[] presets = SpeedSetting.getPresets();
        String[] items = new String[presets.length];
        int checked = -1;
        for (int i = 0; i < presets.length; i++) {
            items[i] = SpeedSetting.format(presets[i]);
            if (Math.abs(presets[i] - current) < 0.01f) checked = i;
        }
        new GlassAlertDialogBuilder(this)
                .setTitle(R.string.play_speed)
                .setSingleChoiceItems(items, checked, (dialog, which) -> {
                    setSpeed(presets[which]);
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
        hideControl();
    }

    private boolean onSpeedLong() {
        if (mPlayer == null) return false;
        setSpeed(SpeedSetting.next(mPlayer.getPlaybackParameters().speed));
        showControl();
        return true;
    }

    private void setSpeed(float speed) {
        SpeedSetting.putPlayback(speed);
        if (mPlayer != null) mPlayer.setPlaybackParameters(new PlaybackParameters(speed));
        PlaybackAction.showSpeedHint(mBinding.widget.message, speed);
        App.post(() -> PlaybackAction.hideSpeedHint(mBinding.widget.message), 1200);
    }

    private void onScale() {
        String[] array = ResUtil.getStringArray(R.array.select_scale);
        if (mKeyDown.getScale() != 1.0f) mKeyDown.resetScale();
        else setScale(scale == array.length - 1 ? 0 : ++scale);
        showControl();
    }

    private void setScale(int value) {
        scale = Math.max(0, Math.min(ResUtil.getStringArray(R.array.select_scale).length - 1, value));
        applyScale();
    }

    private void applyScale() {
        mBinding.player.setResizeMode(scale);
        mBinding.control.action.scale.setText(ResUtil.getStringArray(R.array.select_scale)[scale]);
    }

    private void onReplay() {
        if (mPlayer == null) return;
        mPlayer.seekTo(0);
        mPlayer.play();
        showControl();
    }

    private void onReset() {
        Prefers.put(POSITION_PREFIX + mVideo.getId(), 0L);
        onReplay();
    }

    private void onRepeat() {
        if (mPlayer == null) return;
        mPlayer.setRepeatMode(mPlayer.getRepeatMode() == Player.REPEAT_MODE_ONE ? Player.REPEAT_MODE_OFF : Player.REPEAT_MODE_ONE);
        checkRepeatImg();
        showControl();
    }

    private void checkRepeatImg() {
        mBinding.control.action.repeat.setSelected(mPlayer != null && mPlayer.getRepeatMode() == Player.REPEAT_MODE_ONE);
    }

    private void onTrack(View view) {
        if (mPlayer == null) return;
        int type = Integer.parseInt(view.getTag().toString());
        CharSequence title = view instanceof TextView ? ((TextView) view).getText() : getString(R.string.offline_no_track);
        List<Tracks.Group> groups = new ArrayList<>();
        for (Tracks.Group group : mPlayer.getCurrentTracks().getGroups()) {
            if (group.getType() == type && group.isSupported()) groups.add(group);
        }
        if (groups.isEmpty()) {
            Notify.show(R.string.offline_no_track);
            return;
        }
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add(getString(R.string.control_off));
        actions.add(() -> mPlayer.setTrackSelectionParameters(new TrackSelectionParameters.Builder(this).setTrackTypeDisabled(type, true).build()));
        for (Tracks.Group group : groups) {
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) continue;
                Format format = group.getTrackFormat(i);
                String label = !TextUtils.isEmpty(format.label) ? format.label
                        : !TextUtils.isEmpty(format.language) ? format.language
                        : title + " " + labels.size();
                labels.add(label);
                final int index = i;
                actions.add(() -> mPlayer.setTrackSelectionParameters(new TrackSelectionParameters.Builder(this)
                        .clearOverridesOfType(type)
                        .setTrackTypeDisabled(type, false)
                        .addOverride(new TrackSelectionOverride(group.getMediaTrackGroup(), index))
                        .build()));
            }
        }
        if (labels.size() <= 1) {
            Notify.show(R.string.offline_no_track);
            return;
        }
        new GlassAlertDialogBuilder(this)
                .setTitle(title)
                .setItems(labels.toArray(new CharSequence[0]), (dialog, which) -> {
                    if (which >= 0 && which < actions.size()) actions.get(which).run();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
        hideControl();
    }

    private void onInfo() {
        Format video = mPlayer == null ? null : mPlayer.getVideoFormat();
        String resolution = video != null && video.width > 0 && video.height > 0 ? video.width + "x" + video.height : getString(R.string.offline_unknown);
        String format = video != null && !TextUtils.isEmpty(video.sampleMimeType) ? video.sampleMimeType : getString(R.string.offline_unknown);
        long duration = mPlayer == null ? 0 : mPlayer.getDuration();
        new GlassAlertDialogBuilder(this)
                .setTitle(mVideo.getDisplayTitle())
                .setMessage(getString(R.string.offline_media_info, mVideo.getDisplayTitle(),
                        duration > 0 ? Util.timeMs(duration) : getString(R.string.offline_unknown), resolution, format))
                .setPositiveButton(R.string.dialog_positive, null)
                .show();
        hideControl();
    }

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
        if (isPlaying) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    public void onPlaybackStateChanged(int playbackState) {
        mBinding.progress.getRoot().setVisibility(playbackState == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
        if (playbackState == Player.STATE_READY) mBinding.widget.error.setVisibility(View.GONE);
        if (playbackState == Player.STATE_ENDED) Prefers.put(POSITION_PREFIX + mVideo.getId(), 0L);
    }

    @Override
    public void onVideoSizeChanged(@NonNull VideoSize size) {
        portraitVideo = size.height > size.width;
        if (size.width > 0 && size.height > 0) {
            mBinding.control.resolution.setText(size.width + "x" + size.height);
            mBinding.control.resolution.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onTracksChanged(@NonNull Tracks tracks) {
        updateTrackButton(mBinding.control.action.text, tracks, androidx.media3.common.C.TRACK_TYPE_TEXT);
        updateTrackButton(mBinding.control.action.audio, tracks, androidx.media3.common.C.TRACK_TYPE_AUDIO);
        updateTrackButton(mBinding.control.action.video, tracks, androidx.media3.common.C.TRACK_TYPE_VIDEO);
    }

    private void updateTrackButton(TextView button, Tracks tracks, int type) {
        boolean visible = false;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != type || !group.isSupported()) continue;
            for (int i = 0; i < group.length; i++) if (group.isTrackSupported(i)) visible = true;
        }
        button.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onPlayerError(@NonNull PlaybackException error) {
        hideProgress();
        mBinding.widget.error.setText(R.string.offline_play_fail);
        mBinding.widget.error.setVisibility(View.VISIBLE);
        Notify.show(R.string.offline_play_fail);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (fullscreen) {
            Util.hideSystemUI(this);
            if (!lock && !portraitVideo && newConfig.orientation == Configuration.ORIENTATION_PORTRAIT) exitFullscreen();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && fullscreen) Util.hideSystemUI(this);
    }

    @Override
    protected void onBackInvoked() {
        if (isVisible(mBinding.control.getRoot())) hideControl();
        else if (fullscreen && !lock) exitFullscreen();
        else finish();
    }

    @Override
    public void onSeeking(long time) {
        if (mPlayer == null) return;
        long target = Math.max(0, mPlayer.getCurrentPosition() + time);
        mBinding.widget.action.setImageResource(time > 0 ? R.drawable.ic_widget_forward : R.drawable.ic_widget_rewind);
        mBinding.widget.time.setText(Util.timeMs(target));
        mBinding.widget.seek.setVisibility(View.VISIBLE);
        hideProgress();
    }

    @Override
    public void onSeekEnd(long time) {
        if (mPlayer == null) return;
        long duration = mPlayer.getDuration();
        long target = Math.max(0, mPlayer.getCurrentPosition() + time);
        mPlayer.seekTo(duration > 0 ? Math.min(target, duration) : target);
    }

    @Override
    public void onSpeedUp() {
        if (mPlayer == null || !mPlayer.isPlaying()) return;
        float speed = SpeedSetting.getLongPress();
        mPlayer.setPlaybackParameters(new PlaybackParameters(speed));
        PlaybackAction.showSpeedHint(mBinding.widget.message, speed);
    }

    @Override
    public void onSpeedEnd() {
        if (mPlayer == null) return;
        mPlayer.setPlaybackParameters(new PlaybackParameters(SpeedSetting.getPlayback()));
        PlaybackAction.hideSpeedHint(mBinding.widget.message);
    }

    @Override
    public void onBright(int progress) {
        mBinding.widget.bright.setVisibility(View.VISIBLE);
        mBinding.widget.brightProgress.setProgress(progress);
        mBinding.widget.brightIcon.setImageResource(progress < 35 ? R.drawable.ic_widget_bright_low
                : progress < 70 ? R.drawable.ic_widget_bright_medium : R.drawable.ic_widget_bright_high);
    }

    @Override
    public void onVolume(int progress) {
        mBinding.widget.volume.setVisibility(View.VISIBLE);
        mBinding.widget.volumeProgress.setProgress(progress);
        mBinding.widget.volumeIcon.setImageResource(progress < 35 ? R.drawable.ic_widget_volume_low
                : progress < 70 ? R.drawable.ic_widget_volume_medium : R.drawable.ic_widget_volume_high);
    }

    @Override
    public void onFlingUp() {
        showControl();
    }

    @Override
    public void onFlingDown() {
        showControl();
    }

    @Override
    public void onSingleTap() {
        if (isVisible(mBinding.control.getRoot())) hideControl();
        else showControl();
    }

    @Override
    public void onDoubleTap() {
        if (lock || mPlayer == null) return;
        if (!fullscreen) {
            enterFullscreen();
        } else if (mPlayer.isPlaying()) {
            showControl();
            mPlayer.pause();
        } else {
            hideControl();
            mPlayer.play();
        }
    }

    @Override
    public void onTouchEnd() {
        hideOsd();
    }

    @Override
    protected void onStop() {
        savePosition();
        if (mPlayer != null) mPlayer.pause();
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
        App.removeCallbacks(hideControlTask);
        if (mPlayer != null) {
            mPlayer.removeListener(this);
            if (mBinding != null) {
                mBinding.player.setPlayer(null);
                mBinding.control.seek.setPlayer(null);
            }
            mPlayer.release();
            mPlayer = null;
        }
        super.onDestroy();
    }
}
