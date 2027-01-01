package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.util.AttributeSet;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.utils.ResUtil;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * 液态玻璃（Liquid Glass）背景视图，Android 13+（API 33）生效：
 * - 直接重绘背后内容容器作为背景画面；
 * - 经 RenderEffect 链（前置高斯模糊 + AGSL RuntimeShader）实现边缘 SDF 折射、RGB 色散、
 *   镜面高光、厚度阴影与流动高光带；
 * - 支持圆角胶囊与正圆（搜索圆钮）两种轮廓；
 * - 初始化失败或系统低于 API 33 时返回 false，由宿主回退到旧玻璃实现。
 */
public class LiquidGlassView extends View {

    private static final String TAG = "LiquidGlassView";
    /** 液态玻璃更清澈：降低模糊半径以保留背景下色彩轮廓，折射才可见 */
    private static final float BLUR_DP = 18f;
    /** 非动画时背景重绘节流到 8fps，动画（按压/光带扫过）时全帧率 */
    private static final long FRAME_INTERVAL_NS = 125_000_000L;
    private static final long SWEEP_DURATION_NS = 520_000_000L;
    private static final int TINT_COLOR = Color.parseColor("#99121418");

    private View mContent;
    private RuntimeShader mShader;
    private RenderEffect mChain;
    private RenderEffect mBlur;
    private boolean mLiquid;
    private int mAppliedW = -1, mAppliedH = -1;
    private float mAppliedRadius = -1f, mAppliedPress = -1f, mAppliedFlowX = -1f, mAppliedFlowAmt = -1f;
    private boolean mCircle;
    private float mCornerRadiusPx;

