# ADR-0001：WorkflowRepository 作为工作流持久化唯一权威

- Status: Accepted
- Date: 2026-12-22
- Related: [#170](https://github.com/Chaomixian/vFlow/issues/170)、[PR #172](https://github.com/Chaomixian/vFlow/pull/172)、commit [`a35bbe3a`](https://github.com/Chaomixian/vFlow/commit/a35bbe3a2c907a5093ed689443459591830bb282)、[#171](https://github.com/Chaomixian/vFlow/issues/171)

## Context

基线审计 [`43cc2990`](https://github.com/Chaomixian/vFlow/commit/43cc2990175f935a63e08cbb709d05d4bbd5210a) 发现工作流定义存在多个所有者：

- `WorkflowManager` 每次读写都全量解析/序列化 `workflow_list`，应用内存在多个独立实例。
- `SystemHandler` 直接读取 `vflow_workflows` / `workflow_list`，绕过管理器。
- `WorkflowJsonImportParser` 自带解析逻辑，导入路径与持久化路径各自定义 JSON 解析。
- UI、Service、模块和 HTTP API 均可直接构造 `WorkflowManager`。

由此带来并发写丢更新、缓存不一致、导入/存储语义漂移，以及无法安全演进存储格式的问题。第一阶段必须在不破坏备份/导入兼容性的前提下建立单一权威。

## Decision

1. 新增 `WorkflowRepository`，作为 `vflow_workflows` / `workflow_list` 的唯一读写权威。
2. Repository 内部持有缓存、串行写锁、保存后重解析校验和损坏诊断；同一进程按 application context 复用实例，所有实例共享写锁。
3. `WorkflowManager` 收敛为兼容 facade，保留现有主要调用 API，内部委托 repository，并在保存/删除后通知触发器服务。
4. 抽出 `WorkflowJsonCodec`，持久化与导入 parser 共用 workflow/folder 解析和规范化逻辑；删除重复的持久化 JSON 解析。
5. `SystemHandler` 的 storage stats 改为经 `WorkflowManager` 委托 repository，不再直接读 prefs。
6. 第一阶段不改变存储位置、key、JSON schema、字段或备份/导入格式。
7. 新增静态门禁 `WorkflowStorageAccessTest`：除 `WorkflowRepository.kt` 外，生产代码不得出现字面量 `vflow_workflows`。

## Consequences

正面：

- 工作流定义只有一个持久化权威，保存后可立即读回（read-your-writes）。
- 并发 save/delete/import 共用同一把锁，避免读改写丢更新。
- 持久化与导入使用同一 codec，字段规范化和容错语义一致。
- 静态门禁阻止新增直接访问工作流 prefs。
- 存储格式未变，现有用户数据和备份可继续使用。

代价与限制：

- 仍是 SharedPreferences 单 key 全量 JSON；每次写入序列化整个列表，规模增大后需要迁移评估。
- Repository 缓存是进程内的；跨进程修改依赖读取时比较原始 JSON 字符串，不是跨进程锁。
- `WorkflowManager` 仍是宽 facade 并暴露 `Context`，调用方尚未全部改为直接依赖 repository。
- 静态门禁只扫描 `app/src/main/java` 的 `vflow_workflows` 字面量；不覆盖 `workflow_list`、`core/`、测试、资源或反射。
- 执行状态、模块注册、Core 生命周期和 App/Core 协议不在本 ADR 范围。

### 损坏数据保护

- 根 JSON 不可解析或不是数组：记录不含原始内容的诊断信息；保留最后良好快照；没有快照时返回空快照。快照标记为不可写，后续 save/delete/saveAll/import 拒绝覆盖。
- 部分记录损坏：若有最后良好快照，继续使用该快照；否则展示可读记录并保留原始 `records`，同样标记为不可写。
- 保存后会重新解码；若保存结果出现不可读记录，快照转为不可写并记录诊断。
- 显式 `clearAllWorkflows()` 仍是唯一主动清空入口。

### 防回归机制

- `WorkflowStorageAccessTest` 在单元测试阶段扫描生产源码，发现 `WorkflowRepository.kt` 之外的 `vflow_workflows` 字面量即失败。
- Repository 测试覆盖 read-your-writes、并发 save/delete/import、损坏 JSON 保留缓存、原始数据不被覆盖。
- 后续若迁移存储格式，必须先新增 ADR，并同步替换门禁规则。

## Alternatives

| 方案 | 结果 | 原因 |
|------|------|------|
| 维持多处直接读写 prefs | 拒绝 | 无法保证并发一致性和单一语义，已有实际绕过点 |
| 第一阶段直接迁到文件或数据库 | 拒绝 | 会同时改变存储格式、备份兼容和迁移风险，超出治理闭环 |
| 只新增 repository 但不迁移调用方 | 拒绝 | 形成第三套状态，违反 Deletion over Accumulation |
| 让每个调用方各自新建 repository 实例 | 拒绝 | 实例间缓存与写锁不一致；改为按 application context 复用并共享锁 |
| 保持 `WorkflowManager` 为唯一入口，不抽出 repository | 拒绝 | facade 仍承担存储、解析和并发职责，无法独立测试损坏与迁移策略 |

## References

- `app/src/main/java/com/chaomixian/vflow/core/workflow/WorkflowRepository.kt`
- `app/src/main/java/com/chaomixian/vflow/core/workflow/WorkflowJsonCodec.kt`
- `app/src/main/java/com/chaomixian/vflow/core/workflow/WorkflowManager.kt`
- `app/src/main/java/com/chaomixian/vflow/api/handler/SystemHandler.kt`
- `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowRepositoryTest.kt`
- `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowStorageAccessTest.kt`
