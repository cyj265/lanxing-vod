package com.fongmi.android.tv.ui.custom;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Choreographer;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.utils.ResUtil;

/**
 * 底部导航玻璃背景（液态玻璃观感）：
 * - Android 12+：RenderNode 离屏采样背后内容 + RenderEffect 高斯模糊（系统级实时模糊，性能优）
 * - 旧版本：缩小放大采样模糊降级
 * 统一叠加深色半透明玻璃底、顶部高光线与圆角描边，形成悬浮玻璃质感。
 * 仅由 HomeActivity 的底部导航使用。
 */
public class GlassDrawable extends Drawable {

    private static final int SCALE = 4;
    private static final float BLUR_RADIUS_DP = 52f;
    /** 玻璃壳圆角统一取 @dimen/radius_lg，与模糊半径分离 */
    private static final int SHADE_COLOR = 0x08000000;
    /** 高光/暗带两端渐隐范围，避免平截亮线在亮壁纸上显出硬边 */
    private static final float EDGE_FADE_DP = 24f;

    /**
     * 玻璃背景背后的内容变化并不频繁，没必要跟着 60fps 重绘整棵内容树。
     * 这里节流到 8fps（125ms 一帧），观感足够，开销约为原来的 1/7。
     */
    private static final long FRAME_INTERVAL_NS = 125_000_000L;

    private final View mContent;
    private final Paint mPaint;
    private final Paint mGlassPaint;
    private final Paint mLinePaint;
    private final Path mClipPath;
    private final RectF mClipRectF;
    private final RectF mGlassRectF;
    private final RectF mHighlightRectF;
    private final RectF mStrokeRectF;
    private final int[] mContentLoc;
    private final int[] mSelfLoc;
    private final Choreographer mChoreographer;
    private final Choreographer.FrameCallback mFrame;
    private final float mRadiusPx;
    private final float mCornerRadiusPx;
    private boolean mCircle;
    private final boolean mV31;

    private Bitmap mCache;
    private Canvas mCacheCanvas;
    private RenderNode mNode;
    private RenderEffect mBlur;
    private boolean mActive;
    private long mLastFrameTimeNs;

