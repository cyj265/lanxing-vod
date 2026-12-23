package com.fongmi.android.tv.offline;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.fongmi.android.tv.bean.Result;
import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 单集离线任务的不可变快照。
 * <p>
 * 同时写入 Media3 的 DownloadRequest.data（持久化在 DefaultDownloadIndex）和 UI 侧 Intent，
 * 不依赖 Room 表；下载、刷新凭据、离线播放都以这份快照为准，避免拿到旧 headers 或串台。
 */
public final class OfflineVideo {

    private static final Gson GSON = new Gson();

    @SerializedName("id")
    private String id = "";
    @SerializedName("siteKey")
    private String siteKey = "";
    @SerializedName("siteName")
    private String siteName = "";
    @SerializedName("configUrl")
    private String configUrl = "";
    @SerializedName("vodId")
    private String vodId = "";
    @SerializedName("vodName")
    private String vodName = "";
    @SerializedName("vodPic")
    private String vodPic = "";
    @SerializedName("flag")
    private String flag = "";
    @SerializedName("episodeName")
    private String episodeName = "";
    @SerializedName("episodeUrl")
    private String episodeUrl = "";
    @SerializedName("url")
    private String url = "";
    @SerializedName("format")
    private String format = "";
    @SerializedName("headers")
    private Map<String, String> headers = new HashMap<>();
    @SerializedName("createdAt")
    private long createdAt;

    public static OfflineVideo create(String siteKey, String siteName, String configUrl, String vodId, String vodName, String vodPic, String flag, String episodeName, String episodeUrl) {
        OfflineVideo video = new OfflineVideo();
        video.id = taskId(siteKey, vodId, flag, episodeUrl);
        video.siteKey = safe(siteKey);
        video.siteName = safe(siteName);
        video.configUrl = safe(configUrl);
        video.vodId = safe(vodId);
        video.vodName = safe(vodName);
        video.vodPic = safe(vodPic);
        video.flag = safe(flag);
        video.episodeName = safe(episodeName);
        video.episodeUrl = safe(episodeUrl);
        video.createdAt = System.currentTimeMillis();
        return video;
    }

    /** 同一站源/影片/线路/剧集地址得到稳定 id，重复点击不会产生两份任务 */
    public static String taskId(String siteKey, String vodId, String flag, String episodeUrl) {
        String raw = safe(siteKey) + "\u0000" + safe(vodId) + "\u0000" + safe(flag) + "\u0000" + safe(episodeUrl);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(digest.length * 2);
            for (byte b : digest) builder.append(String.format("%02x", b));
            return builder.toString();
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    /** 用最新解析结果刷新直链与请求头；id/剧集信息保持不变，旧地址的缓存字节不会被挂到新地址上 */
    public OfflineVideo resolved(Result result) {
        OfflineVideo video = copy();
        video.url = safe(result.getRealUrl());
        video.format = safe(result.getFormat());
        video.headers = result.getHeader() == null ? new HashMap<>() : new HashMap<>(result.getHeader());
        return video;
    }

    public OfflineVideo copy() {
        OfflineVideo video = new OfflineVideo();
        video.id = id;
        video.siteKey = siteKey;
        video.siteName = siteName;
        video.configUrl = configUrl;
        video.vodId = vodId;
        video.vodName = vodName;
        video.vodPic = vodPic;
        video.flag = flag;
        video.episodeName = episodeName;
        video.episodeUrl = episodeUrl;
        video.url = url;
        video.format = format;
        video.headers = headers == null ? new HashMap<>() : new HashMap<>(headers);
        video.createdAt = createdAt;
        return video;
    }

    public String toJson() {
        return GSON.toJson(this);
    }

    public byte[] toBytes() {
        return toJson().getBytes(StandardCharsets.UTF_8);
    }

    @Nullable
    public static OfflineVideo from(byte[] data) {
        if (data == null || data.length == 0) return null;
        return from(new String(data, StandardCharsets.UTF_8));
    }

    @Nullable
    public static OfflineVideo from(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            OfflineVideo video = GSON.fromJson(json, OfflineVideo.class);
            return video == null || video.id == null || video.id.isEmpty() ? null : video;
        } catch (Exception e) {
            return null;
        }
    }

    public String getMimeType() {
        return OfflinePolicy.resolveMimeType(format, url);
    }

    public String getDisplayTitle() {
        String episode = episodeName == null ? "" : episodeName;
        String name = vodName == null ? "" : vodName;
        if (episode.isEmpty()) return name;
        if (name.isEmpty() || episode.equalsIgnoreCase(name)) return episode;
        return name + " · " + episode;
    }

    public Map<String, String> getHeaders() {
        return headers == null ? Collections.emptyMap() : Collections.unmodifiableMap(headers);
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    public String getId() {
        return safe(id);
    }

    public String getSiteKey() {
        return safe(siteKey);
    }

    public String getSiteName() {
        return safe(siteName);
    }

    public String getConfigUrl() {
        return safe(configUrl);
    }

    public String getVodId() {
        return safe(vodId);
    }

    public String getVodName() {
        return safe(vodName);
    }

    public String getVodPic() {
        return safe(vodPic);
    }

    public String getFlag() {
        return safe(flag);
    }

    public String getEpisodeName() {
        return safe(episodeName);
    }

    public String getEpisodeUrl() {
        return safe(episodeUrl);
    }

    public String getUrl() {
        return safe(url);
    }

    public String getFormat() {
        return safe(format);
    }

    public long getCreatedAt() {
        return createdAt;
    }

    @NonNull
    @Override
    public String toString() {
        // 不输出带签名的完整直链，避免进入日志
        return "OfflineVideo{id=" + id + ", name=" + vodName + ", episode=" + episodeName + "}";
    }
}
