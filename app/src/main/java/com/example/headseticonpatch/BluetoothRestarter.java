package com.example.headseticonpatch;

import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * 用 root 重启蓝牙服务。
 *
 * 目的：本模块的 hook 挂在 AdapterService.onCreate 上，只有蓝牙适配器重建时才会重新走一遍。
 * 改完延时不想重启手机、也不想等耳机重连，就把蓝牙关掉再打开，等价于让 hook 立刻重新挂载。
 *
 * 走 su 执行一段 sh 脚本，通过 stdout 的 "@xxx" 标记回传进度。命令按可用性逐级降级：
 *   1. cmd bluetooth_manager disable / enable   （Android 8+，AOSP 与 MIUI 都支持）
 *   2. svc bluetooth disable / enable           （老一点的 ROM）
 * 关掉之后轮询 dumpsys 确认适配器真的变成关闭状态，再打开，避免连续调用被系统吞掉。
 */
final class BluetoothRestarter {

    interface Callback {
        /** 阶段提示，主线程回调。 */
        void onStage(String text);

        /** 结束，主线程回调。 */
        void onDone(boolean ok, String detail);
    }

    private static final long TIMEOUT_MS = 60_000L;

    private static final String[] SCRIPT_LINES = {
            "if [ \"$(id -u)\" != \"0\" ]; then echo '@err root 未授权或已拒绝'; exit 3; fi",
            "is_off() { dumpsys bluetooth_manager 2>/dev/null | grep -qE 'enabled: false|Bluetooth Status: disabled|state: OFF'; }",
            "is_on()  { dumpsys bluetooth_manager 2>/dev/null | grep -qE 'enabled: true|Bluetooth Status: enabled|state: ON'; }",
            "wait_off() { i=0; while [ $i -lt 12 ]; do is_off && return 0; sleep 0.5; i=$((i+1)); done; return 1; }",
            "echo '@off'",
            "cmd bluetooth_manager disable >/dev/null 2>&1",
            "echo '@wait'",
            "if ! wait_off; then",
            "  echo '@retry'",
            "  svc bluetooth disable >/dev/null 2>&1",
            "  if ! wait_off; then",
            "    echo '@kill'",
            "    killall com.android.bluetooth 2>/dev/null",
            "    sleep 2",
            "  fi",
            "fi",
            "echo '@on'",
            "cmd bluetooth_manager enable >/dev/null 2>&1 || svc bluetooth enable >/dev/null 2>&1",
            "echo '@waiton'",
            "i=0",
            "while [ $i -lt 24 ]; do",
            "  is_on && break",
            "  sleep 0.5; i=$((i+1))",
            "done",
            "echo '@ok'",
    };

    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile boolean running;
    private volatile Process process;

    boolean isRunning() {
        return running;
    }

    void restart(final Callback callback) {
        if (running) {
            return;
        }
        running = true;

        final StringBuilder script = new StringBuilder();
        for (String line : SCRIPT_LINES) {
            script.append(line).append('\n');
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                runScript(script.toString(), callback);
            }
        }, "bluetooth-restart").start();

        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                Process p = process;
                if (running && p != null) {
                    p.destroy();
                    finish(callback, false, "超时（可能在等待 root 授权）");
                }
            }
        }, TIMEOUT_MS);
    }

    private void runScript(String script, Callback callback) {
        BufferedReader reader = null;
        boolean sawOk = false;
        String lastError = null;
        try {
            ProcessBuilder builder = new ProcessBuilder("su", "-c", script);
            builder.redirectErrorStream(true);
            process = builder.start();
            reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"));

            String line;
            while ((line = reader.readLine()) != null) {
                if ("@off".equals(line)) {
                    stage(callback, "已获得 root，正在关闭蓝牙…");
                } else if ("@wait".equals(line)) {
                    stage(callback, "等待适配器关闭…");
                } else if ("@retry".equals(line)) {
                    stage(callback, "第一次没关掉，换 svc 命令再试…");
                } else if ("@kill".equals(line)) {
                    stage(callback, "还是没关掉，直接结束蓝牙进程…");
                } else if ("@on".equals(line)) {
                    stage(callback, "正在重新打开蓝牙…");
                } else if ("@waiton".equals(line)) {
                    stage(callback, "等待蓝牙就绪…");
                } else if ("@ok".equals(line)) {
                    sawOk = true;
                } else if (line.startsWith("@err")) {
                    lastError = line.length() > 4 ? line.substring(4).trim() : "未知错误";
                }
            }

            int code = process.waitFor();
            if (!sawOk && lastError == null) {
                lastError = code == 0 ? "脚本没有返回结果" : "脚本退出码 " + code;
            }
            finish(callback, sawOk, lastError);
        } catch (Exception e) {
            // su 不存在时这里是 "Cannot run program \"su\""，归一成一句人话。
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            if (msg.contains("Cannot run program") || msg.contains("No such file")) {
                msg = "设备上没有 su，请确认已 root 并在管理器里给本应用授权";
            }
            finish(callback, false, msg);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Exception ignored) {
                }
            }
            process = null;
        }
    }

    private void stage(Callback callback, final String text) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (running) {
                    callback.onStage(text);
                }
            }
        });
    }

    private void finish(final Callback callback, final boolean ok, final String detail) {
        if (!running) {
            return;
        }
        running = false;
        main.post(new Runnable() {
            @Override
            public void run() {
                callback.onDone(ok, detail);
            }
        });
    }
}
