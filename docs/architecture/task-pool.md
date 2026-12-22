# 架构治理任务池

任务池用于把架构治理候选转成可排期、可验收的批次。跟踪 Issue：[#171](https://github.com/Chaomixian/vFlow/issues/171)；批次证据见 [进度表](progress.md)。

## 已完成

| 事项 | Issue / PR | commit | 结果 |
|------|------------|--------|------|
| WorkflowRepository 第一阶段 | [#170](https://github.com/Chaomixian/vFlow/issues/170) / [#172](https://github.com/Chaomixian/vFlow/pull/172) | [`a35bbe3a`](https://github.com/Chaomixian/vFlow/commit/a35bbe3a2c907a5093ed689443459591830bb282) | 工作流持久化收敛到 repository；`WorkflowManager` 变 facade；共享 codec；损坏数据保护；静态门禁 |

## 进行中

| 事项 | Issue / PR | 交付 |
|------|------------|------|
| 架构治理文档底座 | [#173](https://github.com/Chaomixian/vFlow/issues/173) / 本 PR | 架构 README、进度、ADR-0001、任务池 |
| 共享 Shell 执行权威 | [#181](https://github.com/Chaomixian/vFlow/issues/181) / 本 PR | 新增纯 JVM `:shell`；App/Core 统一使用 `ShellProcessRunner`；删除 App/Core 重复执行逻辑；保留 App 结果与命令监督适配 |
| UI 偏好对象迁出 UI 层 | [#183](https://github.com/Chaomixian/vFlow/issues/183) / 本 PR | `AppearanceManager`、`OverlayUiPreferences` 从 `ui.common` 迁至 `data.settings`；services 不再 import `ui.common` 偏好对象；新增静态门禁。本批只迁移两个偏好对象，未处理 `OverlayUIActivity`、`MainActivity`、`SettingsViewModel` |

## 候选

候选事项尚未建立子 Issue；启动前需在 Issue 中写清权威、迁移清单、删除项、验证证据和防回归门禁。

| 候选 | 目标 | 删除项 | 前置决策 |
|------|------|--------|----------|
| ExecutionSession | 以 `instanceId` 为唯一执行句柄，统一终态、日志和取消 | 删除 `ExecutionManager` 影子记录或改为只读投影 | Execution API 是否异步 job handle；旧响应字段是否保留；ExecutionManager API 补齐或删除 |
| ModuleCatalog + Trigger manifest | 单一模块/触发器注册表；ID 常量化；重复 ID fail-fast。第一批：ID 常量与重复检测已完成；双注册表合并仍待产品决策 | 删除双份手写注册清单和静默覆盖 | 外部模块 ID 冲突策略；ActionModule 是否拆分执行/metadata/UI 契约 |
| CoreManager 生命周期收敛 | `CoreManager` 成为唯一生命周期权威；统一启动、停止、健康检查和重启 | 删除多入口启动、重复健康监控和双向保活分支 | 双向保活是否保留；Core TCP/Unix 绑定策略 |
| App-Core Protocol | 统一端点、请求/响应 schema、错误模型和认证边界 | 删除分散的 target/method 字面量和重复解析 | Core 绑定与认证方案；Execution API 契约；日志隐私 |
| 日志与生命周期 | ExecutionLogger 幂等与顺序消费已完成（[#179](https://github.com/Chaomixian/vFlow/issues/179)）：进程级单例、重复初始化幂等、`collect` 顺序消费；LogManager 存储重构未做 | 已删除服务向 ExecutionLogger 传递协程作用域的旧入口；LogManager 的 SharedPreferences 存储与 50 条上限待后续重构 | 日志保留与隐私策略；LogManager 是否迁移到文件或 DB |
| UI 组件依赖方向收敛 | 偏好对象已迁出 UI 层（[#183](https://github.com/Chaomixian/vFlow/issues/183)）；后续把真正无 UI 职责的组件继续下沉到 data/core | 本批未移动 `OverlayUIActivity`、`MainActivity`、`SettingsViewModel`、`ThemeUtils` 等 UI 组件 | UI 组件与状态管理的最终边界；是否引入 presentation 层 |

### 候选取证入口

- 执行分裂：`WorkflowExecutor` 的 `runningWorkflows` / `ExecutionInstance`，`ExecutionManager` 的 `executions`，`ExecutionStateBus` 的事件。
- 双注册表：`ModuleRegistry` 与 `TriggerHandlerRegistry` 的触发器 ID 清单。
- Core 多入口：`CoreManager`、`CoreLauncher`、`CoreManagementService`、`VFlowCoreBridge.connect()`、`TriggerService` Core Watcher。
- 协议字符串：`VFlowCoreBridge`、`VFlowCore`、`Config.ROUTING_TABLE`、各 Worker/Wrapper 的 target/method 字符串。
- TCP 边界：`Config.BIND_ADDRESS = "0.0.0.0"`、`PORT_MASTER = 19999`、`VFlowCore` 明文 JSON 循环。

## 待决策

以下决策来自 [#171](https://github.com/Chaomixian/vFlow/issues/171)，详细列表见 [progress.md](progress.md#待产品决策)：

1. Core TCP 绑定与认证：loopback-only / Unix-only / 保留 LAN + token。
2. Execution API 是否改为异步 job handle，是否保留旧响应字段。
3. 双向保活是否保留。
4. 工作流存储是否从 SharedPreferences 迁移到文件或 DB。
5. 外部模块 ID 冲突策略。
6. ActionModule 是否拆分执行/metadata/UI 契约。
7. ExecutionManager 公开 API 字段补齐或删除。
8. 日志保留与隐私策略。

## 进入与完成标准

进入批次：

- 关联 [#171](https://github.com/Chaomixian/vFlow/issues/171) 或子 Issue。
- 有基线证据和明确边界，不夹带无关重构。
- 明确权威实现、迁移调用方和待删除旧实现。

完成批次：

- 调用方已迁移，旧实现已删除；`rg` 和静态门禁可证明。
- 行为、持久化或权限变化有测试或设备证据。
- 有防回归约束，且不会只保护新增代码而放过旧路径。
- 更新 [progress.md](progress.md)；架构取舍写入 ADR。
