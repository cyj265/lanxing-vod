package com.fongmi.android.tv.offline;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.exoplayer.offline.Download;
import androidx.media3.exoplayer.offline.DownloadManager;
import androidx.media3.exoplayer.offline.DownloadNotificationHelper;
import androidx.media3.exoplayer.offline.DownloadService;
import androidx.media3.exoplayer.scheduler.Scheduler;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.ui.activity.OfflineActivity;

import java.util.List;

/** 离线下载前台服务：Media3 负责续传与进度，通知栏常驻，系统限时终止时保留断点 */
public class OfflineService extends DownloadService {

    static final String CHANNEL_ID = "offline_downloads";
    private static final int FOREGROUND_ID = 4101;
    private static final long UPDATE_INTERVAL_MS = 3000L;

    public OfflineService() {
        super(FOREGROUND_ID, UPDATE_INTERVAL_MS, CHANNEL_ID, R.string.offline_notification_channel, 0);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // 新进程/服务重建时 DownloadManager 默认 paused，用户手动暂停或低空间暂停时保持暂停
        if (!OfflineManager.isPaused()) OfflineStore.downloadManager().resumeDownloads();
    }

    @NonNull
    @Override
    protected DownloadManager getDownloadManager() {
        return OfflineStore.downloadManager();
    }

    @Nullable
    @Override
    protected Scheduler getScheduler() {
        return null;
    }

    @NonNull
    @Override
    protected Notification getForegroundNotification(@NonNull List<Download> downloads, int notMetRequirements) {
        DownloadNotificationHelper helper = new DownloadNotificationHelper(this, CHANNEL_ID);
        return helper.buildProgressNotification(this, R.drawable.ic_notification, contentIntent(), CHANNEL_ID, downloads, notMetRequirements);
    }

    private PendingIntent contentIntent() {
        Intent intent = new Intent(this, OfflineActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public void onTimeout(int startId, int foregroundServiceType) {
        OfflineManager.onServiceTimeout();
        super.onTimeout(startId, foregroundServiceType);
    }
}