    public GlassDrawable(View content) {
        mContent = content;
        mPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        mGlassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        mGlassPaint.setColor(ResUtil.getColor(R.color.glass_bg));
        mLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        mClipPath = new Path();
        mClipRectF = new RectF();
        mGlassRectF = new RectF();
        mHighlightRectF = new RectF();
        mStrokeRectF = new RectF();
        mContentLoc = new int[2];
        mSelfLoc = new int[2];
        mRadiusPx = dp(BLUR_RADIUS_DP);
        mCornerRadiusPx = mContent.getResources().getDimension(R.dimen.radius_lg);
        mV31 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        if (mV31) initV31();
        mChoreographer = Choreographer.getInstance();
        mFrame = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                if (!mActive) return;
                if (frameTimeNanos - mLastFrameTimeNs >= FRAME_INTERVAL_NS) {
                    mLastFrameTimeNs = frameTimeNanos;
                    invalidateSelf();
                }
                mChoreographer.postFrameCallback(this);
            }
        };
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    private void initV31() {
        mNode = new RenderNode("glass-blur");
        mBlur = RenderEffect.createBlurEffect(mRadiusPx, mRadiusPx, Shader.TileMode.CLAMP);
        mNode.setRenderEffect(mBlur);
    }

    /** 页面可见时开启帧刷新，不可见时停止，避免空转。 */
    public void setActive(boolean active) {
        if (mActive == active) return;
        mActive = active;
        if (active) {
            mLastFrameTimeNs = 0;
            mChoreographer.postFrameCallback(mFrame);
        } else {
            mChoreographer.removeFrameCallback(mFrame);
        }
    }

    /** 页面销毁时调用，释放离屏缓存。 */
    public void release() {
        setActive(false);
        if (mCache != null) {
            mCache.recycle();
            mCache = null;
            mCacheCanvas = null;
        }
    }

    private float dp(float value) {
        return value * mContent.getResources().getDisplayMetrics().density;
    }

    /** 正圆轮廓（搜索圆钮）；默认圆角胶囊 */
    public void setCircle(boolean circle) {
        mCircle = circle;
        invalidateSelf();
    }

    private float radiusFor(Rect b) {
        return mCircle ? Math.min(b.width(), b.height()) * 0.5f : mCornerRadiusPx;
    }

    private void ensureCache(int w, int h) {
        if (mCache != null && mCache.getWidth() >= w && mCache.getHeight() >= h) return;
        if (mCache != null) mCache.recycle();
        mCache = Bitmap.createBitmap(Math.max(w, 1), Math.max(h, 1), Bitmap.Config.ARGB_8888);
        mCacheCanvas = new Canvas(mCache);
    }

    /** 取本 Drawable 所依附的 View：作为背景时 Callback 就是宿主 View。 */
    private View getHost() {
        Callback callback = getCallback();
        return callback instanceof View ? (View) callback : null;
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        if (mContent.getWidth() <= 0 || mContent.getHeight() <= 0) return;

        canvas.save();
        mClipRectF.set(b.left, b.top, b.right, b.bottom);
        mClipPath.rewind();
        float radius = radiusFor(b);
        mClipPath.addRoundRect(mClipRectF, radius, radius, Path.Direction.CW);
        canvas.clipPath(mClipPath);
        if (mV31) {
            drawV31(canvas, b);
        } else {
            drawLegacy(canvas, b);
        }
        drawGlassLayer(canvas, b, radius);
        canvas.restore();
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    private void drawV31(Canvas canvas, Rect b) {
        // Drawable 的 bounds 是宿主 View 的局部坐标（通常是 0,0,w,h），
        // 直接 translate(-b.left, -b.top) 等于没平移，采到的是内容区左上角而不是底栏背后的内容。
        // 必须用窗口坐标算出「底栏相对内容容器」的真实偏移。
        int offsetX = 0;
        int offsetY = 0;
        View host = getHost();
        if (host != null) {
            mContent.getLocationInWindow(mContentLoc);
            host.getLocationInWindow(mSelfLoc);
            offsetX = mSelfLoc[0] - mContentLoc[0];
            offsetY = mSelfLoc[1] - mContentLoc[1];
        }

        RecordingCanvas rc = mNode.beginRecording(b.width(), b.height());
        try {
            rc.save();
            rc.translate(-offsetX, -offsetY);
            mContent.draw(rc);
            rc.restore();
        } finally {
            mNode.endRecording();
        }
        canvas.drawRenderNode(mNode);
    }

    private void drawLegacy(Canvas canvas, Rect b) {
        int w = mContent.getWidth();
        int h = mContent.getHeight();
        int cw = w / SCALE;
        int ch = h / SCALE;
        ensureCache(cw, ch);
        // 复用缓存前必须擦除，否则半透明内容会逐帧叠加出残影
        mCache.eraseColor(Color.TRANSPARENT);

        mCacheCanvas.save();
        mCacheCanvas.scale(1f / SCALE, 1f / SCALE);
        mContent.draw(mCacheCanvas);
        mCacheCanvas.restore();

        int srcH = Math.min(mCache.getHeight(), b.height() / SCALE + 2);
        Rect src = new Rect(0, mCache.getHeight() - srcH, mCache.getWidth(), mCache.getHeight());
        canvas.drawBitmap(mCache, src, b, mPaint);
    }

    /**
     * 玻璃质感层：半透明底色 + 两端渐隐的柔和受光高光 + 下缘轻暗带 + 极淡圆角描边。
     * 高光不再是一条平截亮线，而是沿胶囊轴向由透明渐入渐出，与暗色玻璃及任意主题色融合。
     */
    private void drawGlassLayer(Canvas canvas, Rect b, float radius) {
        mGlassRectF.set(b.left, b.top, b.right, b.bottom);
        canvas.drawRoundRect(mGlassRectF, radius, radius, mGlassPaint);

        boolean vertical = b.height() > b.width();
        float fade = dp(EDGE_FADE_DP);
        float edge = dp(1.2f);
        float thick = dp(2f);
        int hairline = ResUtil.getColor(R.color.glass_hairline);
        mLinePaint.setStyle(Paint.Style.FILL);
        mLinePaint.setAlpha(0xFF);
        mLinePaint.setShader(null);

        if (vertical) {
            // 侧边 Rail：高光沿左缘、厚度暗带沿右缘（轴向随导航形态旋转）
            mHighlightRectF.set(b.left + dp(1), b.top + fade, b.left + edge + dp(1), b.bottom - fade);
            mLinePaint.setShader(new LinearGradient(0, mHighlightRectF.top, 0, mHighlightRectF.bottom,
                    new int[]{Color.TRANSPARENT, hairline, Color.TRANSPARENT}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        } else {
            mHighlightRectF.set(b.left + fade, b.top + dp(1), b.right - fade, b.top + edge + dp(1));
            mLinePaint.setShader(new LinearGradient(mHighlightRectF.left, 0, mHighlightRectF.right, 0,
                    new int[]{Color.TRANSPARENT, hairline, Color.TRANSPARENT}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        }
        canvas.drawRoundRect(mHighlightRectF, dp(1f), dp(1f), mLinePaint);

        // 与高光同轴向的极弱暗带，构成「亮侧受光、暗侧显厚」的厚度感，不压出额外色相
        if (vertical) mStrokeRectF.set(b.right - dp(4), b.top + fade, b.right - dp(1), b.bottom - fade);
        else mStrokeRectF.set(b.left + fade, b.bottom - dp(4), b.right - fade, b.bottom - dp(1));
        mLinePaint.setShader(null);
        if (vertical) mLinePaint.setShader(new LinearGradient(0, mStrokeRectF.top, 0, mStrokeRectF.bottom,
                new int[]{Color.TRANSPARENT, SHADE_COLOR, Color.TRANSPARENT}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        else mLinePaint.setShader(new LinearGradient(mStrokeRectF.left, 0, mStrokeRectF.right, 0,
                new int[]{Color.TRANSPARENT, SHADE_COLOR, Color.TRANSPARENT}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mStrokeRectF, thick, thick, mLinePaint);

        mLinePaint.setShader(null);
        mStrokeRectF.set(b.left + dp(0.5f), b.top + dp(0.5f), b.right - dp(0.5f), b.bottom - dp(0.5f));
        mLinePaint.setStyle(Paint.Style.STROKE);
        mLinePaint.setStrokeWidth(dp(1));
        mLinePaint.setColor(ResUtil.getColor(R.color.glass_stroke));
        canvas.drawRoundRect(mStrokeRectF, radius, radius, mLinePaint);
    }

    @Override
    public void getOutline(@NonNull Outline outline) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        outline.setRoundRect(b, radiusFor(b));
    }

    @Override
    public void setAlpha(int alpha) {
        mPaint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(android.graphics.ColorFilter colorFilter) {
        mPaint.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return android.graphics.PixelFormat.TRANSLUCENT;
    }
}
