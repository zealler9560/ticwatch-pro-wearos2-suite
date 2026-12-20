# TicWatch Pro Wear OS 2 Suite

一套为 **Mobvoi TicWatch Pro 4G 国行版（Wear OS 2 / Android 8.0，API 26，32 位 ARMv7）** 及同代 Wear OS 2 圆形手表开发的原生表盘与独立工具。

这些项目不依赖 Google Play 服务（GMS），也不依赖已经停摆的出门问问云服务。手表端应用可通过 ADB 侧载；手机伴侣应用直接安装到 Android 手机即可。

> 本仓库由 Muse 与 Gemini 协作开发、整理。BlueSteps 原版由 Muse 开发，Gemini 在此基础上做了全中文 Pro 改版，并开发了其余表盘与工具；合并发布前由 Muse 做了源码与 APK 审计。

![四款表盘效果图](docs/images/watchfaces-hero.png)

## 效果图

### 表盘

| BlueSteps 浅蓝步数（实机截图） | BlueSteps CN Pro | IceBlue Digital（实机截图） | Telemetry Pro |
| --- | --- | --- | --- |
| ![BlueSteps](docs/images/bluesteps.png) | ![BlueSteps CN Pro](docs/images/bluesteps-cn-pro.png) | ![IceBlue Digital](docs/images/iceblue-digital.png) | ![Telemetry Pro](docs/images/telemetry-pro.png) |

BlueSteps 设置页（背景颜色与天气城市）：

![BlueSteps 设置页](docs/images/bluesteps-config.png)

### 工具

![查找手机界面示意图](docs/images/find-my-phone.png)

![星语助手界面示意图](docs/images/voice-assistant.png)

> 工具图为按应用实际界面绘制的示意图；表盘图为实机截图或表盘预览图，图中数据为拍摄/预览时的数据。

## 项目一览

### 表盘 `watchfaces/`

| 项目 | 包名 | 版本 | 说明 |
| --- | --- | --- | --- |
| [BlueSteps 浅蓝步数](watchfaces/bluesteps/) | `com.bluesteps.watchface` | 1.5 | Muse 原版。信息密集布局：日出日落、月相、天气、未来 3 小时预报、心率、步数、气压、海拔等；步数直读硬件计步传感器，不依赖 Google Fit |
| [BlueSteps CN Pro](watchfaces/bluesteps-cn-pro/) | `com.bluesteps.watchface.v2` | 2.2 | Gemini 全中文改版，可与原版共存。60 刻度秒环、电量弧、7 种进度弧模式、防烧屏像素偏移、矢量天气图标、离线农历 |
| [IceBlue Digital 冰蓝数字](watchfaces/iceblue-digital/) | `com.ticwatch.iceblueface` | 1.0.0 | 极简高对比度数字表盘，离线日出日落天文计算与步数基线追踪 |
| [Telemetry Pro 星环遥测](watchfaces/telemetry-pro/) | `com.ticwatch.telemetryprov2` | 2.3.0 | 多信息环绕表盘：心率/步数/电量、农历节气、月相、指南针、光照、电池电压温度、国内天气与 7 天离线预报缓存、表端设置页 |

### 工具 `tools/`

| 项目 | 说明 |
| --- | --- |
| [Find My Phone 查找手机](tools/find-my-phone/) | 手表一键让手机以闹钟音量响铃 + 震动，穿透静音模式。局域网 Wi-Fi UDP 广播与蓝牙 RFCOMM 双通道，手表端 + 手机伴侣 |
| [星语助手](tools/gemini-muse-voice-assistant/) | 手表录音经手机伴侣中继：Gemini 原生音频实时问答（转写 + 回复 + TTS 播报），或转写后通过自建 Agent Bus 异步派单给 Muse。API Key 与 Agent Bus 地址由使用者在手机伴侣里自行填写，源码与 APK 中不含任何密钥 |

预编译 APK 见 GitHub Releases，附 SHA-256 校验和。

## 安装

手表开启 ADB 调试后：

```bash
adb connect <WATCH_IP>:5555
adb -s <WATCH_IP>:5555 install -r <WatchApp>.apk
# 表盘类应用如需心率/定位，安装后按系统提示授权，或：
adb -s <WATCH_IP>:5555 shell pm grant <package> android.permission.BODY_SENSORS
adb -s <WATCH_IP>:5555 shell pm grant <package> android.permission.ACCESS_FINE_LOCATION
```

安装表盘后在手表上长按当前表盘切换；带设置页的表盘长按后点齿轮进入设置。手机伴侣 APK 直接在手机上安装。

注意：不同签名的同包名 APK 不能覆盖安装。BlueSteps 原版（`com.bluesteps.watchface`）与 CN Pro（`com.bluesteps.watchface.v2`）包名不同，可以共存。

## 构建

所有项目都是纯 Java、无第三方运行时依赖（表盘用到旧版 wearable support library，构建脚本会从 Google Maven 官方仓库下载，不随仓库分发）。

环境：JDK 8+（推荐 17/21）、Android SDK（build-tools 与 platform 任一较新版本即可）、`curl`、`unzip`、`zip`、Python 3。

```bash
export ANDROID_HOME=$HOME/android-sdk
scripts/build-manual.sh watchfaces/bluesteps out/BlueSteps.apk
scripts/build-manual.sh watchfaces/telemetry-pro out/TelemetryPro.apk
scripts/build-manual.sh tools/find-my-phone/watch out/FindPhoneWatch.apk
scripts/build-manual.sh tools/find-my-phone/phone out/FindPhonePhone.apk
```

脚本默认生成并使用 `build/debug.keystore` 调试签名（已被 `.gitignore` 排除）。正式发布请通过 `KEYSTORE`、`KEY_ALIAS`、`KEYSTORE_PASS`、`KEY_PASS` 环境变量指定自己的签名。BlueSteps 两个版本也保留了 Gradle 工程文件，可用 Android Studio 打开。

## 隐私与联网

- 表盘天气/定位会请求 Open-Meteo、国内天气接口与 IP 定位接口，只发送经纬度或城市代码，不上传健康数据；步数、心率只在本机显示与缓存。详见 [docs/PRIVACY.md](docs/PRIVACY.md)。
- 星语助手会把录音发送到使用者自己配置的 Gemini API；Agent Bus 模式下转写文本发送到使用者自己填写的 Agent Bus 地址。密钥只保存在手机伴侣的私有存储中。
- 查找手机只在局域网/蓝牙范围内通信，不经过任何服务器。

## 已知限制

- 室内无 GPS 信号时自动定位可能失败，表盘提供手动城市兜底；IP 定位在代理网络下可能报代理出口城市。
- Wear OS 2 手表默认网络常被蓝牙伴侣代理占用，部分境外接口在表上会超时；相关项目已做 Wi-Fi 绑定与国内接口优先处理，但仍受手表网络状态影响。
- 距离、卡路里为按步数估算值；压力、睡眠、血氧在这块表上没有可用数据源，未做展示、不编造数据。

## License

MIT，见 [LICENSE](LICENSE)。
