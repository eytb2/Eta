# Eta Agent 能力评估（2026-11-28）

> 后续实现：3.5.0 已补充任务工作流，见 [实现与使用说明](AGENT_WORK_MANAGEMENT.md)。下文保留 `47bd53d9` 时的评估基线，不能视为新版本功能现状。

## 代码与评估范围

- 已从 `origin/main` 快进拉取：`0dce47ec` → `47bd53d9`，无冲突。本次远端新增 1 个提交，23 个文件，主题为「会话关键字级搜索与页内查找」。
- 评估对象为 `eytb2/Eta` 的 `47bd53d9`；没有把 `Mangi-11/Eta` 的其他新提交混入本次拉取。
- 本轮只拉取代码、阅读实现与现有测试并生成报告，没有实施下列功能建议，没有重新打包或运行最新版本。此前 3.4.5 的测试结果不代表本次搜索更新已经通过验证。
- “未发现”指在本次检查的 Runtime、Loop、工具目录、项目配置与持久化路径中未发现一等支持。模型临时通过终端实现某项操作，与应用自身提供可靠、持久的产品能力，是不同完成度。
- 这是功能与工程完整度评估，不是安全漏洞扫描，不给没有任务基准支撑的总分。

## 总体判断

Eta 已有较完整的手机 Agent 工具执行基础，能组合模型推理、Android 原生接口、GUI、浏览器、终端与文件工具完成多步骤任务。主要差距在长期任务的状态管理、执行范围控制、变更隔离和任务验收。作为交互式手机助手，它的能力覆盖较广；作为能够长时间无人值守、被中断后可靠续接的 Coding/通用 Agent，仍有明显缺口。

## 已有能力，不应重复建设

| 能力 | 当前实现与边界 | 主要证据 |
| --- | --- | --- |
| 自主工具循环 | 真实工具调用、流式输出、取消、插话和待发队列；工具截断与未知结果有专门处理 | `agent/model/AgentLoop.kt`、`AgentToolBatchRecovery.kt` |
| 多 Provider | 多种协议、BYOK/订阅登录、模型用量与推理配置；不是仅一个 API 包装 | `agent/model/`、`agent/auth/` |
| 错误恢复 | 模型请求瞬时失败最多退避重试 3 次；已启动托管工具时避免盲重试；上下文溢出有压缩兜底 | `AgentModelRetry.kt`、`AgentContextSession.kt`、`AgentLoop.kt` |
| 上下文管理 | 自动/手动压缩、完整脱敏历史按需展开、保留摘要的分支/重生成 | `AgentConversationToolCatalog.kt`、`AgentContextSession.kt`、`ConversationBranchRepository.kt` |
| 用户交互与计划 | ask_question 卡片、等待真实用户输入、update_plan 进度快照；已存在，完成度限制见下文 | `AgentToolDisplayPayload.kt`、`AgentPlanTool.kt`、`AskQuestionCard.kt` |
| 子 Agent | explore/coder/plan、自定义预设、次级模型、连续子任务并行派发、运行细节与 resume | `SubagentExecutor.kt`、`SubagentProfile.kt`、`AgentLoop.kt` |
| 文件与开发环境 | 读写/精确编辑/搜索/图片读取；revision/hash 冲突检查与部分原子写入；Android/PRoot/chroot、PTY、后台命令与 daemon | `AgentFileOperations.kt`、`LocalFileToolBackend.kt`、`agent/terminal/` |
| 扩展 | Skills 按需读取与安装；远程 MCP 工具、文本/图片/资源结果及认证 | `agent/skill/`、`agent/mcp/McpRunContext.kt` |
| 手机与网页操作 | 原生系统工具、GUI 控制权协调、观察失效检测、用户接管、WebView DOM 与截图 | `AgentLocalTools.kt`、`GuiControlCoordinator.kt`、`agent/browser/` |
| 权限与持久记录 | Runtime 执行时复查能力开关，敏感结果持久化裁剪，checkpoint/outbox 对账和会话恢复 | `AgentRuntimePolicy.kt`、`AgentSensitiveToolPolicy.kt`、`AgentRunRecoveryCoordinator.kt` |
| 长期记忆与搜索 | MEMORY.md 原子持久化及 revision 校验；UI 跨会话关键字搜索；模型可检索当前会话历史 | `AgentMemoryRepository.kt`、`ConversationSearchRepository.kt`、`AgentConversationToolCatalog.kt` |
| 代码测试与 CI | 已有大量单元测试及 PR lint/test/debug build 工作流；不能说项目没有测试 | `app/src/test/`、`.github/workflows/pr-check.yml` |

