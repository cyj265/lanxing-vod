package com.fongmi.android.tv.ui.activity;

import android.app.PendingIntent;
import android.app.SearchManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.PorterDuff;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;
import androidx.core.splashscreen.SplashScreen;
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
import com.fongmi.android.tv.ui.fragment.HistoryFragment;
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

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

public class HomeActivity extends BaseActivity {

    private static final int TAB_VOD = 0;
    private static final int TAB_HISTORY = 1;
    private static final int TAB_SETTING = 2;
    private static final long UPDATE_CHECK_INTERVAL = 6 * 60 * 60 * 1000L;

    private FragmentStateManager mManager;
    private ActivityHomeBinding mBinding;
    private GlassDrawable mGlass;
    private int orientation;
    private int mSelected = TAB_VOD;
    private boolean navHidden;

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityHomeBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        checkAction(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        orientation = getResources().getConfiguration().orientation;
        mGlass = new GlassDrawable(mBinding.container);
        mBinding.navBottom.setBackground(mGlass);
        bindTabs();
        setNavigation();
        PermissionUtil.requestNotify(this);
        initFragment(savedInstanceState);
        initConfig();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mGlass != null) mGlass.setActive(true);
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
        super.onPause();
    }

    private void bindTabs() {
        mBinding.tabVod.setOnClickListener(v -> change(TAB_VOD));
        mBinding.tabHistory.setOnClickListener(v -> change(TAB_HISTORY));
        mBinding.tabOffline.setOnClickListener(v -> openOffline());
        mBinding.tabSetting.setOnClickListener(v -> change(TAB_SETTING));
        mBinding.tabLive.setOnClickListener(v -> openLive());
        mBinding.tabLive.setOnLongClickListener(this::addShortcut);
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
            default -> null;
        });
        if (savedInstanceState == null) change(TAB_VOD);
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
        updateNav();
    }

    private boolean openLive() {
        LiveActivity.start(this);
        return false;
    }

    private boolean openOffline() {
        OfflineActivity.start(this);
        return false;
    }

    private boolean addShortcut(View view) {
        ShortcutInfoCompat info = new ShortcutInfoCompat.Builder(this, getString(R.string.nav_live)).setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher)).setIntent(new Intent(Intent.ACTION_VIEW, null, this, LiveActivity.class)).setShortLabel(getString(R.string.nav_live)).build();
        PendingIntent pendingIntent = PendingIntent.getBroadcast(this, 0, new Intent(this, ShortcutReceiver.class).setAction(ShortcutReceiver.ACTION), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        ShortcutManagerCompat.requestPinShortcut(this, info, pendingIntent.getIntentSender());
        return true;
    }

    public void change(int position) {
        if (position == TAB_VOD || position == TAB_HISTORY || position == TAB_SETTING) {
            mSelected = position;
            updateNav();
        }
        setNavBarVisible(true);
        mManager.change(position);
    }

    /** 长列表滚动时收起/展开底部导航；收起只是位移，不改变选中态 */
    public void setNavBarVisible(boolean visible) {
        if (mBinding == null) return;
        if (visible == !navHidden) return;
        navHidden = !visible;
        float distance = mBinding.navBottom.getHeight() + ResUtil.dp2px(12);
        mBinding.navBottom.animate().translationY(visible ? 0 : distance).setDuration(180).start();
    }

    private void updateNav() {
        int primary = ContextCompat.getColor(this, R.color.primary);
        int normal = ContextCompat.getColor(this, R.color.on_surface_variant);
        setTab(mBinding.tabVod, mBinding.iconVod, mBinding.textVod, mSelected == TAB_VOD, primary, normal);
        setTab(mBinding.tabLive, mBinding.iconLive, mBinding.textLive, false, primary, normal);
        setTab(mBinding.tabHistory, mBinding.iconHistory, mBinding.textHistory, mSelected == TAB_HISTORY, primary, normal);
        setTab(mBinding.tabOffline, mBinding.iconOffline, mBinding.textOffline, false, primary, normal);
        setTab(mBinding.tabSetting, mBinding.iconSetting, mBinding.textSetting, mSelected == TAB_SETTING, primary, normal);
    }

    private void setTab(LinearLayout tab, ImageView icon, TextView text, boolean selected, int primary, int normal) {
        int color = selected ? primary : normal;
        icon.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        text.setTextColor(color);
        tab.setBackgroundResource(selected ? R.drawable.bg_nav_selected : 0);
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
            RefreshEvent.home();
        }
    }

    @Override
    protected void onBackInvoked() {
        if (mManager.isVisible(6) || mManager.isVisible(5)) {
            change(3);
        } else if (mManager.isVisible(10) || mManager.isVisible(9) || mManager.isVisible(8) || mManager.isVisible(7) || mManager.isVisible(4) || mManager.isVisible(3)) {
            change(2);
        } else if (mManager.isVisible(2) || mManager.isVisible(1)) {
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
        if (mGlass != null) {
            mGlass.release();
            mGlass = null;
        }
        super.onDestroy();
    }
}
