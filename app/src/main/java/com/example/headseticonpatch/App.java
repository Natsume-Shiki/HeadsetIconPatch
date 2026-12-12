package com.example.headseticonpatch;

import android.app.Application;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * 只在 App 进程运行：绑定 LSPosed 的框架服务，用于把延时设置写进 remote preferences。
 *
 * 未启用模块 / 框架版本过旧时 service 为空，设置仍保存在本地，等下次绑定成功再同步。
 */
public class App extends Application implements XposedServiceHelper.OnServiceListener {

    private static volatile XposedService sService;

    static XposedService service() {
        return sService;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(this);
    }

    @Override
    public void onServiceBind(XposedService service) {
        sService = service;
        SettingsStore.push(this);
    }

    @Override
    public void onServiceDied(XposedService service) {
        if (sService == service) {
            sService = null;
        }
    }
}
