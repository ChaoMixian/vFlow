# ADR-0002：Execution API 以 `ExecutionInstance` 为唯一执行句柄

- Status: Accepted
- Date: 2026-12-22
- Decision source: [#191](https://github.com/Chaomixian/vFlow/issues/191)
- Related: [#171](https://github.com/Chaomixian/vFlow/issues/171)、基线 `45bdfe53`（`origin/master`）

## Context

执行运行时已经由 `WorkflowExecutor` 持有，但 HTTP API 仍维护第二套执行状态。当前事实如下（均以 `origin/master` 的 `45bdfe53` 为准）：

- `ExecutionManager` 自建 `scope`、`executions`、`executionLogs` 与 `mutex`，见 `app/src/main/java/com/chaomixian/vflow/api/server/ExecutionManager.kt:24`、`:25`、`:26`、`:27`。
- `executeWorkflow` 生成 `exec-<uuid>` 形式的 `executionId`，写入一条 `RUNNING` 记录，见 `app/src/main/java/com/chaomixian/vflow/api/server/ExecutionManager.kt:46` 与 `:50`。
- 实际执行调用 `WorkflowExecutor.execute(...)` 后立即把记录改成 `COMPLETED`，注释写明“简化处理 - 假设执行成功”，见 `app/src/main/java/com/chaomixian/vflow/api/server/ExecutionManager.kt:113`、`:119` 与 `:122`。`WorkflowExecutor.execute` 只返回 `instanceId`，不会阻塞到终态，见 `app/src/main/java/com/chaomixian/vflow/core/execution/WorkflowExecutor.kt:171` 与 `:176`。
- 异常路径由 `handleExecutionError` 自行构造 `FAILED` 终态，见 `app/src/main/java/com/chaomixian/vflow/api/server/ExecutionManager.kt:153` 与 `:159`。
- `stopExecution` 只修改内存记录，不调用执行器取消，见 `app/src/main/java/com/chaomixian/vflow/api/server/ExecutionManager.kt:181`、`:189`；因此 API 返回 `cancelled` 时工作流可能仍在运行。
- `ExecutionDetail` 的步骤、输出和变量字段仍是占位值，见 `app/src/main/java/com/chaomixian/vflow/api/server/ExecutionManager.kt:228`、`:229`、`:234` 与 `:236`。
- `WorkflowExecutor` 已经提供可等待、可取消的实例句柄：`ExecutionInstance` 暴露 `instanceId`、`cancel()` 与 `awaitTerminal()`，见 `app/src/main/java/com/chaomixian/vflow/core/execution/WorkflowExecutor.kt:47`、`:48`、`:52`、`:54`；`executeInstance` 生成 `<workflowId>_<uuid>` 实例 ID，见 `WorkflowExecutor.kt:180`、`:187`。
- 执行收尾时先注销实例、完成 `terminal`，再广播终态，见 `app/src/main/java/com/chaomixian/vflow/core/execution/WorkflowExecutor.kt:354`、`:355`、`:356`。
- 执行状态模型只有 `Running`、`Finished`、`Cancelled`、`Failure`，没有 `Timeout`，见 `app/src/main/java/com/chaomixian/vflow/core/execution/ExecutionStateBus.kt:11`、`:17`、`:23`、`:29`、`:35`。超时路径设置通知后留下默认的 `Cancelled` 状态，见 `WorkflowExecutor.kt:293` 与 `:239`。

HTTP 路由已经覆盖本 ADR 涉及的全部端点：

- `POST /api/v1/workflows/{id}/execute`、`GET /api/v1/executions/{id}`、`POST /api/v1/executions/{id}/stop`、`GET /api/v1/executions/{id}/logs`、`GET`/`DELETE /api/v1/executions`，见 `app/src/main/java/com/chaomixian/vflow/api/handler/ExecutionHandler.kt:28`、`:30`、`:35`、`:39`、`:43`、`:47` 与 `:51`。
- 执行响应当前只回填 `executionId`、`workflowId`、`status`、`startedAt`，见 `app/src/main/java/com/chaomixian/vflow/api/handler/ExecutionHandler.kt:77`；响应模型定义见 `app/src/main/java/com/chaomixian/vflow/api/model/ExecutionModels.kt:34`。
- 请求模型保留 `async`（默认 `true`）与 `timeout`，见 `app/src/main/java/com/chaomixian/vflow/api/model/ExecutionModels.kt:24`、`:27` 与 `:28`。
- `ExecutionStatus` 还保留 `TIMEOUT`，但当前没有生产路径会写入它，见 `ExecutionModels.kt:8` 与 `:17`。

因此当前 API 的完成、失败和取消都可能是伪状态：真实终态只存在于 `ExecutionInstance`、终态回调和 `ExecutionStateBus` 中。Issue #191 已授权把执行 API 改为异步 job handle，并保留现有响应字段。

## Decision

1. **唯一执行权威**：以 `WorkflowExecutor.executeInstance(...)` 返回的 `ExecutionInstance` 为唯一执行句柄。API 的 `executionId` 就是 `ExecutionInstance.instanceId`，不再生成第二套 ID，也不再把 `executionId` 与 `instanceId` 建立可漂移的映射。
2. **API 只做投影**：`ExecutionManager` 可以保留进程内元数据（工作流名称、开始时间、最新 `ExecutionState`、终态缓存、日志引用），但这些字段只能从实例句柄、`ExecutionStateBus` 和终态派生，不能独立推进状态。
3. **状态映射**：按下表把执行器终态投影为 API 状态。注册成功后尚未收到首个事件的记录视为 `running`。

| 执行器来源 | API `status` | 说明 |
|------------|--------------|------|
| 已注册、尚无终态 | `running` | 包括 `BLOCK_NEW` 之外的重入策略等待执行时 |
| `ExecutionState.Running` | `running` | `currentStepIndex` 取事件中的 `stepIndex` |
| `ExecutionState.Finished` | `completed` | `completedAt` 取观察到终态的时间，`duration` 取开始到该时间的差 |
| `ExecutionState.Failure` | `failed` | 保留 `stepIndex`；错误标题/消息来自扩展后的终态错误摘要 |
| `ExecutionState.Cancelled` | `cancelled` | 包括用户取消和当前实现的超时取消 |
| 无状态 | `running` | 仅用于刚注册、尚未完成首次状态读取的短暂窗口 |

`ExecutionStatus.TIMEOUT` 在本 ADR 中不再由执行 API 产生；保留枚举值只为避免旧客户端反序列化失败，后续是否删除另行登记。若需要把超时与用户取消区分，必须先在 `ExecutionState` 增加真实超时终态并单独评审，不能在 API 层猜测。

4. **启动语义**：`POST /execute` 注册实例后立即返回既有四个字段，`status` 为 `running`。`async` 请求字段保留但标记为废弃：最终语义是所有执行都返回 job handle，`async=false` 不再让 HTTP 请求等待终态。兼容窗口内实现可以暂时尊重 `false`（等待 `awaitTerminal()` 后返回真实终态），但不得恢复“启动即完成”的假设；兼容窗口结束后 `false` 与缺省值等价。
5. **取消语义**：`POST /executions/{id}/stop` 必须调用实例的 `cancel()`，而不是只改投影。取消请求后等待 `awaitTerminal()`（建议上限 5 秒）；若进入 `Cancelled` 终态，返回 `status=cancelled`；若执行恰好先完成，返回真实终态；若限时内没有终态，返回非 0 业务错误并把当前状态留在 `running`，由客户端重试，不得提前宣告 `cancelled`。
6. **日志语义**：`GET /executions/{id}/logs` 以该实例的执行日志文件为来源，日志引用来自 `ExecutionState` 的 `logFile`。读取复用 `LogManager.readLogTail`（`app/src/main/java/com/chaomixian/vflow/core/logging/LogManager.kt:147`）和 `ExecutionLogFiles.resolve`（`app/src/main/java/com/chaomixian/vflow/core/logging/ExecutionLogFiles.kt:20`），保留现有 `limit`/`offset`/`level` 参数与响应结构。日志不可用时返回空列表和 `total=0`，不得再生成“Workflow completed successfully”这类与执行器无关的伪造日志。`stepIndex` 和 `moduleId` 在日志仍是非结构化文本时保持 `null`；按这两个字段过滤将返回空结果，直到引入结构化日志。单次执行日志上限 1 MiB（UTF-8 字节），达到上限后写入一次截断标记并丢弃后续行；`LogManager` 仅保留最近 20 次执行（2026-12-22 决策，[#207](https://github.com/Chaomixian/vFlow/issues/207)）。`readLogTail` 仍只读取尾部 256 KiB，不因写入上限改变读取窗口。
7. **响应字段兼容**：`ExecutionResponse` 的 `executionId`、`workflowId`、`status`、`startedAt` 全部保留，JSON 字段名不变。`executionId` 由不透明字符串改为实例 ID 字符串；前缀格式不属于契约。
8. **列表与删除**：`GET /executions` 继续返回进程内记录，支持现有的 `workflowId`、`status`、`limit`、`offset` 过滤。`DELETE /executions` 只删除已终态记录；带 `executionId` 指向运行中实例时不得删除句柄，返回 0 删除或明确的业务错误；按 `workflowId`/`olderThan` 删除时也跳过运行中记录。执行历史持久化不在本 ADR 范围。
9. **删除项**：删除 `ExecutionManager` 的“执行完成即成功”分支、`handleExecutionError` 自造终态、独立 `executionLogs` 和 `executionId` 生成逻辑。保留的元数据表只是缓存，不是第二权威。
10. **错误详情**：为保留 `ExecutionDetail.error`，允许扩展内部 `ExecutionState.Failure`，携带错误标题与消息（或等价的终态错误对象）。这是执行器内部契约扩展，不新增 HTTP 端点，也不改变 `ErrorResponse` 的 JSON 结构。

## Rejected alternatives

| 方案 | 结果 | 原因 |
|------|------|------|
| 保留 `ExecutionManager` 影子状态，只修 `stopExecution` | 拒绝 | 完成/失败仍可能与真实执行器不一致，日志和列表继续回答错误事实 |
| 让 API 继续调用 `WorkflowExecutor.execute` 并用轮询 `isRunning` 推断终态 | 拒绝 | `isRunning` 只能回答布尔值，无法区分完成、失败、取消和具体实例 |
| 为 API 再包一层新的执行器或状态机 | 拒绝 | 会形成第三套执行权威，违反 Single Source of Truth 和 Deletion over Accumulation |
| 把所有执行改成同步阻塞 HTTP | 拒绝 | 长工作流会占满连接，取消与状态查询无法在同一个请求生命周期内完成 |
| 保留 `async=false` 的旧“立即返回 completed”行为 | 拒绝 | 这是伪终态，正是 Issue #191 要删除的语义 |
| 在 API 层把超时映射为 `TIMEOUT` | 拒绝 | 执行器当前没有超时终态，API 无法可靠区分超时和主动取消 |
| 继续用内存合成日志 | 拒绝 | 合成日志没有步骤、错误和模块输出，无法作为执行证据 |

## Migration plan

每个阶段都应能单独合并、单独回滚；任一步失败时回滚该阶段提交即可恢复上一阶段行为。

### 阶段 A：句柄接线与真实取消

- 为 `ExecutionManager` 增加一个可注入的执行启动 seam，生产实现调用 `WorkflowExecutor.executeInstance`，测试实现返回可控的 `ExecutionInstance` 等价句柄。
- `executeWorkflow` 只注册投影并返回实例 ID；`stopExecution` 调用 `cancel()` 并等待终态。
- 按状态映射填充 `ExecutionDetail` 的核心字段；`currentStepIndex` 来自最新 `Running` 事件，`totalSteps` 来自工作流步骤数。
- 暂时保留现有日志端点实现作为兼容垫片，但不得再由完成路径写“成功”日志。
- `async=false` 在兼容窗口内可以等待终态；无论等待与否，状态都必须来自实例。
- 删除 `handleExecutionError` 和启动后无条件写 `COMPLETED` 的代码。
- 回滚：还原 `ExecutionManager` 与对应测试；`WorkflowExecutor` 契约不变。

### 阶段 B：日志与详情投影

- 增加从实例日志引用读取日志的投影，替换内存合成日志和 `executionLogs`。
- 在终态错误摘要上补齐 `ExecutionDetail.error`；补齐 `currentStep` 和步骤总数。
- 明确运行中读取日志的快照语义；若实例句柄尚不能提供日志引用，先只支持终态日志并在 PR 中标注“待核实”的实时日志能力。
- `outputs`、`variables` 若本轮没有可靠来源，继续返回空对象并在 ADR/PR 中明确，不得伪造。
- 回滚：恢复阶段 A 的日志路径；状态/取消不回退。

### 阶段 C：兼容清理与门禁

- 把 `async=false` 改为与缺省值等价的废弃输入，更新 API 文档和客户端迁移说明。
- 删除残留的 `exec-` ID 生成、影子状态字段、TODO 占位逻辑和不再使用的锁。
- 增加静态门禁：API 代码不得调用 `WorkflowExecutor.execute(`，不得出现 `handleExecutionError` 或无条件 `COMPLETED` 赋值。
- 回滚：还原兼容逻辑；数据库和持久化没有变化。

## Compatibility matrix

| 场景 | 行为 | 兼容性 |
|------|------|--------|
| 旧客户端读响应四字段 | 字段名、类型、含义保留 | 兼容 |
| 旧客户端解析 `exec-` 前缀 | 前缀变为 `<workflowId>_<uuid>` | 不兼容；前缀不是文档化契约，需在发布说明中提示 |
| 旧客户端发送 `async=true` | 立即返回 `running` | 兼容 |
| 旧客户端发送 `async=false` 并依赖响应中的终态 | 阶段 A 可暂时等待；阶段 C 后只返回 `running`，需轮询 `GET /executions/{id}` | 行为变更，Issue #191 已授权 |
| `GET /executions/{id}` | 返回真实 `running`/`completed`/`failed`/`cancelled` | 兼容且更准确 |
| `POST /executions/{id}/stop` | 取消真实实例并等待终态 | 更准确；取消慢时可能返回业务错误而不是伪 `cancelled` |
| `GET /executions/{id}/logs` | 返回真实日志文件投影；格式按行解析 | JSON 结构兼容，内容来源变化 |
| `DELETE /executions` 指向运行中实例 | 不删除，返回 0 或业务错误 | 行为收紧，避免丢失句柄 |
| 进程重启后的历史记录 | 仍然为空 | 与现状一致；持久化不在本 ADR |
| 超时工作流 | 仍投影为 `cancelled` | 与当前执行器一致；`TIMEOUT` 不产生 |

## Acceptance and evidence

验收标准：

- `POST /execute` 返回的 `executionId` 能在同一进程内定位到唯一 `ExecutionInstance`，不存在第二套执行 ID。
- 启动后立即查询为 `running`；正常结束为 `completed`；模块失败为 `failed` 且步骤索引正确；取消后为 `cancelled`。
- `stop` 会实际调用取消；取消后工作流不再继续执行步骤。
- `/logs` 能读到真实日志文件；日志缺失时返回空列表而不是伪造完成日志。
- 运行中记录不能被 `DELETE` 删除。

需要的证据类型：

- **单元测试**：状态映射、`async` 语义、取消调用、终态等待、日志解析/分页、运行中删除保护、`BLOCK_NEW` 返回空句柄时的业务错误。
- **静态门禁**：扫描 `app/src/main/java/com/chaomixian/vflow/api`，禁止 `WorkflowExecutor.execute(`、`handleExecutionError` 和无条件 `COMPLETED` 赋值。
- **模拟器证据**：用长 Sleep/Loop 工作流执行后查询 `running`，停止后查询 `cancelled`；用失败模块验证 `failed`；检查 `/logs` 与日志文件一致。
- **真机缺口**：OEM 后台限制、无障碍服务被杀、取消时模块阻塞 IO 的行为需要在至少一台真机验证；模拟器不能替代。

## Risks and open questions

- `BLOCK_NEW` 重入时 `executeInstance` 返回 `null`（`app/src/main/java/com/chaomixian/vflow/core/execution/WorkflowExecutor.kt:205` 与 `:208`）。API 需要一个明确的业务错误码和消息；建议新增 5xxx 执行错误并在实现时登记到 `ApiResponse`，具体编号待核实。
- `ExecutionState.Failure` 当前没有错误标题/消息，只有 `stepIndex` 与 `logFile`（`app/src/main/java/com/chaomixian/vflow/core/execution/ExecutionStateBus.kt:35`）。扩展字段的名称和兼容处理需要在阶段 B 确认；如果改为从日志尾部提取，必须定义解析失败时的回退。
- 运行中实时日志需要实例暴露日志引用或状态订阅。当前 `ExecutionInstance` 只公开 `instanceId`、`cancel()`、`awaitTerminal()`（`app/src/main/java/com/chaomixian/vflow/core/execution/WorkflowExecutor.kt:47` 至 `:55`），访问器命名与线程安全待核实。
- `ExecutionStateBus` 是非重放 `MutableSharedFlow`（`app/src/main/java/com/chaomixian/vflow/core/execution/ExecutionStateBus.kt:50`）。晚订阅的 API 投影可能错过最早的 `Running` 事件，必须用注册时写入的 `running` 兜底。
- 取消不是强制的：模块若在不可取消的阻塞调用中，`awaitTerminal()` 可能超过 5 秒。API 需要定义超时错误和客户端重试策略。
- 日志文件受存储权限影响；不可写时执行器已有提示（`app/src/main/java/com/chaomixian/vflow/core/execution/WorkflowExecutor.kt:245` 至 `:255`），API 需要明确返回空日志而不是报错。
- 当前执行历史只在内存中，进程死亡后丢失；是否持久化到文件或数据库不在本 ADR，需单独决策。
- 如果 API 进程与执行器未来拆到不同进程，`ExecutionInstance` 不能跨进程传递；本 ADR 以当前同进程 API 为前提。

## Implementation record

### 阶段 A（2026-12-22，[#194](https://github.com/Chaomixian/vFlow/issues/194)，PR [#197](https://github.com/Chaomixian/vFlow/pull/197)）

- `ExecutionManager` 新增可注入的 `ExecutionLauncher` / `ExecutionHandle` seam；生产实现包装 `WorkflowExecutor.executeInstance`，测试实现返回可控句柄。
- `executionId` 直接使用 `ExecutionInstance.instanceId`；记录只保存工作流名称、开始时间、最新状态、终态错误摘要与日志引用，终态由异步 `awaitTerminal()` 投影，`currentStepIndex` 由 `ExecutionStateBus` 的 `Running` 事件更新。
- 状态严格映射为 `Finished→completed`、`Failure→failed`、`Cancelled→cancelled`、无终态→`running`；`TIMEOUT` 不再由执行 API 产生。`totalSteps` 取工作流步骤数，`currentStep` 在索引可解析时填充。
- `stopExecution` 调用真实 `cancel()`，并通过 `withTimeoutOrNull(5s)` 等待终态；进入 `Cancelled` 或执行先完成返回 `true`，超时返回 `false` 且记录保持 `running`。
- 删除 `handleExecutionError`、启动后无条件写 `COMPLETED`、`exec-<uuid>` 生成与合成日志写入。阶段 A 的 `/logs` 未接入实例日志来源，返回空列表与 `total=0`，留待阶段 B。
- `async=false` 在兼容窗口内等待真实终态；默认 `async=true` 立即返回 `running`。该字段标记为待废弃，阶段 C 将使其与缺省值等价。
- `ExecutionManager.close()` 幂等：仅取消自身创建的 scope，注入 scope 由调用方负责；`ApiService` 在创建新实例前及停止路径关闭旧实例，避免 `ExecutionStateBus` 收集协程累积。
- 验证：`:app:testDebugUnitTest` 788 项、0 失败；新增 `ExecutionManagerTest` 9 项；`:app:assembleDebug` 通过；模拟器验证 `running→completed`、`stop` 后 `cancelled` 与执行日志 `EXECUTION_CANCELLED`，crash buffer 为空。
- 遗留：阶段 B 接入实例日志与 `ExecutionDetail.error/outputs/variables`；阶段 C 删除 `async=false` 等待语义、残留影子字段与兼容垫片，并增加静态门禁。

### 阶段 B（2026-12-22，[#199](https://github.com/Chaomixian/vFlow/issues/199)）

- **日志来源**：`ExecutionManager` 保存终态 `ExecutionState` 的 `logFile` 引用；`/executions/{id}/logs` 通过 `ExecutionLogFiles.resolve` 定位文件，再用 `LogManager.readLogTail` 读取有界尾部（现有上限 256 KiB），不会把大日志整文件读入内存。投影每次最多解析 5000 行，`limit` 上限 1000，`offset` 非负。
- **行投影**：执行器当前每行格式为 `[HH:mm:ss.SSS] D/Tag: message`，时间仅有时分秒，因此以执行 `startedAt` 所在日期为锚点补齐；`V/D/I→info`、`W→warning`、`E/F→error`。堆栈、分隔行等无法判定级别的行仍返回（级别投影为 `info`），但内部保留“未知”，`level` 过滤不会丢弃它们；`stepIndex`/`moduleId` 在非结构化日志中保持 `null`，`stepIndex` 过滤对无法判定的行不过滤。缺失、非法或不可读引用返回空列表与 `total=0`，不伪造日志。`total` 是可用尾部窗口内过滤后的条目数；窗口被截断时不会声称代表磁盘全量行数。
- **错误字段**：`ExecutionState.Failure` 新增 `errorMessage: String? = null`（追加在末尾，兼容既有构造）；`WorkflowExecutor` 的模块失败路径把 `ExecutionResult.Failure.errorMessage` 原样带入终态，`ExecutionManager` 映射到既有 `ExecutionDetail.error`，`ErrorResponse` 的 JSON 结构不变，`stepIndex` 保留。同步/异步路径共用同一终态。
- **`currentStep`**：由 `currentStepIndex` 与工作流步骤填充 `id`/`moduleId`/`name`；索引越界（含 `-1`）时为 `null`。该逻辑阶段 A 已有基础，阶段 B 补齐越界测试与投影说明。
- **`outputs`/`variables`**：实例句柄与 `ExecutionState` 没有提供可靠输出/变量来源，阶段 B 继续返回空对象，不伪造；补齐来源需要另行扩展执行器契约，留待后续批次。
- **边界**：不新增端点、不改现有 JSON 字段名；`async=false` 的兼容等待行为保持不变，阶段 C 才废弃。`/logs` 只读取终态记录持有的引用，运行中日志的实时快照不在本阶段范围。
- **已知缺口**：模块失败时 `WorkflowExecutor` 仍会打开现有错误浮窗并等待用户关闭后才发布终态，因此纯后台 API 调用在浮窗关闭前会短暂保持 `running`；该行为属于既有 UI 交互路径，阶段 B 未改动，需另行评估是否改为非阻塞提示。
- **验证**：`:app:testDebugUnitTest` 804 项、0 失败；新增 5 项日志/错误/越界测试；`:app:assembleDebug` 通过；vflow36 成功路径 `/logs` 8 行、失败路径 `failed` + 真实错误 + `/logs` 6 行，crash buffer 无 FATAL。

### 阶段 C（2026-12-22，[#194](https://github.com/Chaomixian/vFlow/issues/194)，PR [#217](https://github.com/Chaomixian/vFlow/pull/217)）

- **始终异步**：`ExecutionManager.executeWorkflow` 删除 `async=false` 的 `awaitTerminal()` 等待分支；所有请求注册实例后立即返回 `running` 句柄。请求模型继续接受 `async` 与 `timeout`（JSON 兼容），KDoc 标注废弃，取值不再影响行为；响应四字段名不变。
- **兼容清理**：删除不再使用的 `Mutex`/`withLock`；确认 API 目录不再出现 `WorkflowExecutor.execute(`、`handleExecutionError`、`executionLogs` 与 `exec-` ID 生成。`ExecutionStatus.TIMEOUT` 保留用于旧客户端反序列化，注释明确生产路径不产生，执行器超时仍投影为 `cancelled`。
- **废弃数据字段**：`outputs`/`variables` 保持 `emptyMap()` 与现有 JSON 字段，数据模型与 API 文档标注废弃，不新增数据来源、不删除字段。
- **静态门禁**：新增 `ExecutionApiOwnershipTest`，扫描 `app/src/main/java/com/chaomixian/vflow/api` 的 Kotlin 源，禁止上述遗留代码；`status = ExecutionStatus.COMPLETED` 只允许出现在 `toTerminal`/`applyState` 终态映射函数内。门禁自身包含临时违规源测试，并在开发期用真实 API 目录中的临时文件自证会失败后删除。
- **验证**：`:app:testDebugUnitTest` 824 项、0 失败（新增 3 项门禁测试；原 `async=false` 等待测试改为立即 `running` 后轮询 `completed`）；`:app:assembleDebug` 通过；vflow36 上 `POST /execute` 携带 `"async": false` 在 11 ms 内返回 `running`，轮询 1 秒后为 `completed`，`/logs` 8 行、`error` 为 null，crash buffer 无 FATAL。

## References

- `app/src/main/java/com/chaomixian/vflow/api/server/ExecutionManager.kt`
- `app/src/main/java/com/chaomixian/vflow/api/handler/ExecutionHandler.kt`
- `app/src/main/java/com/chaomixian/vflow/api/model/ExecutionModels.kt`
- `app/src/main/java/com/chaomixian/vflow/core/execution/WorkflowExecutor.kt`
- `app/src/main/java/com/chaomixian/vflow/core/execution/ExecutionStateBus.kt`
- `app/src/main/java/com/chaomixian/vflow/core/logging/LogManager.kt`
- `app/src/main/java/com/chaomixian/vflow/core/logging/ExecutionLogFiles.kt`
