package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.bean.Vod;

import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VodPlaybackControllerDetailEmptyTest {

    @Test
    public void emptySearchIdFromCollectDoesNotFinish() {
        Host host = new Host();
        host.vodId = "msearch:missing";
        VodPlaybackState state = new VodPlaybackState();
        state.setSources(List.of(new Vod()));

        VodPlaybackController controller = new VodPlaybackController(host.proxy(), state);
        controller.checkId();

        assertFalse("来自搜索页的详情为空时不应直接退出详情页", host.finish);
        assertEquals("测试影片", host.fallbackName);
        assertTrue(host.scheduled);
    }

    @Test
    public void blankIdFromCollectDoesNotFinish() {
        Host host = new Host();
        host.vodId = "";
        VodPlaybackState state = new VodPlaybackState();
        state.setSources(List.of(new Vod()));

        VodPlaybackController controller = new VodPlaybackController(host.proxy(), state);
        controller.checkId();

        assertFalse("空 id 也不应让搜索页闪退", host.finish);
        assertEquals("测试影片", host.fallbackName);
    }

    @Test
    public void normalIdFromCollectRequestsDetail() {
        Host host = new Host();
        host.vodId = "vod-123";
        VodPlaybackState state = new VodPlaybackState();

        VodPlaybackController controller = new VodPlaybackController(host.proxy(), state);
        controller.checkId();

        assertFalse(host.finish);
        assertEquals(1, host.requestDetailCount);
    }

    private static final class Host implements InvocationHandler {

        String vodId = "vod-123";
        boolean finish;
        boolean scheduled;
        String fallbackName;
        int requestDetailCount;

        VodPlaybackHost proxy() {
            return (VodPlaybackHost) Proxy.newProxyInstance(
                    VodPlaybackHost.class.getClassLoader(),
                    new Class<?>[]{VodPlaybackHost.class},
                    this);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "getVodKey" -> "site-1";
                case "getVodId" -> vodId;
                case "getVodName" -> "测试影片";
                case "isFromCollect" -> true;
                case "isSiteChangeable" -> false;
                case "finishVod" -> {
                    finish = true;
                    yield null;
                }
                case "renderFallbackName" -> {
                    fallbackName = (String) args[0];
                    yield null;
                }
                case "onDetailFallbackScheduled" -> {
                    scheduled = true;
                    yield null;
                }
                case "requestDetail" -> {
                    requestDetailCount++;
                    yield null;
                }
                default -> defaultValue(method.getReturnType());
            };
        }

        private static Object defaultValue(Class<?> type) {
            if (type == boolean.class) return false;
            if (type == long.class) return 0L;
            if (type == int.class) return 0;
            return null;
        }
    }
}
