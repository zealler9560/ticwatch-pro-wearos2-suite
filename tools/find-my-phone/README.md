# Find My Phone 查找手机

脱离 Mobvoi / GMS 的手表找手机工具：手表一键让手机忽略静音模式，以最大闹钟音量响铃并震动，锁屏全屏停止页。

![查找手机界面示意图](../../docs/images/find-my-phone.png)

- 双通道：局域网 Wi-Fi UDP 广播（端口 45678）+ 蓝牙 RFCOMM，无 Wi-Fi 时也能用
- `watch/` 手表端（`com.ticwatch.findphone.watch`），`phone/` 手机伴侣（`com.ticwatch.findphone.phone`，开机自启监听）
- 只在局域网/蓝牙范围内通信，不经过任何服务器
- 建议在手机系统设置里为伴侣应用关闭电池优化并允许后台运行

构建与安装：

```bash
../../scripts/build-manual.sh watch out/FindPhoneWatch.apk
../../scripts/build-manual.sh phone out/FindPhonePhone.apk
adb connect <WATCH_IP>:5555
adb -s <WATCH_IP>:5555 install -r out/FindPhoneWatch.apk
# 手机伴侣 APK 直接在手机上安装，并启动后台监听服务
```
