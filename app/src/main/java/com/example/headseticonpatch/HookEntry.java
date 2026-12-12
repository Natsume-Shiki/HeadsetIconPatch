package com.example.headseticonpatch;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

/**
 * 模块入口（现代 Xposed API / libxposed）。
 *
 * 只在 com.android.bluetooth 进程工作：hook AdapterService.onCreate 拿到系统蓝牙
 * 进程的 Context，然后注册耳机连接广播监听，连接后按用户设置的延时点亮状态栏的
 * wireless_headset 图标。
 *
 * 与旧版的差别：入口不再实现 IXposedHookLoadPackage，也不再使用 XposedHelpers /
 * XposedBridge。模块声明改由 META-INF/xposed/ 下的 java_init.list、scope.list、
 * module.prop 描述，日志走 XposedModule.log。
 */
public class HookEntry extends XposedModule {

    private static final String TAG = "HSIconPatch";
    private static final String TARGET_PACKAGE = "com.android.bluetooth";

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        log(Log.INFO, TAG, "module loaded in " + param.getProcessName()
                + ", api=" + getApiVersion() + ", framework=" + getFrameworkName());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!TARGET_PACKAGE.equals(param.getPackageName())) {
            return;
        }
        log(Log.INFO, TAG, "package ready: " + param.getPackageName());

        try {
            Class<?> adapterService = Class.forName(
                    "com.android.bluetooth.btservice.AdapterService",
                    false,
                    param.getClassLoader());
            Method onCreate = adapterService.getDeclaredMethod("onCreate");

            hook(onCreate).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
                Object result = chain.proceed();
                Object self = chain.getThisObject();
                if (self instanceof Context) {
                    HeadsetIconController.install(
                            (Context) self,
                            logSink(),
                            this::remotePreferences);
                    log(Log.INFO, TAG, "controller installed via AdapterService.onCreate");
                }
                return result;
            });
            log(Log.INFO, TAG, "hooked AdapterService.onCreate");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "hook AdapterService.onCreate failed", t);
        }
    }

    /**
     * 模块与 App 通过 LSPosed 的 remote preferences 共享设置。框架不支持或模块未启用时
     * 这里会抛异常，控制器会退回默认值。
     */
    private SharedPreferences remotePreferences() {
        try {
            return getRemotePreferences(SettingsStore.GROUP);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "remote preferences unavailable, falling back", t);
            return null;
        }
    }

    private LogSink logSink() {
        return new LogSink() {
            @Override
            public void log(String message) {
                HookEntry.this.log(Log.INFO, TAG, message);
            }

            @Override
            public void log(String message, Throwable throwable) {
                HookEntry.this.log(Log.ERROR, TAG, message, throwable);
            }
        };
    }
}
