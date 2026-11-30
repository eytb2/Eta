# 小米 AI 通话接入（3.5.2）

接续 Antigravity 会话 `5803a063-1e3d-4271-b755-de69d0c4468c`。保留小米智能助理的系统音频采集、通话上行播放和原生界面，由 Eta 的 LSPosed 模块将识别、转译、对话和合成路由到用户配置的服务。无需改包名或重签小米 APK。

## 使用

1. 在 LSPosed 的 Eta 作用域中启用 `com.xiaomi.aiasst.service`，更新模块后在无通话时重启该应用进程。
2. 在 Eta 设置的“AI 通话与实时转译”中选择模型；语音模型可单独从已启用服务商同步，保留现有聊天模型。
3. 在系统应用信息中允许 Eta 后台运行，将 HyperOS 电池策略设为“无限制”。系统电池优化豁免与 HyperOS 后台策略分别检查，不能将前者当成后者已设置的证明。
4. “检查连接与模型配置”检查应用内通道及服务商模型列表，不代表已经完成跨进程 Hook、ASR/TTS 接口或真实通话验收。

## 本轮修复

此前 LSPosed 日志显示 Hook 安装成功，但 ASR、NLP、TTS 都以 `ipc_timeout_or_unavailable` 回退。上一会话只添加了 Provider 服务端，尚未接通客户端。

客户端现在优先调用 `content://io.github.mangi.eta.callai.bridge` 的同步 Binder 通道；仅在没有 Provider 或没有响应协议时尝试兼容 Messenger。后端明确返回失败、权限拒绝或传输失败时，不重放可能已经执行的操作。保留小米原厂回退开关。

服务端在调用入口核验 UID 对应的入口包；拒绝未授权请求并关闭其音频描述符。使用文件描述符传送音频，避免将整段音频放进 Binder 消息。记录操作类型、状态和耗时，不记录请求转写文本或 API 密钥。

ASR 分段/最终、NLP、TTS 分别设置截止时间。OpenAI 语音网络请求改为可取消调用，包含读取正文阶段；截止时间到达时关闭网络请求。系统冻结与网络仍可能导致失败，同步 Binder 不能替代后台运行设置。

“小爱帮我回”沿用多轮模型对话；“通话转文字”仅展示文本和建议，不自动发声；“我打字回复”沿用原生放行结构播报输入原文，快捷回复刷新不重复播报。

## 验证

本轮新增 UID 授权、音频描述符释放、请求标识往返和未知操作处理，以及本地阻塞 HTTP 服务的取消测试。编译与测试均使用指定 Docker 镜像。

真实电话对方音频采集、字幕刷新、双向翻译、发送文字后的上行播报，仍需在实际通话中逐项检查。某服务商模型列表可见，也不保证 `/audio/transcriptions` 或 `/audio/speech` 端点可用；语音接口报错时按设置回退原厂。

完整回归（Docker `:app:testDebugUnitTest --offline`）：340 个套件，2148 项测试，0 失败、0 错误，1 项既有 Shader 测试跳过。

## 本机离线合成（3.5.3）

用户选择更自然的端侧声音后，新增“本机离线神经 TTS（Kokoro / Sherpa）”模式。文字仍由配置的大模型生成，语音通过独立的 Sherpa Android TTS 引擎合成为 WAV，转换成 16 kHz 单声道 PCM，继续使用小米系统通话音轨。

默认指定 `com.k2fsa.sherpa.onnx.tts.engine`。阻止 Android 在该引擎不可用时自动绑定默认 Google TTS；只选择无需网络且已安装的音色。模型缺失或合成失败会返回失败，是否回退小米原厂仍遵守现有回退开关，原厂合成不保证离线。

安装引擎后，在 Eta 的语音合成后端中选择本机离线模式；点击“本地音色设置与试听”打开引擎应用选择 Speaker ID。Kokoro v1.1-zh 支持中英双语，Speaker ID 3–57 为中文女声，58–102 为中文男声；音色与快慢应以实机试听为准。独立引擎模式保留 Eta APK 体积，且无需更改手机全局默认 TTS 引擎。

来源：[官方引擎下载页](https://k2-fsa.github.io/sherpa/onnx/tts/apk-engine.html)、[Kokoro 中文音色与试听](https://k2-fsa.github.io/sherpa/onnx/tts/all/Chinese-English/kokoro-multi-lang-v1_1.html)。本次使用官方链接的 2.0.2 Kokoro int8 中文/英文引擎包，其 APK 未声明 INTERNET 权限。

3.5.2 的实测记录：系统 UID 请求重置约 2ms；固定文字 NLP 约 5.2s；合成测试音频 ASR 请求成功约 0.6s；239 Qwen3 TTS Base 返回 HTTP 400。17:04 的实际小爱通话日志记录了多次 Provider ASR/NLP 成功以及 TTS 原厂回退。本机离线模式用于提供独立于该云端 TTS 接口的合成路径。

不同 Sherpa 模型 APK 共用同一包名，换装会替换当前模型。Matcha 中英版当前只有一种音色，Kokoro 的多音色并不表示已验证包含同一 Matcha 说话人；有保留原声音要求时，应保留现有模型，不能直接换包。

本地模式完整回归：2152 项测试，0 失败、0 错误、1 项既有跳过。
