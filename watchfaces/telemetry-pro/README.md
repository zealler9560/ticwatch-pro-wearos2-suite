# Telemetry Pro 星环遥测表盘

Gemini 开发的多信息环绕式数字表盘。包名 `com.ticwatch.telemetryprov2`，版本 2.3.0，minSdk 25 / targetSdk 28。

![Telemetry Pro 效果图](../../docs/images/telemetry-pro.png)

- 本地心率 / 步数 / 电量 / 电池温度电压、指南针、环境光照
- 离线农历与节气、月相、日出日落天文计算
- 国内免 Key 天气接口 + 7 天离线预报缓存；Wi-Fi 绑定请求，绕开蓝牙伴侣代理；手动城市与自动定位可选
- 表端设置页（长按表盘 → 齿轮）：城市、主题、12/24 小时、防烧屏

构建与安装：

```bash
../../scripts/build-manual.sh . out/TelemetryPro.apk
adb connect <WATCH_IP>:5555
adb -s <WATCH_IP>:5555 install -r out/TelemetryPro.apk
adb -s <WATCH_IP>:5555 shell pm grant com.ticwatch.telemetryprov2 android.permission.BODY_SENSORS
adb -s <WATCH_IP>:5555 shell pm grant com.ticwatch.telemetryprov2 android.permission.ACCESS_FINE_LOCATION
```
