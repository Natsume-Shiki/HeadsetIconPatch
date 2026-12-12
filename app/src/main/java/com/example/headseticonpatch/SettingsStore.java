package com.example.headseticonpatch;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.libxposed.service.XposedService;

/**
 * 延时设置的单一来源。
 *
 * App 侧把值写进自己的 SharedPreferences（未启用模块时也能设置），再通过 LSPosed
 * 的 remote preferences 同步给蓝牙进程；模块侧读取同一组 "settings" 的 delay_ms。
 * 未连接框架时值只存本地，连上后再补写。
 */
final class SettingsStore {

    /** remote preferences 的组名，模块侧读取时必须一致。 */
    static final String GROUP = "settings";
    static final String KEY_DELAY_MS = "delay_ms";

    static final int DEFAULT_DELAY_MS = 2_000;
    static final int MIN_DELAY_MS = 0;
    static final int MAX_DELAY_MS = 5_000;
    static final int STEP_MS = 500;

    private static final String LOCAL_PREFS = "settings";

    private SettingsStore() {
    }

    static SharedPreferences local(Context context) {
        return context.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE);
    }

    static int getDelayMs(Context context) {
        return clampDelayMs(local(context).getInt(KEY_DELAY_MS, DEFAULT_DELAY_MS));
    }

    static void setDelayMs(Context context, int delayMs) {
        int value = clampDelayMs(delayMs);
        local(context).edit().putInt(KEY_DELAY_MS, value).apply();
        push(context);
    }

    /** 把本地值推到框架的 remote preferences；框架未连接时静默跳过。 */
    static void push(Context context) {
        XposedService service = App.service();
        if (service == null) return;
        try {
            SharedPreferences remote = service.getRemotePreferences(GROUP);
            // commit 而不是 apply：remote preferences 的 apply 走后台线程，
            // 用户拖完滑块立刻重连时会读到旧值。
            remote.edit().putInt(KEY_DELAY_MS, getDelayMs(context)).commit();
        } catch (Throwable ignored) {
            // 框架不支持 remote preferences 时，模块侧会退回配置文件与默认值。
        }
    }

    /** 吸附到 0.5 秒档位并限制在 0–5 秒。 */
    static int clampDelayMs(int value) {
        int clamped = Math.max(MIN_DELAY_MS, Math.min(MAX_DELAY_MS, value));
        return Math.round(clamped / (float) STEP_MS) * STEP_MS;
    }
}
