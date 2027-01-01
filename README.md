# 游戏旁路充电（BypassCharge）

为 **OPPO Find X6 Pro（PGEM10）** 补上官方缺席的「游戏旁路供电」能力，并解锁游戏助手原生的「旁路供电」磁贴与开关页。

> 旁路供电：有线充电时，让适配器直接为系统供电、电池脱离充放电回路，边玩边充不易发热、不伤电池。

[![Release](https://img.shields.io/github/v/release/mengyang201520/BypassCharge?style=flat-square&color=0A59F7)](https://github.com/mengyang201520/BypassCharge/releases/latest)
[![License](https://img.shields.io/badge/license-MIT-green?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-blue?style=flat-square)](#适配要求)
[![Root](https://img.shields.io/badge/Root-KernelSU%20%2F%20Magisk-orange?style=flat-square)](#适配要求)

> ⚠️ **使用前请务必阅读文末的[免责声明](#免责声明)**。本应用需要 root，会直接写入系统充电控制节点，存在一定风险。

---

## 目录

- [功能特性](#功能特性)
- [界面截图](#界面截图)
- [适配要求](#适配要求)
- [安装步骤](#安装步骤)
- [首次使用与权限配置](#首次使用与权限配置)
- [使用说明](#使用说明)
- [应用内更新与国内加速](#应用内更新与国内加速)
- [技术架构](#技术架构)
- [从源码构建](#从源码构建)
- [发布新版本](#发布新版本)
- [常见问题 FAQ](#常见问题-faq)
- [免责声明](#免责声明)
- [开源协议](#开源协议)

---

## 功能特性

- **一键旁路供电**：首页大按钮 / 悬浮条 / 控制中心磁贴 / 游戏助手原生磁贴，四处开关同步，状态一致。
- **游戏助手原生磁贴**：通过 Vector（libxposed API 102）注入游戏助手 `com.oplus.games`，把官方已写好但被机型能力位屏蔽的「旁路供电」磁贴与开关页原样放出来；开启时磁贴为白色（与 WLAN / 辅助建议一致），关闭时为灰色。
- **切后台保持**：在游戏中开启后，切到微信/桌面时只要游戏进程仍在后台运行，旁路供电保持开启；返回游戏无需重新打开。游戏被杀死 / 退出（进程消失）后自动恢复正常充电。
- **自动旁路**：游戏中 + 有线充电 + 亮屏 + 电量达到阈值（20/40/60/80%，默认 60%）+ 温度 < 47℃ 时自动开启；条件失效自动恢复（仅在游戏前台自动开启，开启后按“游戏进程存活”保持）。
- **安全兜底**：拔掉电源、熄屏立即恢复正常充电，避免电池长时间被隔离。
- **实时功率**：电池 / 适配器（VBUS）/ 系统功率实时刷新；针对 Oplus 充电驱动做了单位与符号适配，与星野 Scene 充电统计同量级。
- **现代 UI**：纯 Java 自绘，浅色/深色双主题、电量环呼吸光晕、渐变主按钮、iOS 风开关、弹簧分段控件、折叠诊断面板与入场动画。
- **一键授权**：已授予 root 时可在权限卡片直接点击「使用情况 / 悬浮窗」Chip 自动 `appops` 授权。
- **应用内更新**：启动自动检查 + 手动检查；GitHub Releases + `update.json`；下载自动优先国内 GitHub 镜像，失败/超时/校验不符自动切换下一线路，SHA-256 校验后调起系统安装器。
- **开源免费**：MIT 协议，源码公开，欢迎 Issue / PR。

---

## 界面截图

| 首页（浅色） | 旁路供电中 | 深色模式 |
| --- | --- | --- |
| ![首页浅色](docs/images/home-light.jpg) | ![旁路供电中](docs/images/home-bypass-on.jpg) | ![深色模式](docs/images/home-dark.jpg) |

| 游戏内悬浮条 | 游戏助手原生磁贴 | 更新与免责声明 |
| --- | --- | --- |
| ![悬浮条](docs/images/game-overlay.jpg) | ![游戏助手磁贴](docs/images/gameassistant-tile.jpg) | ![更新与免责声明](docs/images/update-disclaimer.jpg) |

---

## 适配要求

### 已验证环境

| 项目 | 要求 / 已验证值 |
| --- | --- |
| 机型 | OPPO Find X6 Pro（PGEM10） |
| 系统 | ColorOS 17.0.1.201（Android 17 / SDK 37） |
| Root | KernelSU（v3.3.2，越狱/隐藏模式）或 Magisk，已授予本应用 root |
| 注入框架 | Vector（libxposed API 102，`zygisk_vector`） |
| 游戏助手 | `com.oplus.games` 11.3.3（versionCode 510030003） |
| 充电驱动 | 存在节点 `/sys/devices/virtual/oplus_chg/battery/mmi_charging_enable`（写 0=旁路，1=正常） |
| 应用 | minSdk 26（Android 8.0+），targetSdk 35 |

### 重要说明

- **必须 root**：旁路供电通过 `su` 写入 Oplus 充电驱动的 sysfs 节点实现，没有 root 无法工作。
- **机型差异**：节点路径与写入语义由充电驱动决定，其他 OPlus / 一加机型如存在同款 `mmi_charging_enable` 节点可尝试使用，但**未做适配与验证**；若无该节点 App 会提示“未找到旁路节点”。非 OPlus 设备不适用。
- **游戏助手版本**：注入模块的 hook 针对 11.3.3 固定类名/方法签名；游戏助手 OTA 后可能需要更新模块。不开启 Vector 注入时，App 自身按钮 / 悬浮条 / 控制中心磁贴仍可用，自动旁路与功率监测不受影响。
- **ColorOS 后台限制**：ColorOS 会冻结后台应用（即使有前台服务），**必须在 系统设置 → 应用 → 游戏旁路充电 → 耗电管理 选择「完全允许后台行为」**，否则自动旁路、切后台保持、熄屏兜底都会失效。App 权限卡片底部有「后台保活」直达入口。
- **功率口径**：电池电流读取 `/sys/class/power_supply/battery/current_now`（Oplus 驱动：mA，负=充电）；适配器读取 `usb/current_now × usb/voltage_now`（VBUS 实测）；系统 ≈ 适配器 − 电池（估算值，包含少量转换损耗）。
- **无需服务端**：所有功能本地运行，除检查/下载更新外不联网。

---

## 安装步骤

### 1. 下载

前往 [Releases](https://github.com/mengyang201520/BypassCharge/releases/latest) 下载最新 `BypassCharge-x.y.z-debug.apk`（也可在 App 内“检查更新”一键下载，国内网络会自动走镜像）。

### 2. 安装 APK

```bash
adb install -r BypassCharge-x.y.z-debug.apk
```

> Release 包使用开发者固定 debug 签名（后续版本可直接覆盖升级）。
> 如果你的手机上装过**其他签名**的旧版本，需要先 `adb uninstall com.bypasscharge` 再安装（会清空 App 内设置，需重新授权）。

### 3. 授予 Root（KernelSU / Magisk）

- **KernelSU（越狱 / 隐藏模式）**：打开 KernelSU 管理器 →「超级用户」→ 搜索 `com.bypasscharge`（游戏旁路充电）→ 点进去打开「超级用户」开关。
  - 隐藏模式下名单外的应用看不到 `su` 文件，也**不会弹窗请求**，必须手动勾选。
- **Magisk**：首次打开 App / 首次写节点时在弹窗中允许 root。
- 验证：App 首页权限卡片「Root」变绿，诊断页 `节点` 行显示 `/sys/devices/virtual/oplus_chg/battery/mmi_charging_enable`。

### 4. 启用 Vector 注入模块（游戏助手原生磁贴需要）

1. 在 Vector 管理器中确认模块 `com.bypasscharge`（游戏旁路充电）为**启用**状态。
2. 作用域只勾选 `com.oplus.games`（游戏助手）。
3. 如果重装 / 更新 APK 后模块被自动置为 `disabled` 或作用域被清空，需要重新启用并设置作用域（或用 Vector CLI）：

```bash
# 需要 root 执行；路径为 Vector 模块目录下的 cli
/data/adb/modules/zygisk_vector/cli modules enable com.bypasscharge
/data/adb/modules/zygisk_vector/cli scope set com.bypasscharge com.oplus.games/0
```

4. 重启游戏助手使模块生效：

```bash
adb shell am force-stop com.oplus.games
```

### 5. 系统设置

- **耗电管理**：系统设置 → 应用 → 游戏旁路充电 → 耗电管理 → **完全允许后台行为**（App 权限卡片底部「后台保活」可直达应用信息页）。
- **通知权限**：首次启动按提示允许通知（前台守护服务需要）。
- **使用情况访问 / 悬浮窗**：打开 App 首页，滚到「权限与诊断」卡片，点击「使用情况」「悬浮窗」Chip（有 root 时会直接自动授权；失败则跳转系统设置页手动开启）。

---

## 首次使用与权限配置

| 权限 / 设置 | 用途 | 授权方式 |
| --- | --- | --- |
| Root（su） | 读写旁路节点、`pidof` 判断游戏进程、`appops` 一键授权、写 `Settings.System.bypass_charge_state` | KernelSU / Magisk 管理器授予 `com.bypasscharge` |
| 使用情况访问权限 | 识别前台应用是否为游戏 | App 内 Chip 一键授权或系统设置 |
| 悬浮窗权限 | 游戏内可拖动悬浮条 | App 内 Chip 一键授权或系统设置 |
| 通知权限 | 前台守护服务通知 | 首次启动系统弹窗 |
| 安装未知应用 | 应用内下载更新后调起系统安装器 | 首次更新时按提示允许，或系统设置 → 安装未知应用 |
| 耗电管理「完全允许后台行为」 | 防止 ColorOS 冻结后台守护进程 | 系统设置手动选择（App 内有直达入口） |
| Vector 作用域 `com.oplus.games` | 解锁游戏助手原生旁路磁贴与开关页 | Vector 管理器 |

首次启动会弹出「免责声明」，阅读并同意后方可使用；首页底部始终保留完整免责声明卡片。

---

## 使用说明

### 首页

- **主按钮**：开启 / 关闭旁路供电。未接有线充电器时禁止开启并提示，防止电池在无适配器时被隔离。
- **自动旁路**：开启后按“游戏前台 + 有线 + 亮屏 + 电量≥阈值 + 温度<47℃”自动开启；切换阈值 20 / 40 / 60 / 80%（默认 60%）。
- **游戏识别**：优先使用游戏助手 `gameStart` 告知的游戏包名（兼容抖音极速版等没有被系统标记为游戏的应用），其次 `FLAG_IS_GAME` / `CATEGORY_GAME` / 用户手动填写的额外游戏包名（逗号分隔）。
- **运行诊断**：点击展开，可查看节点、状态、电源/电池/温度/屏幕、前台识别、功率明细（V×A）、功率来源、守护服务判断、权限与 adb 授权命令。

### 游戏助手原生磁贴

- 进入游戏 → 滑出游戏助手 → 工具面板 →「旁路供电」：
  - 开启时磁贴为**白色**，关闭时为**灰色**，顶部状态也会显示“旁路供电 xx%”；
  - 点击进入官方开关页，开关展示真实硬件状态；
  - 首次开启需在确认弹窗点「确认开启」；
  - 在页面/磁贴关闭后 60 秒内自动旁路不会抢开。
- **切应用保持**：在游戏中开启后按 Home / 切到其它应用，游戏进程仍存活时旁路保持开启；返回游戏继续有效；游戏被杀死或退出（进程消失）约 2 秒内自动恢复正常充电。

### 悬浮条

- 游戏前台且已插线时显示在左上角（可拖动，位置会记住）：`旁路供电中 87% 26℃` / `充电中 87% 26℃ 点此开旁路`。
- 点一下切换旁路；切到其它应用时自动隐藏，回到游戏重新显示并保持状态。

### 控制中心磁贴

- 下拉控制中心添加「旁路充电」磁贴，点按直接切换节点；状态与 App / 游戏助手实时同步。

### 安全与恢复逻辑

| 场景 | 行为 |
| --- | --- |
| 拔掉充电器 | 立即恢复节点 1（正常充电模式） |
| 熄屏 | 立即恢复节点 1 |
| 游戏进程被杀 / 退出 | 约 2 秒内恢复节点 1（游戏期间开启的旁路） |
| 电池温度 ≥ 47℃（自动模式） | 下一次轮询恢复节点 1 |
| 卸载 / 停止服务 | 恢复节点 1 |
| 手动在 App/磁贴/悬浮条关闭 | 立即恢复正常，60 秒内自动模式不抢开 |

---

## 应用内更新与国内加速

### 工作方式

1. App 启动时自动检查更新（6 小时内不重复），也可在「更新与关于」卡片手动点击「检查更新」。
2. **版本元数据** `update.json` 托管在仓库 `main` 分支；App **并行**请求以下全部来源（附加时间戳绕过缓存），取返回中 `versionCode` **最高**的一份，避免个别镜像缓存未刷新导致漏掉新版本：

   | 顺序 | 来源 |
   | --- | --- |
   | 1 | `gh-proxy.com` 加速 raw |
   | 2 | `ghproxy.net` 加速 raw |
   | 3 | `gh-proxy.org` 加速 raw |
   | 4 | `ghfast.top` 加速 raw |
   | 5 | jsDelivr CDN（`cdn.jsdelivr.net`） |
   | 6 | jsDelivr Fastly（`fastly.jsdelivr.net`） |
   | 7 | GitHub raw 直连 |
   | 8 | GitHub Releases API |

3. **APK 下载**地址是 GitHub Releases 的 Release 资产，按以下顺序尝试（每个线路连接超时 8s、读取超时 15s，不符/超时/校验失败自动换下一个）：
   - 国内 GitHub 镜像：`gh-proxy.com`、`ghproxy.net`、`gh-proxy.org`、`ghfast.top`、`github.moeyy.xyz`、`ghproxy.cc`（镜像地址 = 前缀 + 完整 GitHub 资产 URL）
   - GitHub 直连兜底
4. 下载过程实时显示：当前线路、已下载/总大小、百分比；写入 `.part` 临时文件。所有线路都失败时保留「重试下载」按钮，无需重装。
5. 下载完成后校验文件大小与 **SHA-256**（来自 `update.json`），校验通过后重命名为 `update-<versionCode>.apk`，通过应用内 `ApkProvider`（`content://com.bypasscharge.files/...`）调用系统安装器；首次需要允许「安装未知应用」。

### `update.json` 格式

```json
{
  "versionCode": 17,
  "versionName": "1.6.6",
  "apkUrl": "https://github.com/mengyang201520/BypassCharge/releases/download/v1.6.6/BypassCharge-1.6.6-debug.apk",
  "sha256": "5d3ed0b2469e52ff6438ce2913abedd7ab69f1ed892b87dc7609c6a95a377834",
  "size": 124350,
  "notes": "更新说明...",
  "repo": "https://github.com/mengyang201520/BypassCharge",
  "mirrors": [
    "https://gh-proxy.com/",
    "https://ghproxy.net/",
    "https://gh-proxy.org/",
    "https://ghfast.top/",
    "https://github.moeyy.xyz/",
    "https://ghproxy.cc/"
  ]
}
```

> 如果镜像线路临时失效，App 会自动尝试列表中的下一个，无需手动干预；所有线路都失败时提示错误并保留“重试下载”按钮。

---

## 技术架构

```
app/src/main/java/com/bypasscharge/
├─ MainActivity.java          首页（纯 Java 自绘布局、1.5s 轮询、更新/免责声明/权限/诊断）
├─ ui/                        自绘控件：Theme、Ui、PowerRingView、PrimaryButtonView、
│                             AnimatedSwitchView、SegmentedControlView、GlassCardView、
│                             StatusPillView、StatusChipView、CollapseLayout、ChevronView、AuroraBackgroundView
├─ core/
│  ├─ BypassController.java   节点探测/读写/Settings 同步/su 执行
│  ├─ BatteryMonitor.java     电量、温度、插电、亮屏（兼容 ColorOS sticky 广播坑）
│  ├─ PowerMonitor.java       一条 su 命令读取功率节点
│  ├─ PowerSnapshot.java      纯 Java 功率解析（Oplus 电流 mA/反符号适配，可单测）
│  ├─ GameDetector.java       前台识别、游戏判定、游戏会话包名、pidof 进程存活
│  ├─ Prefs.java              SharedPreferences 配置
│  ├─ ToggleReceiver.java     广播入口（校验发送方 uid，异步 goAsync）
│  ├─ BypassProvider.java     ContentProvider IPC：state / set / game_session（唤醒冻结进程）
│  ├─ ApkProvider.java        向系统安装器提供私有目录 APK
│  ├─ UpdateManager.java      检查更新、镜像回退下载、SHA-256 校验
│  └─ DiagReceiver.java       只读诊断广播（logcat -s BypassDiag）
├─ service/                   GameWatchService（守护/自动旁路/悬浮条）、BootReceiver
├─ tile/BypassTileService.java 控制中心磁贴
└─ xposed/BypassModule.java   Vector 注入（业务类 hook 列表见下）
```

### 与游戏助手（11.3.3）的注入点

| Hook | 作用 |
| --- | --- |
| `business.gamedock.tiles.i.isApplicable()` | 返回 true，让面板显示「旁路供电」磁贴 |
| `business.module.bypasscharge.BypassChargeItemState.e()` | true（可见性） |
| `...bypasscharge.f.isFeatureEnabled(String)` | true |
| `...bypasscharge.f.v()` | true（支持旁路） |
| `...bypasscharge.f.getSwitch()` | 读取真实旁路状态（`Settings.System.bypass_charge_state`，带 4s 乐观值） |
| `...bypasscharge.f.z()` | 开关打开：放行官方流程后通过 Provider 写节点 |
| `...bypasscharge.f.l()` / `m(boolean)` | 关闭兜底 |
| `...bypasscharge.f.w()` | 是否有线充电（BatteryManager 兜底） |
| `...bypasscharge.f.gameStart/gameStop` | 游戏会话包名同步；gameStop 时抑制官方关旁路（由 App 按进程存活决定是否恢复） |
| `BypassChargeFragment.setLayoutEnabled(boolean)` | 强制启用开关布局 |
| `df1.a()`（默认包类） | 返回 3（设备支持） |
| `df1.c(boolean)`（默认包类） | 拦截系统 setChgConfig，转发给主 App |

> 实现细节：`df1`/`sw4` 在 jadx 中显示为 `defpackage.df1`，但 dex 中真实类名为默认包的 `df1`/`sw4`。

### 状态同步链路

`节点(mmi_charging_enable)` ⇄ `BypassController.setState()` → 写 `Settings.System.bypass_charge_state`（1=旁路/0=正常）→ 游戏助手模块 `getSwitch()` 读取；模块内 1.2s 监听线程发现外部变化时调用官方 `z()/l()` 刷新磁贴；所有 `set` 通过 `ContentProvider.call` 同步返回 `ok/state`。

---

## 从源码构建

### 环境

- JDK 17
- Android SDK Platform 35、Build-Tools 35.0.0
- Gradle 8.11.1（仓库自带 wrapper，首次运行会下载；也可用本地 Gradle）
- AGP 8.7.2、minSdk 26、compileSdk 35、targetSdk 35
- 唯一三方依赖：`io.github.libxposed:api:102.0.0`（`compileOnly`，不打进 APK）

### 步骤

```bash
git clone https://github.com/mengyang201520/BypassCharge.git
cd BypassCharge
# 配置 SDK 路径（二选一）
export ANDROID_HOME=/path/to/Android/Sdk
# 或者创建 local.properties：sdk.dir=/path/to/Android/Sdk
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

Windows 中文路径下如遇 AGP 非 ASCII 路径报错，已在 `gradle.properties` 中设置 `android.overridePathCheck=true`。

### 单元测试（功率解析）

```bash
mkdir -p out-test/com/bypasscharge/core
cp app/src/main/java/com/bypasscharge/core/PowerSnapshot.java out-test/com/bypasscharge/core/
cp tools/PowerSnapshotTest.java out-test/T.java
javac -encoding UTF-8 -d out-test/classes out-test/com/bypasscharge/core/PowerSnapshot.java out-test/T.java
java -cp out-test/classes T
# 期望输出 ALL PASS（14 项：µV/µA、mV/mA、旁路、真机 Oplus mA/反符号、厂商伪节点等）
```

### 自定义仓库地址

应用内更新地址集中在 `app/src/main/java/com/bypasscharge/core/UpdateManager.java` 的 `GITHUB_OWNER`、`GITHUB_REPO` 与 `DEFAULT_MIRRORS`，Fork 后改成自己的用户名/仓库即可。

---

## 发布新版本

1. 修改 `app/build.gradle.kts` 的 `versionCode`（递增）与 `versionName`。
2. `./gradlew assembleDebug`，记录 APK 的 `size` 与 `sha256`。
3. 推送代码并创建 Release（tag 如 `v1.6.2`），上传 APK 资产。
4. 更新仓库根目录 `update.json`（见上文字段）并推送 `main`。
5. 用户端 App 启动或手动检查即可发现更新；国内网络会自动走镜像下载。

仓库提供 GitHub Actions（`.github/workflows/android-build.yml`）在 push / PR 时自动构建 Debug APK 作为 CI 产物；正式 Release 建议使用固定签名密钥本地构建后上传（保证覆盖安装签名一致）。

---

## 常见问题 FAQ

**Q0：打开 App 显示「节点不可用 / 未找到旁路节点 / 未获得 Root 权限」？**
1. **先确认本应用已获得 root**：打开 App 首页「权限与诊断」卡片看 `Root` 是否为绿色；完全展开「运行诊断」看 `权限 root 可用/不可用`。
   - **KernelSU（隐藏 / 越狱模式）不会弹出授权窗口**：必须打开 KernelSU 管理器 →「超级用户」→ 搜索 `com.bypasscharge`（游戏旁路充电）→ 点进去手动打开「超级用户」开关。
   - Magisk 在首次请求时弹窗允许；如果之前误点了拒绝，到 Magisk → 超级用户 中把它改为允许。
   - 注意授权对象是 `com.bypasscharge`，不是游戏助手。
2. **1.6.6 起授权后无需重启**：之前版本若在授权前启动过 App，会把「未找到节点」缓存住，必须强行停止 App 重新打开；1.6.6 每 4 秒自动重试，授权后约 2~4 秒界面自动恢复。
3. **已 root 仍提示未找到节点**：展开诊断看 `节点` 行；本机需要存在 `/sys/devices/virtual/oplus_chg/battery/mmi_charging_enable`。可执行 `adb shell su -c 'ls -l /sys/devices/virtual/oplus_chg/battery/'` 确认机型/系统是否提供该节点（非 Find X6 Pro 或驱动改动过的系统可能不存在）。
4. 还是不行时抓日志：`adb logcat -s BypassController BypassDiag`，并执行 `adb shell am broadcast -a com.bypasscharge.action.DIAG -p com.bypasscharge` 后把 `BypassDiag` 输出发到 Issues。

**Q1：游戏助手面板里看不到「旁路供电」磁贴？**
- 确认 Vector 中模块 `com.bypasscharge` 已启用且作用域勾选了 `com.oplus.games`；
- 强制停止游戏助手 `adb shell am force-stop com.oplus.games` 后重新进游戏；
- 看日志 `adb logcat -s BypassCharge` 应出现 `all hooks installed`；若游戏助手升级过，需按新版本重新适配 hook。

**Q2：磁贴是灰色，但页面里已经开了？**
1.6.0 起磁贴严格跟随真实硬件节点；若仍异常，检查 `adb shell settings get system bypass_charge_state` 是否为 1，以及 `adb shell content call --uri content://com.bypasscharge.state --method state`。通过 App 主按钮或自动模式开启后，模块 1.2s 内会自动刷新磁贴。

**Q3：游戏助手里的开关点了没反应？**
- 确认已授予 `com.bypasscharge` root（KernelSU 需手动勾选）；
- 看日志 `adb logcat -s BypassCharge BypassProvider BypassController`，正常应有 `provider set(true) -> ok=true state=0`；
- 确认 GameWatchService 存活且耗电管理为「完全允许后台行为」。

**Q4：功率一直是 0 / 不变？**
- 1.5.1 起已适配 Oplus `battery/current_now`（mA、负=充电）与 VBUS 实测适配器功率；
- 正常充电时电池功率约 +0.2~0.6W 随充电管理波动，旁路时约 ±0.1~0.2W 噪声；适配器约 2.2W（5V/0.45A 供电环境）；
- 诊断页可查看 `功率来源 battery / usb` 与原始节点。

**Q5：切到别的 App 后旁路就关了？**
- 1.5.2 起支持：游戏进程仍存活（含后台）时保持旁路，游戏被杀/退出才恢复；需确保耗电管理允许后台行为，否则 `pidof` 检测无法运行。

**Q6：自动旁路不生效？**
- 确认已开启「自动旁路」、电量达到阈值、温度 < 47℃、有线充电、亮屏、游戏在前台；
- 确认耗电管理「完全允许后台行为」，否则 App 退后台约 10 秒会被 ColorOS 冻结；
- 展开「运行诊断」查看 `判断` 行（含 前台/游戏前台/游戏存活/有线/亮屏/电量/温度/自动/保持状态/动作）。

**Q7：应用内检查更新失败 / 下载很慢？**
- 元数据与下载均内置多条国内镜像线路并自动回退；若全部失败，请检查网络或稍后重试；
- 也可直接到 [Releases](https://github.com/mengyang201520/BypassCharge/releases) 手动下载安装。

**Q8：安装更新时提示「未知来源」？**
- 按提示允许本应用安装未知应用，返回 App 再点「安装更新」；系统安装器会出现覆盖安装确认。

**Q9：为什么需要这么多权限？**
- Root：写旁路节点 + 进程存活检测 + 自动 appops 授权 + 同步状态给游戏助手；
- 使用情况访问：识别前台应用是否游戏；
- 悬浮窗：游戏内悬浮条；
- 安装未知应用：App 内更新；
- 通知：前台守护服务保活。以上均只在本机使用，除更新外不联网。

---

## 免责声明

1. **本应用为个人学习、技术研究与自用工具，与 OPPO / ColorOS / 一加 / 游戏助手官方无任何关联，也未获其授权、认可或背书。**
2. 旁路供电功能通过 root 权限写入系统充电控制节点（sysfs）实现，属于高风险操作，可能导致设备发热、电池寿命下降、充电异常、死机、数据丢失或硬件损坏；使用前请自行评估并承担全部风险。
3. 解锁、root 或修改系统行为可能导致设备失去官方保修、无法接收 OTA 更新或触发安全检测，相关后果由使用者自行承担。
4. 本应用按“现状”提供，不附带任何明示或暗示的担保（包括但不限于适销性、特定用途适用性与不侵权）。作者不对因使用或无法使用本应用造成的任何直接、间接、附带或后果性损失负责。
5. 请仅在您拥有或获授权管理的设备上使用本应用，并遵守所在地区法律法规、设备厂商条款及开源协议；不得将其用于商业转售、恶意破坏或其他违法用途。
6. 使用本应用即表示您已阅读、理解并同意以上全部内容；若不同意，请立即停止使用并卸载本应用。

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源，欢迎自由使用、修改与分发（请保留版权与许可声明）。

- 项目地址：<https://github.com/mengyang201520/BypassCharge>
- 问题反馈：<https://github.com/mengyang201520/BypassCharge/issues>
- 更新日志：[CHANGELOG.md](CHANGELOG.md)

如果这个项目帮到了你，欢迎点一个 ⭐ Star。
