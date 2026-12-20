# 隐私与联网说明

本仓库所有应用均无广告、无统计 SDK、无自有服务器。联网行为如下：

## 表盘（BlueSteps / BlueSteps CN Pro / Telemetry Pro）

- 天气：请求 Open-Meteo（`api.open-meteo.com`）或国内天气接口（`t.weather.itboy.net`），只发送经纬度或城市代码。
- 定位：优先使用手表 GPS；失败时可选用手动城市，或通过 IP 定位接口（淘宝 IP 接口、ipip、ip-api、ipwho.is 等）估算城市，地址反查使用 OpenStreetMap Nominatim。IP 定位接口会看到请求方的公网 IP，这是 IP 定位的固有原理。
- 步数、心率、电量等传感器数据只在本机显示，并缓存当日统计到应用私有存储，不上传。

IceBlue Digital 无联网权限，完全离线运行。

## 查找手机

手表与手机之间通过局域网 Wi-Fi UDP 广播（端口 45678）或蓝牙 RFCOMM 通信，不经过任何服务器。手机伴侣开机自启监听，收到指令后以闹钟音量响铃。

## 星语助手

- 手表端录音（16 kHz WAV）经 Wi-Fi（端口 45679）或蓝牙发送到手机伴侣。
- 手机伴侣把录音发送到 Google Gemini API（`generativelanguage.googleapis.com`），使用使用者在伴侣应用里自行填写的 API Key；源码与预编译 APK 中不含任何密钥。
- Agent Bus 模式下，语音先经 Gemini 转写，再把文本发送到使用者自行填写的 Agent Bus 地址（自建服务），使用使用者填写的 API Key 鉴权。
- API Key、Agent Bus 地址与最近 50 条问答记录只保存在手机伴侣的私有存储（SharedPreferences）中，可在应用内一键清空记录。
