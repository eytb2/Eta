# 2026-12-01 手机最后会话工具失败排查

ADB 确认安装版本为 3.5.4（versionCode 2026113003，minSdk 33）。读取时最后更新的会话是“MIUI Extra_2.7.2-V-Hyper”，更新时间 2026-12-01 09:26:35（北京时间）。以下数字统计该会话累计记录，不代表所有失败都发生在今天。

会话共有 1500 条工具记录：成功 1371、失败 128、结果未知 1。失败集中在长任务后段，部分运行时错误会阻断后续调用，用户会反复看到同一失败。

| 工具/原因 | 失败次数 | 证据与判断 |
| --- | ---: | --- |
| terminal：非零退出码 | 64 | 包括编译错误、错误路径、缺少命令，也有 grep 没匹配而返回 1 的正常语义；不能把每个非零码都归因于 Eta 崩溃。 |
| terminal：同步执行超时 | 12 | 例如 sleep 240 超过同步终端最长 180 秒；耗时构建应使用 terminal_job。 |
| terminal：未知副作用拦截 | 2 | 在超时操作之后，后续 shell 取证也被阻止；任意 shell 无法可靠判断是否只读，应使用结构化读工具。 |
| terminal_job：未知副作用拦截 | 5 | 连 read/wait 查询也被阻止，属于恢复路径缺陷，本次修复。 |
| terminal_job：TASK_NO_PROGRESS | 2 | 后台构建仍运行，连续四次等待返回相同状态即暂停，属于等待识别缺陷，本次修复。 |
| terminal_job：进程启动失败 | 1 | PROCESS_START_FAILED；不等于模型接口失败。 |
| browser_use：SCRIPT_FAILED | 11 | 网页元素不可见、被遮挡或元素操作失败；需要重新观察页面后定位，不能沿用失效元素。 |
| read_file | 10 | 文件不存在/身份无权访问 9，文件读取超时 1。 |
| update_plan：STEP_EVIDENCE_REQUIRED | 7 | 完整计划里含前一个任务的证据，而当前任务记录没有这些 id。最后一步的成功证据并不能替代前几步的证据。 |
| task_control | 5 | 3 次尝试自动确认外部副作用被拒绝，另有快照超过 512 KiB、未传 contains/sha256 条件各 1。 |
| write_file | 4 | FILE_ACCESS_DENIED，当前环境/身份没有目标路径写权限。 |
| edit_file | 3 | 文件超时 2，非 UTF-8/字节游标问题 1。 |
| read_image / web_search | 2 | 图片来源不可用、网页搜索超时各 1。 |
| 合计 | 128 | 与数据库 Failed 记录数一致。 |

## 已确认的环境错误

- 同一轮在 Android 环境运行 `which apktool` 失败，切到 Linux 后成功；另有 Android ash 提示 python3 不存在。
- Gradle 原始日志中确有 `java.io.IOException: Mount point not found`，栈在 LinuxFileStore/DaemonDir；这是手机 chroot 的 JDK/挂载视图问题。
- 反编译/编译任务还出现 Java 类型错误、缺失 class 文件、apktool 资源与 Manifest 格式错误。此类错误需要修正任务内容，不应通过让工具始终返回成功来掩盖。
- grep 无匹配会返回 1；构建输出被管道过滤时，末端命令的退出码又可能覆盖构建失败。应保留原始构建日志与退出码。

## 本次实施的运行时修复

1. `WorkBudget`：成功等待至少 1 秒且同一 job 仍运行时，不计作相同调用无进展；零等待轮询和已结束 job 重复调用仍受检测，时间/请求/Token 预算继续生效。
2. `WorkSession`：允许在未知结果期间查询 terminal_job 的 list/read/wait、terminal_daemon 的 list/logs；仍禁止 start/stop 和任意 shell 重放。结构化只读查询的超时不会变成未知副作用。错误提示提供 task_id 和可用取证路径。
3. `WorkSession`：同会话、同项目与环境中，明确“继续 / continue / go on”恢复最近未结束任务，保留计划和证据；不会自动接受未知操作。无效计划证据会指出当前任务及缺失 id，避免把“新任务没有旧证据”误解成“成功工具证据无效”。

WorkCoreTest 新增四个回归，覆盖等待、快速轮询、已结束 job、未知操作期间查询与 start/stop 拦截、只读超时、继续时保留计划证据，以及其他会话/新任务隔离。

## 验证边界

诊断来自本机保留的只读数据库/任务记录副本，复制前后 WAL 一致，SQLite quick_check 为 ok。报告不包含原始会话内容、密钥或完整 shell 输出。升级包不会修改或伪造既有失败证据；旧未知副作用仍需用户从任务中心核实。运行时修复经单元测试验证，不能据此承诺所有模型生成的命令、网页操作和 chroot 构建都成功。
