package com.example.headseticonpatch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 耳机图标控制器（v2.1，现代 Xposed API + 应用内延时）。
 *
 * 时序：连接成功 → 读取用户设置的延时 → 到点后点亮状态栏图标并发原生耳机通知；
 * 断开 → 取消未执行的延时、熄灭图标、撤销通知。只点亮一次，不做循环保活，也不补发。
 *
 * 延时来源：应用内设置（LSPosed remote preferences，组 "settings"，键 delay_ms）；
 * 读不到时用默认 2000ms。
 *
 * 路线 A：反射 StatusBarManager.setIconVisibility("wireless_headset", true)
 * 路线 B：蓝牙进程发带 miui.appIcon 的原生耳机通知
 * 按 BluetoothClass 判定耳机类型，不硬编码设备名。
 */
public final class HeadsetIconController {

    private static final String TAG = "HSIconPatch";
    private static final String SLOT = "wireless_headset";
    private static final String XIAOMI_BT_PKG = "com.xiaomi.bluetooth";
    private static final int NOTIFY_ID = 10003;

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());

    private static volatile boolean installed = false;
    private static Context appContext;
    private static LogSink logSink;
    private static RemotePrefsProvider prefsProvider;
    private static volatile UserHandle allUser;

    /** 正在等待延时到点的设备地址。 */
    private static String pendingAddress;
    /** 延时到点、负责点亮的那次任务。 */
    private static Runnable pendingShow;
    /** 当前点亮图标对应的设备地址，用于多设备场景避免误熄灭。 */
    private static volatile String litAddress;

    private HeadsetIconController() {
    }

    static synchronized void install(Context ctx, LogSink sink, RemotePrefsProvider prefs) {
        if (ctx == null) return;
        logSink = sink;
        prefsProvider = prefs;
        if (installed) return;
        installed = true;

        Context app = ctx.getApplicationContext();
        appContext = (app != null) ? app : ctx;
        allUser = resolveAllUser();

        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
            filter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);

            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    handleBroadcast(c, intent);
                }
            };

            Intent sticky = appContext.registerReceiver(receiver, filter, null, HANDLER);
            if (sticky != null) {
                handleBroadcast(appContext, sticky);
            }
            log("receiver registered (delay from settings, default "
                    + SettingsStore.DEFAULT_DELAY_MS + "ms)");
        } catch (Throwable t) {
            log("registerReceiver failed", t);
        }
    }

    private static void handleBroadcast(Context ctx, Intent intent) {
        try {
            String action = intent.getAction();
            if (action == null) return;

            int state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
            if (state != BluetoothProfile.STATE_CONNECTED
                    && state != BluetoothProfile.STATE_DISCONNECTED) {
                return;
            }

            BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            String name = safeName(device);
            String address = (device == null) ? null : device.getAddress();
            log(action + " state=" + state + " device=" + name + " addr=" + address);

            if (state == BluetoothProfile.STATE_CONNECTED) {
                if (device != null && !isHeadsetDevice(device)) {
                    log("not a headset device, skip " + name);
                    return;
                }
                scheduleShow(ctx, device, address);
            } else {
                handleDisconnected(ctx, device, address);
            }
        } catch (Throwable t) {
            log("handleBroadcast error", t);
        }
    }

    // ============================ 延时调度 ============================

    private static void scheduleShow(Context ctx, BluetoothDevice device, String address) {
        cancelPendingShow();
        pendingAddress = address;

        int delay = resolveDelayMs();
        if (delay <= 0) {
            log("instant show for " + safeName(device) + " (delay=0)");
            showNow(ctx, device, address);
            return;
        }

        Runnable task = () -> {
            pendingShow = null;
            pendingAddress = null;
            log("=== DELAYED SHOW after " + delay + "ms, addr=" + address + " ===");
            showNow(ctx, device, address);
        };
        pendingShow = task;
        HANDLER.postDelayed(task, delay);
        log("show scheduled in " + delay + "ms for " + safeName(device));
    }

    private static void showNow(Context ctx, BluetoothDevice device, String address) {
        litAddress = address;
        setHeadsetIcon(ctx, true);
        postHeadsetNotification(ctx, device);
    }

    private static void handleDisconnected(Context ctx, BluetoothDevice device, String address) {
        boolean wasPending = pendingAddress != null
                && (address == null || pendingAddress.equals(address));
        if (wasPending) {
            cancelPendingShow();
            log("pending show cancelled for " + address);
        }

        if (litAddress == null || address == null || litAddress.equals(address)) {
            litAddress = null;
            setHeadsetIcon(ctx, false);
            cancelHeadsetNotification(ctx, device);
        } else {
            log("skip disconnect of non-lit device " + address);
        }
    }

    private static void cancelPendingShow() {
        if (pendingShow != null) {
            HANDLER.removeCallbacks(pendingShow);
            pendingShow = null;
        }
        pendingAddress = null;
    }

    private static int resolveDelayMs() {
        RemotePrefsProvider provider = prefsProvider;
        if (provider != null) {
            try {
                SharedPreferences prefs = provider.get();
                if (prefs != null) {
                    int stored = prefs.getInt(SettingsStore.KEY_DELAY_MS, -1);
                    if (stored >= 0) {
                        return SettingsStore.clampDelayMs(stored);
                    }
                }
            } catch (Throwable t) {
                log("read remote delay failed", t);
            }
        }
        return SettingsStore.DEFAULT_DELAY_MS;
    }

    // ============================ 设备类型 ============================

    /**
     * 按 BluetoothClass 设备类型判定是否为"耳机类"，不依赖设备名。
     */
    private static boolean isHeadsetDevice(BluetoothDevice device) {
        BluetoothClass btClass = null;
        try {
            btClass = device.getBluetoothClass();
        } catch (Throwable t) {
            log("getBluetoothClass failed", t);
        }
        if (btClass == null) {
            log("btClass null, treat as headset");
            return true;
        }

        int major = btClass.getMajorDeviceClass();
        int deviceClass = btClass.getDeviceClass();
        log("btClass major=0x" + Integer.toHexString(major)
                + " device=0x" + Integer.toHexString(deviceClass));

        if (major != BluetoothClass.Device.Major.AUDIO_VIDEO) {
            if (major == BluetoothClass.Device.Major.UNCATEGORIZED) {
                log("UNCATEGORIZED major, treat as headset");
                return true;
            }
            log("non-audio major, not a headset");
            return false;
        }

        if (deviceClass == BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER
                || deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO
                || deviceClass == BluetoothClass.Device.AUDIO_VIDEO_MICROPHONE) {
            log("speaker/car/mic, not a headset");
            return false;
        }

        log("headset-class device, OK");
        return true;
    }

    private static String safeName(BluetoothDevice device) {
        if (device == null) return "";
        try {
            String alias = device.getAlias();
            if (alias != null && !alias.isEmpty()) return alias;
        } catch (Throwable ignored) {
        }
        try {
            String name = device.getName();
            if (name != null && !name.isEmpty()) return name;
        } catch (Throwable ignored) {
        }
        return "";
    }

    // ============================ 路线 A：状态栏图标 ============================

    private static void setHeadsetIcon(Context ctx, boolean show) {
        if (ctx == null) return;
        try {
            Object statusBar = ctx.getSystemService("statusbar");
            if (statusBar == null) {
                log("statusbar service is null");
                return;
            }
            boolean done = invokeSetIcon(statusBar, show, false);
            if (!done) done = invokeSetIcon(statusBar, show, true);
            log("setIconVisibility(" + SLOT + ", " + show + ") done=" + done);
        } catch (Throwable t) {
            log("setHeadsetIcon error", t);
        }
    }

    private static boolean invokeSetIcon(Object statusBar, boolean visible, boolean withDesc) {
        int expectLen = withDesc ? 3 : 2;
        Class<?> type = statusBar.getClass();
        while (type != null) {
            for (Method m : type.getDeclaredMethods()) {
                if (!"setIconVisibility".equals(m.getName())) continue;
                if (m.getParameterTypes().length != expectLen) continue;
                try {
                    m.setAccessible(true);
                    if (withDesc) m.invoke(statusBar, SLOT, null, visible);
                    else m.invoke(statusBar, SLOT, visible);
                    return true;
                } catch (Throwable ignored) {
                }
            }
            type = type.getSuperclass();
        }
        return false;
    }

    // ============================ 路线 B：原生耳机通知 ============================

    private static void postHeadsetNotification(Context ctx, BluetoothDevice device) {
        if (ctx == null || device == null) return;
        try {
            NotificationManager manager =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;

            String alias = safeName(device);
            String channelId = "BTHeadset" + device.getAddress();
            try {
                manager.createNotificationChannel(new NotificationChannel(
                        channelId, alias, NotificationManager.IMPORTANCE_MIN));
            } catch (Throwable ignored) {
            }

            Bundle extras = new Bundle();
            extras.putBoolean("miui.showAction", true);
            try {
                Context miuiCtx = ctx.createPackageContext(XIAOMI_BT_PKG, 0);
                int iconId = miuiCtx.getResources()
                        .getIdentifier("ic_headset_notification", "drawable", XIAOMI_BT_PKG);
                if (iconId != 0) {
                    extras.putParcelable("miui.appIcon",
                            Icon.createWithResource(XIAOMI_BT_PKG, iconId));
                    log("miui.appIcon attached (id=" + iconId + ")");
                } else {
                    log("ic_headset_notification not found in " + XIAOMI_BT_PKG);
                }
            } catch (Throwable t) {
                log("load miui icon failed", t);
            }

            Notification notification = new Notification.Builder(ctx, channelId)
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setWhen(0L)
                    .setTicker(alias)
                    .setDefaults(-1)
                    .setContentTitle(alias)
                    .setContentText("耳机已连接")
                    .setExtras(extras)
                    .setOngoing(true)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .build();

            String tag = "BTHeadset" + device.getAddress();
            boolean done = callNotifyAsUser(manager, tag, NOTIFY_ID, notification);
            log("notifyAsUser done=" + done);
        } catch (Throwable t) {
            log("postNotification failed", t);
        }
    }

    private static void cancelHeadsetNotification(Context ctx, BluetoothDevice device) {
        if (ctx == null || device == null) return;
        try {
            NotificationManager manager =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            String tag = "BTHeadset" + device.getAddress();
            boolean done = callCancelAsUser(manager, tag, NOTIFY_ID);
            log("cancelAsUser done=" + done);
        } catch (Throwable t) {
            log("cancelNotification failed", t);
        }
    }

    private static boolean callNotifyAsUser(NotificationManager manager, String tag,
                                            int id, Notification notification) {
        for (Method m : manager.getClass().getDeclaredMethods()) {
            if (!"notifyAsUser".equals(m.getName())) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 4 && p[0] == String.class && p[1] == int.class
                    && p[2] == Notification.class) {
                try {
                    m.setAccessible(true);
                    m.invoke(manager, tag, id, notification, allUser);
                    return true;
                } catch (Throwable ignored) {
                }
            }
        }
        try {
            manager.notify(tag, id, notification);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean callCancelAsUser(NotificationManager manager, String tag, int id) {
        for (Method m : manager.getClass().getDeclaredMethods()) {
            if (!"cancelAsUser".equals(m.getName())) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 3 && p[0] == String.class && p[1] == int.class) {
                try {
                    m.setAccessible(true);
                    m.invoke(manager, tag, id, allUser);
                    return true;
                } catch (Throwable ignored) {
                }
            }
        }
        try {
            manager.cancel(tag, id);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static UserHandle resolveAllUser() {
        try {
            Field f = UserHandle.class.getDeclaredField("ALL");
            f.setAccessible(true);
            Object v = f.get(null);
            if (v instanceof UserHandle) return (UserHandle) v;
        } catch (Throwable ignored) {
        }
        return Process.myUserHandle();
    }

    private static void log(String message) {
        LogSink sink = logSink;
        if (sink != null) sink.log(message);
    }

    private static void log(String message, Throwable throwable) {
        LogSink sink = logSink;
        if (sink != null) sink.log(message, throwable);
    }
}
