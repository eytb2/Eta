# Agent 与终端改进（2026-11-24）

## 对照结论

当前 Eta 已有文件读写、终端与后台任务、浏览器、MCP、Skills、长期记忆、子 Agent、插话、上下文压缩、差异查看和结构化提问。不需要再重复实现这些能力。

本次优先补齐实际缺口：

- 多步骤任务缺少明确的进度合同：新增 `update_plan`，每次提交完整步骤快照，限定 pending / in_progress / completed，最多一个进行中步骤。计划通过现有工具展示通道与会话一起保存，独立显示在聊天时间线。
- 结构化提问只有提示词约束：明确引导使用 `ask_question` 卡片；成功提问后停止本批后续工具并结束模型循环，等待真实用户输入。参数错误仍返回模型修正；子 Agent 不得自行提问。
- 终端全选只有名称、没有完整选区：选择覆盖保留历史与当前屏幕；提供原生菜单全选、快捷栏长按全选、Ctrl+Shift+A。Ctrl+Shift+C/V 复制粘贴，普通 Ctrl+C 仍发中断信号。
- 复制残留旧选区：新选区与会话切换时清理旧内容，立即退出选区并同步界面状态。
- 粘贴未遵循终端协议：原生菜单与底栏统一调用 emulator.paste，使用当前 bracketed paste 模式、规范换行并过滤控制字符。
- 底栏方向键未读取应用光标模式：按当前 emulator 的 DECCKM 状态编码；修饰键及时消费，增大触摸区域，长按重复在取消时停止。
- Android 会话启动环境缺少 PATH：原生子进程会 clearenv，补回 Android PATH 并明确执行 /system/bin/sh。Linux 未就绪时标明当前目标环境，用户可以立即切回 Android。
- 全屏会隐藏环境入口：Android / Linux 分段始终可见，全屏使用紧凑工具栏。

