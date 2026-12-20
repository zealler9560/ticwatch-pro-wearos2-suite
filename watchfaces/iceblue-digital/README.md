# IceBlue Digital 冰蓝数字表盘

Gemini 开发的极简高对比度数字表盘。包名 `com.ticwatch.iceblueface`，版本 1.0.0，minSdk 25 / targetSdk 28。无联网权限，完全离线。

![IceBlue Digital 实机截图](../../docs/images/iceblue-digital.png)

- 离线日出日落天文计算（`SolarCalculator.java`）
- 步数基线追踪（`StepTracker.java`），直读硬件计步传感器
- 心率、电量、距离、日期星期一屏显示

构建与安装：

```bash
../../scripts/build-manual.sh . out/IceBlueDigital.apk
adb connect <WATCH_IP>:5555
adb -s <WATCH_IP>:5555 install -r out/IceBlueDigital.apk
adb -s <WATCH_IP>:5555 shell pm grant com.ticwatch.iceblueface android.permission.BODY_SENSORS
adb -s <WATCH_IP>:5555 shell pm grant com.ticwatch.iceblueface android.permission.ACCESS_FINE_LOCATION
```
