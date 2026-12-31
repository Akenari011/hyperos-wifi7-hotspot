# HyperOS Wi-Fi 7 热点增强（Modern LSPosed API 102）

专为小米 HyperOS 3 / HyperOS 4（基于官方 **Modern Xposed API / `io.github.libxposed:api:102.0.0`**，兼容 LSPosed v2.2+ / Vector 2.2+，实测适配 `bixi` / Xiaomi MIX Flip 2 / SM8750 / FastConnect 7900 `peach_v2` / Android 17）打造的极简模块。

## 特性

- **基于官方 Modern libxposed API 102**：
  - 使用标准 `io.github.libxposed.api.XposedModule`、`META-INF/xposed/{module.prop,java_init.list,scope.list}`、`staticScope=true`、`exceptionMode=protective`；
  - 遵循官方 `system` 虚拟作用域与 `onSystemServerStarting` / `onPackageReady` 生命周期，非目标进程自动 `detach()`；
  - 一次性探测 Hook（`ClassLoader.loadClass`、`LayoutInflater.inflate`）命中后自动调用 `HookHandle.unhook()` 卸载，零常驻性能损耗。
- **原生无违和 UI 融合**：无桌面图标、无独立界面，直接克隆小米原厂 `miuix.flexible.view.HyperCellLayout` 与 `miuix.appcompat.widget.Spinner`，在 **「设置 → 便携式热点 → 设置便携式热点」** 的「选择 AP 频段」正下方无缝融入 3 项原生菜单：
  - **Wi-Fi 7 热点**：`关闭 (Wi-Fi 6)` / `开启 (Wi-Fi 7)`
  - **5 GHz 信道**：`自动` / `36, 40, 44, 48`（支持 160 MHz）/ `52, 56, 60, 64`（DFS）/ `149, 153, 157, 161, 165`（33 dBm 高功率）
  - **5 GHz 频宽**：`自动` / `80 MHz` / `160 MHz`（选择 149–165 信道时自动安全钳位至 80 MHz，防止启动失败）
- **频段智能联动**：选 2.4 GHz 自动隐藏 5 GHz 信道与频宽行并调用原厂 `updateWifiApAdvancedCardRadiusModes()` 刷新卡片圆角；选 5 GHz 自动展开。
- **零挂载、稳保全绿**：不修改任何系统分区、不依赖 KernelSU `meta-overlayfs`、不挂载 `/product/overlay`、不注入第三方应用。

## 安装与使用

1. 安装 `HyperOS-WiFi7-Hotspot-v1.0.0.apk`（需 LSPosed v2.2+ / API 101–102 框架）；
2. 打开 **LSPosed 管理器 → 模块 → HyperOS Wi-Fi 7 热点增强** → 启用模块（已启用 `staticScope=true`，会自动锁定推荐作用域：**系统框架 (`system`)** + **设置 (`com.android.settings`)**）；
3. **重启手机**使 `system_server` 加载服务端 Hook；
4. 进入 **设置 → 便携式热点 → 设置便携式热点**，在「选择 AP 频段」下方配置 **Wi-Fi 7 热点 / 5 GHz 信道 / 5 GHz 频宽**，点右上角 ✓ 保存。

## 验证生效方式

开启 5 GHz 热点后，在终端查看 `hostapd` 配置与接口状态：

```sh
grep -E 'ieee80211be|chwidth|freqlist|channel=' /data/vendor/wifi/hostapd/hostapd*.conf
iw dev wlan2 info
```

预期可见 `ieee80211be=1`；选 36–48 信道 + `160 MHz` 时可见 `width: 160 MHz`。

## 致谢与参考

- [libxposed/api](https://github.com/libxposed/api) & [LSPosed/LSPosed](https://github.com/LSPosed/LSPosed)：Modern Xposed API 102
- [wxxsfxyzm/TetherNCM](https://github.com/wxxsfxyzm/TetherNCM)：HyperOS 原生 MIUIX 热点设置融合与 `Settings.Global` 配置存储思路
- [XhyEax/SoftApHelper](https://github.com/XhyEax/SoftApHelper)：Android 13+ SoftAP 5G 信道与带宽锁定思路
