# 星语助手（Gemini + Muse 语音助手）

替代已停摆的出门问问小问语音助手。手表端录制 16 kHz 单声道 WAV，经 Wi-Fi（端口 45679）或蓝牙 RFCOMM 发往手机伴侣中继。

![星语助手界面示意图](../../docs/images/voice-assistant.png)

- **Gemini 模式**：Gemini 原生音频实时问答，单次请求同时返回语音转写与回复；手表端展示「我：<转写内容>」引用卡片并 TTS 播报
- **派给 Muse 模式**：语音先转写，再通过自建 Agent Bus 异步派单给 Muse
- 手机伴侣内置最近 50 条本地聊天记录与运行日志，可一键清空
- Gemini API Key、模型名、Agent Bus 地址与 Key 均由使用者在手机伴侣里填写，只保存在伴侣应用私有存储中；源码与预编译 APK 不含任何密钥

构建与安装：

```bash
../../scripts/build-manual.sh watch out/VoiceAssistWatch.apk
../../scripts/build-manual.sh phone out/VoiceAssistPhone.apk
adb connect <WATCH_IP>:5555
adb -s <WATCH_IP>:5555 install -r out/VoiceAssistWatch.apk
# 手机伴侣 APK 直接在手机上安装，填入自己的 Gemini API Key 后启动后台桥接
```
