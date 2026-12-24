package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityOfflineBinding;
import com.fongmi.android.tv.offline.OfflineItem;
import com.fongmi.android.tv.offline.OfflineManager;
import com.fongmi.android.tv.offline.OfflineVideo;
import com.fongmi.android.tv.ui.adapter.OfflineAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.dialog.GlassAlertDialogBuilder;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.Task;

import java.util.Collections;
import java.util.List;

public class OfflineActivity extends BaseActivity implements OfflineAdapter.OnClickListener {

    private ActivityOfflineBinding mBinding;
    private OfflineAdapter mAdapter;
    private boolean resumed;
    private boolean loading;

    /** 仅在有进行中任务时作为兜底轮询；下载事件由 OfflineManager 的监听器实时驱动 */
    private final Runnable refresher = () -> {
        if (resumed) load();
    };

    private final Runnable onDownloadEvent = () -> {
        if (!resumed) return;
        App.removeCallbacks(refresher);
        load();
    };

    public static void start(Context context) {
        Intent intent = new Intent(context, OfflineActivity.class);
        if (!(context instanceof android.app.Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityOfflineBinding.inflate(getLayoutInflater());
    }

    @Override
    protected boolean customWall() {
        return false;
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mBinding.toolbar.setNavigationOnClickListener(v -> finish());
        mBinding.recycler.setLayoutManager(new LinearLayoutManager(this));
        mBinding.recycler.setItemAnimator(null);
        mBinding.recycler.setAdapter(mAdapter = new OfflineAdapter(this));
        mBinding.toggleAll.setOnClickListener(v -> toggleAll());
        OfflineManager.warmUp();
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        OfflineManager.addUiListener(onDownloadEvent);
        load();
    }

    @Override
    protected void onPause() {
        resumed = false;
        OfflineManager.removeUiListener(onDownloadEvent);
        App.removeCallbacks(refresher);
        super.onPause();
    }

    private void load() {
        if (loading) return;
        loading = true;
        Task.execute(() -> {
            List<OfflineItem> items = OfflineManager.list();
            long bytes = OfflineManager.cacheBytes();
            App.post(() -> {
                loading = false;
                if (isFinishing() || isDestroyed()) return;
                render(items, bytes);
            });
        });
    }

    private void render(List<OfflineItem> items, long bytes) {
        mAdapter.setItems(items);
        boolean empty = items.isEmpty();
        boolean active = mAdapter.hasActive();
        mBinding.empty.setVisibility(empty ? View.VISIBLE : View.GONE);
        mBinding.recycler.setVisibility(empty ? View.GONE : View.VISIBLE);
        // 仅存在已完成/失败任务时没有可暂停/继续的对象，隐藏批量按钮；已暂停任务仍需显示「全部继续」
        mBinding.toggleAll.setVisibility(mAdapter.hasToggleable() ? View.VISIBLE : View.GONE);
        boolean paused = OfflineManager.isPaused();
        mBinding.toggleAll.setText(paused ? R.string.offline_resume_all : R.string.offline_pause_all);
        StringBuilder summary = new StringBuilder(ResUtilSummary(bytes, items.size()));
        if (OfflineManager.isTimedOut()) summary.append('\n').append(getString(R.string.offline_timeout_hint));
        else if (OfflineManager.isLowSpace()) summary.append('\n').append(getString(R.string.offline_low_space_hint));
        mBinding.summary.setText(summary);
        App.removeCallbacks(refresher);
        if (resumed && active) App.post(refresher, 1500);
    }

    private String ResUtilSummary(long bytes, int count) {
        return getString(R.string.offline_summary, count == 0 ? "0 B" : FileUtil.byteCountToDisplaySize(bytes), count);
    }

    private void toggleAll() {
        if (OfflineManager.isPaused()) {
            OfflineManager.resumeAll(this);
        } else {
            OfflineManager.pauseAll(this);
        }
        load();
    }

    @Override
    public void onPlay(OfflineVideo video) {
        OfflinePlaybackActivity.start(this, video);
    }

    @Override
    public void onRetry(OfflineVideo video) {
        OfflineManager.retry(this, video);
        load();
    }

    @Override
    public void onDelete(OfflineVideo video) {
        new GlassAlertDialogBuilder(this)
                .setTitle(R.string.offline_delete_title)
                .setMessage(video.getDisplayTitle())
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> {
                    OfflineManager.remove(this, video.getId());
                    load();
                })
                .show();
    }
}
