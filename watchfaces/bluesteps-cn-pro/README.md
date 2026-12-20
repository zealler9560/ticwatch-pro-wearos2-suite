# BlueSteps CN Pro（全中文改版）

Gemini 基于 Muse 的 [BlueSteps 原版](../bluesteps/) 深度改版。包名 `com.bluesteps.watchface.v2`（与原版共存），版本 2.2，minSdk 25 / targetSdk 28。

![BlueSteps CN Pro 效果图](../../docs/images/bluesteps-cn-pro.png)

## 功能

- 圆形 60 刻度秒环、左侧电量弧、右侧 7 种可切换进度弧（步数目标 / 倒计时 / 今日剩余 / 日照剩余 / 今年剩余 / 心率区间 / 热量目标）
- 可配置防烧屏超时与 8 方向像素偏移
- 矢量天气图标（当前 + 未来 3 小时）、离线中文农历（1900–2100）
- 100% 纯中文界面；步数直读硬件计步传感器，心率直读传感器
- 天气与定位逻辑继承原版：Open-Meteo 天气、GPS/手动城市/IP 定位兜底、Wi-Fi 绑定请求

## 构建与安装

```bash
../../scripts/build-manual.sh . out/BlueStepsCNPro.apk
adb connect <WATCH_IP>:5555
adb -s <WATCH_IP>:5555 install -r out/BlueStepsCNPro.apk
adb -s <WATCH_IP>:5555 shell pm grant com.bluesteps.watchface.v2 android.permission.BODY_SENSORS
adb -s <WATCH_IP>:5555 shell pm grant com.bluesteps.watchface.v2 android.permission.ACCESS_FINE_LOCATION
```

也可以用 Android Studio 打开本目录的 Gradle 工程构建。
