## 新增「重启蓝牙服务」按钮

前面几版都要靠断开耳机重连才能让延时改动生效，因为图标点亮的时机是挂在 `AdapterService.onCreate` 上的 —— 只有蓝牙适配器重建，hook 才会重新走一遍。现在设置页底部多了一个按钮，用 root 把蓝牙关掉再打开，省掉重连这一步。

**用法**：改完滑块 → 点「重启蓝牙服务」→ 首次会弹 root 授权，允许 → 约 5–10 秒后蓝牙自己回来，耳机自动回连，图标按新延时点亮。

## 命令怎么选的

不同 ROM 给的蓝牙控制入口不一样，脚本按三级降级，每级都用 `dumpsys bluetooth_manager` 轮询确认真关掉了才往下走：

| 级别 | 命令 | 适用 |
| --- | --- | --- |
| 1 | `cmd bluetooth_manager disable` / `enable` | Android 8+，AOSP、MIUI、HyperOS 都有 |
| 2 | `svc bluetooth disable` / `enable` | 老 ROM，或 `cmd` 被裁剪时 |
| 3 | `killall com.android.bluetooth` | 前两条都被系统吞掉时，直接结束蓝牙进程，由系统重新拉起 |

只关不掉就报错、把蓝牙停在关闭状态，比关一半更糟。所以第三级宁可杀进程也要保证「关了又开」这个动作完整走完；进程被杀后 `BluetoothManagerService` 会检测到 binder 死亡并自动重启，脚本随后再发一次 `enable` 兜底。

## 界面反馈

按钮下方那行小字会实时显示当前阶段：`正在请求 root 权限…` → `等待适配器关闭…` → `正在重新打开蓝牙…` → `等待蓝牙就绪…`，最后变成完成或失败原因。执行期间按钮置灰，防重复点击；整体 60 秒超时，卡在授权弹窗上会自动中止并提示。

失败文案是具体原因，不是笼统的「失败」：

- `设备上没有 su，请确认已 root 并在管理器里给本应用授权`
- `root 未授权或已拒绝`
- `系统没有可用的蓝牙管理命令`

## 已验证的部分

沙箱里没法连真机蓝牙，所以脚本逻辑用桩程序跑过三个分支，输出与状态流转都对：

- `cmd` 正常：`@off → @wait → @on → @waiton → @ok`
- `cmd` 无效、`svc` 有效：多一次 `@retry` 后走通
- 前两条都无效：`@retry → @kill` 后仍走通
- 无 root：`@err root 未授权或已拒绝`，退出码 3
- 命令全不可用：`@err`，退出码 4

## 其他

- 桌面入口仍然没有，LSPosed 的「打开」按钮照旧可用（`MODULE_SETTINGS` + `INFO` 两个分类）。
- 延时滑块、`RemotePreferences`、作用域都没动。
- 这个按钮只在设置页本地执行 shell，模块本体依旧只 hook `com.android.bluetooth`，没有新增权限声明。

## 校验

- 版本：2.2.0（versionCode 15）
- 大小：58,548 字节
- SHA-256：`595c3f430a178afc480cfdc8fd98b2fccbe7d564e248c80a9927da4c2c57f25f`
- 签名证书：`CN=IconPatch`（SHA-256 `884d69df...c42c`）
