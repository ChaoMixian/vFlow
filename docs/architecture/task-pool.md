# 架构治理任务池

任务池用于把架构治理候选转成可排期、可验收的批次。跟踪 Issue：[#171](https://github.com/Chaomixian/vFlow/issues/171)；批次证据见 [进度表](progress.md)。

## 已完成

| 事项 | Issue / PR | commit | 结果 |
|------|------------|--------|------|
| WorkflowRepository 第一阶段 | [#170](https://github.com/Chaomixian/vFlow/issues/170) / [#172](https://github.com/Chaomixian/vFlow/pull/172) | [`a35bbe3a`](https://github.com/Chaomixian/vFlow/commit/a35bbe3a2c907a5093ed689443459591830bb282) | 工作流持久化收敛到 repository；`WorkflowManager` 变 facade；共享 codec；损坏数据保护；静态门禁 |
| 架构治理文档底座 | [#173](https://github.com/Chaomixian/vFlow/issues/173) / [#175](https://github.com/Chaomixian/vFlow/pull/175) | [`14598249`](https://github.com/Chaomixian/vFlow/commit/145982496013a8933ad2320efa943818a91a278a) | 架构 README、进度、ADR-0001、任务池；文档链接与源码事实核对，CI 通过 |
| vFlowPrefs 关键设置读取权威（AppSettings） | [#174](https://github.com/Chaomixian/vFlow/issues/174) / [#176](https://github.com/Chaomixian/vFlow/pull/176) | [`c1d2cb15`](https://github.com/Chaomixian/vFlow/commit/c1d2cb15d68943e429ac082dad7751a04ffd4813) | 新增 `AppSettings` 统一 Core/Shell/保活设置读取；修复 `core_root` AUTO 语义；7 项单测与 3 项静态门禁；753 项单测全绿 |
| 模块/触发器 ID 常量与重复注册 fail-fast | [#177](https://github.com/Chaomixian/vFlow/issues/177) / [#178](https://github.com/Chaomixian/vFlow/pull/178) | [`8a2c2d57`](https://github.com/Chaomixian/vFlow/commit/8a2c2d57cc9f7c276127ffd835bf34d415c19604) | `ModuleIds` 常量化两个跨文件 ID；内建注册重复 fail-fast；源码 ID 唯一性与字面量门禁；757 项单测全绿 |
| ExecutionLogger 进程级幂等与顺序消费 | [#179](https://github.com/Chaomixian/vFlow/issues/179) / [#180](https://github.com/Chaomixian/vFlow/pull/180) | [`a17d6770`](https://github.com/Chaomixian/vFlow/commit/a17d67701c1f7f10328807091db349e35ff77e16) | 进程级 scope、幂等 `initialize`、`collect` 顺序消费；新增 4 项测试；761 项单测全绿 |
| 共享 `:shell` ShellProcessRunner | [#181](https://github.com/Chaomixian/vFlow/issues/181) / [#182](https://github.com/Chaomixian/vFlow/pull/182) | [`976d053b`](https://github.com/Chaomixian/vFlow/commit/976d053b6230e7cdcf56c8b7eccd873a45e6f41d) | 新增纯 JVM `:shell`；App/Core 统一 runner；`:shell:test` 11 项与 App 755 项全绿；`assembleDebug` 与 dex 校验通过 |
| 外观/Overlay 偏好迁出 UI 层 | [#183](https://github.com/Chaomixian/vFlow/issues/183) / [#184](https://github.com/Chaomixian/vFlow/pull/184) | [`f1cbcb21`](https://github.com/Chaomixian/vFlow/commit/f1cbcb2109e5552b8643ffd9ca47e6a5ab837af4) | `AppearanceManager`、`OverlayUiPreferences` 迁至 `data.settings`；新增 UI 归属门禁；762 项单测全绿 |
| Folder/Tile 列表存储统一 | [#186](https://github.com/Chaomixian/vFlow/issues/186) / [#190](https://github.com/Chaomixian/vFlow/pull/190) | [`45bdfe53`](https://github.com/Chaomixian/vFlow/commit/45bdfe53738fd43ebe02cd576cf2ef69473bdb82) | `FolderManager`、`TileManager` 迁移到 `JsonPrefsListStore`；删除重复解析、私有 `saveAll*` 与 Manager 写锁；17 项测试；779 项单测全绿 |
| vFlowPrefs 开关类设置集中到 AppSettings | [#189](https://github.com/Chaomixian/vFlow/issues/189) / [#200](https://github.com/Chaomixian/vFlow/pull/200) | [`41c8a1cc`](https://github.com/Chaomixian/vFlow/commit/41c8a1ccb8e6b4084c82aac6b570aee42fe7649b) | 5 个布尔键迁移到 `AppSettings`，默认值保持 `false`；删除 `SettingsViewModel` key 常量暴露与 services→ui.viewmodel 依赖；799 项单测全绿；模拟器持久化验证通过，无障碍守护 `su error=13` 卡点已记录 |
| ExecutionSession 阶段 A | [#194](https://github.com/Chaomixian/vFlow/issues/194) / [#197](https://github.com/Chaomixian/vFlow/pull/197) | [`59b90c88`](https://github.com/Chaomixian/vFlow/commit/59b90c88068e30b44de3927cad7e7dd93b0d9673) | `executionId` 直接使用 `ExecutionInstance.instanceId`；终态与取消投影真实执行器；删除影子状态推进与合成日志；788 项单测全绿；阶段 B/C 见 [#205](https://github.com/Chaomixian/vFlow/pull/205)、[#217](https://github.com/Chaomixian/vFlow/pull/217) |
| ExecutionSession 阶段 B | [#199](https://github.com/Chaomixian/vFlow/issues/199) / [#205](https://github.com/Chaomixian/vFlow/pull/205) | [`af1f5f22`](https://github.com/Chaomixian/vFlow/commit/af1f5f224c31617cfc400f89a9da5d5b59ec982b) | 终态日志按行投影并支持 `limit`/`offset`；`Failure(errorMessage)` 映射到 `ExecutionDetail.error`；`currentStep` 由索引与步骤填充；804 项单测全绿；vflow36 成功 8 行、失败 6 行日志；`outputs`/`variables` 仍为空，失败终态需先关闭错误浮窗 |
| ExecutionSession 阶段 C | [#194](https://github.com/Chaomixian/vFlow/issues/194) / [#217](https://github.com/Chaomixian/vFlow/pull/217) | [`dbf97042`](https://github.com/Chaomixian/vFlow/commit/dbf97042c36fef0a39ec5d7fb829216968bd1e88) | 所有执行始终异步，`async`/`timeout` 与 `outputs`/`variables` 标记废弃；删除未用锁与兼容垫片；新增 `ExecutionApiOwnershipTest`；824 项单测全绿；模拟器 `async=false` 返回 `running` 后轮询为 `completed` |
| ADR-0003 阶段 1：Core Master 仅绑定 loopback TCP | [#193](https://github.com/Chaomixian/vFlow/issues/193) / [#195](https://github.com/Chaomixian/vFlow/pull/195) | [`efda205c`](https://github.com/Chaomixian/vFlow/commit/efda205ce36ab4930efd612b262b38949c319ebb) | TCP Master 使用 `Config.LOCALHOST`；新增 `CoreTransportBindingTest` 与 `0.0.0.0` 源码门禁；`:core:test` 2 项、App 779 项全绿；vflow36 仅监听 `::ffff:127.0.0.1:19999`，无 wildcard；阶段 2 已完成（[#212](https://github.com/Chaomixian/vFlow/pull/212)），阶段 3 待实施 |
| 外部模块 ID 冲突阶段 1 | [#196](https://github.com/Chaomixian/vFlow/issues/196) / [#198](https://github.com/Chaomixian/vFlow/pull/198) | [`d7090125`](https://github.com/Chaomixian/vFlow/commit/d7090125c3d9b74fffe6f057a30c856676633437) | 注册返回 `REGISTERED`/`DUPLICATE`，运行期重复保留原实例；外部 provider 按 `(packageName, className)` 排序后先到先得；仅注册成功写 `providerComponents`；`getRejectedModules()` 暴露结构化诊断；脚本重复跳过；794 项单测全绿；未做双 APK/冲突安装验证，阶段 2 已完成（[#222](https://github.com/Chaomixian/vFlow/pull/222)） |
| 外部模块 ID 冲突阶段 2 | [#196](https://github.com/Chaomixian/vFlow/issues/196) / [#222](https://github.com/Chaomixian/vFlow/pull/222) | [`5f9e1f45`](https://github.com/Chaomixian/vFlow/commit/5f9e1f45b40ef5552963dcd4d8a9a3150a4f70b0) | Local Modules 只读展示被拒外部模块；工作流编辑器对缺失/被拒模块显示横幅与步骤级提示且不自动删步骤；842 项单测全绿；Local Modules 190；真实 provider APK 冲突安装未验证 |
| ADR-0003 阶段 2：Unix 默认、双监听与统一选择器 | [#193](https://github.com/Chaomixian/vFlow/issues/193) / [#212](https://github.com/Chaomixian/vFlow/pull/212) | [`bbe24590`](https://github.com/Chaomixian/vFlow/commit/bbe245907e35a245c57fc9261bc2fd7e43f22ece) | `MasterTransport.BOTH` 默认、Worker 单次启动、Unix + loopback 双监听；`CoreTransportSelector` 统一请求/Ping/事件流；`:core:test` 8 项、App 821 项全绿；emulator-5556 验证 UNIX 连接与 TCP-only 回退；阶段 3 待实施 |
| 源文件目录与 package 一致性门禁 | [#187](https://github.com/Chaomixian/vFlow/issues/187) / [#204](https://github.com/Chaomixian/vFlow/pull/204) | [`5032ee8d`](https://github.com/Chaomixian/vFlow/commit/5032ee8d1f5c88794ecea281f05a4ee9ebeb385e) | `ModuleRegistry`、`OverlayUIActivity` 纯 rename 到 package 目录；新增 `PackageDirectoryConsistencyTest` 扫描 `app/src/{main,test}/java` 752 个 `.kt`；临时不匹配探针验证门禁确实失败；800 项单测全绿 |
| 执行日志保留上限 | [#207](https://github.com/Chaomixian/vFlow/issues/207) / [#211](https://github.com/Chaomixian/vFlow/pull/211) | [`c4d4867e`](https://github.com/Chaomixian/vFlow/commit/c4d4867e39c69a9a3ad30f5828c566cd1f0c417e) | `MAX_LOGS=20`，`BoundedLogWriter` 按 UTF-8 字节限制单次 1 MiB；新增 5 项测试；821 项单测全绿；模拟器日志条目 11→13，两个新文件均 679 B |
| 保活恢复：开机权限守护与持续重试 | [#208](https://github.com/Chaomixian/vFlow/issues/208) / [#209](https://github.com/Chaomixian/vFlow/issues/209) / [#215](https://github.com/Chaomixian/vFlow/pull/215) | [`ee676bd8`](https://github.com/Chaomixian/vFlow/commit/ee676bd8cd80a7d1425cf3e6e5bbcc67cf83dc57) | 开机/升级后恢复 `TriggerService` 与 `PermissionGuardianService`；双 watcher 前 10 次 30s、之后 5min 持续重试；Core 恢复后重新启用工作流；821 项单测、`:core:test` 4 项、`:shell:test` 11 项全绿；模拟器重启验证 |
| 后台交互 UI 启动验证与通知回退 | [#214](https://github.com/Chaomixian/vFlow/issues/214) / [#216](https://github.com/Chaomixian/vFlow/pull/216) | [`39b09615`](https://github.com/Chaomixian/vFlow/commit/39b09615f7e5fc5e0f016c5d41486486c2d72d7d) | 直接启动后等待 token 可见标记最多 1.8s，超时/异常依次 Shizuku、通知；回退前重探并按 token 去重；7 项测试；841 项单测全绿；模拟器前后台各只出现一次 UI 且 `completed` |
| 国产 ROM 后台存活检查 | [#210](https://github.com/Chaomixian/vFlow/issues/210) / [#213](https://github.com/Chaomixian/vFlow/pull/213) | [`ab793e8f`](https://github.com/Chaomixian/vFlow/commit/ab793e8ff8f6eeeec6f777e4cbacf4f0ba26b48c) | `OemSurvivalGuide` 厂商 checklist、Intent 候选与应用详情降级；10 项单测；851 项单测全绿；模拟器设置入口、电池优化读取与跳转通过；OEM 真机待补 |
| Core 启动模式 AUTO 按可用能力选择 | [#220](https://github.com/Chaomixian/vFlow/issues/220) / [#223](https://github.com/Chaomixian/vFlow/pull/223) | [`1d7240f1`](https://github.com/Chaomixian/vFlow/commit/1d7240f165e7e3ce467db8f381845f3d4fd8bf78) | 纯 JVM `CoreLaunchPolicy`；`CoreLauncher` 探测 Root/Shizuku 并记录 decision/reason；7 项策略矩阵与 2 项静态门禁；861 项单测全绿；模拟器 AUTO→SHIZUKU；Root-only/Shizuku-only 设备未验证 |
| 核心层 prefs 常量去 UI 依赖 | [#218](https://github.com/Chaomixian/vFlow/issues/218) / [#219](https://github.com/Chaomixian/vFlow/pull/219) | [`54edfac2`](https://github.com/Chaomixian/vFlow/commit/54edfac212c7acaacc4b87bcde634832df5902cc) | `PreferenceNames` 承载 prefs 名称；`LogManager`、`TelemetryManager` 去除 `ui.main` 依赖；`CoreUiDependencyGateTest` 自证可失败；842 项单测全绿；`DoNotDisturbModule` 残留 `MainActivity` 依赖已记录 |
| 保活状态页：服务/权限/Core 只读展示 | [#221](https://github.com/Chaomixian/vFlow/issues/221) / [#224](https://github.com/Chaomixian/vFlow/pull/224) | [`5baa01d1`](https://github.com/Chaomixian/vFlow/commit/5baa01d1174085fad78fa40139a26347a60d2438) | `KeepAliveStatusSource` 注入 + 纯 JVM 状态映射 + 顶部只读状态块；新增 10 项测试；879 项单测全绿；模拟器通知权限允许/撤销/恢复后返回刷新；OEM 真机未覆盖 |

## 进行中

| 事项 | Issue / PR | commit | 结果 |
|------|------------|--------|------|
| GlobalVariableStore 并发写入统一到 JsonPrefsListStore | [#225](https://github.com/Chaomixian/vFlow/issues/225) / [#227](https://github.com/Chaomixian/vFlow/pull/227) | [`09d705e6`](https://github.com/Chaomixian/vFlow/commit/09d705e6) | 全局变量读写改为 `JsonPrefsListStore` 的 `read`/`update`/`write`，并发 put 不再丢更新；损坏 JSON 由存储层备份最多 3 份；删除手写 Gson/try-catch/`save()` 与 `commit = true`，改为 `apply()`；新增 5 项测试，884 项单测全绿、`assembleDebug` 通过；emulator-5554 创建+读取工作流 `completed`，冷启动后变量仍在，crash buffer 空 |
| 拆分无障碍保活与权限守护开关 | [#229](https://github.com/Chaomixian/vFlow/issues/229) / [#231](https://github.com/Chaomixian/vFlow/pull/231) | [`a66dd1b8`](https://github.com/Chaomixian/vFlow/commit/a66dd1b8d8d9a320a48fa8ef7b27b2ba32b95275) | `AppSettings` 新增 `permission_guardian_enabled` 与 `accessibility_overlay_keep_alive_enabled`，旧键仅用于迁移读取与回退；overlay/守护调用方拆分；守护页两个独立开关与中/英/日说明；迁移矩阵、新键优先与旧键门禁测试通过；890 项单测全绿、`assembleDebug` 通过；emulator-5554 overlay 随开关出现/消失且冷启动保持；权限守护 UI 因无 Root/Shizuku 禁用，实际授权未验证 |

## 候选

候选事项尚未建立子 Issue；启动前需在 Issue 中写清权威、迁移清单、删除项、验证证据和防回归门禁。已完成部分标注为对应 PR，不代表整个候选已完成。

| 候选 | 已完成部分 | 目标（未完成） | 删除项 | 前置决策 |
|------|------------|----------------|--------|----------|
| ExecutionSession | 阶段 A/B/C 已完成：阶段 A 投影真实 `ExecutionInstance`（[#194](https://github.com/Chaomixian/vFlow/issues/194) / [#197](https://github.com/Chaomixian/vFlow/pull/197)）；阶段 B 终态日志按行投影并支持分页、`ExecutionState.Failure.errorMessage` 映射到 `ExecutionDetail.error`、`currentStep` 由索引与工作流步骤填充（[#199](https://github.com/Chaomixian/vFlow/issues/199) / [#205](https://github.com/Chaomixian/vFlow/pull/205)）；阶段 C 所有执行始终异步、`async`/`timeout` 与 `outputs`/`variables` 标记废弃，新增 API 归属静态门禁（[#194](https://github.com/Chaomixian/vFlow/issues/194) / [#217](https://github.com/Chaomixian/vFlow/pull/217)） | 日志结构化为可判定 `stepIndex`/`moduleId` 可另立批次 | 删除 `ExecutionManager` 影子记录或改为只读投影 | 已决策（2026-12-22）：异步 job handle，旧响应字段保留（[ADR-0002](ADR-0002-execution-session.md)）；ExecutionManager API 补齐或删除仍待定 |
| ModuleCatalog + Trigger manifest | 4a：`ModuleIds` 常量化、内建重复注册 fail-fast、源码门禁（[#177](https://github.com/Chaomixian/vFlow/issues/177) / [#178](https://github.com/Chaomixian/vFlow/pull/178)）；8b：外部模块 ID 冲突阶段 1（[#196](https://github.com/Chaomixian/vFlow/issues/196) / [#198](https://github.com/Chaomixian/vFlow/pull/198)）；8b2：阶段 2 被拒模块 UI 与缺失提示（[#196](https://github.com/Chaomixian/vFlow/issues/196) / [#222](https://github.com/Chaomixian/vFlow/pull/222)） | 单一模块/触发器注册表；剩余模块 ID 全量常量化 | 删除双份手写注册清单和静默覆盖 | 已决策（2026-12-22）：外部模块 ID 重复即拒绝（[ADR-0004](ADR-0004-external-module-id-conflicts.md)）；阶段 1/2 已完成，真实 provider APK 冲突安装待补验；ActionModule 拆分仍待定 |
| CoreManager 生命周期收敛 | 阶段 1–2（Core 传输边界）已完成：TCP Master 仅监听 loopback；阶段 2 以 `MasterTransport.BOTH` 为默认、Unix 抽象 socket + loopback TCP 双监听、Worker 只启动一次，App 端统一 `CoreTransportSelector`（[#193](https://github.com/Chaomixian/vFlow/issues/193) / [#195](https://github.com/Chaomixian/vFlow/pull/195) / [#212](https://github.com/Chaomixian/vFlow/pull/212)）；Core AUTO 启动模式按 Root/Shizuku 能力选择已完成（[#220](https://github.com/Chaomixian/vFlow/issues/220) / [#223](https://github.com/Chaomixian/vFlow/pull/223)）；生命周期入口收敛尚未开始 | `CoreManager` 成为唯一生命周期权威；统一启动、停止、健康检查和重启，同时保留双向保活与无障碍保活等国产 ROM 刚需 | 删除多入口启动与重复健康监控；保留双向保活、无障碍保活和前台服务/定时拉起 | 双向保活为产品刚需，不删除；Core TCP/Unix 绑定已决策（[ADR-0003](ADR-0003-core-transport.md)，2026-12-22） |
| App-Core Protocol | Core 传输阶段 2 已完成：Unix 优先 + TCP loopback 回退、双监听、统一选择器覆盖普通请求/Ping/剪贴板事件流（[#193](https://github.com/Chaomixian/vFlow/issues/193) / [#212](https://github.com/Chaomixian/vFlow/pull/212)，阶段 3 待实施） | 统一端点、请求/响应 schema、错误模型和认证边界；阶段 3 删除旧 `core_unix_socket_enabled` 设置与 UI | 删除分散的 target/method 字面量和重复解析 | Core 绑定已决策（[ADR-0003](ADR-0003-core-transport.md)）；Execution API 已决策（[ADR-0002](ADR-0002-execution-session.md)）；日志隐私仍待决策 |
| 日志与生命周期 | ExecutionLogger 进程级幂等与顺序消费；服务向 ExecutionLogger 传递协程作用域的旧入口已删除（[#179](https://github.com/Chaomixian/vFlow/issues/179) / [#180](https://github.com/Chaomixian/vFlow/pull/180)）；日志保留改为每次 1 MiB、最近 20 次，超限滚动删除（[#207](https://github.com/Chaomixian/vFlow/issues/207) / [#211](https://github.com/Chaomixian/vFlow/pull/211)） | LogManager 存储重构；日志隐私策略 | 删除 LogManager 的 SharedPreferences 存储 | 已决策（2026-12-22）：每次执行日志上限 1 MiB、保留最近 20 次，超限滚动删除；隐私策略与 LogManager 是否迁移到文件或 DB 仍待决策 |
| UI 组件依赖方向收敛 | `AppearanceManager`、`OverlayUiPreferences` 从 `ui.common` 迁至 `data.settings`，services 不再 import `ui.common` 偏好对象（[#183](https://github.com/Chaomixian/vFlow/issues/183) / [#184](https://github.com/Chaomixian/vFlow/pull/184)）；`AccessibilityServiceStatus` 改读 `AppSettings`，services→ui.viewmodel 边已删除（[#189](https://github.com/Chaomixian/vFlow/issues/189) / [#200](https://github.com/Chaomixian/vFlow/pull/200)）；`PreferenceNames` 下沉后 `core/logging`、`core/telemetry` 不再 import `ui.main`（[#218](https://github.com/Chaomixian/vFlow/issues/218) / [#219](https://github.com/Chaomixian/vFlow/pull/219)） | 继续把无 UI 职责的组件下沉到 data/core，收敛 services→ui 依赖；`DoNotDisturbModule` 的 `MainActivity` 引用待迁移 | 迁移 `OverlayUIActivity`、`MainActivity`、`SettingsViewModel`、`ThemeUtils` 等剩余 UI 组件边界 | UI 组件与状态管理的最终边界；是否引入 presentation 层 |
| 列表型偏好存储统一 | `FolderManager`、`TileManager` 已迁移到 `JsonPrefsListStore`，删除重复解析、私有 `saveAll*` 与 Manager 写锁（[#186](https://github.com/Chaomixian/vFlow/issues/186) / [#190](https://github.com/Chaomixian/vFlow/pull/190)）；`RecentModulesManager` 已迁移到统一存储，原子完成去重/置顶/8 条截断并复用损坏备份（[#203](https://github.com/Chaomixian/vFlow/issues/203) / [#206](https://github.com/Chaomixian/vFlow/pull/206)） | `GlobalVariableStore`、`LogManager` 迁移到统一存储 | 删除上述 Manager 的 `TypeToken`/try-catch 解析与重复写回样板 | `GlobalVariableStore` 的 Map 语义与自定义序列化；`LogManager` 保留 20 次已决策（[#207](https://github.com/Chaomixian/vFlow/issues/207)），队列写入仍待定 |
| 国产 ROM 后台存活引导（保活审计 [#208](https://github.com/Chaomixian/vFlow/issues/208) P0-2） | 本批已完成：[#210](https://github.com/Chaomixian/vFlow/issues/210) / [#213](https://github.com/Chaomixian/vFlow/pull/213) 新增设置入口、`OemSurvivalGuide.forManufacturer` 厂商识别、自启动/关联启动/后台弹出/省电/锁定 checklist、Intent 候选与应用详情降级；10 项单测 | 补 MIUI/HyperOS、ColorOS、OriginOS、EMUI 真机验收；按实际 ROM 版本修正跳转 Activity | 无（纯新增，不改保活实现，不删除现有保活路径） | 无（只做引导与状态展示，不自动改系统设置） |

### 候选取证入口

- 执行分裂：`WorkflowExecutor` 的 `runningWorkflows` / `ExecutionInstance`，`ExecutionManager` 的 `executions`，`ExecutionStateBus` 的事件。
- 双注册表：`ModuleRegistry` 与 `TriggerHandlerRegistry` 的触发器 ID 清单。
- Core 多入口：`CoreManager`、`CoreLauncher`、`CoreManagementService`、`VFlowCoreBridge.connect()`、`TriggerService` Core Watcher。
- 协议字符串：`VFlowCoreBridge`、`VFlowCore`、`Config.ROUTING_TABLE`、各 Worker/Wrapper 的 target/method 字符串。
- TCP 边界：`Config.BIND_ADDRESS = Config.LOCALHOST`（仅 loopback）、`PORT_MASTER = 19999`、`VFlowCore` 明文 JSON 循环。

## 待决策

以下决策来自 [#171](https://github.com/Chaomixian/vFlow/issues/171)，详细列表见 [progress.md](progress.md#待产品决策)：

已决策项标注日期与实施状态；未标注的条目仍待维护者确认。

1. ~~Core TCP 绑定与认证~~：已决策（2026-12-22）；阶段 1（TCP 仅绑定 loopback）已完成（[#193](https://github.com/Chaomixian/vFlow/issues/193) / [#195](https://github.com/Chaomixian/vFlow/pull/195)），阶段 2（Unix 默认、双监听与统一选择器）已完成（[#212](https://github.com/Chaomixian/vFlow/pull/212)），阶段 3（删除旧开关与重复路径）待实施。见 [#191](https://github.com/Chaomixian/vFlow/issues/191) 与 [ADR-0003](ADR-0003-core-transport.md)。
2. ~~Execution API 是否改为异步 job handle~~：已决策（2026-12-22）；阶段 A/B/C 已完成（[#197](https://github.com/Chaomixian/vFlow/pull/197)、[#205](https://github.com/Chaomixian/vFlow/pull/205)、[#217](https://github.com/Chaomixian/vFlow/pull/217)）。见 [#191](https://github.com/Chaomixian/vFlow/issues/191)、[#194](https://github.com/Chaomixian/vFlow/issues/194)、[#199](https://github.com/Chaomixian/vFlow/issues/199) 与 [ADR-0002](ADR-0002-execution-session.md)。
3. 双向保活是否保留。
4. 工作流存储是否从 SharedPreferences 迁移到文件或 DB。
5. ~~外部模块 ID 冲突策略~~：已决策（2026-12-22）；阶段 1/2 已完成（[#198](https://github.com/Chaomixian/vFlow/pull/198)、[#222](https://github.com/Chaomixian/vFlow/pull/222)）：外部模块与内建或彼此重复 ID 时拒绝注册并记录原因，UI 展示被拒模块与缺失提示。见 [#191](https://github.com/Chaomixian/vFlow/issues/191) 与 [ADR-0004](ADR-0004-external-module-id-conflicts.md)。
6. ActionModule 是否拆分执行/metadata/UI 契约。
7. ExecutionManager 公开 API 字段补齐或删除。
8. 日志保留上限已决策并实施（每次 1 MiB、最近 20 次，[#207](https://github.com/Chaomixian/vFlow/issues/207) / [#211](https://github.com/Chaomixian/vFlow/pull/211)）；日志隐私策略仍待决策。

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
