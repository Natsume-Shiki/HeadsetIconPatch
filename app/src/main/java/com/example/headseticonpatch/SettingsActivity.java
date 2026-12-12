package com.example.headseticonpatch;

import android.app.Activity;
import android.os.Bundle;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

import io.github.libxposed.service.XposedService;

/**
 * 应用内设置页：只有一个延时滑块（0–5 秒，0.5 秒步进，默认 2 秒）。
 *
 * 值写入本地 SharedPreferences，并在框架服务可用时同步到 remote preferences，
 * 蓝牙进程下一次连接耳机时读取。改完不需要重启，断开重连即可生效。
 */
public class SettingsActivity extends Activity {

    private SeekBar delaySeek;
    private TextView delayValue;
    private TextView frameworkStatus;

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
