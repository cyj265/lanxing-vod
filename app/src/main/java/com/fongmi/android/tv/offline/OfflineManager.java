package com.fongmi.android.tv.offline;

import android.content.Context;
import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.offline.Download;
import androidx.media3.exoplayer.offline.DownloadCursor;
import androidx.media3.exoplayer.offline.DownloadManager;
import androidx.media3.exoplayer.offline.DownloadRequest;
import androidx.media3.exoplayer.offline.DownloadService;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.utils.AppLog;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.utils.Prefers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 离线缓存门面：解析单集直链、入队/暂停/删除、列表读取、空间保护与签名过期自动刷新一次。
 */
public final class OfflineManager {

    private static final String KEY_PAUSED = "offline_paused";
    private static final String KEY_LOW_SPACE = "offline_low_space";
    private static final String KEY_TIMEOUT = "offline_timeout";
    private static final long SPACE_CHECK_INTERVAL_MS = 3000;

    private static final Set<String> REFRESH_ATTEMPTED = ConcurrentHashMap.newKeySet();
    private static final Set<Runnable> UI_LISTENERS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static long lastSpaceCheck;

    private static final DownloadManager.Listener LISTENER = new DownloadManager.Listener() {
        @Override
        public void onDownloadsPausedChanged(DownloadManager manager, boolean downloadsPaused) {
            notifyUi();
        }

        @Override
        public void onDownloadChanged(DownloadManager manager, Download download, @Nullable Exception finalException) {
            long now = SystemClock.elapsedRealtime();
            if (now - lastSpaceCheck >= SPACE_CHECK_INTERVAL_MS) {
                lastSpaceCheck = now;
                if (OfflinePolicy.classifySpace(OfflineStore.availableBytes()) == OfflinePolicy.Space.CRITICAL
                        && (download.state == Download.STATE_DOWNLOADING || download.state == Download.STATE_QUEUED)) {
                    Prefers.put(KEY_LOW_SPACE, true);
                    manager.pauseDownloads();
                }
            }
            if (download.state == Download.STATE_FAILED && isAuthFailure(finalException) && REFRESH_ATTEMPTED.add(download.request.id)) {
                refreshAndRetry(download.request);
            }
            notifyUi();
        }

        @Override
        public void onDownloadRemoved(DownloadManager manager, Download download) {
            notifyUi();
        }

        @Override
        public void onIdle(DownloadManager manager) {
            notifyUi();
        }
    };

    private OfflineManager() {
    }

    /** 在主线程提前建好 DownloadManager，避免列表页从后台线程首次触发初始化 */
    public static void warmUp() {
        try {
            OfflineStore.downloadManager();
        } catch (Throwable e) {
            AppLog.e(e);
        }
    }

    public static DownloadManager.Listener listener() {
        return LISTENER;
    }

    /** 页面可见时订阅下载事件，空闲时零轮询；事件回调统一切回主线程 */
    public static void addUiListener(Runnable listener) {
        if (listener != null) UI_LISTENERS.add(listener);
    }

    public static void removeUiListener(Runnable listener) {
        if (listener != null) UI_LISTENERS.remove(listener);
    }

    private static void notifyUi() {
        if (UI_LISTENERS.isEmpty()) return;
        App.post(() -> {
            for (Runnable listener : UI_LISTENERS) {
                try {
                    listener.run();
                } catch (Throwable e) {
                    AppLog.e(e);
                }
            }
        });
    }

    public static boolean isPaused() {
        return Prefers.getBoolean(KEY_PAUSED) || Prefers.getBoolean(KEY_LOW_SPACE) || Prefers.getBoolean(KEY_TIMEOUT);
    }

    public static boolean isLowSpace() {
        return Prefers.getBoolean(KEY_LOW_SPACE);
    }

    public static boolean isTimedOut() {
        return Prefers.getBoolean(KEY_TIMEOUT);
    }

    /** 解析当前选集的播放直链并加入 Media3 下载队列（前台服务执行） */
    public static void enqueue(OfflineVideo draft) {
        if (draft == null || draft.getId().isEmpty() || draft.getEpisodeUrl().isEmpty()) {
            Notify.show(R.string.offline_no_episode);
            return;
        }
        Notify.show(R.string.offline_resolving);
        Task.execute(() -> {
            if (OfflinePolicy.classifySpace(OfflineStore.availableBytes()) != OfflinePolicy.Space.OK) {
                postToast(R.string.offline_space_low);
                return;
            }
            try {
                Result result = SiteApi.playerContent(draft.getSiteKey(), draft.getFlag(), draft.getEpisodeUrl());
                String reason = OfflinePolicy.rejectReason(result.needParse(), result.getDrm() != null, result.getRealUrl());
                if (reason != null) {
                    postToast(rejectMessage(reason));
                    return;
                }
                OfflineVideo video = draft.resolved(result);
                DownloadRequest request = OfflineStore.buildRequest(video);
                App.post(() -> addRequest(video.getId(), request));
            } catch (Throwable e) {
                AppLog.e(e);
                postToast(R.string.offline_resolve_fail);
            }
        });
    }

    /** 失败项重试：先移除旧任务（连同旧签名地址的缓存），再按快照重新解析 */
    public static void retry(Context context, OfflineVideo video) {
        if (video == null) return;
        REFRESH_ATTEMPTED.remove(video.getId());
        try {
            DownloadService.sendRemoveDownload(context, OfflineService.class, video.getId(), false);
        } catch (Throwable e) {
            AppLog.e(e);
        }
        enqueue(video);
    }

