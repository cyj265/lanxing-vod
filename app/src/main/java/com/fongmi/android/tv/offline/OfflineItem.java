package com.fongmi.android.tv.offline;

import androidx.media3.exoplayer.offline.Download;

/** UI 列表项：离线快照 + Media3 下载状态。状态以 DownloadManager 的持久化索引为准。 */
public final class OfflineItem {

    private final OfflineVideo video;
    private final int state;
    private final long bytesDownloaded;
    private final long contentLength;
    private final int failureReason;
    private final int stopReason;
    private final float percentDownloaded;
    private final long updateTimeMs;

    private OfflineItem(OfflineVideo video, Download download) {
        this.video = video;
        this.state = download.state;
        this.bytesDownloaded = Math.max(0, download.getBytesDownloaded());
        this.contentLength = download.contentLength;
        this.failureReason = download.failureReason;
        this.stopReason = download.stopReason;
        this.percentDownloaded = download.getPercentDownloaded();
        this.updateTimeMs = download.updateTimeMs;
    }

    public static OfflineItem from(Download download) {
        if (download == null) return null;
        OfflineVideo video = OfflineVideo.from(download.request.data);
        return video == null ? null : new OfflineItem(video, download);
    }

    public OfflineVideo getVideo() {
        return video;
    }

    public int getState() {
        return state;
    }

    public long getBytesDownloaded() {
        return bytesDownloaded;
    }

    public long getContentLength() {
        return contentLength;
    }

    public int getFailureReason() {
        return failureReason;
    }

    public int getStopReason() {
        return stopReason;
    }

    public long getUpdateTimeMs() {
        return updateTimeMs;
    }

    public boolean isCompleted() {
        return state == Download.STATE_COMPLETED;
    }

    public boolean isActive() {
        return state == Download.STATE_QUEUED || state == Download.STATE_DOWNLOADING || state == Download.STATE_RESTARTING;
    }

    public boolean isFailed() {
        return state == Download.STATE_FAILED;
    }

    public boolean isStopped() {
        return state == Download.STATE_STOPPED;
    }

    public int getProgressPercent() {
        if (isCompleted()) return 100;
        if (percentDownloaded >= 0f) return Math.max(0, Math.min(100, Math.round(percentDownloaded * 100f)));
        if (contentLength > 0) return (int) Math.max(0, Math.min(100, bytesDownloaded * 100 / contentLength));
        return 0;
    }
}
