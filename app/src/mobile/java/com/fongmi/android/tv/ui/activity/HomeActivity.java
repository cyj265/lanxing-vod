package com.fongmi.android.tv.ui.activity;

import android.animation.ObjectAnimator;
import android.app.PendingIntent;
import android.app.SearchManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;
import androidx.core.splashscreen.SplashScreen;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.Updater;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.databinding.ActivityHomeBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.event.StateEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.player.extractor.Source;
import com.fongmi.android.tv.receiver.ShortcutReceiver;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.FragmentStateManager;
import com.fongmi.android.tv.ui.custom.GlassDrawable;
import com.fongmi.android.tv.ui.custom.LiquidGlassView;
import com.fongmi.android.tv.ui.fragment.HistoryFragment;
import com.fongmi.android.tv.ui.fragment.OfflineFragment;
import com.fongmi.android.tv.ui.fragment.SettingAboutFragment;
import com.fongmi.android.tv.ui.fragment.SettingDanmakuFragment;
import com.fongmi.android.tv.ui.fragment.SettingDecodeFragment;
import com.fongmi.android.tv.ui.fragment.SettingFragment;
import com.fongmi.android.tv.ui.fragment.SettingPlayerFragment;
import com.fongmi.android.tv.ui.fragment.SettingPreloadFragment;
import com.fongmi.android.tv.ui.fragment.SettingPrivacyFragment;
import com.fongmi.android.tv.ui.fragment.SettingStorageFragment;
import com.fongmi.android.tv.ui.fragment.SettingUiFragment;
import com.fongmi.android.tv.ui.fragment.VodFragment;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.net.OkHttp;
import com.google.android.material.color.MaterialColors;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

public class HomeActivity extends BaseActivity {

    private static final int TAB_VOD = 0;
    private static final int TAB_HISTORY = 1;
    private static final int TAB_SETTING = 2;
    private static final int TAB_OFFLINE = 3;
    private static final int POS_OFFLINE = 11;
    private static final long UPDATE_CHECK_INTERVAL = 6 * 60 * 60 * 1000L;

    private FragmentStateManager mManager;
    private ActivityHomeBinding mBinding;
    private LiquidGlassView mGlass;
    private LiquidGlassView mSearchGlass;
    private GlassDrawable mFallbackGlass;
    private GlassDrawable mFallbackSearchGlass;
    private View mNavPill;
    private LinearLayout mNavTabs;
    private int orientation;
    private int mSelected = TAB_VOD;
    private boolean navHidden;
    private boolean mNavReady;

