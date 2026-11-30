# 代码扫描评审报告

## 扫描信息

| 项目 | 详情 |
|---|---|
| 时间 | 2026-12-01T00:15:14.697951+08:00 |
| 仓库 | `/media/lemon/tech_ext4/source/Eta` |
| 评审模式 | 上游历史差异 + 当前候选合并复核 |
| 候选合并提交 | `96d0ad5632c1578f38625455a4823421a826ebe7` |
| 父提交 | `e8adf27e`（定制版），`33be0314`（上游 4.0.0） |
| 分支 | `review/upstream-4.0` |
| 静态扫描快照 | 914 个变更文件，876 个扫描文件、38 个排除文件；后续文档及修复另外复核 |
| 上游最新一批 | `05086d3a..33be0314`，669 文件、204 扫描文件 |

开始时及 30 分钟复查时，`origin/main` 均为 `e8adf27e`，未发现用户所述的新合并提交。本报告评估独立分支中准备的兼容合并，不能代替对尚未提供的具体合并 SHA 的复核。00:02:24 +08:00 复查，上游仍为 `33be0314`。

Finest 本地扫描用于定位风险，复杂度提示不直接等同于缺陷；关键接口、数据流、生命周期和实际失败测试由人工核对。Skill 自动版本检查返回 404，继续使用本地 2.6.2；没有附加评审插件。

## 变更文件明细

以下是发现问题的主要边界；完整变更见候选合并提交。

| 文件 | 状态 | 变更摘要 |
|---|---|---|
| `app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeWire.kt` | 修改/迁移 | 通话消息改为 100/101，保留上游追加指令编号；加入全协议编号唯一性测试。 |
| `app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt` | 修改/迁移 | 提问与计划独立显示，重新连接提交回调，并保留过期卡片和运行状态限制。 |
| `app/build.gradle.kts` | 修改/迁移 | 保留 API 33 安装要求及已发版的 API 33 终端库、匹配源代码包和编译脚本。 |
| `app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppRoot.kt` | 修改/迁移 | 恢复设置入口与路由，回收任务改用主进程容器作用域；完成语音接口和模型目录的包迁移。 |
| `app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppRoot.kt` | 修改/迁移 | 终端使用自身顶栏和安全区；保留 Android/Linux 环境和多会话切换、颜色及 lemon 用户逻辑。 |
| `app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt` | 修改/迁移 | 压缩后重新投影消息；保持最多一次重试，以及托管工具和待签名响应的禁止重放限制。 |
| `app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/SharedFoldersScreen.kt` | 修改/迁移 | 恢复挂载与类型控件；先确认卸载成功再保存配置，失败保持原配置，finally 解除忙碌状态。 |
| `app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeRunExecutor.kt` | 修改/迁移 | 工作工具和生图工具对聊天/压缩保持一致目录；压缩继续禁止执行工具。 |
| `app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentAppState.kt` | 修改/迁移 | 普通与归档结果均加入角色名匹配，保留已有关键字片段与定位行为。 |

## 风险汇总

以下为修复前已验证的风险，均已在候选合并提交实施修复。

| 风险类型 | 高 / P1 | 中 / P2 | 低 |
|---|---:|---:|---:|
| 1–6. UAF、重复释放、溢出、竞争、死锁、命令注入 | 0 | 0 | 0 |
| 7–11. 泄漏、句柄、线程、指针、C++ 规范 | 0 | 0 | 0 |
| 12–14. 空捕获、魔法数字、复杂度风格提示 | 0 | 0 | 0 |
| 功能、协议及合并兼容性 | 3 | 6 | 0 |
| **总计** | **3** | **6** | **0** |

## 问题列表

### R1 · P1 · 合并兼容性

