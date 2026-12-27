package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

/**
 * 兼容路由入口：缓存页已并入 HomeActivity 的导航 Fragment 以保证底栏常驻。
 * 通知栏等外部入口仍可能直接启动本 Activity，此处统一转接到首页缓存 Tab。
 */
public class OfflineActivity extends AppCompatActivity {

    public static final String EXTRA_OPEN_OFFLINE = "extra_open_offline";

    public static void start(Context context) {
        Intent intent = new Intent(context, HomeActivity.class);
        intent.putExtra(EXTRA_OPEN_OFFLINE, true);
        if (!(context instanceof android.app.Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = new Intent(this, HomeActivity.class);
        intent.putExtra(EXTRA_OPEN_OFFLINE, true);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }
}
