# vFlow 架构治理

本文是 vFlow 的架构治理入口，用于记录当前权威实现、依赖方向、状态所有权、已知熵源和可执行约束。治理跟踪 Issue：[#171](https://github.com/Chaomixian/vFlow/issues/171)。

- 基线审计提交：[`43cc2990`](https://github.com/Chaomixian/vFlow/commit/43cc2990175f935a63e08cbb709d05d4bbd5210a)
- 本文核实基准：[`39e2a862`](https://github.com/Chaomixian/vFlow/commit/39e2a86241a79786b2d3e855f373c005c9222e23)（`origin/master`）

## 文档索引

- [进度与批次](progress.md)：每批 Issue、PR、commit、验证证据和状态。
- [ADR-0001](ADR-0001-workflow-repository.md)：WorkflowRepository 作为工作流持久化唯一权威。
- [ADR-0002](ADR-0002-execution-session.md)：Execution API 以 ExecutionInstance 为唯一执行句柄。
- [ADR-0003](ADR-0003-core-transport.md)：Core 仅监听 loopback TCP，并以 Unix domain socket 为默认本地通道。
- [ADR-0004](ADR-0004-external-module-id-conflicts.md)：外部模块 ID 重复即拒绝注册。
- [任务池](task-pool.md)：已完成、进行中、候选和待决策事项。

## 架构地图

| 区域 | 职责 | 关键入口 |
|------|------|----------|
| `app/` | Android 应用与组合根；包含 UI、服务、HTTP API、工作流模型、执行器和模块实现 | `MainActivity`、`TriggerService`、`ApiService` |
| `core/` | 独立 JVM 进程；Master/Worker 权限分层与系统服务封装，构建为 dex 放入 App assets | `core/.../server/VFlowCore.kt` |
| `shell/` | 纯 JVM 共享进程执行权威；负责并发读取 stdout/stderr、stdin、超时终止和输出上限 | `ShellProcessRunner`、`ShellProcessResult` |
| 模块系统 | 动作/触发/数据等模块契约与实现；模块实例注册和触发器处理器注册分离 | `ActionModule`、`ModuleRegistry`、`TriggerHandlerRegistry` |
| UI | Compose 与传统 View 界面；调用服务、执行器和领域接口，不拥有持久化权威 | `ui/main`、`ui/workflow_editor`、`ui/settings` |
| 存储边界 | 工作流定义、文件夹/磁贴列表、设置与 API Token 分属不同存储 | `WorkflowRepository`、`JsonPrefsListStore`、`vFlowPrefs`、`AuthManager` |

### App 内部流向

```text
UI / Service / HTTP API
        |
        v
领域接口与门面（WorkflowManager、ModuleRegistry、CoreManager）
        |
        v
权威实现（WorkflowRepository、WorkflowJsonCodec、CoreLauncher、WorkflowExecutor）
        |
        v
Android 能力 / SharedPreferences / 文件 / vFlow Core TCP 或 Unix Socket
```

### Core 边界

`core/` 是 `java-library` + Kotlin JVM 模块，仅 `compileOnly` 依赖 `android.jar`，运行在 `app_process` 中。它不依赖 `app/` 的 UI、服务或工作流代码，App 通过构建任务把 Core dex 放入 `app/src/main/assets/`。App 与 Core 的进程执行共享纯 JVM `:shell` 模块，该模块不依赖 Android。

```text
App (VFlowCoreBridge)
        |
        v
VFlowCore Master (127.0.0.1:19999 或 Unix socket)
        |
        +--> ShellWorker (20001)
        +--> RootWorker (20002)
```

## 依赖方向

允许：

- `ui/` -> `services/`、`core/execution/`、`core/workflow/`、`core/module/`
- `services/` -> 领域门面、权威实现、Android 系统 API
- `api/` -> 领域门面与 `WorkflowExecutor`
- `app/` -> `:shell` 的共享进程执行实现
- `app/` -> `core/` 的协议边界（Socket）；不通过 Gradle 直接依赖
- `core/` -> `:shell`、Android 框架存根、JDK、`org.json`
- `:shell` -> JDK

禁止：

- UI、Service、HTTP API 直接读写 `vflow_workflows` / `workflow_list`；必须经 `WorkflowRepository` 或 `WorkflowManager`。
- `core/` 引用 `app/` 的类或 Android 应用组件。
- 在权威实现之外新增第二套持久化、解析、注册或协议实现。
- 用新抽象替代旧实现却不迁移调用方、不删除旧实现。

## 状态所有权

| 状态 | 当前所有者 | 说明 |
|------|------------|------|
| 工作流定义（持久化） | `WorkflowRepository` | `vflow_workflows` / `workflow_list` 的唯一读写权威；提供缓存、串行写锁和损坏保护 |
| 工作流门面 | `WorkflowManager` | 兼容 facade；委托 repository，并在保存/删除后通知触发器服务 |
| 工作流 JSON 契约 | `WorkflowJsonCodec` | 持久化与导入共享的解析、规范化和编码入口 |
| 文件夹持久化 | `JsonPrefsListStore` | `vflow_folders` / `folder_list` 的唯一读写实现；`FolderManager` 保留文件夹语义 |
| 磁贴映射持久化 | `JsonPrefsListStore` | `vflow_tiles` / `tile_list` 的唯一读写实现；`TileManager` 保留索引覆盖与补空逻辑 |
| 执行运行时状态 | `WorkflowExecutor` | 持有运行实例、`instanceId`、取消句柄、终态和实时日志文件 |
| 执行事件 | `ExecutionStateBus` | 广播运行、完成、取消、失败状态；不持久化 |
| HTTP 执行记录 | `ExecutionManager` | `executionId` 直接使用 `ExecutionInstance.instanceId`，状态与取消由执行器投影；日志、错误摘要与 `currentStep` 由阶段 B 投影，`outputs`/`variables` 仍为空对象并标注废弃 |
| Core 逻辑生命周期 | `CoreManager` | 目标权威；负责状态机、健康检查和自动重启 |
| Core 进程启动 | `CoreLauncher` | 部署 dex、启动进程、停止进程 |
| Core 服务入口 | `CoreManagementService` | Intent 外壳；调用 `CoreLauncher` 或 `CoreManager` |
| 模块实例 | `ModuleRegistry` | 模块 ID -> 实例；内置模块和外部模块共用 |
| 触发器处理器 | `TriggerHandlerRegistry` | 触发器模块 ID -> Handler 工厂 |
| HTTP API Token | `AuthManager` | `vflow_api_tokens` 中的 Token 与刷新状态 |
| Core Socket 会话 | `VFlowCoreBridge` | App 侧连接、心跳、UID/版本缓存 |

### 执行状态现状

`WorkflowExecutor` 是运行实例的权威。阶段 A 后 API 层 `ExecutionManager` 的 `executionId` 直接使用 `ExecutionInstance.instanceId`，终态和取消由执行器投影，不再维护影子状态；阶段 B 已接入实例日志与 `ExecutionDetail` 投影，阶段 C 已让所有执行始终异步并清理 `async=false` 兼容垫片。剩余工作是把日志行结构化为可判定 `stepIndex`/`moduleId`、补充 `outputs`/`variables` 来源；候选方案见 [任务池](task-pool.md)。

### Core 生命周期现状

`CoreManager` 是设计上的逻辑权威，但启动入口仍包括 `CoreManagementService`、`VFlowCoreBridge.connect()`、`TriggerService` 的 Core Watcher 和 UI 操作；保活还包括 Core 监控 App 进程与 App 监控 Core 进程。治理目标是收敛入口和双向保活，实施前需产品决策。

保活审计 [#208](https://github.com/Chaomixian/vFlow/issues/208) 后，批次 [#209](https://github.com/Chaomixian/vFlow/issues/209) 先补齐增量恢复，不移除双向保活、无障碍守护、前台服务或 Shizuku 快速路径：

- `BootReceiver` 在 `BOOT_COMPLETED` 与 `MY_PACKAGE_REPLACED` 后恢复 `TriggerService`；无障碍守护开关开启时以幂等前台服务启动 `PermissionGuardianService`，Core 自动启动失败只记录结构化日志/现有通知，不使接收器崩溃。
- App→Core（`TriggerService`）与 Core→App（`VFlowCore`）两个 watcher 共用 `KeepAliveRetryPolicy`：前 10 次失败每 30 秒重试，之后每 5 分钟持续重试，不再因 10 次失败永久放弃。
- Core→App watcher 使用 `am start-foreground-service` 拉起 `TriggerService`，避免 Android 12+ 把普通后台服务启动判为后台限制。
- App 侧仍会在 Core 长期不可用时暂停依赖 Core 的工作流；Core 恢复后重新启用并装载这些工作流。
- `mutualKeepAliveEnabled` 语义保持现状：只控制 App→Core 自动拉起，Core→App 方向仍常开；开关拆分另行排期。

`am force-stop` 会阻止广播与后台启动，属于系统级限制，本批不声称恢复；模拟器证据不能替代 OEM 真机对冻结/清理策略的验证。

## 当前权威实现

| 能力 | 权威实现 | 约束 |
|------|----------|------|
| 工作流持久化 | `app/src/main/java/com/chaomixian/vflow/core/workflow/WorkflowRepository.kt` | 唯一接触 `vflow_workflows` 的生产代码 |
| 工作流编码/解码 | `WorkflowJsonCodec.kt` | 存储与导入复用，不保留第二套持久化 JSON 解析 |
| 工作流门面 | `WorkflowManager.kt` | 只委托与通知，不重新实现存储 |
| 文件夹持久化 | `data/storage/JsonPrefsListStore.kt` + `FolderManager.kt` | 存储、锁和损坏备份由 store 统一；Manager 只处理文件夹语义 |
| 磁贴映射持久化 | `data/storage/JsonPrefsListStore.kt` + `TileManager.kt` | 存储、锁和损坏备份由 store 统一；Manager 只处理磁贴索引语义 |
| 模块注册 | `ModuleRegistry.kt` | 模块 ID 唯一；初始化期重复 fail-fast，运行期重复保留原实例并记录拒绝结果 |
| 触发器处理器注册 | `TriggerHandlerRegistry.kt` | 与模块注册表分开维护 |
| 执行实例 | `WorkflowExecutor.kt` | `instanceId`、取消、终态、日志文件 |
| Core 进程 | `CoreLauncher.kt` + `core/.../VFlowCore.kt` | 启动与协议入口 |
| Core 生命周期 | `CoreManager.kt` | 目标权威，入口尚未完全收敛 |
| App/Core 协议 | `VFlowCoreBridge.kt` + `core/.../Config.kt` | 手写 target/method 字符串 |
| HTTP API 认证 | `AuthManager.kt` + `ApiServer.kt` | Token 认证；与 Core Socket 认证是两套边界 |
| Shell 命令执行 | `shell/src/main/java/com/chaomixian/vflow/shell/ShellProcessRunner.kt` | App 与 Core 的唯一进程执行权威；App 仅保留 Android 结果适配与监督命令 |

### 列表型偏好存储

`JsonPrefsListStore<T>` 是 SharedPreferences 中列表型 JSON 的唯一读写实现。调用方通过
`jsonPrefsListStore<T>(prefs, key, logTag)` 获取实例，不接触 Gson 或 `TypeToken`。

- `read()`：缺失 key 返回空列表；损坏 JSON 返回空列表，并将原文备份到
  `<key>_corrupt_<epochMillis>`（相同内容不重复备份，每个 key 最多保留 3 份）。
- `update()`：在按 prefs 实例与 key 共享的进程级锁内完成读-改-写；`write()` 在同一把锁内整体写回。
- 写回使用 `apply()`，不在主线程做同步磁盘 IO；锁只覆盖同进程、同 prefs 实例的调用方。

## 已记录熵源

1. **执行权威分裂**：`WorkflowExecutor`、`ExecutionStateBus`、`ExecutionManager` 仍各自持有部分执行状态；阶段 A 已统一 `instanceId`/`executionId`、终态和取消，阶段 B/C 已接入日志、错误摘要并废弃 `async=false` 兼容垫片；日志行仍未结构化出可判定 `stepIndex`/`moduleId`。
2. **Core 多入口与双向保活**：`CoreManager`、`CoreLauncher`、`CoreManagementService`、`VFlowCoreBridge`、`TriggerService` 均可触达启动；Core 守护 App，App 守护 Core，缺少单点仲裁。
3. **双注册表**：`ModuleRegistry` 与 `TriggerHandlerRegistry` 仍分别手写触发器 ID；阶段 1/2 已让模块重复 ID 拒绝注册并保留原实例，外部 provider 先到先得，被拒模块在 Local Modules 与工作流编辑器可见；真实 provider APK 冲突安装仍待补验。
4. **手写协议字符串**：`target`、`method`、字段名分散在 App 与 Core；路由表、桥接器和 Wrapper 之间没有共享 schema 或常量。
5. **TCP 认证边界不可见**：Core Master 曾默认绑定 `0.0.0.0:19999`，阶段 1 已收紧为 `127.0.0.1`（[ADR-0003](ADR-0003-core-transport.md)）；协议仍是明文 JSON，无 Token/握手认证，App HTTP API 的 Token 认证不保护 Core Socket。

## 可执行治理原则

### 1. Single Source of Truth

- 每类状态只能有一个所有者；其他组件查询或订阅，不复制权威状态。
- 新状态必须先写清所有者、生命周期、持久化方式和失效策略。
- 现有反例：`WorkflowRepository` 已拥有工作流定义；`ExecutionManager` 的阶段 A 已投影执行实例，阶段 B/C 已接入日志与错误摘要，但日志仍未结构化出可判定 `stepIndex`/`moduleId`。

### 2. Canonical Implementation

- 同一能力只保留一个生产实现；调用方必须迁移到该实现。
- 解析、编码、存储、协议常量不得复制；需要兼容时用适配器，不复制逻辑。
- 新代码不得新增 `getSharedPreferences("vflow_workflows", ...)`、第二套 `workflow_list` 解析或第二套 target/method 常量。

### 3. Deep Modules

- 对外暴露小接口，把缓存、锁、规范化、损坏诊断和格式兼容藏在实现内部。
- `WorkflowRepository` 是示例：调用方只看到 `getAllWorkflows` / `saveWorkflow` / `deleteWorkflow`，不感知缓存与串行写锁。
- 深模块不得把内部存储细节泄漏为公共 API。

### 4. High Cohesion / Low Coupling

- 改变一个能力只应触达其权威实现和明确适配层。
- UI 不感知存储；执行器不感知 UI；Core 不感知 App 领域模型。
- 跨边界只传稳定契约，不共享可变全局对象。

### 5. Deletion over Accumulation

- 每批必须完成：定位证据 -> 建立权威 -> 迁移调用方 -> 删除旧实现 -> 独立验证 -> 防回归门禁。
- 不允许只新增抽象而保留旧路径；旧路径必须删除或有明确期限的兼容适配器。
- 合并前用 `rg` 和静态门禁证明旧实现不再被生产代码引用。

## 批次准入与完成标准

每个治理批次必须满足：

- 关联父跟踪 [#171](https://github.com/Chaomixian/vFlow/issues/171) 或具体子 Issue。
- 写明当前权威与新权威；列出迁移的调用方。
- 行为、持久化、权限变化必须有测试或设备证据。
- 有防回归约束：单测、静态门禁或协议检查。
- 更新 [progress.md](progress.md)；影响架构决策时新增 ADR。
- 合并前确认旧实现已删除，`rg` 无残留生产引用。

## 静态门禁

`app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowStorageAccessTest.kt` 扫描 `app/src/main/java` 下的 Kotlin 文件，除 `WorkflowRepository.kt` 外禁止出现字面量 `vflow_workflows`。

`app/src/test/java/com/chaomixian/vflow/data/storage/ListPrefsStorageAccessTest.kt` 扫描
`FolderManager.kt`、`TileManager.kt`，禁止其直接出现 `vflow_folders`、`vflow_tiles` 字面量或
`TypeToken<List<` 列表解析；这两个 Manager 必须经 `JsonPrefsListStore` 访问列表偏好。

`app/src/test/java/com/chaomixian/vflow/core/CoreUiDependencyGateTest.kt` 扫描
`core/logging`、`core/telemetry`，禁止 `import com.chaomixian.vflow.ui.`；其余 core 包尚未纳入。

已知范围限制：

- 工作流/列表门禁只检查 `app` 生产源码；Core 依赖门禁只覆盖 `core/logging`、`core/telemetry`。
- 工作流门禁只匹配 `vflow_workflows`，不匹配 `workflow_list`。
- `core/workflow/module/system/DoNotDisturbModule` 仍引用 `MainActivity`，尚未迁入 Core 依赖门禁。
- 新增同类门禁必须同步扩大检查面，而不是替代本测试。
