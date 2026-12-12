package com.example.headseticonpatch;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

import io.github.libxposed.service.XposedService;

/**
 * 应用内设置页：延时滑块（0–5 秒，0.5 秒步进，默认 2 秒）+ 一个 root 重启蓝牙服务的按钮。
 *
 * 值写入本地 SharedPreferences，并在框架服务可用时同步到 remote preferences，
 * 蓝牙进程下一次连接耳机时读取。改完不需要重启，断开重连即可生效。
 */
public class SettingsActivity extends Activity {

    private SeekBar delaySeek;
    private TextView delayValue;
    private TextView frameworkStatus;

    private Button restartButton;
    private TextView restartStatus;
    private final BluetoothRestarter restarter = new BluetoothRestarter();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        delaySeek = findViewById(R.id.delay_seek);
        delayValue = findViewById(R.id.delay_value);
        frameworkStatus = findViewById(R.id.framework_status);

        delaySeek.setMax(SettingsStore.MAX_DELAY_MS / SettingsStore.STEP_MS);
        delaySeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                renderDelay(progress * SettingsStore.STEP_MS);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                SettingsStore.setDelayMs(SettingsActivity.this,
                        seekBar.getProgress() * SettingsStore.STEP_MS);
            }
        });

        restartButton = findViewById(R.id.restart_bluetooth);
        restartStatus = findViewById(R.id.restart_status);
        restartButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startRestart();
            }
        });
    }

    /**
     * 走 root 把蓝牙关掉再打开。整个过程在后台线程，进度通过回调刷到按钮下方那行字上。
     */
    private void startRestart() {
        if (restarter.isRunning()) {
            return;
        }
        restartButton.setEnabled(false);
        restartStatus.setText("正在请求 root 权限…如果弹出授权框请允许。");
        restarter.restart(new BluetoothRestarter.Callback() {
            @Override
            public void onStage(String text) {
                if (!isFinishing()) {
                    restartStatus.setText(text);
                }
            }

            @Override
            public void onDone(boolean ok, String detail) {
                if (isFinishing()) {
                    return;
                }
                restartButton.setEnabled(true);
                if (ok) {
                    restartStatus.setText("蓝牙服务已重启，几秒后会自动回连耳机，图标按新的延时点亮。");
                } else {
                    restartStatus.setText("没能重启蓝牙：" + detail);
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        int delayMs = SettingsStore.getDelayMs(this);
        delaySeek.setProgress(delayMs / SettingsStore.STEP_MS);
        renderDelay(delayMs);
        renderFrameworkStatus();
        // 首次打开且框架刚连上时，把本地值补写一次。
        SettingsStore.push(this);
    }

    private void renderDelay(int delayMs) {
        if (delayMs <= 0) {
            delayValue.setText("立即点亮");
        } else {
            delayValue.setText(String.format(Locale.CHINA, "%.1f 秒", delayMs / 1000f));
        }
    }

    private void renderFrameworkStatus() {
        XposedService service = App.service();
        if (service == null) {
            frameworkStatus.setText("框架：未连接。请先在 LSPosed 中启用本模块，再回到这里。");
            return;
        }
        try {
            String name = service.getFrameworkName();
            frameworkStatus.setText("框架：" + (name == null ? "已连接" : name)
                    + "（API " + service.getApiVersion() + "）");
        } catch (Throwable t) {
            frameworkStatus.setText("框架：连接已断开，请重新打开本页。");
        }
    }
}
