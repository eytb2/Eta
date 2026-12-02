# merge-v400 合并评审与修复记录

## 扫描信息

| 项目 | 详情 |
| --- | --- |
| 时间 | 2026-12-01T19:17:43+08:00 |
| 仓库 | /media/lemon/tech_ext4/source/Eta |
| 评审模式 | history，静态扫描与关键路径人工检查 |
| 评审基线 | e8adf27ea684a304437e2287f6cd1371691bce15 → 2a24648831abdbf5933ada521e2c6d707ab873d0 |
| 合并内容 | bd2ffbf7 合并 upstream/main 33be0314，随后包含 36a512be、2a246488 修正 |
| 修复源码提交 | ea144913d66b62a8e40270cd3f5440aadcecb7f4 |
| 变更文件数 / 需扫描 / 跳过 | 913 / 799 / 114（含二进制、图片、文档等；跳过不代表已完成语义检查） |
| 工具 | Finest-code-review 2.6.2；远程版本检查失败后使用本地版本 |

本报告以用户上传的 merge-v400 为准。上游和用户已有的合并变更属于输入；本次修复见问题列表。前一轮独立 review/upstream-4.0 候选不作为本报告基线。静态扫描结果经过人工筛选，不把函数行数等启发式提示直接当作缺陷；本报告不声称对全部变更逐行证明正确。

## 风险汇总

| 级别 | 数量 | 状态 |
| --- | ---: | --- |
| 高 / P1 | 1 | 已修复 |
| 中 / P2 | 4 | 已修复 |
| 低 / P2 | 1 | 已修复 |
| 总计 | 6 | 已实施，硬件验证边界见下文 |

## 问题列表

### 1. [高 / P1] Android 13 主线兼容丢失

