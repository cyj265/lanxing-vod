package com.fongmi.android.tv.ui.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.media3.exoplayer.offline.Download;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterOfflineBinding;
import com.fongmi.android.tv.offline.OfflineItem;
import com.fongmi.android.tv.offline.OfflineManager;
import com.fongmi.android.tv.offline.OfflineVideo;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;
import java.util.List;

public class OfflineAdapter extends RecyclerView.Adapter<OfflineAdapter.ViewHolder> {

    public interface OnClickListener {
        void onPlay(OfflineVideo video);

        void onRetry(OfflineVideo video);

        void onDelete(OfflineVideo video);
    }

    private final List<OfflineItem> items = new ArrayList<>();
    private final OnClickListener listener;

    public OfflineAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    public void setItems(List<OfflineItem> list) {
        items.clear();
        if (list != null) items.addAll(list);
        notifyDataSetChanged();
    }

    public int size() {
        return items.size();
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public boolean hasActive() {
        for (OfflineItem item : items) if (item.isActive() && !item.isCompleted()) return true;
        return false;
    }

    /** 是否存在可暂停或可继续的任务；仅已完成/失败/移除中的任务不提供批量按钮 */
    public boolean hasToggleable() {
        for (OfflineItem item : items) {
            if (item.isCompleted() || item.isFailed() || item.getState() == Download.STATE_REMOVING) continue;
            return true;
        }
        return false;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(AdapterOfflineBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        OfflineItem item = items.get(position);
        OfflineVideo video = item.getVideo();
        Context context = holder.itemView.getContext();
        holder.binding.name.setText(video.getVodName());
        holder.binding.episode.setText(video.getEpisodeName().isEmpty() ? video.getSiteName() : video.getEpisodeName());
        boolean completed = item.isCompleted();
        holder.binding.play.setVisibility(completed ? android.view.View.VISIBLE : android.view.View.GONE);
        holder.binding.progress.setVisibility(completed ? android.view.View.GONE : android.view.View.VISIBLE);
        int percent = item.getProgressPercent();
        holder.binding.progress.setIndeterminate(percent < 0);
        if (percent >= 0) holder.binding.progress.setProgressCompat(percent, false);
        holder.binding.status.setText(statusText(context, item));
        ImgUtil.load(video.getVodName(), video.getVodPic(), holder.binding.image);
        holder.binding.play.setOnClickListener(v -> {
            if (item.isCompleted()) listener.onPlay(video);
        });
        holder.binding.delete.setOnClickListener(v -> listener.onDelete(video));
        holder.binding.getRoot().setOnClickListener(v -> {
            if (item.isCompleted()) listener.onPlay(video);
            else if (item.isFailed()) listener.onRetry(video);
        });
    }

    private String statusText(Context context, OfflineItem item) {
        if (item.isCompleted()) {
            return ResUtil.getString(R.string.offline_status_completed, size(item.getContentLength() > 0 ? item.getContentLength() : item.getBytesDownloaded()));
        }
        if (item.isFailed()) return ResUtil.getString(R.string.offline_status_failed);
        if (item.isStopped()) return OfflineManager.isLowSpace() ? ResUtil.getString(R.string.offline_status_low_space) : ResUtil.getString(R.string.offline_status_paused);
        if (item.getState() == Download.STATE_REMOVING) return ResUtil.getString(R.string.offline_status_removing);
        if (item.getState() == Download.STATE_QUEUED) return OfflineManager.isPaused() ? ResUtil.getString(R.string.offline_status_paused) : ResUtil.getString(R.string.offline_status_queued);
        if (item.getState() == Download.STATE_RESTARTING) return ResUtil.getString(R.string.offline_status_retrying);
        int percent = item.getProgressPercent();
        if (item.getContentLength() > 0) {
            return ResUtil.getString(R.string.offline_status_downloading_size, percent, size(item.getBytesDownloaded()), size(item.getContentLength()));
        }
        if (percent >= 0) return ResUtil.getString(R.string.offline_status_downloading, percent, size(item.getBytesDownloaded()));
        if (item.getBytesDownloaded() > 0) return ResUtil.getString(R.string.offline_status_downloading_bytes, size(item.getBytesDownloaded()));
        return ResUtil.getString(R.string.offline_status_downloading_waiting);
    }

    private static String size(long bytes) {
        return bytes <= 0 ? "0 B" : FileUtil.byteCountToDisplaySize(bytes);
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterOfflineBinding binding;

        ViewHolder(@NonNull AdapterOfflineBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
