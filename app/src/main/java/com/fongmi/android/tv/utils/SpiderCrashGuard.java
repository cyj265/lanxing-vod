package com.fongmi.android.tv.utils;

/**
 * 站源 jar（DexClassLoader 动态加载）崩溃兜底。
 * <p>
 * 站源 jar 是用户自行配置、运行时动态加载的第三方代码，不在本工程源码内，
 * 其中某个站源在异步线程或 Handler 回调里抛异常时，SiteApi.safe() 这类同步
 * 包装覆盖不到，异常会直达默认 handler 造成整个 App 闪退（Bugly #8002 / #8004）。
 * <p>
 * 本守卫只拦截「能明确判定来自站源 jar、且不影响 App 主流程」的异常：
 * <ol>
 *   <li>#8004 UnsatisfiedLinkError：jar 里的 native 方法（如 MyCrypto.extDeJ）无实现；</li>
 *   <li>#8002 IllegalArgumentException：jar 里的 Dialog 在 Activity 销毁后 dismiss；</li>
 *   <li>#3056 NullPointerException：jar 内缓存的 Context 失效后调用 getSystemService；</li>
 *   <li>#3054 NetworkOnMainThreadException：jar 在主线程同步做网络请求；</li>
 *   <li>#2045 IllegalStateException：jar 内部校验 url 为空时直接抛出。</li>
 * </ol>
 * 其余异常一律透传给原 handler（CrashLog → CustomActivityOnCrash），照常落盘与上报。
 * 判定逻辑抽到纯静态方法 {@link #isJarNoise(Throwable)}，由 JVM 单测覆盖。
 */
public final class SpiderCrashGuard {

    private static final String SPIDER_PKG = "com.github.catvod.spider.";
    private static boolean installed;

    private SpiderCrashGuard() {
    }

    /**
     * 必须在所有其他 handler（CrashLog、Bugly、CustomActivityOnCrash）装完之后最后调用，
     * 才能包在最外层：先判定、命中则连上报一起吞，否则交给下层 handler。
     */
    public static void install() {
        if (installed) return;
        installed = true;
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            if (isJarNoise(throwable)) {
                AppLog.e("SpiderCrashGuard ignored jar crash on " + thread.getName(), throwable);
                return;
            }
            if (previous != null) previous.uncaughtException(thread, throwable);
            else android.os.Process.killProcess(android.os.Process.myPid());
        });
    }

    /**
     * 判定是否为可安全忽略的站源 jar 异常。仅做字符串与类型匹配，无 Android 依赖，
     * 便于 JVM 单测。
     */
    static boolean isJarNoise(Throwable t) {
        if (t == null) return false;
        String msg = t.getMessage();
        if (msg == null) msg = "";

        // #8004：No implementation found for ... com.github.catvod.spider.<Class>.<method>
        // 只吞「消息明确指向站源 spider 包」的 native 缺失，避免掩盖播放器/其他 so 的真实崩溃
        if (t instanceof UnsatisfiedLinkError && msg.contains(SPIDER_PKG)) return true;

        // #8002：View=DecorView@... of XxxActivity not attached to window manager
        // 必须栈顶业务帧来自 spider 包，且消息含窗口令牌失效特征；普通生命周期异常照常上报
        if (t instanceof IllegalArgumentException && msg.contains("not attached to window manager") && isSpiderOrigin(t)) return true;

        // #3056：站源 jar 内缓存的 Context 失效后调用 getSystemService，NPE 栈顶在 spider 包内
        if (t instanceof NullPointerException
                && msg.contains("android.content.Context.getSystemService")
                && msg.contains("on a null object reference")
                && isSpiderOrigin(t)) return true;

        // #3054：站源 jar 在主线程同步做网络请求，异常消息可能为空，只按类型 + 栈帧归属判定
        if (hasType(t, "android.os.NetworkOnMainThreadException") && isSpiderOrigin(t)) return true;

        // #2045：站源 jar 内部参数校验（url == null）直接抛 IllegalStateException
        if (t instanceof IllegalStateException && msg.contains("url == null") && isSpiderOrigin(t)) return true;

        return false;
    }

    /**
     * 从栈顶向下找第一个业务帧：先命中 spider 包才算站源 jar 引起；
     * 先命中主工程包则交回原 handler，平台/三方库帧（android、okhttp 等）直接跳过。
     */
    private static boolean isSpiderOrigin(Throwable t) {
        for (StackTraceElement frame : t.getStackTrace()) {
            String cls = frame.getClassName();
            if (cls.startsWith(SPIDER_PKG)) return true;
            if (cls.startsWith("com.fongmi.android.tv.")) return false;
        }
        return false;
    }

    /** 按类名沿继承链匹配，避免 JVM 单测直接加载 Android 框架异常类 */
    private static boolean hasType(Throwable t, String className) {
        for (Class<?> type = t.getClass(); type != null; type = type.getSuperclass()) {
            if (className.equals(type.getName())) return true;
        }
        return false;
    }
}
