## 桌面不再出现图标，管理器里的「打开」照旧

三版图标都没能在你的桌面上显示，说明该桌面取图标的路径和常规 ROM 差别太大，继续调图片没有意义。这版直接换思路：**不声明桌面入口**。

关键在于 LSPosed 找入口的方式，它并不是只认 `CATEGORY_LAUNCHER`。管理器打开「打开」按钮时，按三段顺序查（`AppHelper.getSettingsIntent`）：

| 顺序 | 查找的 Intent | 用途 |
| --- | --- | --- |
| 1 | `ACTION_MAIN` + `de.robv.android.xposed.category.MODULE_SETTINGS` | Xposed 传统的「模块设置页」约定 |
| 2 | `ACTION_MAIN` + `android.intent.category.INFO` | 系统「应用信息」入口 |
| 3 | `ACTION_MAIN` + `android.intent.category.LAUNCHER` | 桌面启动图标 |

只要前两段任意一段命中，按钮就出现，第三段根本不会被查询。所以本版把设置页的 intent-filter 从 `LAUNCHER` 换成了上面第 1、2 两个：

```xml
<intent-filter>
    <action android:name="android.intent.action.MAIN" />
    <category android:name="de.robv.android.xposed.category.MODULE_SETTINGS" />
</intent-filter>
<intent-filter>
    <action android:name="android.intent.action.MAIN" />
    <category android:name="android.intent.category.INFO" />
</intent-filter>
```

顺带纠正 2.1.2 说明里的一个判断错误：当时写「去掉 LAUNCHER 后打开按钮也会消失」，这是不对的 —— 只要留了上面任一个分类，按钮就在。

结果：

- **桌面、抽屉、最近任务里都不会再出现这个应用**，`aapt2 dump badging` 已确认 `launchable-activity` 一行为空。
- **LSPosed 模块列表长按 → 打开**，仍直接进入延时滑块页。
- 系统「设置 → 应用 → 耳机图标补丁」也能正常进入，图标在那里显示正常（那里走的是 `getApplicationIcon`，本来就没问题）。

## 安装

签名与 2.0 起各版一致，可以覆盖安装。但桌面会缓存上一版的快捷方式，**建议先卸载再装**，否则可能残留一个点了没反应的旧图标：

```
adb uninstall com.example.headseticonpatch
```

装完如果桌面还留着空格或幽灵图标，下拉一次状态栏或重启桌面即可（`adb shell am force-stop com.miui.home`）。

## 其他

延时滑块、`RemotePreferences` 快照读取、模块作用域都没动，仅清单变化。

## 校验

- 版本：2.1.3（versionCode 14）
- 大小：54,452 字节
- SHA-256：`42ec2ef53f135450e721d7930173debab36f1315059823416156ea65adacebb1`
- 签名证书：`CN=IconPatch`（SHA-256 `884d69df...c42c`）
