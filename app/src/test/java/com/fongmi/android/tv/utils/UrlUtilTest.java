package com.fongmi.android.tv.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * UrlUtil 空值守卫回归网。Bugly #2043：uri(String) 直接对 null 调 trim() 导致空指针，
 * 这里锁死归一化阶段的空值回退与非空行为不变。uri() 依赖 android.net.Uri，JVM 单测
 * 无法加载，因此直接测可判定的纯逻辑 normalize()。
 */
public class UrlUtilTest {

    @Test
    public void normalizeNullFallsBackToEmpty() {
        assertEquals("", UrlUtil.normalize(null));
    }

    @Test
    public void normalizeEmptyStringStaysEmpty() {
        assertEquals("", UrlUtil.normalize(""));
    }

    @Test
    public void normalizeBlankStringBecomesEmpty() {
        assertEquals("", UrlUtil.normalize("   "));
        assertEquals("", UrlUtil.normalize("\t\n  "));
    }

    @Test
    public void normalizeTrimsAndRemovesBackslashes() {
        assertEquals("https://example.com/a.m3u8", UrlUtil.normalize("  https://example.com/a.m3u8  "));
        assertEquals("/sdcardmovie.mp4", UrlUtil.normalize("  /sdcard\\movie.mp4  "));
        assertEquals("C:videotest.mp4", UrlUtil.normalize("C:\\video\\test.mp4"));
    }

    @Test
    public void normalizeKeepsAlreadyNormalUrlUnchanged() {
        assertEquals("http://127.0.0.1:7897/live.m3u8", UrlUtil.normalize("http://127.0.0.1:7897/live.m3u8"));
    }
}