    private static void addRequest(String id, DownloadRequest request) {
        try {
            REFRESH_ATTEMPTED.remove(id);
            Prefers.put(KEY_PAUSED, false);
            Prefers.put(KEY_TIMEOUT, false);
            Prefers.put(KEY_LOW_SPACE, false);
            DownloadManager manager = OfflineStore.downloadManager();
            DownloadService.sendAddDownload(App.get(), OfflineService.class, request, true);
            manager.resumeDownloads();
            Notify.show(R.string.offline_enqueued);
        } catch (Throwable e) {
            AppLog.e(e);
            Notify.show(R.string.offline_enqueue_fail);
        }
    }

    public static void pauseAll(Context context) {
        try {
            Prefers.put(KEY_PAUSED, true);
            Prefers.put(KEY_LOW_SPACE, false);
            Prefers.put(KEY_TIMEOUT, false);
            OfflineStore.downloadManager().pauseDownloads();
            DownloadService.sendPauseDownloads(context, OfflineService.class, false);
        } catch (Throwable e) {
            AppLog.e(e);
        }
    }

    public static boolean resumeAll(Context context) {
        try {
            if (OfflinePolicy.classifySpace(OfflineStore.availableBytes()) == OfflinePolicy.Space.CRITICAL) {
                Prefers.put(KEY_LOW_SPACE, true);
                Notify.show(R.string.offline_space_low);
                return false;
            }
            Prefers.put(KEY_PAUSED, false);
            Prefers.put(KEY_LOW_SPACE, false);
            Prefers.put(KEY_TIMEOUT, false);
            OfflineStore.downloadManager().resumeDownloads();
            DownloadService.sendResumeDownloads(context, OfflineService.class, false);
            return true;
        } catch (Throwable e) {
            AppLog.e(e);
            return false;
        }
    }

    public static void remove(Context context, String id) {
        if (id == null || id.isEmpty()) return;
        try {
            REFRESH_ATTEMPTED.remove(id);
            DownloadService.sendRemoveDownload(context, OfflineService.class, id, false);
        } catch (Throwable e) {
            AppLog.e(e);
        }
    }

    public static void removeAll(Context context) {
        try {
            REFRESH_ATTEMPTED.clear();
            Prefers.put(KEY_PAUSED, false);
            Prefers.put(KEY_LOW_SPACE, false);
            Prefers.put(KEY_TIMEOUT, false);
            DownloadService.sendRemoveAllDownloads(context, OfflineService.class, false);
        } catch (Throwable e) {
            AppLog.e(e);
        }
    }

    public static List<OfflineItem> list() {
        List<OfflineItem> items = new ArrayList<>();
        try (DownloadCursor cursor = OfflineStore.downloadManager().getDownloadIndex().getDownloads()) {
            while (cursor.moveToNext()) {
                OfflineItem item = OfflineItem.from(cursor.getDownload());
                if (item != null) items.add(item);
            }
        } catch (Throwable e) {
            AppLog.e(e);
        }
        items.sort((left, right) -> Long.compare(right.getUpdateTimeMs(), left.getUpdateTimeMs()));
        return items;
    }

    public static long cacheBytes() {
        try {
            return OfflineStore.cacheBytes();
        } catch (Throwable e) {
            return 0;
        }
    }

    /** 系统对 dataSync 前台服务限时终止后调用：保留已下字节，提示用户点继续续传 */
    static void onServiceTimeout() {
        try {
            Prefers.put(KEY_TIMEOUT, true);
            Prefers.put(KEY_PAUSED, false);
            OfflineStore.downloadManager().pauseDownloads();
        } catch (Throwable e) {
            AppLog.e(e);
        }
    }

    private static void refreshAndRetry(DownloadRequest request) {
        OfflineVideo snapshot = OfflineVideo.from(request.data);
        if (snapshot == null) return;
        Task.execute(() -> {
            try {
                Result result = SiteApi.playerContent(snapshot.getSiteKey(), snapshot.getFlag(), snapshot.getEpisodeUrl());
                String reason = OfflinePolicy.rejectReason(result.needParse(), result.getDrm() != null, result.getRealUrl());
                if (reason != null) return;
                DownloadRequest next = OfflineStore.buildRequest(snapshot.resolved(result));
                App.post(() -> {
                    try {
                        DownloadService.sendRemoveDownload(App.get(), OfflineService.class, request.id, false);
                        DownloadService.sendAddDownload(App.get(), OfflineService.class, next, true);
                        OfflineStore.downloadManager().resumeDownloads();
                    } catch (Throwable e) {
                        AppLog.e(e);
                    }
                });
            } catch (Throwable e) {
                AppLog.e(e);
            }
        });
    }

    private static boolean isAuthFailure(@Nullable Throwable exception) {
        for (Throwable t = exception; t != null; t = t.getCause()) {
            if (t instanceof HttpDataSource.InvalidResponseCodeException code && OfflinePolicy.isAuthFailure(code.responseCode)) return true;
        }
        return false;
    }

    private static int rejectMessage(String reason) {
        return switch (reason) {
            case "DRM" -> R.string.offline_unsupported_drm;
            case "PARSE" -> R.string.offline_unsupported_parse;
            default -> R.string.offline_unsupported_url;
        };
    }

    private static void postToast(int resId) {
        App.post(() -> Notify.show(resId));
    }
}
