# Android 12 / 12L 适配

开发分支：`compat/android-12`，基于 `10b8608c`。此分支最低版本为 Android 12（API 31），覆盖 Android 12L（API 32），继续支持 Android 13+；仅提供 ARM64 APK。主分支的最低版本没有被这项分支工作修改。

本分支版本：`3.5.1-android12`，versionCode `2026112802`。使用原 Release 密钥签名，包名仍为 `io.github.mangi.eta`。

## 实现

- IPC：Bundle、Parcelable 列表、文件描述符、Intent 附件改用带类型检查的兼容读取，保留截图原始字节和跨进程大文本传输。
- 应用查询：PackageManager 的应用、软件包、服务、Intent 解析统一经过版本分支，Android 12 使用旧重载。
- 无障碍：不再直接访问 API 33 的 uniqueId 和带预取策略的事件来源；Android 12 使用已有的窗口、控件、文字/描述身份校验，不伪造唯一 ID，也不放宽过期节点的核对。
- 语音及后台：私有广播使用 AndroidX 兼容注册；Android 12 不请求不存在的通知运行时权限；新版本语音分段回调按 SDK 分支处理。
- 图形：Android 12 使用普通背景与 Canvas 语音波形，完全避开 AGSL RuntimeShader。只有可选 `miuix-blur` 的清单最低版本被精确覆盖，该依赖的调用入口均经过应用自己的 API 33 检查；没有对所有依赖关闭最低版本检查。
- 返回键：API 31/32 的可聚焦浮层通过成对 BACK 按键关闭，忽略取消事件；API 33+ 使用系统 OnBackInvokedDispatcher，相关类型隔离在高版本实现中。
- 应用语言：Android 12 将选项保存在应用私有偏好中，在 Application/Activity attach 前应用资源配置，切换后重建 Activity；支持跟随系统、英文、简体及繁体。Android 13+ 继续使用系统 LocaleManager。
- 有界输入：替换 Java/API 33 才提供的 `InputStream.readNBytes`，继续保留读取上限、短读与 EOF 语义，避免数据库头、DexKit 库提取和 Root 一方应用请求在旧系统上崩溃。

Android 14 才提供的无障碍保护和受信任后台虚拟屏没有降级成不安全的模拟实现；Android 12/13 继续使用物理主屏与已有的授权后端。截图能力、Root、LSPosed 和厂商应用适配仍由实际设备与授权决定。

## 验证方法

所有构建、Lint 与测试都在 `agent-platform-android-builder:latest` 中执行：

```sh
bash scripts/build-agent-docker.sh :app:lintDebug -PetaApiCompatibilityCheck=true --offline
bash scripts/build-agent-docker.sh :app:testDebugUnitTest --offline
bash scripts/build-agent-docker.sh :app:assembleRelease --offline
```

`etaApiCompatibilityCheck` 只选择 NewApi / InlinedApi，不屏蔽 SDK 调用错误。完整规则的首次 Lint 曾遇到 Kotlin UAST 解析器崩溃，因此 SDK 检查单独执行，不能将其表述成所有 Lint 规则均通过。

Robolectric 的 API 31/32 回归覆盖 IPC（包括原始图像与描述符）、应用检查、无障碍观察/动作、启动页、语言持久化、浮层返回、广播租约，以及两套主题与语音波形的组合。还在 API 33/36 保留兼容边界检查。

这些是 API 模型和组合测试，不能代替真实手机上的视觉、音频、Root/Linux 环境或后台调度验收。本轮没有连接 Android 真机。

API 兼容检查结果：`NewApi` 错误 0，保留 3 个已知 `InlinedApi` 常量警告。API 37 助手标志只在对应 SDK 条件下加入；局域网权限申请受现有版本状态检查保护；高版本前台应用 Bundle 键在旧系统缺失时按空列表处理。这些常量不会造成缺失方法/类的链接错误。

测试基础设施升级到 Robolectric 4.18.1。旧版 4.17 在同一 JVM 运行多个 SDK 时会因字体 ZIP 文件系统重复打开而使原生运行库初始化失败；升级后的 JAR 已确认包含 `copyResourceDirectory` 的复用修复。依据：[上游修复](https://chromium.googlesource.com/external/robolectric/+/a52004a71eca5ec6c144108e6d436cb8a4e330ba)、[4.18.1 发布说明](https://github.com/robolectric/robolectric/releases/tag/robolectric-4.18.1)。这项依赖仅用于测试，不打入 APK。

最终完整单测：336 个测试类、2,228 项测试，失败 0、错误 0、跳过 1（既有 Shader 编译测试）。其中 IPC 120 项、无障碍兼容 10 项、启动页 6 项、通用 API 兼容 18 项、应用检查 9 项、语言设置 8 项、两套主题组合 2 项全部通过。测试代理改为仅转发显式配置的 Gradle 代理，不再强制其他机器连接 localhost:7897。