终端参考仓库：[eytb2/local-linux](https://github.com/eytb2/local-linux)。两者已共用 Termux 渲染与选区代码，本次修复主要位于 Eta 的集成层及新增的选区入口。

## 上游选择

上游为 [Mangi-11/Eta](https://github.com/Mangi-11/Eta)，不是 GitHub 标记的 fork，但 Git 历史存在共同祖先。核对至 `05086d3a6152`（2026-11-22），本地有 66 个未包含的上游提交。

本次合入以下提交的补丁及回归测试。分支持久化测试按本地消息 ID 重映射规则修正了二次分支输入；不改变生产代码的分支权限与边界：

| 提交 | 内容 | 适配 |
| --- | --- | --- |
| [812fb6d4](https://github.com/Mangi-11/Eta/commit/812fb6d4cfc865a8b282931dccb027110d684bbd) | 编辑、重生成、分支时保留有效压缩摘要；补充上下文溢出识别 | 直接应用 |
| [8db9a54c](https://github.com/Mangi-11/Eta/commit/8db9a54cecd6c16f577746209721acbc83bbbf20) | 防止已取消的历史翻页覆盖新消息窗口 | 直接应用 |
| [9dd7b6e6](https://github.com/Mangi-11/Eta/commit/9dd7b6e68a0bb69a6fb835b5c0d915e60a80a4a4) | 子 Agent 快照完整性、IPC 大小限制、并发归档、只读权限边界 | 大部分直接应用；RuntimeRunExecutor 按本地类布局适配 |

暂未合入整批 UI 框架迁移、最低 Android 版本提升、定时任务、生图与语音重构。这些改动涉及依赖与产品范围变更，应独立评估和验证；本次仍保留 Android 13 支持。

后续可继续评估：项目级 AGENTS.md 指令发现、文件修改审批与可回退变更集、任务调度。这些不是本次声称已实现的功能。

## 构建与验收

使用指定的 `android-docker-build` 技能，本地镜像 `agent-platform-android-builder:latest`；SDK 挂载 /sdk，使用已有 Gradle 9.7.1 与 JDK 25。项目的 daemon criteria 指定 JDK 21，而镜像未安装该版本，因此仅在容器内覆盖 daemon criteria 为 JDK 25，不修改仓库中的标准配置。

复现命令：`bash scripts/build-agent-docker.sh`，默认离线执行 app 单元测试与 Release APK 构建（按后续要求调整）。

回归覆盖：真实 Termux emulator 的括号粘贴与应用光标模式、包含历史行的全选与立即退出、提问终止批次且不额外调用模型、无效提问继续纠错、提问/计划不进入折叠工作过程、计划与提问展示载荷往返持久化，以及所合入上游的回归测试。

当前没有连接 ADB 设备。以下项目仍需在目标手机验收：长按与拖动选区手柄、输入法/硬件键盘快捷键、Android 与已安装 Linux 间切换、聊天卡片作答续跑。

最终验证：Docker 完整构建成功（6 分 44 秒）；327 个测试套件、2,095 项测试，2,094 通过、1 项跳过、零失败/错误。`git diff --check` 与构建脚本语法检查通过。测试 JVM 堆设为 2 GiB，以覆盖现有 17 MiB 备份字段测试；不改变应用运行时堆。

产物：`app/build/outputs/apk/debug/Eta-v3.4.4-debug.apk`（15,724,703 字节）。ZIP 完整性检查通过，包含 arm64-v8a 的 libtermux.so。SHA-256：`b8ad66f581ae2caff2d9efe16af34e35e35719835e61d983c55da3eeb6cd83ff`。


## 3.4.5：Linux 用户、颜色与常驻会话标签

针对实机反馈继续修正：

- Android/Linux 入口保留在 40 dp 紧凑顶栏，下方新增横向会话标签，可切换、关闭和新增独立 PTY。原先“新建”走了自动复用逻辑，实际不会增加终端；现已区分“进入已有环境”和“新建会话”。重启也创建新 PTY，关闭当前标签会同步更新当前环境。
- 终端路由直接展示自己的页面，取消外层通用 Scaffold，只由终端顶栏处理一次状态栏间距。两种应用主题使用同一终端布局。
- Linux 交互控制台默认进入 `/home/lemon`。在 guest 内创建或复用非零 UID 的 lemon，保留已有用户配置；chroot 用 setpriv/su 切换实际身份并保留 Android 网络附加组。PRoot 先以 guest root 准备账号，再使用账号实际 UID/GID 启动新 PRoot，不把 USER 环境变量当作身份切换。准备失败会退出并显示错误，不悄悄回退 root。
- 通过专用 `.eta-console.rc` 加载已有配置后设置彩色提示符、ls/grep 颜色别名、TERM/COLORTERM 和用户 PATH；不再依赖 App UID 向 root 所有的 rootfs 写配置。已有 sudo 时添加 lemon 的终端管理权限，不设置固定密码、不自动联网安装软件。
- 这些身份变化仅用于交互式 PTY 控制台。Agent 命令与块式命令运行器保留既有身份契约，避免改变工具执行权限。

容器实跑登录验证：`id -un` 为 lemon，UID 1000，附加组包含 3003/3004；HOME=/home/lemon 可写，ls 颜色别名和提示符 ANSI 序列已确认。该验证使用一次性 Docker 容器，不改宿主机账号。


3.4.5 最终验证：指定 Docker 镜像执行 `:app:testDebugUnitTest :app:assembleRelease --offline --continue` 成功（16 分 27 秒）。329 个套件、2,100 项测试：2,099 通过、1 跳过、零失败/错误。新增的会话管理与 Linux 登录回归共 5 项全部通过。构建脚本默认同样执行单元测试与 Release 打包。

Release 产物：`app/build/outputs/apk/release/Eta-v3.4.5.apk`，7,273,933 字节，versionCode=2026112401。ZIP、manifest/resources/dex/arm64 原生库检查通过；apksigner 验签通过，使用仓库既有 Release 证书。SHA-256：`f51ba3aa42c1011a733f031b6437deb0661bde1db293118bec3cf3a2be1fccf6`。

Release 证书与此前交付的 3.4.4 Debug 证书不同，Android 不允许直接覆盖安装；切换签名前应保留需要的数据。本轮没有连接 ADB 手机，状态栏间距、会话标签触摸操作和 PRoot/chroot 的设备兼容性仍需实机验收。
