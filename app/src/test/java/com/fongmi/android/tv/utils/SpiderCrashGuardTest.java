package com.fongmi.android.tv.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * SpiderCrashGuard 判定逻辑回归网。
 * 正例锁住 Bugly #8004 / #8002 能被吞；反例确保主工程与播放器真实崩溃不被误吞。
 */
public class SpiderCrashGuardTest {

    private static StackTraceElement frame(String cls, String method, int line) {
        return new StackTraceElement(cls, method, "SourceFile", line);
    }

    @Test
    public void nullThrowableIgnored() {
        assertFalse(SpiderCrashGuard.isJarNoise(null));
    }

    @Test
    public void noMessageIgnored() {
        assertFalse(SpiderCrashGuard.isJarNoise(new UnsatisfiedLinkError()));
    }

    @Test
    public void nativeMissingInSpiderSwallowed() {
        UnsatisfiedLinkError e = new UnsatisfiedLinkError(
                "No implementation found for byte[] com.github.catvod.spider.MyCrypto.extDeJ ([B) (tried Java_com_github_catvod_spider_MyCrypto_extDeJ)");
        e.setStackTrace(new StackTraceElement[]{
                frame("com.github.catvod.spider.MyCrypto", "extDeJ", 0),
                frame("com.github.catvod.spider.Source", "parse", 42)
        });
        assertTrue(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void nativeMissingOutsideSpiderNotSwallowed() {
        // 播放器 so 缺失必须照常上报，不能因为同类型就吞
        UnsatisfiedLinkError e = new UnsatisfiedLinkError("No implementation found for com.fongmi.android.tv.player.Native");
        e.setStackTrace(new StackTraceElement[]{
                frame("com.fongmi.android.tv.player.extractor.Force", "stop", 1)
        });
        assertFalse(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void dialogDismissInSpiderSwallowed() {
        IllegalArgumentException e = new IllegalArgumentException(
                "View=DecorView@a1b2c3 of VideoActivity not attached to window manager");
        e.setStackTrace(new StackTraceElement[]{
                frame("android.view.WindowManagerGlobal", "addView", 1),
                frame("com.github.catvod.spider.CookieLoginDialog", "p", 12),
                frame("android.os.Handler", "handleCallback", 1)
        });
        assertTrue(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void dialogDismissInAppNotSwallowed() {
        // 主工程自己的弹窗生命周期异常必须照常上报
        IllegalArgumentException e = new IllegalArgumentException(
                "View=DecorView@x of DetailActivity not attached to window manager");
        e.setStackTrace(new StackTraceElement[]{
                frame("com.fongmi.android.tv.ui.dialog.HistoryDialog", "show", 20),
                frame("android.os.Handler", "handleCallback", 1)
        });
        assertFalse(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void unrelatedIllegalArgumentNotSwallowed() {
        IllegalArgumentException e = new IllegalArgumentException("bad argument");
        assertFalse(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void cachedContextNpeInSpiderSwallowed() {
        // Bugly #3056：站源 jar 缓存的 Context 失效后调用 getSystemService
        NullPointerException e = new NullPointerException(
                "Attempt to invoke virtual method 'java.lang.Object android.content.Context.getSystemService(java.lang.String)' on a null object reference");
        e.setStackTrace(new StackTraceElement[]{
                frame("com.github.catvod.spider.merge.q.s", "q", 0),
                frame("android.os.Handler", "handleCallback", 1),
                frame("android.os.Looper", "loop", 1)
        });
        assertTrue(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void cachedContextNpeInAppNotSwallowed() {
        NullPointerException e = new NullPointerException(
                "Attempt to invoke virtual method 'java.lang.Object android.content.Context.getSystemService(java.lang.String)' on a null object reference");
        e.setStackTrace(new StackTraceElement[]{
                frame("com.fongmi.android.tv.ui.activity.VideoActivity", "initView", 10),
                frame("android.os.Handler", "handleCallback", 1)
        });
        assertFalse(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void unrelatedNpeNotSwallowed() {
        NullPointerException e = new NullPointerException("some field is null");
        e.setStackTrace(new StackTraceElement[]{frame("com.github.catvod.spider.Source", "parse", 1)});
        assertFalse(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void networkOnMainThreadInSpiderSwallowed() {
        // Bugly #3054：异常消息为空，栈顶经过平台/okhttp 帧后落到站源 jar
        android.os.NetworkOnMainThreadException e = new android.os.NetworkOnMainThreadException();
        e.setStackTrace(new StackTraceElement[]{
                frame("android.os.StrictMode", "onNetwork", 1),
                frame("okhttp3.internal.connection.RealCall", "execute", 1),
                frame("com.github.catvod.spider.merge.n.r", "s", 0),
                frame("android.os.Handler", "handleCallback", 1)
        });
        assertTrue(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void networkOnMainThreadInAppNotSwallowed() {
        android.os.NetworkOnMainThreadException e = new android.os.NetworkOnMainThreadException();
        e.setStackTrace(new StackTraceElement[]{
                frame("okhttp3.internal.connection.RealCall", "execute", 1),
                frame("com.fongmi.android.tv.utils.Download", "run", 1)
        });
        assertFalse(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void illegalStateUrlNullInSpiderSwallowed() {
        // Bugly #2045：站源 jar 内部校验 url 为空
        IllegalStateException e = new IllegalStateException("url == null");
        e.setStackTrace(new StackTraceElement[]{
                frame("com.github.catvod.spider.merge.a.v", "f", 0),
                frame("android.os.Handler", "handleCallback", 1)
        });
        assertTrue(SpiderCrashGuard.isJarNoise(e));
    }

    @Test
    public void illegalStateUrlNullInAppNotSwallowed() {
        IllegalStateException e = new IllegalStateException("url == null");
        e.setStackTrace(new StackTraceElement[]{
                frame("com.fongmi.android.tv.player.PlayerManager", "start", 1)
        });
        assertFalse(SpiderCrashGuard.isJarNoise(e));
    }
}
