# ADR-0004：外部模块 ID 重复即拒绝注册

- Status: Accepted
- Date: 2026-12-22
- Decision source: [#191](https://github.com/Chaomixian/vFlow/issues/191)
- Related: [#171](https://github.com/Chaomixian/vFlow/issues/171)、[#177](https://github.com/Chaomixian/vFlow/issues/177)、基线 `45bdfe53`（`origin/master`）

## Context

模块 ID 是工作流步骤、触发器、执行器和模块注册表共同使用的全局键。当前代码有两套注册路径，冲突行为不一致（均以 `origin/master` 的 `45bdfe53` 为准）：

- `ModuleRegistry.register` 在重复 ID 时的处理是：内建初始化期间抛异常；否则只打印警告并继续覆盖，见 `app/src/main/java/com/chaomixian/vflow/core/workflow/module/ModuleRegistry.kt:28`、`:29`、`:30`、`:31`、`:34`、`:36`。
- 内建初始化通过 `isInitializing = true` 包住 `registerBuiltIns`，因此内建重复已经 fail-fast，见 `app/src/main/java/com/chaomixian/vflow/core/workflow/module/ModuleRegistry.kt:67`、`:72`、`:74`、`:75`、`:78`。这是 #177 已经落地的约束。
- 重复检测函数是 `isDuplicate`，见 `app/src/main/java/com/chaomixian/vflow/core/workflow/module/ModuleRegistry.kt:309`；底层 `duplicateIds` 定义在 `app/src/main/java/com/chaomixian/vflow/core/module/ModuleIds.kt:11`。
- 外部模块加载入口是 `ExternalModuleManager.loadProvider`，见 `app/src/main/java/com/chaomixian/vflow/extension/ExternalModuleManager.kt:86`。它先无条件把 `providerComponents[spec.moduleId]` 指向当前 provider，再只在注册表为空时注册，见 `ExternalModuleManager.kt:99`、`:100`、`:101`、`:102`。
- 这意味着外部模块与内建冲突时会被静默跳过；两个外部 provider 使用同一 ID 时，后加载者会覆盖 `providerComponents` 映射，但 `ModuleRegistry` 中仍保留先注册的 `ExternalActionModule` 元数据。执行时 `ExternalActionModule` 按 ID 找到的是后加载 provider，见 `app/src/main/java/com/chaomixian/vflow/extension/ExternalActionModule.kt:56`。
- 外部模块的 `id` 直接来自 manifest spec，见 `app/src/main/java/com/chaomixian/vflow/extension/ExternalActionModule.kt:27`；manifest 结构与 `moduleId` 定义见 `app/src/main/java/com/chaomixian/vflow/extension/ExternalModuleProtocol.kt:52` 与 `:61`。
- 外部 provider 通过 `queryIntentServices` 发现，顺序没有显式排序，见 `app/src/main/java/com/chaomixian/vflow/extension/ExternalModuleManager.kt:66`、`:68`、`:77`。
- 加载触发点很多：`WorkflowExecutor` 在模块缺失时强制加载（`app/src/main/java/com/chaomixian/vflow/core/execution/WorkflowExecutor.kt:473`），`TriggerService` 启动时加载（`app/src/main/java/com/chaomixian/vflow/services/TriggerService.kt:86`），`MainActivity`、`ActionPickerSheet`、`RepositoryScreen` 也会触发。包安装/替换/卸载由 `ExternalModulePackageReceiver` 重置并重载，见 `app/src/main/java/com/chaomixian/vflow/extension/ExternalModulePackageReceiver.kt:16`、`:17`、`:18`、`:19`、`:20`。
- “本地模块”页面直接从 `ModuleRegistry.getAllModules()` 分组，见 `app/src/main/java/com/chaomixian/vflow/ui/repository/RepositoryScreen.kt:1485`、`:1487`、`:1488`；当前没有展示外部模块冲突原因。
- 现有测试只覆盖重复 ID 工具函数与源码内建 ID 唯一性，见 `app/src/test/java/com/chaomixian/vflow/core/module/ModuleRegistryDuplicateTest.kt:7` 与 `app/src/test/java/com/chaomixian/vflow/core/module/ModuleIdUniquenessTest.kt:17`；没有外部模块冲突用例。

Issue #191 已决定：内建继续 fail-fast，外部模块与内建或彼此重复 ID 时拒绝注册并给出明确原因，不再覆盖或静默跳过。

## Decision

1. **单一全局命名空间**：内建、脚本模块（`ScriptedModule`）和外部 provider 模块共享同一个 `ModuleRegistry` ID 命名空间。ID 重复就是冲突，不按来源分层，也不允许“后者覆盖前者”。
2. **注册结果为结构化结果**：`ModuleRegistry.register` 不再同时承担“警告并覆盖”。注册必须返回成功或冲突结果，冲突结果至少包含：模块 ID、已有模块来源、新模块来源、拒绝原因。具体类型名在实现 PR 中确定；不得继续用 `DebugLogger.w` 后写入 `modules[module.id]` 的方式处理重复。
3. **内建 fail-fast 不变**：内建初始化期间出现重复仍然抛异常并阻止启动；这是 #177 的既有门禁，不因外部模块策略而放宽。
4. **外部模块重复即拒绝**：外部 provider 的 manifest 逐个模块注册；任一模块 ID 已存在时，跳过该模块并记录诊断，不覆盖已有注册，也不写入 `providerComponents`。provider 中不冲突的其他模块仍可加载。
5. **内建优先**：外部模块与内建 ID 冲突时保留内建模块，拒绝外部模块。外部 provider 不得替换内建行为、元数据或执行实现。
6. **外部模块之间先到先得且顺序确定**：按 `(provider packageName, serviceName)` 排序后加载，排序靠前的 provider 获得 ID；后续冲突者跳过并记录。不能依赖 `queryIntentServices` 的未定义顺序，否则同一设备在不同 ROM 上可能得到不同实现。
7. **映射只在注册成功后写入**：`providerComponents[moduleId] = component` 必须在注册成功之后执行；禁止先写映射再判断注册表，避免“元数据来自 A、执行路由到 B”的分裂。
8. **诊断面向用户可见**：每个被拒绝的模块至少记录模块 ID、provider 包名/组件名、已有来源、拒绝原因。模块管理/“本地模块”页面需要显示冲突原因并提供可理解的提示；具体展示位置（`RepositoryScreen` 的本地模块分组或其他设置页）在实现 PR 中定位，当前不虚构新页面。
9. **不删除用户数据**：升级后发现冲突时，保留已安装 provider、工作流定义、脚本和用户数据；只禁用/跳过冲突模块。工作流中引用被拒绝 ID 的步骤要明确显示模块不可用，不得静默执行成别的模块。
10. **错误不升级为整个 provider 失败**：单个模块冲突只跳过该模块；provider 绑定失败、manifest 解析失败仍按现有 provider 级错误处理（`app/src/main/java/com/chaomixian/vflow/extension/ExternalModuleManager.kt:106` 至 `:107`）。冲突原因需要与 provider 级失败区分。

## Rejected alternatives

| 方案 | 结果 | 原因 |
|------|------|------|
| 维持“警告并覆盖” | 拒绝 | 运行时模块实现被不可见地替换，工作流行为和元数据可能不一致 |
| 外部模块覆盖内建 | 拒绝 | 内建模块是平台契约；外部包不应改变内建动作/触发器的语义 |
| 内建覆盖外部且不提示 | 拒绝 | 用户会看到模块“消失”，无法判断是安装失败、版本不兼容还是 ID 冲突 |
| 所有外部模块按安装时间最后者优先 | 拒绝 | 依赖安装顺序，升级/重装会改变行为；排序后先到先得更可复现 |
| 冲突时同时保留两个模块、按 provider 选择 | 拒绝 | 工作流步骤只存一个 `moduleId`，没有 provider 维度，无法稳定路由 |
| 只在 UI 过滤冲突模块，不改变注册表 | 拒绝 | 执行器仍可按 ID 找到被覆盖实现，冲突没有真正拒绝 |
| 冲突时删除旧模块/旧工作流 | 拒绝 | 破坏用户数据，且不可逆 |

## Migration plan

每个阶段都应能单独合并、单独回滚；回滚只需还原该阶段提交，不涉及数据库迁移。

### 阶段 1：注册结果与外部拒绝

- 把 `ModuleRegistry.register` 的重复路径改为返回冲突结果并保留已有模块；内建初始化期间继续抛异常。
- `ExternalModuleManager` 对每个 spec 调用注册结果；成功后才写 `providerComponents`，冲突时跳过并记录诊断。
- 对 provider 列表按 `(packageName, serviceName)` 排序，保证先到先得可复现。
- 更新现有调用方（脚本模块、测试、外部模块）处理注册结果；脚本重复不得再覆盖。
- 回滚：恢复旧的 warn/overwrite 语义与映射顺序；不改变持久化数据。

### 阶段 2：诊断呈现与升级兼容

- 在本地模块页面展示被拒绝模块的原因；日志中保留结构化诊断，至少包含 ID、provider、已有来源。
- 对已安装的冲突模块做启动扫描：不删除 provider，不禁用整个 provider，只标记冲突模块不可用。
- 对工作流中引用被拒绝 ID 的步骤做明确失败/缺失提示；具体执行错误策略与 ADR-0002 的失败投影对齐。
- 回滚：隐藏诊断展示；注册拒绝策略保留，用户数据不变。

### 阶段 3：门禁与清理

- 删除 `register` 中“警告后覆盖”的分支和外部加载器里先写 `providerComponents` 的顺序。
- 增加源码门禁：除 `ModuleRegistry.kt` 外不得直接写 `modules[...]`；`ExternalModuleManager` 不得在注册成功前写 `providerComponents`。
- 扩展 ID 唯一性测试到脚本模块和外部 manifest 的纯策略层；外部 provider 的双 APK 安装用例进入仪器测试或手工验收清单。
- 回滚：还原门禁与清理提交；注册行为仍保持阶段 2。

## Compatibility matrix

| 场景 | 升级前 | 本 ADR 后 | 兼容性 |
|------|--------|-----------|--------|
| 外部模块 ID 与内建冲突 | 外部模块被静默跳过（`app/src/main/java/com/chaomixian/vflow/extension/ExternalModuleManager.kt:101`） | 外部模块被拒绝，记录并提供原因 | 行为更明确，不改变实际可用模块 |
| 两个外部 provider 同 ID | 后加载 provider 覆盖路由，元数据仍是先注册者 | 排序靠前者完整胜出，后者跳过 | 可能改变“实际执行哪个 provider”，需发布说明 |
| 内建模块 ID 重复 | 初始化抛异常 | 不变 | 兼容 |
| 脚本模块 ID 重复 | 警告并覆盖 | 拒绝并保留已有模块 | 行为收紧；重复脚本可能不再生效 |
| 已安装冲突 provider 升级 App | 保留 provider，模块可能部分可用/静默丢失 | 保留 provider 和用户数据，冲突模块不可用并提示 | 数据兼容，模块可用性更明确 |
| 工作流引用被拒绝 ID | 可能命中先注册模块或静默跳过 | 明确显示模块不可用/执行失败 | 不再有错误路由，但用户需要修复工作流 |
| provider 包更新/重装 | 重置后重载 | 排序后重载，结果可复现 | 兼容且更稳定 |
| 外部 manifest 版本过高 | 现有发现逻辑跳过 | 不变 | 兼容 |

## Acceptance and evidence

验收标准：

- 内建重复仍在初始化阶段失败，错误包含重复 ID。
- 外部模块与内建重复时不覆盖内建；`ModuleRegistry.getModule(id)` 仍返回内建实现。
- 两个外部 provider 同 ID 时只有一个注册成功，`providerComponents` 与实际注册模块来源一致。
- 冲突模块有用户可见原因，未冲突模块仍可加载和执行。
- 删除/重装 provider 后结果可复现，不依赖 `queryIntentServices` 顺序。
- 已安装冲突模块升级后，用户数据与工作流定义保留。

需要的证据类型：

- **单元测试**：注册成功/冲突结果、内建 fail-fast、先到先得、排序、冲突不写映射、脚本重复拒绝、诊断内容。
- **仪器测试或手工设备证据**：安装两个测试 provider APK，声明相同 `moduleId`，验证只有一个出现在模块列表且执行路由正确；再声明一个与内建相同的 ID，验证内建仍可用。
- **源码门禁**：扫描 `register` 的调用方与 `providerComponents` 写入顺序，防止回退到覆盖语义。
- **模拟器证据**：包安装/替换/卸载广播后重载，模块列表与诊断不重复、不崩溃。
- **真机缺口**：不同 ROM 的 `queryIntentServices` 排序、包管理器缓存、工作资料（work profile）场景需要真机验证。

## Risks and open questions

- 外部模块开发者可能已经依赖“后安装覆盖”或与内建同 ID；发布说明需要给出 ID 命名建议（例如带 provider 反向域名前缀）和迁移指引。
- 冲突模块的工作流步骤当前可能静默跳过：`WorkflowExecutor` 找不到模块时只记录日志并 `pc++`，见 `app/src/main/java/com/chaomixian/vflow/core/execution/WorkflowExecutor.kt:471`、`:477`、`:478`。本 ADR 要求明确提示，但执行失败策略与 ADR-0002 的错误投影需要一起落地。
- 本地模块页面当前只按 `ScriptedModule` 与非脚本分组（`app/src/main/java/com/chaomixian/vflow/ui/repository/RepositoryScreen.kt:1487` 至 `:1488`），外部 provider 的冲突展示位置待核实。
- “先到先得”的排序键只使用包名/组件名；如果需要“系统应用优先”或“显式用户选择优先”，规则需要另行决策。
- provider 升级后同一 ID 的模块版本变化是否需要重新注册、旧工作流是否应继续使用旧版本，未决。
- 是否禁止外部模块使用 `vflow.` 前缀、是否强制反向域名命名，未决；本 ADR 只规定冲突处理。
- AIDL/API 版本升级时，旧 provider 的 manifest 解析失败与 ID 冲突是两类错误，诊断文案和 UI 需要区分。

## 实施记录

### 2026-12-22：阶段 1 完成（[#196](https://github.com/Chaomixian/vFlow/issues/196)，PR [#198](https://github.com/Chaomixian/vFlow/pull/198)）

- `ModuleRegistry.register` 返回 `RegistrationOutcome`（`REGISTERED`/`DUPLICATE`）。内建初始化期（`isInitializing`）重复仍抛 `IllegalStateException`；运行期重复保留原实例、记录模块 ID 与已有/新来源，不再覆盖。外部模块强制重载通过 `unregisterIfSame` 只释放自己注册的实例，避免把同 ID 的其他来源一起删除。
- `ExternalModuleManager` 并行发现并读取 provider manifest（单 provider 3000ms bind 超时、异常隔离），汇总后由 `planExternalRegistrations` 纯函数按 `(packageName, className)` 稳定排序并做冲突判定；注册阶段保持串行，仅当 `register` 返回 `REGISTERED` 后才写入 `providerComponents` 和执行实例归属。冲突项跳过并记录 `RejectedModule`（`moduleId`、provider 包名/类名、原因、已有模块来源与已有 provider）。
- `getRejectedModules()` 暴露只读拒绝列表，供阶段 2 UI 使用。脚本 `ModuleManager` 处理重复结果：记录错误并跳过，不再覆盖已有模块。
- 验证：`:app:testDebugUnitTest` 794 项、0 失败（新增 6 项）；`:app:assembleDebug` 通过；vflow36 冷启动后 Local Modules 显示 Built-in Modules (190)，动作选择器打开无崩溃，crash buffer 为空。
- 未验证：未安装两个外部 provider APK，双 APK 同 ID 冲突、provider 排序的实际设备表现与冲突诊断 UI 留待阶段 2/手工验收。回滚时还原本阶段提交即可，不涉及持久化数据迁移。

### 2026-12-22：阶段 2 完成（[#196](https://github.com/Chaomixian/vFlow/issues/196)，PR [#222](https://github.com/Chaomixian/vFlow/pull/222)）

- 新增 `RejectedModuleFormatter` / `RejectedModuleDisplay`，把 `RejectedModule` 归类为内建冲突、provider 冲突与未知冲突。
- Local Modules 新增只读「被拒绝的外部模块」区块，仅在 `getRejectedModules()` 非空时显示 moduleId、provider 包名/类名、冲突原因、现有来源/现有 provider；无强行覆盖入口，进入页面时刷新外部模块状态。
- 新增 `MissingModuleNotice` / `MissingModuleNoticeFormatter`：工作流编辑器不再自动删除未知模块，顶部显示缺失/被拒模块横幅，步骤卡片显示「模块不可用」及原因，步骤保留并可手动删除。
- 验证：`TZ=UTC ./gradlew :app:testDebugUnitTest --no-daemon --console=plain -q` 842 项、0 失败；`:app:assembleDebug` 通过；emulator-5554 Local Modules 显示 Built-in Modules (190)，注入含 `com.example.missing.module` 的临时工作流后横幅与不可用步骤卡片显示且后续 Delay 步骤保留，crash buffer 无应用崩溃。
- 未验证：环境无真实外部 provider APK，真实冲突安装与被拒模块区块的设备显示仍待复验。

## References

- `app/src/main/java/com/chaomixian/vflow/core/workflow/module/ModuleRegistry.kt`
- `app/src/main/java/com/chaomixian/vflow/core/module/ModuleIds.kt`
- `app/src/main/java/com/chaomixian/vflow/extension/ExternalModuleManager.kt`
- `app/src/main/java/com/chaomixian/vflow/extension/ExternalActionModule.kt`
- `app/src/main/java/com/chaomixian/vflow/extension/ExternalModuleProtocol.kt`
- `app/src/main/java/com/chaomixian/vflow/extension/ExternalModulePackageReceiver.kt`
- `app/src/test/java/com/chaomixian/vflow/core/module/ModuleRegistryDuplicateTest.kt`
- `app/src/test/java/com/chaomixian/vflow/core/module/ModuleIdUniquenessTest.kt`
