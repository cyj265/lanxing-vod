package com.fongmi.android.tv.offline;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.FileDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.NoOpCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.offline.DefaultDownloadIndex;
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory;
import androidx.media3.exoplayer.offline.DownloadManager;
import androidx.media3.exoplayer.offline.DownloadRequest;
import androidx.media3.exoplayer.offline.Downloader;
import androidx.media3.exoplayer.scheduler.Requirements;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.exo.ExoMediaSourceFactory;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.net.OkHttp;

import java.io.File;
import java.io.IOException;
import java.util.Map;

/**
 * 离线缓存独立的存储与 Media3 基础设施。
 * 缓存目录与播放缓存（LRU Exo SimpleCache）、临时文件、局域网文件服务完全隔离，清理临时缓存不会误删离线内容。
 */
public final class OfflineStore {

    private static final String DIR_NAME = "offline-media";

    private static SimpleCache cache;
    private static DownloadManager downloadManager;

    private OfflineStore() {
    }

    public static synchronized File dir() {
        File dir = new File(App.get().getFilesDir(), DIR_NAME);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static long availableBytes() {
        return Math.max(0, FileUtil.getAvailableStorageSpace(dir()));
    }

    public static synchronized SimpleCache cache() {
        if (cache == null) cache = new SimpleCache(dir(), new NoOpCacheEvictor(), ExoMediaSourceFactory.getDatabaseProvider());
        return cache;
    }

    public static long cacheBytes() {
        return cache().getCacheSpace();
    }

    /**
     * 按任务快照里的 headers 构造下载器；
     * 每个请求单独建 CacheDataSource.Factory，避免把上一个站源的 Cookie/Referer 串给下一个任务。
     */
    public static synchronized DownloadManager downloadManager() {
        if (downloadManager != null) return downloadManager;
        DownloadManager manager = new DownloadManager(App.get(), new DefaultDownloadIndex(ExoMediaSourceFactory.getDatabaseProvider()), request -> {
            OfflineVideo video = OfflineVideo.from(request.data);
            CacheDataSource.Factory factory = downloadDataSourceFactory(video == null ? null : video.getHeaders());
            return new DefaultDownloaderFactory(factory, Task.executor()).createDownloader(request);
        });
        manager.setMaxParallelDownloads(1);
        manager.setMinRetryCount(2);
        manager.setRequirements(new Requirements(Requirements.NETWORK | Requirements.DEVICE_STORAGE_NOT_LOW));
        manager.addListener(OfflineManager.listener());
        downloadManager = manager;
        return manager;
    }

    /** 写缓存用：上游走带 headers 的 OkHttp 数据源，CacheDataSource 负责把结果落盘 */
    public static CacheDataSource.Factory downloadDataSourceFactory(Map<String, String> headers) {
        OkHttpDataSource.Factory upstream = new OkHttpDataSource.Factory(OkHttp.player());
        if (headers != null && !headers.isEmpty()) upstream.setDefaultRequestProperties(headers);
        return new CacheDataSource.Factory()
                .setCache(cache())
                .setCacheReadDataSourceFactory(new FileDataSource.Factory())
                .setUpstreamDataSourceFactory(upstream);
    }

    /** 离线只读播放：缓存缺失时上游直接失败，绝不偷偷回源站拉取或把旧字节混到新地址上 */
    public static MediaSource.Factory offlineMediaSourceFactory() {
        CacheDataSource.Factory factory = new CacheDataSource.Factory()
                .setCache(cache())
                .setCacheReadDataSourceFactory(new FileDataSource.Factory())
                .setUpstreamDataSourceFactory(FailingDataSource::new);
        return new DefaultMediaSourceFactory(factory);
    }

    public static MediaItem mediaItem(OfflineVideo video) {
        return new MediaItem.Builder()
                .setUri(Uri.parse(video.getUrl()))
                .setMimeType(video.getMimeType())
                .build();
    }

    public static DownloadRequest buildRequest(OfflineVideo video) {
        return new DownloadRequest.Builder(video.getId(), Uri.parse(video.getUrl()))
                .setMimeType(video.getMimeType())
                .setData(video.toBytes())
                .build();
    }

    public static Downloader createDownloader(DownloadRequest request) {
        OfflineVideo video = OfflineVideo.from(request.data);
        CacheDataSource.Factory factory = downloadDataSourceFactory(video == null ? null : video.getHeaders());
        return new DefaultDownloaderFactory(factory, Task.executor()).createDownloader(request);
    }

    private static final class FailingDataSource extends BaseDataSource {

        private FailingDataSource() {
            super(false);
        }

        @Override
        public long open(DataSpec dataSpec) throws IOException {
            throw new IOException("offline cache miss");
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            return C.RESULT_END_OF_INPUT;
        }

        @Override
        public Uri getUri() {
            return null;
        }

        @Override
        public void close() {
        }
    }
}