上表的类除特别注明外位于 `app/src/main/kotlin/io/github/mangi/eta/` 下。

## 优先补齐的缺口

### P0：持久任务状态与中断后的安全续跑（部分实现）

已有 checkpoint、终态 outbox、活动 run 重连与 interrupted 判定。`AgentRunRecoveryCoordinator.plan()` 将记录划为 completed/reattach/interrupted；`AgentToolBatchRecovery` 对未知调用生成 `TOOL_INTERRUPTED`，要求先核实，不自动重放。这一避免重复副作用的设计应保留。

还缺独立于聊天消息的任务实体、持久步骤状态、待回答问题/待审批状态，以及进程重启后的任务续接协议。目前恢复记录不等于恢复执行；不能承诺强制停止 App、重启设备后自动把复杂任务接着做完。

建议验收：任务记录保存 goal、step_id、当前计划、已确认结果与未确认动作。杀进程后能够恢复待办；只读步骤可重新取得证据，写操作必须先核实状态或让用户选择，不重复发送、下单或执行不确定命令。

证据：`agent/runtime/AgentRunCheckpointRecorder.kt`、`AgentRunCheckpointStore.kt`、`ui/app/AgentRunRecoveryCoordinator.kt`、`agent/model/AgentToolBatchRecovery.kt`。

### P0：按项目、动作与有效期约束的执行权限（部分实现）

现有权限检查、工具开关和 Root/ROM 能力投影有效，但主要按工具类别授权。尚未发现通用的“只允许写这个项目”“本次允许这个命令/目标”“预览后提交这组修改”的执行合同。`ask_question` 是沟通卡片，不是所有副作用工具都必须经过的审批关口。

Android 自身的 App 沙箱依然存在；Root/chroot 的挂载命名空间与 PRoot 的 UID 模拟也有既定作用，但都不能当成对任意模型命令的项目写入/网络限制。当前交互终端默认 lemon，也不代表 Agent 命令默认降权；`TerminalExecutionContext` 仍按后端及 Root 状态选择执行身份。

建议验收：运行级策略在执行器边界强制生效，直接文件工具与 Shell/MCP 的相应副作用都考虑在内；允许已有授权自动执行，超出范围再请求精确批准，避免每次重复确认。Root 场景不能只靠提示词或命令字符串黑名单。

证据：`agent/runtime/AgentRuntimePolicy.kt`、`AgentRuntimeRunExecutor.kt`、`agent/tool/AgentLocalTools.kt`、`agent/terminal/TerminalExecutionContext.kt`。

### P1：项目指令自动发现（未发现一等支持）

系统提示、Skills、MEMORY 和子 Agent 模板已存在；未发现针对用户正在操作的项目自动查找并按目录合并 `AGENTS.md` 的流程。仓库里放一个 AGENTS.md 不会自然让 Eta 每次任务都遵守它，依赖模型临时读取并不稳定。

建议验收：绑定工作项目后加载根目录与目标子目录的规则，显示来源、优先级和截断；切换 Android/Linux 路径时统一项目身份，并在主/子 Agent 中保持一致。规则不得扩大用户授权。

证据：`agent/model/AgentPromptBuilder.kt`、`agent/terminal/TerminalExecutionContext.kt`、`agent/skill/SkillRuntime.kt`；主代码中未检出 AGENTS.md 自动发现实现。