- 来源：合并差异及实际源码核对。
- 位置：[app/build.gradle.kts:68](https://github.com/eytb2/Eta/blob/2a24648831abdbf5933ada521e2c6d707ab873d0/app/build.gradle.kts#L68)（原 merge-v400 行号）。
- 证据：`minSdk = 34`，且原生终端库与多个系统 API 调用一同升至 Android 14。
- 影响：此前明确要求的 API 33 设备无法安装；只改 minSdk 又会在调用新 API 时崩溃。
- 修复：恢复 `minSdk = 33`、稳定版本的 API 33 终端原生库及相同源码构建目标；逐处恢复 SDK 判断，Android 13 禁用需要 Android 14 安全隔离能力的后台虚拟屏和发送者身份保护。

```kotlin
if (Build.VERSION.SDK_INT >= 34) { /* API 34 路径 */ }
```

### 2. [中 / P2] 溢出压缩后重试仍发送旧消息

- 来源：合并差异及实际源码核对。
- 位置：[app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt:284](https://github.com/eytb2/Eta/blob/2a24648831abdbf5933ada521e2c6d707ab873d0/app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt#L284)（原 merge-v400 行号）。
- 证据：`context.compact(force = true, allowEmergencyPrune = true)` 后没有重建先前生成的 `requestMessages`。
- 影响：真实上下文溢出后即使摘要成功，重试仍会携带原来过长的消息而再次失败。
- 修复：压缩完成后重新应用角色及屏幕上下文投影；保留单次重试、托管工具副作用及签名工具链保护。

```kotlin
requestMessages = AssistantScreenContextProjection.project(roleplayContext?.projectMessages(messages) ?: messages)
```

### 3. [中 / P2] 手动压缩改变工具目录

- 来源：合并差异及实际源码核对。
- 位置：[app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeRunExecutor.kt:383](https://github.com/eytb2/Eta/blob/2a24648831abdbf5933ada521e2c6d707ab873d0/app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeRunExecutor.kt#L383)（原 merge-v400 行号）。
- 证据：生图目录只在 `OP_CHAT` 开启；第 406 行任务工具也只在 `work != null` 时注入。合并后的测试将完整相等断言放宽成子集。
- 影响：手动压缩请求改变聊天前缀中的工具定义，破坏上游保持目录一致以复用缓存的约定；放宽测试隐藏了回归。
- 修复：CHAT 和 COMPACT 使用相同工具目录，压缩仍通过 `tool_choice = none` 禁止执行；恢复完整 JSON 相等断言，并覆盖生图和 task_control。

```kotlin
if (supportsHistoryTool(request.operation)) WorkTools.appendSchemas(runTools)
```

### 4. [中 / P2] 终端重复留出系统栏空间，缺少页面返回回调

- 来源：合并差异及实际源码核对。
- 位置：[app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppRoot.kt:552](https://github.com/eytb2/Eta/blob/2a24648831abdbf5933ada521e2c6d707ab873d0/app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppRoot.kt#L552)（原 merge-v400 行号）。
- 证据：`RoutedShell(route = AppRoute.Terminal)` 使用默认外层留白，终端内部工具栏也处理系统栏；调用处未传 `onBack`。
- 影响：终端顶部出现额外空白，普通模式缺少显式返回入口。
- 修复：终端路由设置 `applyShellPadding = false`，并连接 `onBack = ::popRoute`。Android/Linux 与多会话实现继续保留。

```kotlin
RoutedShell(route = AppRoute.Terminal, applyShellPadding = false)
```

### 5. [中 / P2] 删除共享目录前未卸载 Root 挂载

- 来源：合并差异及实际源码核对。
- 位置：[app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/SharedFoldersScreen.kt:214](https://github.com/eytb2/Eta/blob/2a24648831abdbf5933ada521e2c6d707ab873d0/app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/SharedFoldersScreen.kt#L214)（原 merge-v400 行号）。
- 证据：先执行 `SharedFolderMounts.save(updated)`，之后只运行 `rmdir`；实际 bind mount 不会被 rmdir 卸载。
- 影响：条目消失后仍可能留下全局挂载，失去 UI 管理入口。挂载操作的忙碌状态在异常时也无法复位。
- 修复：先卸载再保存，卸载失败保留配置并显示错误；finally 复位忙碌状态；恢复逐项 Root/PRoot 类型切换，保留原来的单项挂载与全部卸载入口。

```kotlin
if (!RootBindMounts.umount(shellSupervisor, target).ok) return@launch
```

### 6. [低 / P2] 新版本沿用已发布版本号代码

- 来源：合并差异及实际源码核对。
- 位置：[app/build.gradle.kts:71](https://github.com/eytb2/Eta/blob/2a24648831abdbf5933ada521e2c6d707ab873d0/app/build.gradle.kts#L71)（原 merge-v400 行号）。
- 证据：`versionName = "4.0.1"` 仍对应已用于 3.5.4 的 `versionCode = 2026113003`。
- 影响：发布代码不能严格递增，升级渠道和版本排序无法可靠区分新旧包。
- 修复：按仓库既有日期编码规则递增为 2026120101；保留原签名以支持覆盖更新。

```kotlin
versionCode = 2026120101
```

## 已有正确修复与保留能力

- IPC：STEER 使用 18/19，CallAI 使用 20/21；已有修正正确，保留编号，并增加 MSG 常量唯一性回归测试。
- ask_question 独立卡片、回答回调、角色名称搜索、历史检索、任务中心入口、CallAI 设置入口已存在，不重复改写。
- 终端 Android/Linux 环境切换、PTY 与块模式、多会话、选择复制及快捷键实现均保留。布局修正仍需真机观察。
- 内置 Matcha 与模型打包、TTS 空闲释放及通话链路保留；没有更换音色或引入独立 TTS 应用依赖。
- 保留 BREENO/XiaoAI 入口包及 Gradle 3 GB / Kotlin in-process 的 chroot 构建设置。

## 手机旧版会话追加排查

ADB 确认手机为 3.5.4。最后更新会话累计 1500 条工具记录：成功 1371、失败 128、未知 1。另修复三项既存运行时问题：正常后台等待误判无进展、未知操作阻止结构化 job 查询、明确“继续”新建任务导致计划/证据分离。这些来源于旧版实机会话，不重复计为 merge-v400 新增的 6 项合并问题。

详见 [手机失败诊断](docs/reviews/PHONE_AGENT_FAILURES_20261201.md)。WorkCoreTest 新增四个回归，保护查询与副作用的边界，不放开任意 Shell 重放或无证据完成计划。

## 其他检查结论

- 配置：minSdk 33、targetSdk 37；主线恢复 Android 13，独立 Android 12 分支未改动。重复 RECEIVE_BOOT_COMPLETED 权限去重。
- 二进制：终端两份原生库及配套源包复用已发布 main 的 API 33 版本；相关 C 源码与依赖未因上游 API 目标调整而变化，构建脚本同步恢复 API 33。APK 进一步检查 ARM64、模型内容、签名和 R8 JNI 保留规则。
- API 边界：使用 Lint NewApi/InlinedApi 检查，并加入 API 33 Robolectric 回归；运行时 SDK 判断保留 Android 14+ 的能力限制，不通过删减安全校验来冒充完整支持。
- 扩展评审插件未配置，无扩展结论。未发送外部审查服务、Gerrit 评分或群消息。

## 验证

- Docker 镜像：agent-platform-android-builder:latest，未在宿主机编译。
- 定向回归：合并相关 25 项、WorkCoreTest 17 项均通过。
- 完整单元测试：2190，失败 0，错误 0，跳过 1。
- API Lint：NewApi / InlinedApi 零问题。
- Release：4.0.1 / 2026120101，ARM64，minSdk 33；原签名、固定模型 SHA、原生库及 R8 JNI 核验通过。
- 差异检查：git diff --check 通过。
- 实机：已从 3.5.4 覆盖安装并启动 4.0.1；16 个会话、14601 条消息、最后会话 3860 条消息完整保留；内置 Matcha 配置保留；终端与真实通话未完成实机验收。真实电话音频与 Root 挂载完整验收尚未完成；API 33 单测和 Lint 不等同于 Android 13 全机型验收。

## 变更文件明细

完整合并差异：[e8adf27e…2a246488](https://github.com/eytb2/Eta/compare/e8adf27ea684a304437e2287f6cd1371691bce15...2a24648831abdbf5933ada521e2c6d707ab873d0)。下面为扫描时实际文件清单，变更状态沿用 Git：

<details>
<summary>913 个合并变更文件</summary>

```text
M	.github/actions/setup-build/action.yml
M	README.md
M	README_EN.md
M	app/build.gradle.kts
M	app/src/main/AndroidManifest.xml
M	app/src/main/assets/builtin_skills/manifest.json
D	app/src/main/assets/builtin_skills/self-improving-agent/SKILL.md
M	app/src/main/assets/builtin_skills/skill-creator/SKILL.md
D	app/src/main/assets/googlequicksearchbox-systemizer.zip
A	app/src/main/assets/licenses/katex-fonts-OFL.txt
A	app/src/main/assets/licenses/ratex-MIT.txt
M	app/src/main/assets/native-sources/eta-native-build.tgz
M	app/src/main/jniLibs/arm64-v8a/libeta_pty.so
M	app/src/main/jniLibs/arm64-v8a/libproot_exec.so
A	app/src/main/kotlin/io/github/mangi/eta/AppContainer.kt
M	app/src/main/kotlin/io/github/mangi/eta/EtaApp.kt
M	app/src/main/kotlin/io/github/mangi/eta/ModuleMain.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/accessibility/AccessibilityNodeTreeCollector.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/accessibility/AccessibilityProtectionClient.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/accessibility/AccessibilityScreenshotCapturer.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/accessibility/AccessibilityScrollHeuristics.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/accessibility/AgentAccessibilityService.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/auth/CodexOAuth.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/auth/LoopbackAuthorizationReceiver.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/auth/OAuthHttpClient.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/auth/OidcTokenVerifier.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/auth/ProviderAuthModels.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/auth/ProviderCredentialSessions.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/auth/ProviderCredentialStorage.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/auth/ProviderOAuthClient.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/callai/CallAiHeadlessLlmClient.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/callai/CallAiOpenAiSpeechClient.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/callai/CallAiServiceBackend.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/context/PersonalSearchTools.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/device/AgentFileReferenceGateway.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/device/BoundedFileCopy.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/device/FlashlightController.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/device/RootShellDeviceController.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/imagegen/EtaFileProvider.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/imagegen/GeneratedImageActivityPayload.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/imagegen/GeneratedImageStore.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/imagegen/ImageGenClients.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/imagegen/ImageGenRuntimeConfig.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/imagegen/ImageGenToolCatalog.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/imagegen/ImageGenToolExecutor.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/mcp/McpHttpClient.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/mcp/McpRunContext.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/mcp/McpServerManager.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/media/AgentImageCodec.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/media/AgentModelImageEncoder.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentContextCompactor.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentContextSession.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentContextSnapshot.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentContextSummarizer.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentConversationCodec.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentDeviceResultFormatter.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentFileResultFormatter.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentInteractionToolCatalog.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentPersonalResultFormatter.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentPhoneResultFormatter.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentPhoneToolCatalog.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentPlanToolCatalog.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentPromptBuilder.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentSensitiveToolPolicy.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentToolBatchRecovery.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentTraceFormatter.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentVirtualDisplayToolCatalog.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/model/CitationFormatter.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/ConversationTitleGenerator.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/model/GeminiCitationFormatter.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/model/ProviderUrls.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/model/SignedToolContext.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentBrowserToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentBrowserToolCatalog.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentContextAppToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentContextAppToolCatalog.kt
R096	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentConversationToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentConversationToolCatalog.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentDeviceToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentDeviceToolCatalog.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentFileToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentFileToolCatalog.kt
R096	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentFileVisionToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentFileVisionToolCatalog.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentGestureToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentGestureToolCatalog.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentMemoryToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentMemoryToolCatalog.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentPersonalSearchToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentPersonalSearchToolCatalog.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentPhoneToolCatalog.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentSkillToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentSkillToolCatalog.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentTerminalToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentTerminalToolCatalog.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentTextSystemToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentTextSystemToolCatalog.kt
R092	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentToolCatalog.kt
R095	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentToolSchema.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentToolSchema.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentWebToolCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/catalog/AgentWebToolCatalog.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/format/AgentDeviceResultFormatter.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/format/AgentFileResultFormatter.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/format/AgentPersonalResultFormatter.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/format/AgentPhoneResultFormatter.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/format/AgentTraceFormatter.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/format/CitationFormatter.kt
R088	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentHttpClient.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/AgentHttpClient.kt
R085	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentModelClient.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/AgentModelClient.kt
R070	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentModelFailure.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/AgentModelFailure.kt
R096	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentModelRetry.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/AgentModelRetry.kt
R093	app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentProvider.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/AgentProvider.kt
R096	app/src/main/kotlin/io/github/mangi/eta/agent/model/AnthropicMessagesProvider.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/AnthropicMessagesProvider.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/model/AuthorizedProviderHttp.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/AuthorizedProviderHttp.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/model/CustomHeaderFilter.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/CustomHeaderFilter.kt
R059	app/src/main/kotlin/io/github/mangi/eta/agent/model/ProviderClientFactory.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/ProviderClientFactory.kt
R093	app/src/main/kotlin/io/github/mangi/eta/agent/model/ProviderMessageContent.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/ProviderMessageContent.kt
R083	app/src/main/kotlin/io/github/mangi/eta/agent/model/ProviderParameterDiagnostics.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/ProviderParameterDiagnostics.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/model/ProviderReasoning.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/ProviderReasoning.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/model/ProviderRequestHeaders.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/ProviderRequestHeaders.kt
R089	app/src/main/kotlin/io/github/mangi/eta/agent/model/ProviderSseReader.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/ProviderSseReader.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/ProviderUrls.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/model/RequestBodyMerge.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/RequestBodyMerge.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/gemini/GeminiCitationFormatter.kt
R050	app/src/main/kotlin/io/github/mangi/eta/agent/model/GeminiEphemeralState.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/gemini/GeminiEphemeralState.kt
R077	app/src/main/kotlin/io/github/mangi/eta/agent/model/GeminiInteractionsProvider.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/gemini/GeminiInteractionsProvider.kt
R086	app/src/main/kotlin/io/github/mangi/eta/agent/model/GeminiInteractionsRequest.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/gemini/GeminiInteractionsRequest.kt
R080	app/src/main/kotlin/io/github/mangi/eta/agent/model/GeminiInteractionsStream.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/gemini/GeminiInteractionsStream.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/model/GeminiToolSchema.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/gemini/GeminiToolSchema.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/gemini/VertexGenerateContentProvider.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/gemini/VertexGenerateContentRequest.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/gemini/VertexGenerateContentStream.kt
R097	app/src/main/kotlin/io/github/mangi/eta/agent/model/GrokToolSchema.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/openai/GrokToolSchema.kt
R089	app/src/main/kotlin/io/github/mangi/eta/agent/model/OpenAiChatCompletionsProvider.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/openai/OpenAiChatCompletionsProvider.kt
R091	app/src/main/kotlin/io/github/mangi/eta/agent/model/OpenAiRequestMessages.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/openai/OpenAiRequestMessages.kt
R086	app/src/main/kotlin/io/github/mangi/eta/agent/model/OpenAiResponsesProvider.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/openai/OpenAiResponsesProvider.kt
R092	app/src/main/kotlin/io/github/mangi/eta/agent/model/ResponsesEphemeralState.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/openai/ResponsesEphemeralState.kt
R095	app/src/main/kotlin/io/github/mangi/eta/agent/model/ResponsesRequestBuilder.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/openai/ResponsesRequestBuilder.kt
R093	app/src/main/kotlin/io/github/mangi/eta/agent/model/SubscriptionResponsesRequest.kt	app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/openai/SubscriptionResponsesRequest.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/AgentOverlayState.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/AgentOverlayText.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/AgentOverlayVisibilityPolicy.kt
R077	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/AgentOverlayCapsule.kt	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/ui/AgentOverlayCapsule.kt
R075	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/AgentOverlayContent.kt	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/ui/AgentOverlayContent.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/GestureIndicator.kt	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/ui/GestureIndicator.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/VirtualDisplayStageCard.kt	app/src/main/kotlin/io/github/mangi/eta/agent/overlay/ui/VirtualDisplayStageCard.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/phone/NativeSystemOperations.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/phone/display/VirtualDisplayActivity.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/roleplay/CharacterMemoryTools.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/roleplay/RoleplayHistoryProjection.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentContinuationBuilder.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentConversationIdentity.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentExecutionService.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRunTiming.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeImageTransfer.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeOverlayHost.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimePolicy.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeRequestConfigResolver.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeRunExecutor.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeService.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeSession.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/EntrySurfaceGuard.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/RuntimeRunRegistry.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/SearchSuggestionsPayload.kt
R055	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentEventRecoveryProjection.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentEventRecoveryProjection.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentExternalArchivePayload.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentExternalArchivePayload.kt
R094	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentLegacyConversationProjection.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentLegacyConversationProjection.kt
R084	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentResultMailbox.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentResultMailbox.kt
R096	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRunArchiveStore.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentRunArchiveStore.kt
R094	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRunCheckpointRecorder.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentRunCheckpointRecorder.kt
R093	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRunCheckpointStore.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentRunCheckpointStore.kt
R097	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeResultStore.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentRuntimeResultStore.kt
R095	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentEvent.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentEvent.kt
R086	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentEventJsonCodec.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentEventJsonCodec.kt
R097	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeAttachDelivery.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeAttachDelivery.kt
R078	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeClient.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeClient.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeConnection.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeConnection.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeImageTransfer.kt
R093	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeWire.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeWire.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentUiHandoffPayload.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentUiHandoffPayload.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentWireText.kt	app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentWireText.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskAlarmScheduler.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskHealthChecker.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskNotificationManager.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskReceiver.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskRunContext.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskRunReportRegistry.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskRunner.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskScheduleCalculator.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskToolCatalog.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskToolExecutor.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/skill/PublicGitHubSkillSource.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/skill/SkillPackageInstaller.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/skill/SkillRuntime.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/subagent/AgentSubagentToolCatalog.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/subagent/SubagentExecutor.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/subagent/SubagentProfile.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/subagent/SubagentProfileCatalog.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/subagent/SubagentSessionStore.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/BackgroundCommandNotification.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/ConsoleSessionController.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/DetachedTaskSupervisor.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/RootBindMounts.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/RootShellTerminalController.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/ShellProcessSupervisor.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/TerminalExecutionContext.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/TerminalRuntime.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/UserTerminalController.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/AgentFileOperations.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/files/AgentFileOperations.kt
R097	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/FileToolBackend.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/files/FileToolBackend.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/FileToolDispatcher.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/files/FileToolDispatcher.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/FileToolGlob.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/files/FileToolGlob.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/FileToolSearch.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/files/FileToolSearch.kt
R060	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/FileToolTextReader.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/files/FileToolTextReader.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/LocalFileToolBackend.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/files/LocalFileToolBackend.kt
R097	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/ShellFileToolBackend.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/files/ShellFileToolBackend.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/AlpineEnvironmentInstaller.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/AlpineEnvironmentInstaller.kt
R093	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/AlpineEnvironmentPaths.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/AlpineEnvironmentPaths.kt
R090	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/AndroidBusyBox.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/AndroidBusyBox.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/DebianEnvironmentInstaller.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/DebianEnvironmentInstaller.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/LinuxApkAnalysisInstaller.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/LinuxApkAnalysisInstaller.kt
R087	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/LinuxEnvironmentPaths.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/LinuxEnvironmentPaths.kt
R095	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/LinuxFileExplorer.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/LinuxFileExplorer.kt
R087	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/LinuxPackageProfiles.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/LinuxPackageProfiles.kt
R097	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/PinnedLinuxToolInstaller.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/PinnedLinuxToolInstaller.kt
R093	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/ProotCommandBuilder.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/ProotCommandBuilder.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/RootlessLinuxInstaller.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/RootlessLinuxInstaller.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/SharedFolderMounts.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/SharedFolderMounts.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/VerifiedArtifactDownloader.kt	app/src/main/kotlin/io/github/mangi/eta/agent/terminal/linux/VerifiedArtifactDownloader.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AgentLocalTools.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AgentSkillTools.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AgentToolCapabilities.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AgentToolRequirements.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/tool/PendingSkillConflictCapability.kt
R051	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AgentImageTools.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/chat/AgentImageTools.kt
R095	app/src/main/kotlin/io/github/mangi/eta/agent/tool/ChatImageSearchTools.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/chat/ChatImageSearchTools.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/tool/ConversationHistoryTool.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/chat/ConversationHistoryTool.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AgentStructuredDeviceTools.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/AgentStructuredDeviceTools.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AppInspectionTool.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/AppInspectionTool.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/AppLaunchTools.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AppLaunchVerification.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/AppLaunchVerification.kt
R097	app/src/main/kotlin/io/github/mangi/eta/agent/tool/DeviceContextTool.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/DeviceContextTool.kt
R096	app/src/main/kotlin/io/github/mangi/eta/agent/tool/DeviceMutationResult.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/DeviceMutationResult.kt
R092	app/src/main/kotlin/io/github/mangi/eta/agent/tool/DeviceStateMutations.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/DeviceStateMutations.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/tool/DisplaySoundControls.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/DisplaySoundControls.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/GuiInteractionTools.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/tool/LogcatQuery.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/LogcatQuery.kt
R087	app/src/main/kotlin/io/github/mangi/eta/agent/tool/SystemStateControls.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/device/SystemStateControls.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AgentColorOsMemoryTools.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/personal/AgentColorOsMemoryTools.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AgentPersonalContextTools.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/personal/AgentPersonalContextTools.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/tool/AgentPrivateDatabaseTools.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/personal/AgentPrivateDatabaseTools.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/tool/ColorOsMemoryDatabaseQuery.kt	app/src/main/kotlin/io/github/mangi/eta/agent/tool/personal/ColorOsMemoryDatabaseQuery.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/virtualdisplay/CanvasRoutingPolicy.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/virtualdisplay/VirtualDisplayCommandMain.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/virtualdisplay/VirtualDisplayController.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/voice/AssistantRoleHelper.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/voice/AssistantSpeechForeground.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaAssistantOverlayService.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaAssistantScreenContext.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaRecognitionService.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaVoiceInteractionService.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaVoiceInteractionSession.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/voice/MimoSpeechRecognition.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/voice/ReadAloudPlaybackService.kt
D	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechProtocol.kt
R056	app/src/main/kotlin/io/github/mangi/eta/agent/voice/DeepSeekSpeechRecognition.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/DeepSeekSpeechRecognition.kt
R079	app/src/main/kotlin/io/github/mangi/eta/agent/voice/DoubaoAsrCodec.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/DoubaoAsrCodec.kt
R071	app/src/main/kotlin/io/github/mangi/eta/agent/voice/FileSpeechRecognition.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/FileSpeechRecognition.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/MimoSpeechRecognition.kt
R088	app/src/main/kotlin/io/github/mangi/eta/agent/voice/OssSpeechSigner.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/OssSpeechSigner.kt
R095	app/src/main/kotlin/io/github/mangi/eta/agent/voice/QwenTranscript.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/QwenTranscript.kt
R065	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechInputController.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/SpeechInputController.kt
R083	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechOssUpload.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/SpeechOssUpload.kt
R077	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechTranscriptRefiner.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/SpeechTranscriptRefiner.kt
R085	app/src/main/kotlin/io/github/mangi/eta/agent/voice/StreamingSpeechRecognition.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/StreamingSpeechRecognition.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SystemSpeechRecognizer.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/SystemSpeechRecognizer.kt
R088	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechAudioLease.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechAudioLease.kt
R072	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechHttp.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechHttp.kt
R090	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechPcmDecoder.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechPcmDecoder.kt
R086	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechPcmOutput.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechPcmOutput.kt
A	app/src/main/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechProtocol.kt
R068	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechRecorder.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechRecorder.kt
R098	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechSegmentFade.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechSegmentFade.kt
R083	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechSocket.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechSocket.kt
R065	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechSseReader.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechSseReader.kt
R068	app/src/main/kotlin/io/github/mangi/eta/agent/voice/DeepSeekSpeechSynthesis.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/DeepSeekSpeechSynthesis.kt
R088	app/src/main/kotlin/io/github/mangi/eta/agent/voice/DoubaoTtsCodec.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/DoubaoTtsCodec.kt
R063	app/src/main/kotlin/io/github/mangi/eta/agent/voice/GeminiSpeechSynthesis.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/GeminiSpeechSynthesis.kt
R054	app/src/main/kotlin/io/github/mangi/eta/agent/voice/MimoSpeechSynthesis.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/MimoSpeechSynthesis.kt
R053	app/src/main/kotlin/io/github/mangi/eta/agent/voice/MiniMaxSpeechSynthesis.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/MiniMaxSpeechSynthesis.kt
R087	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechPlaybackController.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/SpeechPlaybackController.kt
R072	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechSynthesis.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/SpeechSynthesis.kt
R081	app/src/main/kotlin/io/github/mangi/eta/agent/voice/SpeechText.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/SpeechText.kt
R068	app/src/main/kotlin/io/github/mangi/eta/agent/voice/StreamingSpeechSynthesis.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/StreamingSpeechSynthesis.kt
R063	app/src/main/kotlin/io/github/mangi/eta/agent/voice/CouiAssistantSurface.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/ui/AssistantPanelSurface.kt
R094	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaAssistantComposer.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/ui/EtaAssistantComposer.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaAssistantEdgeGlow.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/ui/EtaAssistantEdgeGlow.kt
R086	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaAssistantSuggestions.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/ui/EtaAssistantSuggestions.kt
R099	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaAssistantWave.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/ui/EtaAssistantWave.kt
R090	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaSpeechFeedback.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/ui/EtaSpeechFeedback.kt
R065	app/src/main/kotlin/io/github/mangi/eta/agent/voice/EtaVoicePanel.kt	app/src/main/kotlin/io/github/mangi/eta/agent/voice/ui/EtaVoicePanel.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/work/ProjectFileBackend.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/work/WorkAutomation.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/work/WorkBudget.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/work/WorkFiles.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/work/WorkReview.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/work/WorkSession.kt
M	app/src/main/kotlin/io/github/mangi/eta/agent/work/WorkTools.kt
M	app/src/main/kotlin/io/github/mangi/eta/config/Prefs.kt
A	app/src/main/kotlin/io/github/mangi/eta/core/AppStrings.kt
M	app/src/main/kotlin/io/github/mangi/eta/core/ModuleConfig.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/datastore/SettingsDataStore.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/db/ConversationDao.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/db/ConversationEntities.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/db/EtaDatabase.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/db/HistoryPayloadMigration.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/db/McpEntities.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/db/McpServerDao.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/db/ProviderEntities.kt
A	app/src/main/kotlin/io/github/mangi/eta/data/db/ScheduledTaskDao.kt
A	app/src/main/kotlin/io/github/mangi/eta/data/db/ScheduledTaskEntities.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/model/AppearanceSettings.kt
A	app/src/main/kotlin/io/github/mangi/eta/data/model/ImageGenSettings.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/model/McpServer.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/model/Provider.kt
A	app/src/main/kotlin/io/github/mangi/eta/data/model/ScheduledTaskModels.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/provider/BuiltinProviders.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/provider/GeminiModelCapabilities.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/provider/OfficialModelCatalog.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/AgentMemoryRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/AppearanceSettingsRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/CharacterMemoryRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/CharacterRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/ConversationBranchBoundary.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/ConversationBranchRepository.kt
D	app/src/main/kotlin/io/github/mangi/eta/data/repository/EtaBackupValidation.kt
D	app/src/main/kotlin/io/github/mangi/eta/data/repository/GeminiModelCatalog.kt
A	app/src/main/kotlin/io/github/mangi/eta/data/repository/ImageGenSettingsRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/LinuxEnvironmentSettingsRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/McpSecretStore.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/McpServerRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/ModelRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/ProviderCredentialRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/ProviderRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/RuntimeConfigRepository.kt
A	app/src/main/kotlin/io/github/mangi/eta/data/repository/ScheduledTaskRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/SpeechSettingsRepository.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/repository/WebToolsSettingsRepository.kt
R075	app/src/main/kotlin/io/github/mangi/eta/data/repository/CharacterBackupData.kt	app/src/main/kotlin/io/github/mangi/eta/data/repository/backup/CharacterBackupData.kt
R080	app/src/main/kotlin/io/github/mangi/eta/data/repository/EtaBackupJsonStreams.kt	app/src/main/kotlin/io/github/mangi/eta/data/repository/backup/EtaBackupJsonStreams.kt
R092	app/src/main/kotlin/io/github/mangi/eta/data/repository/EtaBackupRepository.kt	app/src/main/kotlin/io/github/mangi/eta/data/repository/backup/EtaBackupRepository.kt
A	app/src/main/kotlin/io/github/mangi/eta/data/repository/backup/EtaBackupValidation.kt
R067	app/src/main/kotlin/io/github/mangi/eta/data/repository/CodexModelCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/data/repository/catalog/CodexModelCatalog.kt
R076	app/src/main/kotlin/io/github/mangi/eta/data/repository/CommunityCatalogRepository.kt	app/src/main/kotlin/io/github/mangi/eta/data/repository/catalog/CommunityCatalogRepository.kt
A	app/src/main/kotlin/io/github/mangi/eta/data/repository/catalog/GeminiModelCatalog.kt
R086	app/src/main/kotlin/io/github/mangi/eta/data/repository/GrokModelCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/data/repository/catalog/GrokModelCatalog.kt
R097	app/src/main/kotlin/io/github/mangi/eta/data/repository/RemoteModelCatalog.kt	app/src/main/kotlin/io/github/mangi/eta/data/repository/catalog/RemoteModelCatalog.kt
R083	app/src/main/kotlin/io/github/mangi/eta/data/repository/RemoteModelFetcher.kt	app/src/main/kotlin/io/github/mangi/eta/data/repository/catalog/RemoteModelFetcher.kt
R089	app/src/main/kotlin/io/github/mangi/eta/data/repository/RemoteModelReconciliation.kt	app/src/main/kotlin/io/github/mangi/eta/data/repository/catalog/RemoteModelReconciliation.kt
M	app/src/main/kotlin/io/github/mangi/eta/data/update/AppUpdateChecker.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/EtaInjectedStrings.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/aiasst/AiAsstBridgeClient.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/aiasst/AiAsstHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/aimemory/ColorOsMemoryHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/aimemory/ColorOsMemoryHostDatabase.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/breeno/BreenoConversationHistory.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/breeno/BreenoHooks.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/breeno/BreenoRequestImages.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/breeno/BreenoTargets.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/colordirect/ColorDirectHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/colordirect/ColorDirectTargets.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/google/GoogleAppHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/google/GoogleEligibilityHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/hyperos/HyperOsLauncherHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/hyperos/HyperOsLegacyGesture.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/hyperos/HyperOsPowerHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/hyperos/HyperOsPowerPolicy.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/hyperos/HyperOsScreenSearchHooks.kt
R096	app/src/main/kotlin/io/github/mangi/eta/core/DexKitNativeLibrary.kt	app/src/main/kotlin/io/github/mangi/eta/hook/support/DexKitNativeLibrary.kt
R098	app/src/main/kotlin/io/github/mangi/eta/core/DexKitNativeLibraryFile.kt	app/src/main/kotlin/io/github/mangi/eta/hook/support/DexKitNativeLibraryFile.kt
R096	app/src/main/kotlin/io/github/mangi/eta/core/DexKitTargetCache.kt	app/src/main/kotlin/io/github/mangi/eta/hook/support/DexKitTargetCache.kt
R097	app/src/main/kotlin/io/github/mangi/eta/core/DexKitTargets.kt	app/src/main/kotlin/io/github/mangi/eta/hook/support/DexKitTargets.kt
R098	app/src/main/kotlin/io/github/mangi/eta/core/HookRegistrar.kt	app/src/main/kotlin/io/github/mangi/eta/hook/support/HookRegistrar.kt
R097	app/src/main/kotlin/io/github/mangi/eta/core/HookSupport.kt	app/src/main/kotlin/io/github/mangi/eta/hook/support/HookSupport.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/system/AccessibilityProtectionHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/system/AccessibilityServiceEnforcer.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/system/AssistantBinding.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/system/AssistantManager.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/system/CircleToSearchInvoker.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/system/ContextualSearchHooks.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/system/HotwordSelfHealHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/system/PowerHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/system/SystemServerHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/system/SystemUiHooks.kt
M	app/src/main/kotlin/io/github/mangi/eta/hook/system/VirtualDisplaySystemHooks.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/xiaoai/XiaoAiHandoff.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/xiaoai/XiaoAiHookState.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/xiaoai/XiaoAiHooks.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/xiaoai/XiaoAiImages.kt
D	app/src/main/kotlin/io/github/mangi/eta/hook/xiaoai/XiaoAiStreamRenderer.kt
D	app/src/main/kotlin/io/github/mangi/eta/systemizer/GoogleAppSystemizerInstaller.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/AppearanceSettingsScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/MainActivity.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/MainActivityLaunchRequests.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/SettingsScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppRoot.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppShell.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppTheme.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppViewModel.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/app/AppearanceThemeLocals.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/app/CharacterCardImportMessages.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/app/KimiWebLauncher.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/app/KimiWebSession.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/app/KimiWebUiState.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/app/LocalNetworkPermissionUi.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/app/PredictiveBackController.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/app/TerminalSessionHost.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/AdaptiveTopAppBar.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/AskQuestionCard.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/CharacterAvatar.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/ChatImageViewer.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/ChoiceChip.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/ConversationPaneChrome.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/ConversationPaneIcons.kt
R056	app/src/main/kotlin/io/github/mangi/eta/ui/components/MiuixDialogActions.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/DialogActions.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/EtaChoiceChip.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/EtaFeatureCard.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/EtaPreferenceGroupItem.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/FeatureCard.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/FooterHint.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/FormTextFieldState.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/GlassBackdrop.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/GlassSpinnerPreference.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/ItemDescriptionDialog.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/LanguagePreference.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/ListEmptyState.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/MiuixBackButton.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/MiuixScaffoldPage.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/OptionalModelPickerContent.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/PreferenceGroupItem.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/ScaffoldPage.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/SearchSuggestionsView.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/SectionHeader.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/SecureTextField.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/SettingsTextField.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/SpeechControls.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/ToolIcons.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/components/TopBarBackdrop.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/TopBarButtons.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/TopLayer.kt
R076	app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentChatBody.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt
R061	app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentChatFileAttachments.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatFileAttachments.kt
R079	app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentChatInputBar.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt
R063	app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentChatModelControls.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatModelControls.kt
R098	app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentChatQueueStrip.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatQueueStrip.kt
R096	app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentConversationLoading.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentConversationLoading.kt
R095	app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentToolActivity.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentToolActivity.kt
R092	app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentWorkProcess.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentWorkProcess.kt
R068	app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentWorkSteps.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentWorkSteps.kt
R088	app/src/main/kotlin/io/github/mangi/eta/ui/components/ChatActionIcons.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatActionIcons.kt
R088	app/src/main/kotlin/io/github/mangi/eta/ui/components/ChatConversationKey.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatConversationKey.kt
R099	app/src/main/kotlin/io/github/mangi/eta/ui/components/ChatHistoryPaging.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatHistoryPaging.kt
R075	app/src/main/kotlin/io/github/mangi/eta/ui/components/ChatMessageItem.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt
R065	app/src/main/kotlin/io/github/mangi/eta/ui/components/ChatStatsPopover.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatStatsPopover.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/GeneratedImageMessageCard.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/MessageSourcesSheet.kt
R073	app/src/main/kotlin/io/github/mangi/eta/ui/components/SubagentActivitySheet.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/SubagentActivitySheet.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/coui/CouiControls.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/coui/CouiPreferenceRows.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/components/coui/CouiScaffoldPage.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPaneChrome.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPaneIcons.kt
R073	app/src/main/kotlin/io/github/mangi/eta/ui/components/ConversationPaneMotion.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPaneMotion.kt
R058	app/src/main/kotlin/io/github/mangi/eta/ui/components/ConversationPanePanel.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPanePanel.kt
R094	app/src/main/kotlin/io/github/mangi/eta/ui/components/ConversationPaneState.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPaneState.kt
R092	app/src/main/kotlin/io/github/mangi/eta/ui/components/ConversationSidePaneScaffold.kt	app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationSidePaneScaffold.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/layout/AdaptivePageLayout.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/layout/TopBarBackdropLayout.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownContent.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownDocumentBuilder.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownInline.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownMathContent.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownMathEngine.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownMathParser.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownModel.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownStyle.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/SmoothTextReveal.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/StreamingGfmParser.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/markdown/TexMathDelimiters.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/model/AgentChatUiState.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/model/AgentUiActions.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/model/CacheUsageDiagnostics.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/model/ToolCapabilityProjection.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/navigation/AppRoute.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/CommunityCatalogScreens.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/ModelProviderDetailScreen.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/ModelProviderListScreen.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/ProviderAccountControls.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/ProviderComponents.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/ProviderConnectionFields.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/ProviderHeadersEditor.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/ProviderModelsTab.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/backup/DataBackupScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/browser/AgentBrowserActivity.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/browser/AgentBrowserScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/browser/BrowserAddressBar.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/characters/CharacterContextScreens.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/characters/CharacterDetailScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/characters/CharacterEditorScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/characters/CharacterHero.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/characters/CharacterLibraryScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/characters/CharacterPortraitCard.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/characters/CharacterWorldbookEditor.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/enhance/SystemEnhanceScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/home/AgentHomeScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/imagegen/ImageGenGalleryScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/imagegen/ImageGenSettingsScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/imagegen/ImageGenSettingsStore.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/mcp/McpServersScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/memory/AgentMemoryScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/permissions/PermissionHealthScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/CommunityCatalogScreens.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/ModelProviderDetailScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/ModelProviderListScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/ProviderAccountControls.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/ProviderComponents.kt
R076	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/ProviderConfigDraft.kt	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/ProviderConfigDraft.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/ProviderConnectionFields.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/ProviderHeadersEditor.kt
R078	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/ProviderLoginStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/ProviderLoginStore.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/ProviderModelsTab.kt
R052	app/src/main/kotlin/io/github/mangi/eta/ui/pages/providers/RemoteModelImportSheet.kt	app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/RemoteModelImportSheet.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/scheduled/ScheduledTaskDetailScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/scheduled/ScheduledTaskEditorScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/scheduled/ScheduledTaskUiFormatting.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/scheduled/ScheduledTasksScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/AppearanceSettingsScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/AssistantOverlaySettingsScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/CallAiSettingsScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/ConversationTitleSettingsScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/skills/AgentSkillsScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/skills/SkillSwitchRow.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/subagent/SubagentSettingsScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/ConsoleScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/ConsoleSessionTabs.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/DaemonTasksDialog.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/LinuxEnvironmentScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/LinuxEnvironmentSections.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/LinuxFilesScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/SessionListDialog.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/SharedFoldersScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/TerminalToolbar.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/TermuxTerminalView.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/UserTerminalScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/WorkspaceScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/tools/AgentToolsScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/tools/ToolCard.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/tools/WebToolsSettingsScreen.kt
M	app/src/main/kotlin/io/github/mangi/eta/ui/screens/tools/WebToolsSettingsStore.kt
R064	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechAsrProviderFields.kt	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechAsrProviderFields.kt
R065	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechConnectionFields.kt	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechConnectionFields.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechOssScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechRecognitionScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechSettingsFields.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechSettingsScreen.kt
R094	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechSettingsStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechSettingsStore.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechSynthesisScreen.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechTtsProviderFields.kt
R066	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechVoiceFields.kt	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechVoiceFields.kt
R099	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechVoicePresets.kt	app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechVoicePresets.kt
R081	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppState.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentAppState.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentAttachmentController.kt
R097	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentConversationPersistence.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentConversationPersistence.kt
R097	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentConversationRevisionReducer.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentConversationRevisionReducer.kt
R089	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentConversationStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentConversationStore.kt
R099	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentMemoryStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentMemoryStore.kt
R068	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentMessageQueueReducer.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentMessageQueueReducer.kt
R091	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentPendingResultRecovery.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentPendingResultRecovery.kt
R094	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentRunEventCoalescer.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentRunEventCoalescer.kt
R083	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentRunMessageProjector.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentRunMessageProjector.kt
R092	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentRunRecoveryCoordinator.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentRunRecoveryCoordinator.kt
R097	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentRunStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentRunStore.kt
R096	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentRuntimeHistoryReducer.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentRuntimeHistoryReducer.kt
R089	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentSkillsStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentSkillsStore.kt
R091	app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentToolsCatalogUi.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentToolsCatalogUi.kt
R084	app/src/main/kotlin/io/github/mangi/eta/ui/app/ArchivedConversationRequest.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/ArchivedConversationRequest.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/state/CharacterCardImportMessages.kt
R057	app/src/main/kotlin/io/github/mangi/eta/ui/app/CharacterLibraryStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/CharacterLibraryStore.kt
R079	app/src/main/kotlin/io/github/mangi/eta/ui/app/CommunityCatalogStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/CommunityCatalogStore.kt
R096	app/src/main/kotlin/io/github/mangi/eta/ui/app/ConsoleStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/ConsoleStore.kt
R096	app/src/main/kotlin/io/github/mangi/eta/ui/app/ConversationMarkdownExporter.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/ConversationMarkdownExporter.kt
A	app/src/main/kotlin/io/github/mangi/eta/ui/state/ConversationSummaryProjector.kt
R098	app/src/main/kotlin/io/github/mangi/eta/ui/app/ConversationTimeLabels.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/ConversationTimeLabels.kt
R094	app/src/main/kotlin/io/github/mangi/eta/ui/app/DeviceCapabilitiesUi.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/DeviceCapabilitiesUi.kt
R086	app/src/main/kotlin/io/github/mangi/eta/ui/app/EnhancementSettingsHistory.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/EnhancementSettingsHistory.kt
R092	app/src/main/kotlin/io/github/mangi/eta/ui/app/PermissionHealthStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/PermissionHealthStore.kt
R095	app/src/main/kotlin/io/github/mangi/eta/ui/app/RoleplayConversationReducer.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/RoleplayConversationReducer.kt
R099	app/src/main/kotlin/io/github/mangi/eta/ui/app/SkillZipImportGateway.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/SkillZipImportGateway.kt
R099	app/src/main/kotlin/io/github/mangi/eta/ui/app/UserTerminalStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/UserTerminalStore.kt
R093	app/src/main/kotlin/io/github/mangi/eta/ui/app/WorkspaceFileStore.kt	app/src/main/kotlin/io/github/mangi/eta/ui/state/WorkspaceFileStore.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechControls.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechOssScreen.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechRecognitionScreen.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechSettingsFields.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechSettingsScreen.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechSynthesisScreen.kt
D	app/src/main/kotlin/io/github/mangi/eta/ui/voice/SpeechTtsProviderFields.kt
D	app/src/main/res/drawable/ic_kimi_code.xml
M	app/src/main/res/drawable/ic_notification.xml
D	app/src/main/res/mipmap-hdpi/ic_launcher.png
D	app/src/main/res/mipmap-hdpi/ic_launcher_round.png
D	app/src/main/res/mipmap-mdpi/ic_launcher.png
D	app/src/main/res/mipmap-mdpi/ic_launcher_round.png
D	app/src/main/res/mipmap-xhdpi/ic_launcher.png
D	app/src/main/res/mipmap-xhdpi/ic_launcher_round.png
D	app/src/main/res/mipmap-xxhdpi/ic_launcher.png
D	app/src/main/res/mipmap-xxhdpi/ic_launcher_round.png
D	app/src/main/res/mipmap-xxxhdpi/ic_launcher.png
D	app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png
M	app/src/main/res/values-b+zh+Hans/execution_service.xml
M	app/src/main/res/values-b+zh+Hans/root_capabilities.xml
M	app/src/main/res/values-b+zh+Hans/strings.xml
A	app/src/main/res/values-b+zh+Hans/strings_auth_mcp.xml
A	app/src/main/res/values-b+zh+Hans/strings_characters.xml
A	app/src/main/res/values-b+zh+Hans/strings_data_skills.xml
A	app/src/main/res/values-b+zh+Hans/strings_imagegen.xml
A	app/src/main/res/values-b+zh+Hans/strings_provider_errors.xml
A	app/src/main/res/values-b+zh+Hans/strings_runtime_trace.xml
A	app/src/main/res/values-b+zh+Hans/strings_scheduled.xml
A	app/src/main/res/values-b+zh+Hans/strings_ui_misc.xml
A	app/src/main/res/values-b+zh+Hans/strings_voice.xml
M	app/src/main/res/values-b+zh+Hant/execution_service.xml
M	app/src/main/res/values-b+zh+Hant/root_capabilities.xml
M	app/src/main/res/values-b+zh+Hant/strings.xml
A	app/src/main/res/values-b+zh+Hant/strings_auth_mcp.xml
A	app/src/main/res/values-b+zh+Hant/strings_characters.xml
A	app/src/main/res/values-b+zh+Hant/strings_data_skills.xml
A	app/src/main/res/values-b+zh+Hant/strings_imagegen.xml
A	app/src/main/res/values-b+zh+Hant/strings_provider_errors.xml
A	app/src/main/res/values-b+zh+Hant/strings_runtime_trace.xml
A	app/src/main/res/values-b+zh+Hant/strings_scheduled.xml
A	app/src/main/res/values-b+zh+Hant/strings_ui_misc.xml
A	app/src/main/res/values-b+zh+Hant/strings_voice.xml
M	app/src/main/res/values/execution_service.xml
M	app/src/main/res/values/root_capabilities.xml
M	app/src/main/res/values/strings.xml
A	app/src/main/res/values/strings_auth_mcp.xml
A	app/src/main/res/values/strings_characters.xml
A	app/src/main/res/values/strings_data_skills.xml
A	app/src/main/res/values/strings_imagegen.xml
A	app/src/main/res/values/strings_provider_errors.xml
A	app/src/main/res/values/strings_runtime_trace.xml
A	app/src/main/res/values/strings_scheduled.xml
A	app/src/main/res/values/strings_ui_misc.xml
A	app/src/main/res/values/strings_voice.xml
D	app/src/main/res/xml/backup_rules.xml
A	app/src/main/res/xml/eta_file_paths.xml
M	app/src/main/resources/META-INF/xposed/scope.list
M	app/src/test/kotlin/com/termux/view/TerminalGeometryTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/accessibility/AccessibilityPlatformCompatibilityTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/accessibility/AccessibilityWindowObservationTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/callai/CallAiSpeechCancellationTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/device/BoundedFileCopyTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/device/RootUiAutomatorFallbackTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/agent/imagegen/ImageGenClientsTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/mcp/McpProtocolValidationTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/mcp/McpRunContextTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/media/AgentImageCodecTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentCompactionProviderTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentContextCompactionTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentContextRecoveryTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentConversationCodecTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentModelClientLoopTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentPromptBuilderTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentRoleplayRuntimeTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/AssistantScreenContextProjectionTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/ChatToolCallHistoryTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/ConversationTitleGeneratorTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/model/SkillInstallModelToolGateTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentDeviceToolCatalogTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/catalog/AgentDeviceToolCatalogTest.kt
R095	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentFileToolCatalogTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/catalog/AgentFileToolCatalogTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentFileVisionToolCatalogTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/catalog/AgentFileVisionToolCatalogTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentToolCatalogTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/catalog/AgentToolCatalogTest.kt
R092	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentWebToolCatalogTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/catalog/AgentWebToolCatalogTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/model/SkillInstallToolCatalogTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/catalog/SkillInstallToolCatalogTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentDeviceResultFormatterTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/format/AgentDeviceResultFormatterTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentFileResultFormatterTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/format/AgentFileResultFormatterTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentPersonalResultFormatterTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/format/AgentPersonalResultFormatterTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentPhoneResultFormatterTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/format/AgentPhoneResultFormatterTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentTraceFormatterTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/format/AgentTraceFormatterTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/model/AgentModelRetryTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/AgentModelRetryTest.kt
R087	app/src/test/kotlin/io/github/mangi/eta/agent/model/AnthropicMessagesProviderTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/AnthropicMessagesProviderTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/model/AuthorizedProviderHttpTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/AuthorizedProviderHttpTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/agent/model/CustomHeaderAndBodyTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/CustomHeaderAndBodyTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/agent/model/ProviderConnectionProfileTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/ProviderConnectionProfileTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/model/ProviderReasoningTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/ProviderReasoningTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/model/ProviderRequestHeadersTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/ProviderRequestHeadersTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/model/ProviderSseReaderTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/ProviderSseReaderTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/agent/model/ProviderUrlsTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/ProviderUrlsTest.kt
R085	app/src/test/kotlin/io/github/mangi/eta/agent/model/GeminiInteractionsTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/gemini/GeminiInteractionsTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/agent/model/GeminiModelFailureTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/gemini/GeminiModelFailureTest.kt
R078	app/src/test/kotlin/io/github/mangi/eta/agent/model/GeminiRuntimeIntegrationTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/gemini/GeminiRuntimeIntegrationTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/model/GeminiToolSchemaTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/gemini/GeminiToolSchemaTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/gemini/VertexGenerateContentTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/agent/model/CodexResponsesRequestTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/openai/CodexResponsesRequestTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/agent/model/GrokResponsesRequestTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/openai/GrokResponsesRequestTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/agent/model/GrokToolSchemaTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/openai/GrokToolSchemaTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/model/OpenAiChatCompletionsProviderTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/openai/OpenAiChatCompletionsProviderTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/agent/model/OpenAiChatToolCallIdsTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/openai/OpenAiChatToolCallIdsTest.kt
R094	app/src/test/kotlin/io/github/mangi/eta/agent/model/OpenAiResponsesProviderTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/model/provider/openai/OpenAiResponsesProviderTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/overlay/AgentOverlayStateTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/overlay/AgentOverlayVisibilityPolicyTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentContextPersistenceTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentContinuationBuilderTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentConversationIdentityTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentExecutionServiceTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentHistoryRetentionTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimePolicyTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimePreparationFailureTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeRequestConfigResolverTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeRunExecutorCompactionTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeSafetyTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeScreenOnTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeServiceRetentionTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeSessionTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/EntrySurfaceGuardTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/RuntimeRunRegistryTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/SearchSuggestionsPayloadTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentExternalArchivePayloadTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentExternalArchivePayloadTest.kt
R087	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRunArchiveStoreTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentRunArchiveStoreTest.kt
R087	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRunCheckpointStoreTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentRunCheckpointStoreTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeResultStoreTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/archive/AgentRuntimeResultStoreTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeAttachDeliveryTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeAttachDeliveryTest.kt
R095	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeParallelWireTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeParallelWireTest.kt
R085	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeWireTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeWireTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/agent/scheduler/ScheduledTaskScheduleCalculatorTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/skill/SkillPackageInstallerTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/skill/SkillRuntimeTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/subagent/SubagentTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/BackgroundCommandNotificationTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/DetachedTaskSupervisorTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/LinuxInteractiveShellTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/RootShellTerminalControllerTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/ShellProcessSupervisorTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/TerminalExecutionContextTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/TerminalPrivateStorageTest.kt
R080	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/AgentFileOperationsTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/files/AgentFileOperationsTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/FileToolDispatcherTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/files/FileToolDispatcherTest.kt
R095	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/FileToolIntegrationTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/files/FileToolIntegrationTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/FileToolSearchTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/files/FileToolSearchTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/ShellFileToolBackendTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/files/ShellFileToolBackendTest.kt
R092	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/AlpineEnvironmentInstallerTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/linux/AlpineEnvironmentInstallerTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/DebianAptRecoveryTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/linux/DebianAptRecoveryTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/DebianEnvironmentInstallerTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/linux/DebianEnvironmentInstallerTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/LinuxApkAnalysisInstallerTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/linux/LinuxApkAnalysisInstallerTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/LinuxFileExplorerTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/linux/LinuxFileExplorerTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/ProotCommandBuilderTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/linux/ProotCommandBuilderTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/RootlessLinuxInstallerTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/linux/RootlessLinuxInstallerTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/SharedFolderMountsTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/terminal/linux/SharedFolderMountsTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/tool/AgentLocalSkillInstallAuthorizationTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/tool/AgentLocalSkillInstallIntegrationTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/tool/AgentLocalSkillResourceToolTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/tool/AgentLocalToolsPermissionTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/tool/AgentToolRequirementsTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/tool/PendingSkillConflictCapabilityParserTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/agent/tool/ConversationHistoryToolTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/tool/chat/ConversationHistoryToolTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/tool/AppInspectionToolTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/tool/device/AppInspectionToolTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/tool/AppLaunchVerificationTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/tool/device/AppLaunchVerificationTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/agent/tool/DeviceContextToolTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/tool/device/DeviceContextToolTest.kt
R068	app/src/test/kotlin/io/github/mangi/eta/agent/tool/DeviceStateMutationsTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/tool/device/DeviceStateMutationsTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/tool/LogcatQueryTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/tool/device/LogcatQueryTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/tool/RootlessDeviceToolsTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/tool/device/RootlessDeviceToolsTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/tool/AgentColorOsMemoryToolsTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/tool/personal/AgentColorOsMemoryToolsTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/tool/ColorOsMemoryDatabaseQueryTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/tool/personal/ColorOsMemoryDatabaseQueryTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/virtualdisplay/CanvasRoutingPolicyTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/agent/voice/AssistantRoleHelperTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/voice/EtaAssistantScreenContextTest.kt
R089	app/src/test/kotlin/io/github/mangi/eta/agent/voice/DeepSeekSpeechRecognitionTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/asr/DeepSeekSpeechRecognitionTest.kt
R091	app/src/test/kotlin/io/github/mangi/eta/agent/voice/FileSpeechLifecycleTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/asr/FileSpeechLifecycleTest.kt
R094	app/src/test/kotlin/io/github/mangi/eta/agent/voice/MimoSpeechRecognitionTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/asr/MimoSpeechRecognitionTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/voice/OssSpeechSignerTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/asr/OssSpeechSignerTest.kt
R081	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SpeechLifecycleTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/asr/SpeechLifecycleTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SpeechOssUploadTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/asr/SpeechOssUploadTest.kt
R088	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SpeechTranscriptRefinerTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/asr/SpeechTranscriptRefinerTest.kt
R095	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SystemSpeechRecognizerTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/asr/SystemSpeechRecognizerTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SpeechHttpTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechHttpTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SpeechPcmDecoderTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechPcmDecoderTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SpeechPcmOutputTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechPcmOutputTest.kt
R095	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SpeechProtocolTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechProtocolTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SpeechSegmentFadeTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/audio/SpeechSegmentFadeTest.kt
R095	app/src/test/kotlin/io/github/mangi/eta/agent/voice/CloudSpeechSynthesisTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/tts/CloudSpeechSynthesisTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/agent/voice/DeepSeekSpeechSynthesisTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/tts/DeepSeekSpeechSynthesisTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/voice/DoubaoTtsCodecTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/tts/DoubaoTtsCodecTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/agent/voice/MimoSpeechSynthesisTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/tts/MimoSpeechSynthesisTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SpeechPlaybackTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/tts/SpeechPlaybackTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/agent/voice/SpeechTextTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/tts/SpeechTextTest.kt
R078	app/src/test/kotlin/io/github/mangi/eta/agent/voice/EtaVoicePanelTouchTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/ui/EtaVoicePanelTouchTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/agent/voice/EtaWaveShaderTest.kt	app/src/test/kotlin/io/github/mangi/eta/agent/voice/ui/EtaWaveShaderTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/work/SubagentPersistenceTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/work/WorkCoreTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/agent/work/WorkInteractionTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/config/PrefsDefaultsTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/core/AppStringsTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/db/EtaDatabaseMigrationTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/model/AppearanceSettingsTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/model/SpeechSettingsTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/provider/GeminiModelCapabilitiesTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/repository/AppearanceSettingsRepositoryTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/repository/CharacterMemoryRepositoryTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/repository/ConversationBranchBoundaryTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/repository/GeminiProviderConfigurationTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/repository/LinuxEnvironmentSettingsRepositoryTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/repository/ModelRepositoryTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/data/repository/RuntimeConfigRepositoryTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/data/repository/ScheduledTaskRepositoryTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/data/repository/EtaBackupRepositoryTest.kt	app/src/test/kotlin/io/github/mangi/eta/data/repository/backup/EtaBackupRepositoryTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/data/repository/EtaBackupStreamingTest.kt	app/src/test/kotlin/io/github/mangi/eta/data/repository/backup/EtaBackupStreamingTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/data/repository/CommunityCatalogRepositoryTest.kt	app/src/test/kotlin/io/github/mangi/eta/data/repository/catalog/CommunityCatalogRepositoryTest.kt
R068	app/src/test/kotlin/io/github/mangi/eta/data/repository/GeminiModelCatalogHttpTest.kt	app/src/test/kotlin/io/github/mangi/eta/data/repository/catalog/GeminiModelCatalogHttpTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/data/repository/RemoteModelCatalogHttpTest.kt	app/src/test/kotlin/io/github/mangi/eta/data/repository/catalog/RemoteModelCatalogHttpTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/data/repository/RemoteModelCatalogTest.kt	app/src/test/kotlin/io/github/mangi/eta/data/repository/catalog/RemoteModelCatalogTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/data/repository/RemoteModelFetcherCancellationTest.kt	app/src/test/kotlin/io/github/mangi/eta/data/repository/catalog/RemoteModelFetcherCancellationTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/data/repository/RemoteModelFetcherTest.kt	app/src/test/kotlin/io/github/mangi/eta/data/repository/catalog/RemoteModelFetcherTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/data/repository/RemoteModelReconciliationTest.kt	app/src/test/kotlin/io/github/mangi/eta/data/repository/catalog/RemoteModelReconciliationTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/hook/breeno/BreenoConversationHistoryTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/hook/breeno/BreenoHookStateTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/hook/breeno/BreenoRequestImagesTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/hook/breeno/BreenoTargetsTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/hook/hyperos/HyperOsPowerPolicyTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/core/DexKitNativeLibraryFileTest.kt	app/src/test/kotlin/io/github/mangi/eta/hook/support/DexKitNativeLibraryFileTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/core/DexKitTargetCacheTest.kt	app/src/test/kotlin/io/github/mangi/eta/hook/support/DexKitTargetCacheTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/core/HookInstallReportTest.kt	app/src/test/kotlin/io/github/mangi/eta/hook/support/HookInstallReportTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/hook/system/AssistantBindingTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/hook/xiaoai/XiaoAiHandoffTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/hook/xiaoai/XiaoAiHookStateTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/hook/xiaoai/XiaoAiImagesTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/systemizer/GoogleAppSystemizerInstallerTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/MainActivityLaunchRequestsTest.kt
R051	app/src/test/kotlin/io/github/mangi/eta/ui/app/UiStyleThemeAndScreensTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/app/AppThemeAndScreensTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/app/ConsoleStoreSessionsTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/ui/app/KimiWebLauncherTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/ui/app/KimiWebUiStateTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/app/LocalNetworkPermissionTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/app/LocaleResourcesTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/components/AnsiTextTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/ui/components/GlassComponentsTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/ui/components/InputPopupPositionProviderTest.kt
D	app/src/test/kotlin/io/github/mangi/eta/ui/components/SearchSuggestionsViewTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/ui/components/SpeechDictationGestureTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/components/AgentChatFinalResultTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatFinalResultTest.kt
R087	app/src/test/kotlin/io/github/mangi/eta/ui/components/AgentChatScrollPolicyTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatScrollPolicyTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/components/AgentChatTimelineEntriesTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatTimelineEntriesTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/components/AgentWorkStepsTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/components/chat/AgentWorkStepsTest.kt
R094	app/src/test/kotlin/io/github/mangi/eta/ui/components/ChatConversationKeyTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/components/chat/ChatConversationKeyTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/ui/components/ChatHistoryPagingTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/components/chat/ChatHistoryPagingTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/ui/components/HistoryScrollDemandTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/components/chat/HistoryScrollDemandTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/ui/components/chat/InputPopupPositionProviderTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/components/ConversationPaneMotionTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPaneMotionTest.kt
R058	app/src/test/kotlin/io/github/mangi/eta/ui/components/ConversationPanePanelTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPanePanelTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/components/ConversationPaneStateTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPaneStateTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/layout/AdaptivePageLayoutTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/ui/markdown/MarkdownMathTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/markdown/SmoothTextRevealCoordinatorTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/markdown/SmoothTextRevealPolicyTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/markdown/TexMathDelimitersTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/model/AgentCompactionUiTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/model/AgentModelPickerProjectorTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/navigation/AppRouteSerializationTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/ui/pages/providers/ProviderComponentsTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/screens/providers/ProviderComponentsTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/ui/pages/providers/ProviderLoginStoreTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/screens/providers/ProviderLoginStoreTest.kt
M	app/src/test/kotlin/io/github/mangi/eta/ui/screens/terminal/TerminalChromeTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentAppStateConversationLoadingTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentAppStateConversationLoadingTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentAppStateConversationTitleTest.kt
A	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentAppStateDefaultReasoningTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentConversationBranchPersistenceTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentConversationBranchPersistenceTest.kt
R095	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentConversationPersistenceTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentConversationPersistenceTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentConversationRevisionReducerTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentConversationRevisionReducerTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentConversationStoreTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentConversationStoreTest.kt
R085	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentMessageQueueReducerTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentMessageQueueReducerTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentPendingResultRecoveryTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentPendingResultRecoveryTest.kt
R095	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentRunEventCoalescerTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentRunEventCoalescerTest.kt
R071	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentRunMessageProjectorTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentRunMessageProjectorTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentRunRecoveryCoordinatorTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentRunRecoveryCoordinatorTest.kt
R097	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentRunStoreTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentRunStoreTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/app/AgentRuntimeHistoryReducerTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/AgentRuntimeHistoryReducerTest.kt
R095	app/src/test/kotlin/io/github/mangi/eta/ui/app/CharacterCardImportMessagesTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/CharacterCardImportMessagesTest.kt
R099	app/src/test/kotlin/io/github/mangi/eta/ui/app/ConversationMarkdownExporterTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/ConversationMarkdownExporterTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/app/ConversationTimeLabelsTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/ConversationTimeLabelsTest.kt
R069	app/src/test/kotlin/io/github/mangi/eta/ui/app/EnhancementSettingsHistoryTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/EnhancementSettingsHistoryTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/app/RoleplayConversationReducerTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/RoleplayConversationReducerTest.kt
R098	app/src/test/kotlin/io/github/mangi/eta/ui/app/SkillZipImportGatewayTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/SkillZipImportGatewayTest.kt
R096	app/src/test/kotlin/io/github/mangi/eta/ui/app/ToolCatalogUiTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/ToolCatalogUiTest.kt
R089	app/src/test/kotlin/io/github/mangi/eta/ui/app/WorkspaceFileStoreTest.kt	app/src/test/kotlin/io/github/mangi/eta/ui/state/WorkspaceFileStoreTest.kt
M	docs/AGENT_RUNTIME.md
M	docs/CHARACTERS.md
M	docs/HYPEROS_SYSTEM_ENTRY.md
M	docs/ROOTLESS_SUPPORT.md
A	docs/Screenshots/assistant_wake.jpg
A	docs/Screenshots/characters.jpg
D	docs/Screenshots/chat_device_direct.jpg
D	docs/Screenshots/chat_home.jpg
D	docs/Screenshots/demo_gui_agent.gif
D	docs/Screenshots/demo_tools.gif
A	docs/Screenshots/personal_context.jpg
M	docs/Screenshots/settings.jpg
D	docs/Screenshots/skills.jpg
A	docs/Screenshots/terminal_tui.jpg
D	docs/Screenshots/tools.jpg
A	docs/Screenshots/vibe_coding.jpg
A	docs/Screenshots/virtual_display_capsule.jpg
A	docs/Screenshots/virtual_display_preview.jpg
M	docs/TECHNICAL.md
M	docs/THIRD_PARTY_NOTICES.md
M	docs/UI_COMPONENTS.md
M	docs/VOICE.md
A	docs/WHY_ETA.md
A	docs/WHY_ETA_EN.md
M	gradle.properties
M	gradle/libs.versions.toml
M	gradle/wrapper/gradle-wrapper.jar
M	gradle/wrapper/gradle-wrapper.properties
M	gradlew.bat
M	scripts/build-terminal-native.sh
```

</details>

## 评审小结

发现并修复 6 项问题。构建与设备检查结果见验证节；进一步验收应关注 Android 13 实机、共享目录挂载和内置 TTS 真实通话。

一致性检查：高 1 + 中 4 + 低 1 = 总计 6；问题条目 6。已有正确合并项没有重复计为缺陷。
