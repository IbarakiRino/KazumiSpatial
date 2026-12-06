# PICO 验收取证

`acceptance_report.py` 使用 Python 标准库读取调试版的 `KazumiQa` JSON Lines。它核查 NFR-01、NFR-02 和 NFR-05 的测量证据。实际写入记录的 APK 需安装在测试设备上。

## 采集

在仓库根目录运行。把设备序列号、应用 ID 和输出路径替换成实际值。开始操作前等待 `Capture ready`，完成后按 Ctrl+C。也可用 `--seconds` 指定采集时长。

```sh
python3 pico/tool/acceptance_report.py capture \
  --serial "$PICO_TEST_SERIAL" \
  --app com.example.kazumispatial.p66caffa2 \
  --output evidence.jsonl
```

脚本按当前 Android 用户的应用 UID 筛选 `KazumiQa`，从设备下一秒起读取主日志缓冲区。脚本保留设备上的日志，输出本地 JSON Lines 和 `evidence.jsonl.context.json`。上下文会记录设备型号、OS 构建、采集是否完整、事件摘要，以及 ADB 可读取的采集前后已安装 APK SHA-256。可用 `--adb` 指定 ADB 的绝对路径。也可输入从真实设备独立保存的同格式日志。[Android 日志格式](https://developer.android.com/tools/logcat) [AOSP logcat 采集时间边界](https://android.googlesource.com/platform/system/logging/+/refs/heads/main/logcat/logcat.cpp)

## 补全上下文

用实际观察结果补全 `evidence.jsonl.context.json`，保留脚本生成的 `capture` 字段。独立采集的日志可另建上下文文件。下面是空白模板，`false` 表示待验证。APK 散列、硬件身份及受控场景由测试者根据真实证据确认。设备属性未显示模拟器标记时也需确认硬件类别。不要在备注中写入认证口令、令牌或签名媒体地址。

```json
{
  "target": "unknown",
  "device_model": "",
  "os_build": "",
  "app_id": "com.example.kazumispatial.p66caffa2",
  "tested_apk_sha256": null,
  "runtime_profile": "",
  "network": {"transport": "unknown", "description": ""},
  "sample_ids": {"mp4": "", "hls": ""},
  "scenarios": {"nfr01": "", "nfr02": "", "nfr05": ""},
  "switch_resource_evidence": "",
  "attestations": {
    "actual_headset": false,
    "installed_apk_verified": false,
    "cold_start_controlled": false,
    "lan_1080p_h264_verified": false,
    "switch_run_controlled": false,
    "switch_resources_stable": false
  }
}
```

- NFR-01 每次使用独立的冷启动应用进程，排除首次安装和网络请求。`home_ready` 计量从 Dart 本地存储就绪到目录提交 Compose 帧的间隔。另需观察主页可操作并记录方法。同一进程重复记录只计一次，至少 20 次。P95 上限 5 秒。
- NFR-02 在受控局域网使用 H.264 1080p MP4 和 HLS，各验证至少 20 次新媒体播放。`first_frame` 记录已解析媒体交给原画播放输出后，匹配到当前媒体与 Surface 的首帧回调。记录两种样本 ID 和网络环境，`network.transport` 填 `lan`。P95 上限各为 3 秒。ADB 反向端口的 `usb-reverse` 样本可作为补充。
- NFR-05 按原日志时间顺序收集至少 20 次 Shared→Cinema→Shared 同一播放往返。`space_switch` 记录用户操作到目标 Surface 首帧的中断，并用切换耗时及播放速率求预期进度，再与实际位置比较。相邻两段需来自同一进程，测试过程还需核对资源用量没有持续增长。P95 中断上限 2 秒，最大位置偏差上限 1 秒。

## 生成报告

```sh
python3 pico/tool/acceptance_report.py report \
  --input evidence.jsonl \
  --context evidence.jsonl.context.json \
  --output evidence-report.json
```

P95 使用最近秩法。退出码 `0` 表示报告内三项均通过，`1` 表示有具备有效真机上下文的门槛失败，`2` 表示证据未齐、模拟器仅作补充或参数有误。报告只覆盖这三项。其余设备验收、稳定性测量及人工交互仍按 PRD 执行。

```sh
python3 -B -m unittest discover -s pico/tool -p 'test_*.py'
```
