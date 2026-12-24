package com.fongmi.android.tv.offline;

import java.util.Locale;

/**
 * 离线缓存的无 Android 依赖策略：MIME 推断、空间门槛、错误分类。
 * 抽成纯静态方法，便于 JVM 单测直接覆盖。
 */
public final class OfflinePolicy {

    public static final String MIME_HLS = "application/x-mpegURL";
    public static final String MIME_DASH = "application/dash+xml";
    public static final String MIME_MP4 = "video/mp4";

    /** 新建缓存任务至少预留 128MB，避免刚下载就把设备写满 */
    public static final long MIN_FREE_TO_START = 128L * 1024 * 1024;
    /** 下载中低于 64MB 立即暂停，给系统留出周转空间 */
    public static final long MIN_FREE_TO_CONTINUE = 64L * 1024 * 1024;

    public enum Space {
        OK, LOW, CRITICAL
    }

    private OfflinePolicy() {
    }

    public static Space classifySpace(long availableBytes) {
        if (availableBytes < MIN_FREE_TO_CONTINUE) return Space.CRITICAL;
        if (availableBytes < MIN_FREE_TO_START) return Space.LOW;
        return Space.OK;
    }

    /** 仅 HTTP(S) 点播直链可缓存；本地文件、rtmp、rtsp、magnet 等一律拒绝 */
    public static boolean isSupportedUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    public static boolean isSupported(boolean needParse, boolean hasDrm, String url) {
        return !needParse && !hasDrm && isSupportedUrl(url);
    }

    /**
     * 返回缓存不支持的原因；null 表示可缓存。
     * 文案只说明类别，不回显带签名参数的原始 URL。
     */
    public static String rejectReason(boolean needParse, boolean hasDrm, String url) {
        if (hasDrm) return "DRM";
        if (needParse) return "PARSE";
        if (!isSupportedUrl(url)) return "URL";
        return null;
    }

    public static String resolveMimeType(String format, String url) {
        String f = format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
        String u = url == null ? "" : url.trim().toLowerCase(Locale.ROOT);
        if (f.contains("mpegurl") || f.contains("m3u8") || f.contains("hls") || u.contains(".m3u8")) return MIME_HLS;
        if (f.contains("dash") || f.contains("mpd") || u.contains(".mpd")) return MIME_DASH;
        if (f.startsWith("video/")) return format.trim();
        if (f.contains("mp4") || f.contains("m4v") || f.isEmpty()) return MIME_MP4;
        if (f.contains("webm")) return "video/webm";
        if (f.contains("matroska") || f.contains("mkv")) return "video/x-matroska";
        if (f.contains("mp3")) return "audio/mpeg";
        if (f.contains("m4a")) return "audio/mp4";
        return MIME_MP4;
    }

    /** 签名地址过期/防盗链拒绝时刷新后重试 */
    public static boolean isAuthFailure(int httpCode) {
        return httpCode == 401 || httpCode == 403 || httpCode == 410;
    }

    /**
     * 进度百分比：HLS 分段下载的 Media3 percentDownloaded 会在播放列表刷新过程中先跳到 1.0，
     * 且 contentLength 可能为 -1（未知总长），故仅当总长已知时按已下载字节/总长计算并封顶 99%；
     * 总长未知时返回 -1 表示进度不确定（UI 显示不确定进度条 + 已下载字节），仅完成态返回 100%。
     */
    public static int progressPercent(boolean completed, long bytesDownloaded, long contentLength) {
        if (completed) return 100;
        if (contentLength > 0) return (int) Math.max(0, Math.min(99, Math.max(0, bytesDownloaded) * 100.0 / contentLength));
        return -1;
    }
}