    private float mPress, mPressTarget;
    private float mFlowX = 0.5f, mFlowAmt;
    private long mSweepStartNs = -1;
    private boolean mActive;
    private long mLastFrameNs;
    private final int[] mSelfLoc = new int[2];
    private final int[] mContentLoc = new int[2];
    private final Choreographer mChoreographer;
    private final Choreographer.FrameCallback mFrame = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!mActive) return;
            boolean animating = tickAnimations(frameTimeNanos);
            if (animating) applyUniforms();
            if (animating || frameTimeNanos - mLastFrameNs >= FRAME_INTERVAL_NS) {
                mLastFrameNs = frameTimeNanos;
                invalidate();
            }
            mChoreographer.postFrameCallback(this);
        }
    };

    public LiquidGlassView(@NonNull Context context) {
        this(context, null);
    }

    public LiquidGlassView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        mCornerRadiusPx = getResources().getDimension(R.dimen.radius_lg);
        mChoreographer = Choreographer.getInstance();
    }

    /**
     * 初始化液态玻璃：编译 AGSL、构建 RenderEffect 链并挂到本 View。
     *
     * @param content 作为背景采样的内容容器（通常为首页 FragmentContainerView）
     * @return true 表示液态玻璃可用；false 表示已隐藏自身，宿主应使用旧玻璃回退
     */
    public boolean init(View content) {
        mContent = content;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return fallback();
        try {
            RuntimeShader shader = new RuntimeShader(readShader());
            RenderEffect shaderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content");
            float blurPx = dp(BLUR_DP);
            mBlur = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP);
            mChain = RenderEffect.createChainEffect(shaderEffect, mBlur);
            mShader = shader;
            setRenderEffect(mChain);
            mLiquid = true;
            setVisibility(VISIBLE);
            applyUniforms();
            Log.i(TAG, "liquid glass enabled");
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "liquid glass fallback: " + t);
            mShader = null;
            mLiquid = false;
            setRenderEffect(null);
            return fallback();
        }
    }

    private boolean fallback() {
        setVisibility(GONE);
        return false;
    }

    /** 正圆轮廓（搜索圆钮）；默认圆角胶囊 */
    public void setCircle(boolean circle) {
        mCircle = circle;
        invalidate();
    }

    /** 按下时增强提亮与边缘辉光 */
    public void setPress(boolean pressed) {
        mPressTarget = pressed ? 1f : 0f;
        mLastFrameNs = 0;
        if (mActive) invalidate();
    }

    /** 切换 Tab 时让高光带扫过胶囊 */
    public void sweep() {
        mSweepStartNs = System.nanoTime();
        mLastFrameNs = 0;
        if (mActive) invalidate();
    }

    public void setActive(boolean active) {
        if (mActive == active) return;
        mActive = active;
        if (active) {
            mLastFrameNs = 0;
            mChoreographer.postFrameCallback(mFrame);
        } else {
            mChoreographer.removeFrameCallback(mFrame);
        }
    }

    private boolean tickAnimations(long now) {
        boolean animating = false;
        if (mPress != mPressTarget) {
            float delta = mPressTarget - mPress;
            mPress += delta * 0.28f;
            if (Math.abs(mPressTarget - mPress) < 0.01f) mPress = mPressTarget;
            animating = true;
        }
        if (mSweepStartNs > 0) {
            float t = (now - mSweepStartNs) / (float) SWEEP_DURATION_NS;
            if (t >= 1f) {
                mSweepStartNs = -1;
                mFlowAmt = 0f;
            } else {
                mFlowX = -0.25f + 1.5f * t;
                mFlowAmt = (float) Math.sin(Math.PI * t);
                animating = true;
            }
            animating = true;
        }
        return animating;
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private String readShader() throws Exception {
        try (InputStream in = getResources().openRawResource(R.raw.liquid_glass)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    private float radiusFor(int w, int h) {
        return mCircle ? Math.min(w, h) * 0.5f : mCornerRadiusPx;
    }

    /** 在 Choreographer 回调 / 尺寸变化时刷新 uniform 并重建效果，避免在录制期间改 RenderNode 属性 */
    private void applyUniforms() {
        int w = getWidth();
        int h = getHeight();
        if (!mLiquid || w <= 0 || h <= 0) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        updateUniforms(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        applyUniforms();
    }

    @RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    private boolean updateUniforms(int w, int h) {
        try {
            float radius = radiusFor(w, h);
            // 实测部分 ROM（ColorOS/Android 17）在创建 RuntimeShaderEffect 时快照 uniform，
            // 之后单独 setFloatUniform 不会生效，因此仅在参数变化时重建效果对象。
            if (w == mAppliedW && h == mAppliedH && radius == mAppliedRadius
                    && mPress == mAppliedPress && mFlowX == mAppliedFlowX && mFlowAmt == mAppliedFlowAmt) {
                return true;
            }
            float minDim = Math.min(w, h);
            mShader.setFloatUniform("uSize", (float) w, (float) h);
            mShader.setFloatUniform("uRadius", radius);
            mShader.setFloatUniform("uEdge", Math.min(dp(16f), minDim * 0.30f));
            mShader.setFloatUniform("uRefract", Math.min(dp(11f), minDim * 0.22f));
            mShader.setFloatUniform("uDisp", 0.06f);
            mShader.setFloatUniform("uTintR", Color.red(TINT_COLOR) / 255f);
            mShader.setFloatUniform("uTintG", Color.green(TINT_COLOR) / 255f);
            mShader.setFloatUniform("uTintB", Color.blue(TINT_COLOR) / 255f);
            mShader.setFloatUniform("uTintA", Color.alpha(TINT_COLOR) / 255f);
            mShader.setFloatUniform("uRim", 1.0f);
            mShader.setFloatUniform("uFlow", mFlowX, mFlowAmt);
            mShader.setFloatUniform("uPress", mPress);
            RenderEffect eff = RenderEffect.createRuntimeShaderEffect(mShader, "content");
            mChain = RenderEffect.createChainEffect(eff, mBlur);
            setRenderEffect(mChain);
            mAppliedW = w;
            mAppliedH = h;
            mAppliedRadius = radius;
            mAppliedPress = mPress;
            mAppliedFlowX = mFlowX;
            mAppliedFlowAmt = mFlowAmt;
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "uniform update failed: " + t);
            mLiquid = false;
            setRenderEffect(null);
            return false;
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (!mLiquid || mContent == null) return;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || mContent.getWidth() <= 0 || mContent.getHeight() <= 0) return;
        getLocationInWindow(mSelfLoc);
        mContent.getLocationInWindow(mContentLoc);
        int dx = mContentLoc[0] - mSelfLoc[0];
        int dy = mContentLoc[1] - mSelfLoc[1];
        canvas.save();
        canvas.translate(dx, dy);
        mContent.draw(canvas);
        canvas.restore();
    }
}
