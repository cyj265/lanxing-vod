package com.fongmi.android.tv.ui.fragment;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.FragmentOfflineBinding;
import com.fongmi.android.tv.offline.OfflineItem;
import com.fongmi.android.tv.offline.OfflineManager;
import com.fongmi.android.tv.offline.OfflineVideo;
import com.fongmi.android.tv.ui.activity.OfflinePlaybackActivity;
import com.fongmi.android.tv.ui.adapter.OfflineAdapter;
import com.fongmi.android.tv.ui.base.BaseFragment;
import com.fongmi.android.tv.ui.dialog.GlassAlertDialogBuilder;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.Task;

import java.util.List;

/** 离线缓存页：作为首页导航内的 Fragment 常驻显示底栏 */
public class OfflineFragment extends BaseFragment implements OfflineAdapter.OnClickListener {

    private FragmentOfflineBinding mBinding;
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

    public static OfflineFragment newInstance() {
        return new OfflineFragment();
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return mBinding = FragmentOfflineBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        mBinding.empty.text.setText(R.string.offline_empty);
        mBinding.recycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        mBinding.recycler.setItemAnimator(null);
        mBinding.recycler.setAdapter(mAdapter = new OfflineAdapter(this));
        mBinding.toggleAll.setOnClickListener(v -> toggleAll());
        OfflineManager.warmUp();
        load();
    }

    @Override
    public void onResume() {
        super.onResume();
        resumed = true;
        OfflineManager.addUiListener(onDownloadEvent);
        load();
    }

    @Override
    public void onPause() {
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
                if (!isAdded() || getContext() == null) return;
                render(items, bytes);
            });
        });
    }

    private void render(List<OfflineItem> items, long bytes) {
        mAdapter.setItems(items);
        boolean empty = items.isEmpty();
        boolean active = mAdapter.hasActive();
        mBinding.empty.getRoot().setVisibility(empty ? View.VISIBLE : View.GONE);
        mBinding.recycler.setVisibility(empty ? View.GONE : View.VISIBLE);
        // 仅存在已完成/失败任务时没有可暂停/继续的对象，隐藏批量按钮；已暂停任务仍需显示「全部继续」
        mBinding.toggleAll.setVisibility(mAdapter.hasToggleable() ? View.VISIBLE : View.GONE);
        mBinding.toggleAll.setText(OfflineManager.isPaused() ? R.string.offline_resume_all : R.string.offline_pause_all);
        StringBuilder summary = new StringBuilder(getString(R.string.offline_summary, empty ? "0 B" : FileUtil.byteCountToDisplaySize(bytes), items.size()));
        if (OfflineManager.isTimedOut()) summary.append('\n').append(getString(R.string.offline_timeout_hint));
        else if (OfflineManager.isLowSpace()) summary.append('\n').append(getString(R.string.offline_low_space_hint));
        mBinding.summary.setText(summary);
        App.removeCallbacks(refresher);
        if (resumed && active) App.post(refresher, 1500);
    }

    private void toggleAll() {
        if (OfflineManager.isPaused()) OfflineManager.resumeAll(requireContext());
        else OfflineManager.pauseAll(requireContext());
        load();
    }

    @Override
    public void onPlay(OfflineVideo video) {
        OfflinePlaybackActivity.start(requireContext(), video);
    }

    @Override
    public void onRetry(OfflineVideo video) {
        OfflineManager.retry(requireContext(), video);
        load();
    }

    @Override
    public void onDelete(OfflineVideo video) {
        new GlassAlertDialogBuilder(requireContext())
                .setTitle(R.string.offline_delete_title)
                .setMessage(video.getDisplayTitle())
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> {
                    OfflineManager.remove(requireContext(), video.getId());
                    load();
                })
                .show();
    }
}
