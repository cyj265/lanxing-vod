package com.fongmi.android.tv.offline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class OfflinePolicyTest {

    @Test
    public void spaceThresholds() {
        assertEquals(OfflinePolicy.Space.CRITICAL, OfflinePolicy.classifySpace(OfflinePolicy.MIN_FREE_TO_CONTINUE - 1));
        assertEquals(OfflinePolicy.Space.LOW, OfflinePolicy.classifySpace(OfflinePolicy.MIN_FREE_TO_CONTINUE));
        assertEquals(OfflinePolicy.Space.LOW, OfflinePolicy.classifySpace(OfflinePolicy.MIN_FREE_TO_START - 1));
        assertEquals(OfflinePolicy.Space.OK, OfflinePolicy.classifySpace(OfflinePolicy.MIN_FREE_TO_START));
    }

    @Test
    public void mimeTypeInference() {
        assertEquals(OfflinePolicy.MIME_HLS, OfflinePolicy.resolveMimeType("", "https://cdn.example/a/index.m3u8?token=1"));
        assertEquals(OfflinePolicy.MIME_HLS, OfflinePolicy.resolveMimeType("application/x-mpegURL", "https://cdn.example/play"));
        assertEquals(OfflinePolicy.MIME_DASH, OfflinePolicy.resolveMimeType("", "https://cdn.example/manifest.mpd"));
        assertEquals(OfflinePolicy.MIME_MP4, OfflinePolicy.resolveMimeType("", "https://cdn.example/movie.mp4"));
        assertEquals("video/webm", OfflinePolicy.resolveMimeType("webm", "https://cdn.example/movie"));
        assertEquals("video/mp4", OfflinePolicy.resolveMimeType("mp4", "https://cdn.example/movie"));
    }

    @Test
    public void rejectsDrmParseAndNonHttp() {
        assertEquals("DRM", OfflinePolicy.rejectReason(false, true, "https://cdn.example/a.m3u8"));
        assertEquals("PARSE", OfflinePolicy.rejectReason(true, false, "https://cdn.example/a.m3u8"));
        assertEquals("URL", OfflinePolicy.rejectReason(false, false, "rtmp://live.example/a"));
        assertEquals("URL", OfflinePolicy.rejectReason(false, false, "file:///sdcard/a.mp4"));
        assertNull(OfflinePolicy.rejectReason(false, false, "https://cdn.example/a.m3u8"));
        assertTrue(OfflinePolicy.isSupported(false, false, "http://cdn.example/a.mp4"));
        assertFalse(OfflinePolicy.isSupported(true, false, "https://cdn.example/a.m3u8"));
        assertFalse(OfflinePolicy.isSupported(false, true, "https://cdn.example/a.m3u8"));
    }

    @Test
    public void authFailureCodes() {
        assertTrue(OfflinePolicy.isAuthFailure(401));
        assertTrue(OfflinePolicy.isAuthFailure(403));
        assertTrue(OfflinePolicy.isAuthFailure(410));
        assertFalse(OfflinePolicy.isAuthFailure(404));
        assertFalse(OfflinePolicy.isAuthFailure(500));
        assertFalse(OfflinePolicy.isAuthFailure(0));
    }

    @Test
    public void taskIdIsStableAndDistinct() {
        String a = OfflineVideo.taskId("site", "vod1", "flag", "https://example/e1");
        String b = OfflineVideo.taskId("site", "vod1", "flag", "https://example/e1");
        String c = OfflineVideo.taskId("site", "vod1", "flag", "https://example/e2");
        assertEquals(a, b);
        assertNotEquals(a, c);
        assertEquals(64, a.length());
    }

    @Test
    public void snapshotRoundTripKeepsMetadata() {
        OfflineVideo video = OfflineVideo.create("site", "源", "https://cfg", "vod1", "剧名", "https://pic", "线路", "第01集", "https://example/e1");
        OfflineVideo parsed = OfflineVideo.from(video.toBytes());
        assertNotNull(parsed);
        assertEquals(video.getId(), parsed.getId());
        assertEquals("剧名", parsed.getVodName());
        assertEquals("第01集", parsed.getEpisodeName());
        assertEquals("线路", parsed.getFlag());
        assertEquals("剧名 · 第01集", parsed.getDisplayTitle());
        assertNull(OfflineVideo.from("not-json"));
    }
}
