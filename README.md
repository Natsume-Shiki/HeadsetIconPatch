# 耳机图标补丁 (HeadsetIconPatch)

一个**最小 LSPosed 模块**，只做一件事：蓝牙耳机连接后点亮状态栏的无线耳机图标 `wireless_headset`，断开自动熄灭。

> **当前版本 v2.1.2**：现代 Xposed API（`io.github.libxposed`，目标 API 102）+ 应用内延时设置（0–5 秒，0.5 秒步进，默认 2 秒）。不再读取任何外部配置文件。
>
> 版本演进：v1.1 连接瞬间点亮→被系统冲掉；v1.4 用 500ms 循环保活硬熬（有效但费电）；v1.5 实测证实「延迟单次点亮即可常亮」；v1.6 加一次兜底补发；v1.7 把延迟做成外部配置文件；v1.8 验证「立即点亮」是否需要延时；v2.0 换成现代 API、延时收进 App 设置页；**v2.1 去掉配置文件，延时改为 0–5 秒 / 默认 2 秒，并补上应用图标；v2.1.1 把图标从矢量自适应图标换成多密度 PNG；v2.1.2 换成亮蓝底 + 白色耳机、带 alpha 圆角，解决深色底在深色桌面上看起来像空白的问题**。

## 为什么需要它

- 状态栏耳机图标由 SystemUI 的 `wireless_headset` 图标位控制，小米系统默认不会替第三方耳机点亮它，只在部分自家耳机上出现。
- 在 HyperOS 4 / Android 17 上实测：从 `com.android.bluetooth` 进程调用 `StatusBarManager.setIconVisibility("wireless_headset", true)` 即可点亮，**无需注入 SystemUI**。
- 本模块把这一步单独抽出来：不解析厂商私有协议、不碰电量与降噪，任何耳机连上都能显示。

## 工作原理

1. 现代 Xposed API 入口：`HookEntry extends XposedModule`，在 `onPackageReady` 里 hook `com.android.bluetooth.btservice.AdapterService.onCreate`，拿到蓝牙进程的 Context。
2. 注册 A2DP / HFP 连接状态广播（一次注册并取 sticky）。
3. **按设备类型识别耳机**（不硬编码名字）：`BluetoothClass` 大类必须是音视频；排除音箱、车载、麦克风；`UNCATEGORIZED` 音频设备放行（大量 TWS 上报未分类）。
4. **连接后不立即点亮**：读取延时时长，`postDelayed` 到点后执行一次。
5. 点亮走两路：
   - **路线 A**：反射 `setIconVisibility("wireless_headset", true)`（遍历父类链，兼容 2/3 参数签名）。
   - **路线 B**：发一条原生耳机通知，extras 里 `miui.appIcon` 借用 `com.xiaomi.bluetooth` 的 `ic_headset_notification`。
6. **只点亮一次，不补发、不循环**。延时到点后不再安排任何任务。
7. 断开时：取消尚未执行的延时；只熄灭「当前点亮它的那个设备」，并撤销对应通知。

## 应用内设置

安装后打开「耳机图标补丁」：

- 拖动滑块设置延时，范围 **0–5 秒**，**0.5 秒一档**，默认 **2 秒**。
- `0 秒` = 连接后立即点亮。
- 修改后**断开重连生效**，不需要重启手机或蓝牙进程。

设置保存在 App 自己的 SharedPreferences，并通过 LSPosed 的 **remote preferences**（组 `settings`，键 `delay_ms`）同步给蓝牙进程；框架未连接时只存本地，等下次连上框架再补写。

页面顶部会显示框架连接状态：显示「未连接」说明 LSPosed 里还没启用本模块，或框架版本不支持现代 API。

## 安装步骤

1. 安装 APK。
2. 打开 LSPosed → 模块 → 启用「耳机图标补丁」。
3. **作用域只勾 `com.android.bluetooth`**（现代 API 已在 `META-INF/xposed/scope.list` 中固定为 `staticScope`）。
4. 重启手机（或重启蓝牙进程）。
5. 打开 App 设置延时；断开耳机重连，图标按设定延时出现。

> 需要 **LSPosed 1.9.0+**（支持现代 Xposed API 与 remote preferences）。旧版 LSPosed 无法加载本模块。

## 验证是否生效

LSPosed → 日志，连接耳机时应看到：

```
HSIconPatch: module loaded in com.android.bluetooth, api=102, framework=LSPosed
HSIconPatch: package ready: com.android.bluetooth
HSIconPatch: hooked AdapterService.onCreate
HSIconPatch: receiver registered (delay from settings, default 2000ms)
HSIconPatch: ... CONNECTION_STATE_CHANGED state=2 device=... addr=...
HSIconPatch: btClass major=0x400 device=0x404
HSIconPatch: headset-class device, OK
HSIconPatch: show scheduled in 2000ms for ...
（等 2 秒）
HSIconPatch: === DELAYED SHOW after 2000ms, addr=... ===
HSIconPatch: setIconVisibility(wireless_headset, true) done=true
HSIconPatch: miui.appIcon attached (id=...)
HSIconPatch: notifyAsUser done=true
```

之后不会再有重发日志——设计如此。

## 常见问题

**Q: 延时改了没效果？**
设置只在**下一次连接**时读取。断开耳机再连即可；不需要重启手机。

**Q: 顶部显示「框架：未连接」？**
说明 LSPosed 没有把服务交给 App：确认模块已启用、LSPosed 版本 ≥ 1.9.0、并重启过手机。设置仍会保存在本地，连上后自动同步。

**Q: 图标亮一下又消失？**
把延时调到 3–5 秒。图标被熄灭只发生在连接瞬间的几秒窗口内，等窗口过去再点亮即可稳定。

**Q: 有 `DELAYED SHOW` 但图标始终不出？**
说明该 ROM 的 SystemUI 直接忽略了 `setIconVisibility`；看日志里 `setIconVisibility(...) done=` 是否为 `true`，以及 `statusbar service is null` 是否出现。这种情况只能改走注入 SystemUI 的方案（本模块不含）。

## 编译

项目以 `build_manual.sh` 手工构建（aapt2 + javac + d8 + apksigner），依赖放在 `libs/`：

```bash
bash build_manual.sh
```

产物：`HeadsetIconPatch-v2.1.2.apk`，签名使用 `app/release.keystore`（密码 `iconpatch123`，别名 `iconpatch`）。

编译期依赖 `io.github.libxposed:api:102.0.0`（不打包），运行期依赖 `io.github.libxposed:service:102.0.0` 与 `io.github.libxposed:interface:102.0.0`（打进 APK）。

> `app/build.gradle` 也保留了一份等价的 AGP 配置；若改用 Gradle 构建，需要删掉 `AndroidManifest.xml` 里的 `package` 属性（AGP 8 用 `namespace`），手工脚本则依赖该属性。

## 来源

图标点亮机制来自 [RosePods](https://github.com/shiwushuifeng/RosePods) 的 `MiuiHeadsetUi.setHeadsetIcon()` 与通知实现；现代 API 迁移参考 [libxposed/api](https://github.com/libxposed/api)、[libxposed/service](https://github.com/libxposed/service) 与 LSPosed 官方指南。应用图标为本项目自绘的头戴耳机图形，导出为 mdpi–xxxhdpi 五档 PNG（48/72/96/144/192 px），带 alpha 圆角与亮蓝渐变底，深色与浅色桌面都能看清。