- 文件：[app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeWire.kt:103](app/src/main/kotlin/io/github/mangi/eta/agent/runtime/ipc/AgentRuntimeWire.kt#L103)。
- 证据与影响：CallAI 原消息号 18/19 与上游 MSG_STEER/MSG_STEER_RESPONSE 冲突，可能错误分发请求。
- 已实施：通话消息改为 100/101，保留上游追加指令编号；加入全协议编号唯一性测试。
- 验证：AgentRuntimeWireMessageIdsTest。

### R2 · P1 · 合并兼容性

- 文件：[app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt:1114](app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L1114)。
- 证据与影响：提问卡被重新归入可折叠工作过程，结束后不可见；父层提交回调在 UI 重构中断开。
- 已实施：提问与计划独立显示，重新连接提交回调，并保留过期卡片和运行状态限制。
- 验证：AgentChatTimelineEntriesTest / AskQuestionToolTest。

### R3 · P1 · 合并兼容性

- 文件：[app/build.gradle.kts:68](app/build.gradle.kts#L68)。
- 证据与影响：上游最低 API 34 与当前主线 API 33 要求不一致，原生终端编译脚本也升到了 API 34。
- 已实施：保留 API 33 安装要求及已发版的 API 33 终端库、匹配源代码包和编译脚本。
- 验证：最终 APK badging / Android ELF ident。

### R4 · P2 · 合并兼容性

- 文件：[app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppRoot.kt:784](app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppRoot.kt#L784)。
- 证据与影响：新版导航会丢失通话设置入口；AppContainer 迁移后内置 TTS 的内存回收作用域失效。
- 已实施：恢复设置入口与路由，回收任务改用主进程容器作用域；完成语音接口和模型目录的包迁移。
- 验证：CallAiBridgeProviderTest / CallAiTtsCallbackTest / 编译。

### R5 · P2 · 合并兼容性

- 文件：[app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppRoot.kt:547](app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppRoot.kt#L547)。
- 证据与影响：新版外层顶栏及内容 inset 与终端自身顶栏叠加，重新产生提示符上方空白。
- 已实施：终端使用自身顶栏和安全区；保留 Android/Linux 环境和多会话切换、颜色及 lemon 用户逻辑。
- 验证：TerminalChromeTest / LinuxInteractiveShellTest。

### R6 · P2 · 现有代码优化

- 文件：[app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt:272](app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt#L272)。
- 证据与影响：溢出后虽然执行压缩，但重试仍引用压缩前请求列表，可能立即再次溢出。
- 已实施：压缩后重新投影消息；保持最多一次重试，以及托管工具和待签名响应的禁止重放限制。
- 验证：AgentContextCompactionTest（新增请求缩短断言）。

### R7 · P2 · 合并兼容性

- 文件：[app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/SharedFoldersScreen.kt:202](app/src/main/kotlin/io/github/mangi/eta/ui/screens/terminal/SharedFoldersScreen.kt#L202)。
- 证据与影响：共享目录删除或切换类型时可能先丢失配置再尝试清理，手动 Root 挂载控件也在 UI 合并中丢失。
- 已实施：恢复挂载与类型控件；先确认卸载成功再保存配置，失败保持原配置，finally 解除忙碌状态。
- 验证：RootBindMountsTest / 资源路径审查；实机挂载仍待设备连接。

### R8 · P2 · 合并兼容性与优化

- 文件：[app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeRunExecutor.kt:406](app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeRunExecutor.kt#L406)。
- 证据与影响：聊天与手动压缩使用不同工具目录，已有整链路回归报 29 对 23，破坏前缀缓存一致性；启用生图也有相同差异。
- 已实施：工作工具和生图工具对聊天/压缩保持一致目录；压缩继续禁止执行工具。
- 验证：AgentRuntimeRunExecutorCompactionTest（同时启用生图并检查工作工具）。

### R9 · P2 · 合并兼容性

- 文件：[app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentAppState.kt:2999](app/src/main/kotlin/io/github/mangi/eta/ui/state/AgentAppState.kt#L2999)。
- 证据与影响：保留关键词片段搜索时漏掉上游新增的角色名匹配，角色标题变化后无法按角色名定位会话。
- 已实施：普通与归档结果均加入角色名匹配，保留已有关键字片段与定位行为。
- 验证：AgentAppStateConversationTitleTest（两个真实失败用例）。

## 其他检查结论

| 检查项 | 结果 |
|---|---|
| 1. Use-After-Free | 原生 C 源码与当前已发版一致；TTS 推理与回收受互斥保护 |
| 2. Double-Free | 音频描述符与原生对象关闭路径核对；取消和拒绝请求有回归 |
| 3. Buffer Overflow | PCM 转换边界及无效浮点输入回归通过 |
| 4. 数据竞争 | 归档事件保留同步保护；UI 挂载状态串行更新 |
| 5. 死锁 | 推理互斥与 tryLock 回收无嵌套锁等待 |
| 6. 命令注入 | 挂载路径校验与 shellQuote 保留，参数转义相关回归通过 |
| 7. 内存泄漏 | 容器主进程作用域与空闲 TTS 回收核对 |
| 8. 文件句柄 | Binder PCM 与取消/异常路径核对 |
| 9. 多线程 | 上游预热和运行时生命周期保留，后台 shell 关闭路径核对 |
| 10. 指针/空值 | Kotlin 可空值迁移编译、调用方授权与资源失败路径检查 |
| 11. C++ 规范 | 无新增 C/C++ 源码改动，保留 API33 原生物料 |
| 12. 空 catch | 不将已删除或未修改的兼容捕获作为新缺陷 |
| 13. 魔法数字 | IPC 编号有名称与唯一性回归；API33 是用户约束 |
| 14. 代码质量指标 | 静态提示作为定位线索，已确认的功能回归单独列出 |
| 配置 | 资源名唯一、XML 解析通过；无新增生产凭据与明文内网端点。Android XML 命名空间不是网络请求。 |
| 二进制 | 终端保持 API33 二进制与配套源码包；Matcha 固定资源及原生库配置保留。原生库项目帮助 URL 属诊断字符串。 |

## 验证与交付边界

- 指定 Docker 镜像运行全量测试：**2178 项，0 失败、0 错误、1 跳过**。
- 此前 3 项真实回归失败经修复；相关 29 项测试单独通过，再完成上述全量回归。
- 测试覆盖新增 IPC 编号唯一性、压缩后重试请求缩短，并在整链路压缩测试中同时启用工作工具和生图工具检查目录一致性。
- 4.0.1 / 2026120101，最低 API33。压缩 release 正在生成，签名与 APK 物料检查须在生成后执行。
- 本轮 ADB 无设备连接，未安装候选包，也未宣称新版本真实通话、声音回传或手动 Root 挂载已通过实机测试。此前大模型串联诊断的 12 秒预算取消仍需设备及后端复查。

## 评审小结

已确认 9 项问题：P1 3 项、P2 6 项，均实施修复。两轮上游检查未发现新的远端提交。稳定 main 保持原基线，独立候选分支完成代码与回归验证，后续按最终 release 校验结果交付。

一致性检查：问题列表 9 条 = 风险汇总 3 + 6 + 0；配置和二进制均已检查；无扩展插件。
