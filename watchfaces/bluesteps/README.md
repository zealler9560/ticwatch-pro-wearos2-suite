# BlueSteps 浅蓝步数（原版）

Muse 开发的原生表盘，面向 TicWatch Pro 国行 4G（Wear OS 2 / Android 8.0）。包名 `com.bluesteps.watchface`，版本 1.5，minSdk 25 / targetSdk 28。

![BlueSteps 实机截图](../../docs/images/bluesteps.png)

![BlueSteps 设置页](../../docs/images/bluesteps-config.png)

## 功能

- 顶部：日出（橙色太阳图标）| 月相 | 日落（红色太阳图标）；城市·天气温度；今日最低~最高、湿度、风向风速；未来 3 小时预报
- 中部：大字 24 小时制时间 + 小秒、电量分段条、日期与星期条（当天红色）
- 下部：距离 | 心率 | 步数三列网格；底部气压、海拔、卡路里、当日心率范围
- 整体布局向圆心内收，不贴圆边；环境模式黑底白字、每分钟刷新
- 长按表盘 → 齿轮：8 种背景颜色（深色自动白字）、天气城市（自动定位或手动选城市）

## 数据来源

- 步数：`TYPE_STEP_COUNTER` 硬件累计计数器直读，自维护当日基线；不依赖 Google Fit / Facer。首次安装当天从安装时刻起算
- 心率：`TYPE_HEART_RATE`，仅互动模式可见时监听
- 天气/日出日落/海拔：Open-Meteo 免 Key 接口，45 分钟刷新并缓存；请求绑定 Wi-Fi 网络，绕开蓝牙伴侣代理
- 定位：GPS → 手动城市 → 国内 IP 定位 → ipwho.is 兜底；室内无 GPS 时建议用手动城市
- 距离（步数×0.7 m）与卡路里（步数×0.04 kcal）为估算值

## 构建与安装

```bash
../../scripts/build-manual.sh . out/BlueSteps.apk
adb connect <WATCH_IP>:5555
adb -s <WATCH_IP>:5555 install -r out/BlueSteps.apk
adb -s <WATCH_IP>:5555 shell pm grant com.bluesteps.watchface android.permission.BODY_SENSORS
adb -s <WATCH_IP>:5555 shell pm grant com.bluesteps.watchface android.permission.ACCESS_FINE_LOCATION
```

也可以用 Android Studio 打开本目录的 Gradle 工程构建。
