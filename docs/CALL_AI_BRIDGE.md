# AI 通话与 Eta 内置语音（3.5.4，最低 API 33）

“小爱帮我回”的回复文字由用户配置的大模型生成；选用“Eta 内置 Matcha”后，声音在 Eta 自己的进程中离线合成，再转换为 16 kHz 单声道 PCM，通过小米原有的通话音轨发送给对方。无需安装独立 Matcha、Sherpa 或 Google TTS 应用。

## 设置与音色

1. 在 LSPosed 的 Eta 作用域启用 `com.xiaomi.aiasst.service`，更新模块后在无通话时重启该应用。
2. 在 Eta → 设置 → AI 通话与实时转译中，配置 ASR 和大模型；语音合成后端选择“Eta 内置 Matcha（离线，无需独立应用）”。
3. 将 Eta 的 HyperOS 电池策略设为“无限制”。系统 Doze 豁免与 HyperOS 后台策略是两项独立配置；同步 Binder 不能替代系统的后台运行设置。

内置的是当前已确认的 Matcha 中英单音色模型，保留该声音；不是将它替换为 Kokoro 的另一个声音。Kokoro 音色多，不代表已经验证包含这一 Matcha 说话人。仍保留外部离线引擎模式作为兼容选择，独立 Sherpa 模型 APK 之间会因同包名而相互替换。

“大模型”和“语音合成”分开配置。内置模式不调用 239 的 `/audio/speech`；当内置合成异常时，是否回退小米原厂仍由已有回退开关控制。原厂合成不保证离线。

## 内置资源与可复现构建

- Kotlin TTS API 来自 Sherpa-ONNX `v2.0.2`，原始版权声明及许可证保留。
- `libsherpa-onnx-jni.so`、`libonnxruntime.so`、Matcha 模型、Vocos 声码器、词典、文本规范化资源均进入 Eta APK。
- 资源来自固定 Hugging Face 提交的官方模型包，SHA-256 为 `608c831c9b0e9b847f93026310b4aefc1ecc15a83820e317621fff1bb38d4da9`，与本次手机上使用的 Matcha 包一致。
- 构建配置见 `gradle/callai-embedded-tts.json`。`prepareCallAiTts` 校验资源并写入 `app/build/generated/callai-tts`，通过 Android Variant API 加入资源和 JNI 源目录。
- 大文件只进入被忽略的 `.model-cache` 与构建产物，避免把模型二进制提交到 Git。首次构建需要在线准备固定资源，之后可离线构建。最终安装包已含模型，运行时不用下载或访问外部引擎。

所有构建和测试在指定 Docker 镜像运行：

```sh
# 缓存已准备时
bash scripts/build-agent-docker.sh :app:testDebugUnitTest :app:assembleRelease --offline
# 首次在线构建可按环境传入 JVM 代理，准备脚本会继承显式 HTTPS 代理。
```

推理实例串行复用；内存紧张时只释放闲置实例。取消在原生句子回调处生效，已取消请求的部分音频不返回给调用方。浮点输出转换时饱和到 PCM16，无效浮点数按静音处理。

JNI 要求回调存在 `invoke(float[]): java.lang.Integer`。使用固定 Java 适配类及保留规则，避免新 Kotlin INDY lambda 仅有擦除后的接口签名而使原生库查找失败；包含该签名和取消状态的回归测试。

## 跨进程链路

客户端优先调用 `content://io.github.mangi.eta.callai.bridge` 的同步 Binder 接口；仅在旧版缺少 Provider 或没有响应协议时尝试兼容 Messenger。后端已返回失败、权限拒绝或传输失败时，不重放可能已执行的操作。

服务端验证调用 UID 对应的入口包，授权后切回 Eta 身份执行。拒绝请求时关闭其音频描述符。音频通过文件描述符传输，日志记录操作类型、来源、状态与耗时，不记录转写文本或密钥。语音 HTTP 请求可取消，包括读取响应正文阶段。

“小爱帮我回”沿用多轮模型对话；“通话转文字”只生成字幕与建议；“我打字回复”按输入原文播报，候选词刷新不重复发声。

## 验证范围

- 自动化：2154 项测试，0 失败、0 错误、1 跳过；覆盖调用 UID、描述符关闭、请求往返、阻塞 HTTP 取消、离线引擎筛选、JNI 回调签名、PCM 转换和既有全部回归。
- 构建准备：3 项检查通过，包括损坏缓存拒绝、离线缓存缺失时禁止网络、输出路径越界拒绝。
- 实机：停止独立 TTS 引擎后，Eta 返回 `embedded:matcha-zh-en` 和有效 PCM；两份原生库加载路径均在 Eta 的应用目录。
- 最终 R8 包发布前需再次验证原生推理，以覆盖 JNI 名称和签名保留。独立合成已生成试听 WAV；本次大模型串联诊断在 12 秒预算内取消，未据此宣称整条模型回复链路通过。电话对端是否收到完整音频仍以实际通话测试为准。

来源：[Sherpa-ONNX](https://github.com/k2-fsa/sherpa-onnx)、[官方模型包下载页](https://k2-fsa.github.io/sherpa/onnx/tts/apk-engine.html)。模型原始 README 随模型一起保留在 APK 中。