对照：[Codex 项目指令发现与覆盖规则](https://learn.chatgpt.com/docs/agent-configuration/agents-md) 将项目目录规则作为明确的上下文来源。

### P1：可审阅、可接受/拒绝、可回退的变更集（部分实现）

已有精确替换、revision/hash 并发检查与 unified diff。缺少按任务统一记录文件修改前后版本、对整组改动接受/拒绝、撤销修改及处理用户并发编辑的产品流程。会话分支和回复重生成不会回滚真实文件或设备状态。

建议验收：每次编码任务能打开变更文件列表，查看完整差异，按文件接受或拒绝；撤销前校验当前版本，不能覆盖用户后续修改。支持可选 Git worktree；通过 Shell 改写的文件也应纳入最终变更对账。设备副作用单独记录，不能宣称可以像文本文件一样全部撤销。

证据：`agent/terminal/AgentFileOperations.kt`、`LocalFileToolBackend.kt`、`UnifiedDiff.kt`、`data/repository/ConversationBranchRepository.kt`。

对照：[Codex Worktrees](https://learn.chatgpt.com/docs/environments/git-worktrees) 使用独立 checkout 支持同项目并行工作。

### P1：计划驱动执行与任务级验收（部分实现）

`AgentPlanTool` 校验并返回完整步骤快照，计划随工具消息保存，可以展示历史。它没有 step_id、依赖、验收条件、产物关联或完成状态转换校验；模型可以把步骤标 completed，而 Runtime 不核对目标是否完成。

已有设置读回、GUI after 状态和 Shell 返回值，不能说“没有验证”。缺少的是把这些证据组织为任务验收：需要哪些测试、哪些输出文件、哪些目标状态，以及哪些仍未验证。项目 CI 验证 Eta 源码，不是为 Eta 执行的每个任务自动验收。

建议验收：步骤完成可引用工具/测试结果和产物；失败可解释，未验证项可见；“完成”不单凭模型自然结束。通用任务允许人工验收，不能用单一测试模板套所有任务。

证据：`agent/tool/AgentPlanTool.kt`、`agent/model/AgentLoop.kt`、`agent/tool/AgentLocalTools.kt`、`.github/workflows/pr-check.yml`。

### P1：子 Agent 持久化与协作隔离（部分实现）

并行、resume、只读预设和有界快照已实现。`SubagentSessionStore` 是进程内 LinkedHashMap：最多缓存 16 个会话、每会话 16 个子 Agent，每个上下文保留最多 64 条消息，并尽量从 user 边界截齐。进程退出或缓存淘汰后，展示归档不能等同于可 resume 的上下文。

同时，未发现并行 coder 的工作树/文件所有权分配与自动冲突合并。低层写锁与 revision 检查能避免部分覆盖，不等于独立任务互不干扰。普通工具批次也没有通用依赖规划：当前只对连续 subagent 调用走并行分支，其余按序执行；这对有副作用工具是合理默认，缺的是安全只读调用的并行能力和明确依赖。

建议验收：落盘可恢复的子任务上下文；按会话与权限隔离；并发改同一文件明确检测冲突、交由主 Agent 合并，必要时使用独立 worktree。并发数量和模型开销可配置。

证据：`agent/subagent/SubagentSessionStore.kt`、`SubagentProfile.kt`、`agent/model/AgentLoop.kt:372`。

### P1：预算、无进展检测与停止条件（部分实现）

已有 Token/耗时统计、HTTP 重试上限、输出大小限制与最多 8 个活动 run。主 Loop 明确不设置固定总回合或总时限；未发现任务级可配置 Token/费用/执行时间预算及跨工具无进展检测。HTTP 失败退避不处理“同一工具成功返回，但任务一直没有推进”的情况。

建议验收：允许长任务保持无硬上限，但用户可以设置预算；多次相同调用、重复失败或观察状态长期不变时提示选择继续/调整。需要把主 Agent、子 Agent、压缩请求的用量统一计入；服务不报告用量时明确统计不完整，不承诺精确费用。

证据：`agent/model/AgentLoop.kt:99`、`AgentModelRetry.kt`、`agent/runtime/AgentTokenUsage.kt`、`RuntimeRunRegistry.kt`、`docs/AGENT_RUNTIME.md`。

### P2：定时与事件触发的 Agent 任务（未发现通用任务调度）

后台命令、daemon、闹钟工具和通知历史已存在，不能把它们写成缺失。尚未发现“每天总结通知”“指定时间运行一个 Agent 目标”“某条件出现时触发工作流”的通用调度入口与可靠持久任务队列。设置系统闹钟，不等于到时运行 Agent。

建议验收：周期任务与时区/重启恢复、取消和运行记录；说明 Android 后台与电池限制，禁止把普通前台保活当成保证定时执行。

证据：`agent/terminal/DetachedTaskSupervisor.kt`、`agent/runtime/AgentExecutionService.kt`、`AgentToolCatalog.kt`、Manifest 及主代码的调度入口检索。

### P2：项目记忆和受控的跨会话知识检索（部分实现）

MEMORY.md 已有原子写入、关键词查找、行范围及 revision 保护，当前会话历史工具也能展开被压缩的早期消息。缺少按项目/任务分区的知识记录、来源关联和检索生命周期。最新 UI 跨会话搜索不自动成为模型的跨会话检索工具；后者目前有意绑定当前会话。

建议验收：在用户授权的会话/项目范围内检索，带来源和时间；修改、删除和失效可追踪。可先做结构化关键词/全文检索，不必一开始引入向量数据库；不同角色和项目不要默认共享所有记忆。

证据：`data/repository/AgentMemoryRepository.kt`、`agent/memory/ConversationMemoryPins.kt`、`agent/model/AgentConversationToolCatalog.kt`、`data/repository/ConversationSearchRepository.kt`。

### P2：MCP 交互流程与资源能力（部分实现，有明确不支持分支）

当前不是“没有 MCP”：已支持远程 tools/list/tools/call、Bearer、文本/图片、内嵌文本资源、资源链接和 structured content。`McpRunContext.adaptResult()` 对 `resultType=input_required` 明确返回 `MCP_INPUT_REQUIRED_UNSUPPORTED`；audio 项被计入省略，resource_link 主要转换为文字。目录按 run 冻结，工具上限为 64。

建议按实际服务器需求补执行中用户输入与可靠续接，随后再考虑 resources/prompts 主动发现、OAuth、音频等；不必把支持整个协议当成所有 Agent 都必需的前置条件。

证据：`agent/mcp/McpRunContext.kt`、`McpHttpClient.kt`。

## 本次搜索更新的完成度与验证缺口

1. 已增加命中片段、关键字高亮、页内查找浮条、上下跳转及全会话持久消息搜索。
2. `FindInConversationState` 明确只统计已加载到内存的消息；更早历史需要用户触发分页加载。这是实现边界，不是已证实的缺陷。旧消息存在关键字时，用户可能需要继续上翻，不能把页内计数理解为全部历史计数。
3. 模型侧 `conversation_history` 的范围仍是当前会话；不能宣称这次更新带来了 Agent 的全局历史知识检索。
4. 这次提交没有新增或修改测试文件。既有 `ConversationSearchTest` 验证了基础匹配，但不足以证明新的片段、分页跳转、Markdown 高亮和查找状态全部正确。
5. 建议补有针对性的回归：仅旧分页命中、同一消息多次命中、代码块/链接/附件的定位一致性、快速修改关键词与切换会话取消、Unicode 关键字和大历史性能；新版本仍需 Docker 编译及实机验证。

证据：`ui/model/FindInConversationState.kt`、`ConversationSearch.kt`、`SearchHighlight.kt`、`ui/app/AgentAppState.kt`、`ui/components/ChatFindBar.kt`、`ui/markdown/MarkdownHighlight.kt`。

## 建议实施顺序

1. **先补任务底座**：持久 Task/Step/Question 状态、恢复协议，以及能引用真实证据的完成条件。它能支撑后续计划、调度和子 Agent 恢复，避免三套状态各自实现。
2. **再补编码工作流**：项目绑定与 AGENTS.md、任务变更集、作用域权限与批准记录、可选 worktree。对已有授权自动执行，超出范围才请求决定。
3. **补可靠性与评测**：无进展检测、可配置预算、端到端任务成功/失败基准和设备场景回归。单元测试、真实模型评测、实机操作测试分别统计。
4. **最后扩展自动化**：持久子 Agent 协作、定时/事件任务、项目知识检索以及实际需要的 MCP 交互扩展。

验收可以从一个完整任务开始：在指定仓库按项目规则改一个文件、执行约定测试、生成变更集；中途杀进程后恢复待办；不重复外部动作；用户可审阅与拒绝改动；结果能明确列出成功与未验证项。

## 外部对照资料

本评估没有推断某一产品或模型能保证所有任务成功。只采用可核对的产品机制作为工程对照：Codex 的[项目指令发现](https://learn.chatgpt.com/docs/agent-configuration/agents-md)、[独立 worktree](https://learn.chatgpt.com/docs/environments/git-worktrees)，以及把技术执行边界和批准策略分开的[权限设计](https://learn.chatgpt.com/docs/agent-approvals-security)。这些资料核对于 2026-11-28；Eta 的功能判断来自上述本地实现。