    /** 底栏卡片按压缩放，提供可感知的触摸反馈（不吞点击） */
    private final View.OnTouchListener mTabTouch = (v, event) -> {
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(100).start();
                pressGlass(v, true);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                pressGlass(v, false);
                break;
        }
        return false;
    };

    /** 按压时同步提亮对应玻璃层的边缘辉光 */
    private void pressGlass(View v, boolean pressed) {
        if (mBinding == null) return;
        boolean search = v == mBinding.navSearch;
        LiquidGlassView glass = search ? mSearchGlass : mGlass;
        if (glass != null) glass.setPress(pressed);
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityHomeBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        checkAction(intent);
        if (shouldOpenOffline(intent)) change(TAB_OFFLINE);
    }

    private boolean shouldOpenOffline(Intent intent) {
        return intent != null && intent.getBooleanExtra(OfflineActivity.EXTRA_OPEN_OFFLINE, false);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        orientation = getResources().getConfiguration().orientation;
        // 液态玻璃（API 33+）直接由 View 承载；编译失败或旧系统回退到旧磨砂玻璃 Drawable
        if (mBinding.navGlass.init(mBinding.container)) {
            mGlass = mBinding.navGlass;
            mBinding.navBottom.setBackground(null);
        } else {
            mFallbackGlass = new GlassDrawable(mBinding.container);
            mBinding.navBottom.setBackground(mFallbackGlass);
        }
        // 搜索圆钮与胶囊同材质：正圆液态玻璃，复用同一背景采样源
        mBinding.navSearchGlass.setCircle(true);
        if (mBinding.navSearchGlass.init(mBinding.container)) {
            mSearchGlass = mBinding.navSearchGlass;
        } else {
            mFallbackSearchGlass = new GlassDrawable(mBinding.container);
            mFallbackSearchGlass.setCircle(true);
            mBinding.navSearch.setBackground(mFallbackSearchGlass);
        }
        mNavPill = mBinding.navPill;
        mNavTabs = mBinding.navTabs;
        bindTabs();
        // 状态栏透明沉浸，仅内容容器按真实 insets 下移，避免顶栏与时间/通知图标重叠
        ViewCompat.setOnApplyWindowInsetsListener(mBinding.container, (v, insets) -> {
            int top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top;
            if (v.getPaddingTop() != top) v.setPadding(0, top, 0, 0);
            return insets;
        });
        applyTopScrim();
        applyNavBarInsets();
        setNavigation();
        layoutNavBar();
        mBinding.navBottom.post(() -> {
            mNavReady = true;
            layoutNavBar();
            updateNavPill(false);
        });
        PermissionUtil.requestNotify(this);
        initFragment(savedInstanceState);
        initConfig();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mGlass != null) mGlass.setActive(true);
        if (mSearchGlass != null) mSearchGlass.setActive(true);
        layoutNavBar();
        updateNavPill(false);
        checkUpdateIfNeeded();
    }

    /** 回到前台时节流检查更新，避免 App 长期不重启就一直收不到新版本提示 */
    private void checkUpdateIfNeeded() {
        if (!Setting.getUpdate()) return;
        long now = System.currentTimeMillis();
        if (now - Setting.getLastUpdateCheck() < UPDATE_CHECK_INTERVAL) return;
        Setting.putLastUpdateCheck(now);
        Updater.create().start(this);
    }

    @Override
    protected void onPause() {
        if (mGlass != null) mGlass.setActive(false);
        if (mSearchGlass != null) mSearchGlass.setActive(false);
        super.onPause();
    }

    private void bindTabs() {
        mBinding.tabVod.setOnClickListener(v -> change(TAB_VOD));
        mBinding.tabHistory.setOnClickListener(v -> change(TAB_HISTORY));
        mBinding.tabOffline.setOnClickListener(v -> change(TAB_OFFLINE));
        mBinding.tabSetting.setOnClickListener(v -> change(TAB_SETTING));
        mBinding.tabLive.setOnClickListener(v -> openLive());
        mBinding.tabLive.setOnLongClickListener(this::addShortcut);
        mBinding.navSearch.setOnClickListener(v -> SearchActivity.start(this));
        mBinding.navSearch.setOnTouchListener(mTabTouch);
        mBinding.tabVod.setOnTouchListener(mTabTouch);
        mBinding.tabHistory.setOnTouchListener(mTabTouch);
        mBinding.tabOffline.setOnTouchListener(mTabTouch);
        mBinding.tabSetting.setOnTouchListener(mTabTouch);
        mBinding.tabLive.setOnTouchListener(mTabTouch);
    }

    private void checkAction(Intent intent) {
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            VideoActivity.push(this, intent.getStringExtra(Intent.EXTRA_TEXT));
        } else if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            PermissionUtil.requestFile(this, allGranted -> checkType(intent));
        } else if (Intent.ACTION_SEARCH.equals(intent.getAction())) {
            String keyword = intent.getStringExtra(SearchManager.QUERY);
            if (!TextUtils.isEmpty(keyword)) SearchActivity.start(this, keyword);
        }
    }

    private void checkType(Intent intent) {
        if ("text/plain".equals(intent.getType()) || UrlUtil.path(intent.getData()).endsWith(".m3u")) {
            loadLive("file:/" + FileChooser.getPathFromUri(intent.getData()));
        } else {
            VideoActivity.push(this, intent.getData().toString());
        }
    }

    private void initFragment(Bundle savedInstanceState) {
        mManager = new FragmentStateManager(mBinding.container, getSupportFragmentManager(), position -> switch (position) {
            case 0 -> VodFragment.newInstance();
            case 1 -> HistoryFragment.newInstance();
            case 2 -> SettingFragment.newInstance();
            case 3 -> SettingPlayerFragment.newInstance();
            case 4 -> SettingDanmakuFragment.newInstance();
            case 5 -> SettingPreloadFragment.newInstance();
            case 6 -> SettingDecodeFragment.newInstance();
            case 7 -> SettingUiFragment.newInstance();
            case 8 -> SettingPrivacyFragment.newInstance();
            case 9 -> SettingStorageFragment.newInstance();
            case 10 -> SettingAboutFragment.newInstance();
            case POS_OFFLINE -> OfflineFragment.newInstance();
            default -> null;
        });
        if (savedInstanceState == null) change(shouldOpenOffline(getIntent()) ? TAB_OFFLINE : TAB_VOD);
    }

    private void initConfig() {
        VodConfig.get().init().load(getCallback());
        LiveConfig.get().init().load();
        WallConfig.get().init();
    }

    private Callback getCallback() {
        return new Callback() {
            @Override
            public void success() {
                checkAction(getIntent());
            }

            @Override
            public void error(String msg) {
                checkAction(getIntent());
                StateEvent.empty();
                Notify.show(msg);
            }
        };
    }

    private void loadLive(String url) {
        LiveConfig.load(Config.find(url, 1), new Callback() {
            @Override
            public void success() {
                openLive();
            }
        });
    }

    private void setNavigation() {
        mBinding.tabLive.setVisibility(LiveConfig.hasUrl() ? View.VISIBLE : View.GONE);
        layoutNavBar();
        updateNav();
    }

    /**
     * 横条形态按可见 Tab 数与屏幕可用宽度计算胶囊宽度并居中，杜绝在宽屏上被拉成一长条；
     * 大屏采用轻量化尺寸（总宽 300dp 上限）且横竖屏一致，手机保持原有紧凑尺寸。
     */
    private void layoutNavBar() {
        if (isRail() || mBinding == null || mBinding.navBottom == null) return;
        int count = mBinding.tabLive.getVisibility() == View.VISIBLE ? 5 : 4;
        boolean wide = getResources().getConfiguration().smallestScreenWidthDp >= 600;
        int perMax = ResUtil.dp2px(wide ? 60 : 68);
        int perMin = ResUtil.dp2px(wide ? 52 : 54);
        int gap = ResUtil.dp2px(wide ? 6 : 6);
        int cap = ResUtil.dp2px(wide ? 300 : 400);
        int maxWidth = Math.min(cap, count * (perMax + gap) + ResUtil.dp2px(12));
        int minWidth = count * (perMin + gap) + ResUtil.dp2px(12);
        int screen = getResources().getDisplayMetrics().widthPixels;
        int available = screen - ResUtil.dp2px(24) - ResUtil.dp2px(wide ? 80 : 64);
        int width = Math.min(maxWidth, Math.max(minWidth, available));
        width = Math.min(width, Math.max(available, ResUtil.dp2px(220)));
        ViewGroup.LayoutParams lp = mBinding.navBottom.getLayoutParams();
        if (lp.width != width) {
            lp.width = width;
            mBinding.navBottom.setLayoutParams(lp);
            updateNavPill(false);
        }
    }

    /** 顶部遮罩延伸至状态栏，与沉浸壁纸连续过渡，消除状态栏与内容之间的色带分界 */
    private void applyTopScrim() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        int status = id > 0 ? getResources().getDimensionPixelSize(id) : 0;
        ViewGroup.LayoutParams lp = mBinding.topScrim.getLayoutParams();
        lp.height = ResUtil.dp2px(110) + status;
        mBinding.topScrim.setLayoutParams(lp);
    }

    /** 底部导航按系统手势/导航栏高度避让，避免圆钮与手势区贴边；Rail 形态不受影响 */
    private void applyNavBarInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(mBinding.navBarGroup, (v, insets) -> {
            if (!isRail()) {
                int gesture = insets.getInsets(WindowInsetsCompat.Type.systemGestures()).bottom;
                int nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
                boolean wide = getResources().getConfiguration().smallestScreenWidthDp >= 600;
                int base = ResUtil.dp2px(wide ? 20 : 12);
                int bottom = Math.max(base, Math.max(gesture, nav) + ResUtil.dp2px(8));
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
                if (lp.bottomMargin != bottom) {
                    lp.bottomMargin = bottom;
                    v.setLayoutParams(lp);
                }
            }
            return insets;
        });
    }

    /** 形态由布局档位决定：sw600dp 为左侧 Rail，其余为底部横条 */
    private boolean isRail() {
        return mNavTabs != null && mNavTabs.getOrientation() == LinearLayout.VERTICAL;
    }

    private boolean openLive() {
        LiveActivity.start(this);
        return false;
    }

    private boolean addShortcut(View view) {
        ShortcutInfoCompat info = new ShortcutInfoCompat.Builder(this, getString(R.string.nav_live)).setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher)).setIntent(new Intent(Intent.ACTION_VIEW, null, this, LiveActivity.class)).setShortLabel(getString(R.string.nav_live)).build();
        PendingIntent pendingIntent = PendingIntent.getBroadcast(this, 0, new Intent(this, ShortcutReceiver.class).setAction(ShortcutReceiver.ACTION), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        ShortcutManagerCompat.requestPinShortcut(this, info, pendingIntent.getIntentSender());
        return true;
    }

    public void change(int position) {
        if (position == TAB_VOD || position == TAB_HISTORY || position == TAB_SETTING || position == TAB_OFFLINE) {
            boolean changed = mSelected != position;
            mSelected = position;
            updateNav();
            if (changed && mGlass != null) mGlass.sweep();
        }
        setNavBarVisible(true);
        mManager.change(position == TAB_OFFLINE ? POS_OFFLINE : position);
    }

    /** 长列表滚动时收起/展开底部导航；收起只是位移，不改变选中态 */
    public void setNavBarVisible(boolean visible) {
        if (mBinding == null || mBinding.navBarGroup == null) return;
        if (visible == !navHidden) return;
        navHidden = !visible;
        float distance = (isRail() ? mBinding.navBarGroup.getWidth() : mBinding.navBarGroup.getHeight()) + ResUtil.dp2px(12);
        if (isRail()) mBinding.navBarGroup.animate().translationX(visible ? 0 : -distance).setDuration(180).start();
        else mBinding.navBarGroup.animate().translationY(visible ? 0 : distance).setDuration(180).start();
    }

    private void updateNav() {
        int primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, ContextCompat.getColor(this, R.color.primary));
        int normal = ContextCompat.getColor(this, R.color.on_surface_variant);
        // 选中胶囊随动态主题色着色，避免换色后仍是固定的薄荷绿
        Drawable pill = mNavPill.getBackground().mutate();
        if (pill instanceof GradientDrawable) {
            int tint = ColorUtils.blendARGB(primary, Color.WHITE, 0.2f);
            ((GradientDrawable) pill).setColor(Color.argb(0x2A, Color.red(tint), Color.green(tint), Color.blue(tint)));
        }
        setTab(mBinding.tabVod, mBinding.iconVod, mBinding.textVod, mSelected == TAB_VOD, primary, normal);
        setTab(mBinding.tabLive, mBinding.iconLive, mBinding.textLive, false, primary, normal);
        setTab(mBinding.tabHistory, mBinding.iconHistory, mBinding.textHistory, mSelected == TAB_HISTORY, primary, normal);
        setTab(mBinding.tabOffline, mBinding.iconOffline, mBinding.textOffline, mSelected == TAB_OFFLINE, primary, normal);
        setTab(mBinding.tabSetting, mBinding.iconSetting, mBinding.textSetting, mSelected == TAB_SETTING, primary, normal);
        updateNavPill(true);
    }

    private void setTab(LinearLayout tab, ImageView icon, TextView text, boolean selected, int primary, int normal) {
        int color = selected ? primary : normal;
        icon.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        text.setTextColor(color);
        // 所有 Tab 常显 11sp 文字（未激活以中性色弱化），选中态仅由主色与滑动胶囊区分，
        // 图标与文字坐标固定，避免切页时发生垂直跳动，提升对齐精度与辨识度
        text.setVisibility(View.VISIBLE);
        text.setAlpha(1f);
        icon.setTranslationY(0f);
    }

    private ObjectAnimator mPillAnimator;

    /** 选中胶囊沿导航轴向滑动；轻回弹近似 AVBox 的阻尼比 0.6 弹簧 */
    private void updateNavPill(boolean animate) {
        if (!mNavReady || mNavPill == null) return;
        View target = mSelected == TAB_VOD ? mBinding.tabVod
                : mSelected == TAB_HISTORY ? mBinding.tabHistory
                : mSelected == TAB_OFFLINE ? mBinding.tabOffline : mBinding.tabSetting;
        if (target.getWidth() <= 0 || target.getHeight() <= 0) return;
        int pad = ResUtil.dp2px(3);
        boolean rail = isRail();
        if (mPillAnimator != null) mPillAnimator.cancel();
        if (rail) {
            mNavPill.getLayoutParams().height = target.getHeight() + pad * 2;
            float to = mNavTabs.getTop() + target.getTop() - pad;
            if (animate) {
                mPillAnimator = ObjectAnimator.ofFloat(mNavPill, "translationY", mNavPill.getTranslationY(), to);
                mPillAnimator.setDuration(220);
                mPillAnimator.setInterpolator(new OvershootInterpolator(1.15f));
                mPillAnimator.start();
            } else mNavPill.setTranslationY(to);
        } else {
            mNavPill.getLayoutParams().width = target.getWidth() + pad * 2;
            float to = mNavTabs.getLeft() + target.getLeft() - pad;
            if (animate) {
                mPillAnimator = ObjectAnimator.ofFloat(mNavPill, "translationX", mNavPill.getTranslationX(), to);
                mPillAnimator.setDuration(220);
                mPillAnimator.setInterpolator(new OvershootInterpolator(1.15f));
                mPillAnimator.start();
            } else mNavPill.setTranslationX(to);
        }
        mNavPill.requestLayout();
        mNavPill.setVisibility(View.VISIBLE);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        switch (event.type()) {
            case VOD:
                RefreshEvent.home();
                break;
            case COMMON:
                setNavigation();
                break;
            case BOOT:
                LiveActivity.start(this);
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (event.getType() == RefreshEvent.Type.THEME) recreate();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onServerEvent(ServerEvent event) {
        if (event.type() == ServerEvent.Type.PUSH) VideoActivity.push(this, event.text());
        if (event.type() == ServerEvent.Type.SEARCH) SearchActivity.start(this, event.text());
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        App.post(() -> checkOrientation(newConfig), 100);
    }

    private void checkOrientation(Configuration newConfig) {
        if (orientation != newConfig.orientation) {
            orientation = newConfig.orientation;
            App.post(() -> {
                layoutNavBar();
                updateNavPill(false);
            }, 100);
            RefreshEvent.home();
        }
    }

    @Override
    protected void onBackInvoked() {
        if (mManager.isVisible(6) || mManager.isVisible(5)) {
            change(3);
        } else if (mManager.isVisible(10) || mManager.isVisible(9) || mManager.isVisible(8) || mManager.isVisible(7) || mManager.isVisible(4) || mManager.isVisible(3)) {
            change(2);
        } else if (mManager.isVisible(2) || mManager.isVisible(1) || mManager.isVisible(POS_OFFLINE)) {
            change(TAB_VOD);
        } else if (mManager.canBack(0)) {
            if (PlaybackService.isRunning()) Util.moveToBackground(this);
            else super.onBackInvoked();
        }
    }

    @Override
    protected void onDestroy() {
        LiveConfig.get().clear();
        VodConfig.get().clear();
        AppDatabase.backup();
        OkHttp.get().clear();
        Source.get().exit();
        Server.get().stop();
        if (mFallbackGlass != null) {
            mFallbackGlass.release();
            mFallbackGlass = null;
        }
        if (mFallbackSearchGlass != null) {
            mFallbackSearchGlass.release();
            mFallbackSearchGlass = null;
        }
        mGlass = null;
        mSearchGlass = null;
        super.onDestroy();
    }
}
