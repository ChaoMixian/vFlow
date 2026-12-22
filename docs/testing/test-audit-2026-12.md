# vFlow 测试套件审计（2026-12，Issue #230）

## 范围与基线

- 分支：`kiwi/230-test-audit`，基于 `origin/master`（`849066a7`）。
- 仅修改 `app/src/test`、`core/src/test`、`shell/src/test` 与本文件，未改生产代码。
- 基线命令：`TZ=UTC TMPDIR=/tmp/vflow-230-baseline ./gradlew :app:testDebugUnitTest :core:test :shell:test`
- 基线结果：全绿；139 个测试类、905 个实际执行测试、XML 累计耗时 22.05s。
- 瘦身后：全绿；138 个测试类、781 个实际执行测试、XML 累计耗时 20.61s。
- 变化：测试方法/执行数 905 → 781（-124，-13.7%）；测试类 139 → 138；XML 总耗时 22.05s → 20.61s（-1.44s）。
- 验证：`:app:testDebugUnitTest :core:test :shell:test` 全绿；`:app:assembleDebug` 通过。

## 判定口径

1. 必须保留：架构门禁、保活/开机/重试、执行状态机与取消、存储并发/损坏备份、偏好迁移、Core 传输、协议编解码、权限/安全。
2. 可删：完全重复断言、测语言/框架本身、仅验证常量且已有门禁覆盖、已删除路径的壳测试、重复参数 case。
3. 可合并：同一文件内近邻断言合并，不跨文件合并；合并保留原断言，不降低行为覆盖。
4. 拿不准的保留，并标注「考虑删除但保留」。

「测试数」列除标注 `→` 外均为基线实际执行数；时间取自 `test-results` XML 的 `testsuite time`。

## 逐文件审计（137 个文件）

| 文件 | 测试数 | 耗时 | 结论 | 理由 | 被删测试的替代覆盖 |
|---|---|---|---|---|---|
| `app/src/test/java/com/chaomixian/vflow/ExampleUnitTest.kt` | 1→0 | 0.005s | 删除 | 纯语言自测（2 + 2 = 4），不覆盖任何 vFlow 行为。 | 无（不属于产品行为覆盖） |
| `app/src/test/java/com/chaomixian/vflow/api/auth/RateLimiterTest.kt` | 5 | 0.094s | 保留 | 权限/安全/路径校验 | — |
| `app/src/test/java/com/chaomixian/vflow/api/handler/ImportExportHandlerTest.kt` | 3 | 0.011s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/api/handler/RequestBodyTest.kt` | 9 | 0.322s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/api/server/ExecutionManagerTest.kt` | 14 | 3.019s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/architecture/ExecutionApiOwnershipTest.kt` | 3 | 0.108s | 保留 | 架构门禁（源码扫描/边界） | — |
| `app/src/test/java/com/chaomixian/vflow/architecture/PackageDirectoryConsistencyTest.kt` | 1 | 0.242s | 保留 | 架构门禁（源码扫描/边界） | — |
| `app/src/test/java/com/chaomixian/vflow/core/CoreUiDependencyGateTest.kt` | 1 | 0.011s | 保留 | 架构门禁（源码扫描/边界） | — |
| `app/src/test/java/com/chaomixian/vflow/core/execution/ExecutionContextTypedHelpersTest.kt` | 7 | 0.041s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/core/execution/VariableResolverTest.kt` | 7 | 0.370s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/core/execution/WorkflowExecutorTest.kt` | 9 | 0.943s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/core/execution/WorkflowLogTimestampTest.kt` | 1 | 0.050s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/core/keepalive/KeepAliveStatusTest.kt` | 7 | 0.007s | 保留 | 保活/开机/启动策略 | — |
| `app/src/test/java/com/chaomixian/vflow/core/logging/DebugLogExportTest.kt` | 6 | 0.080s | 保留 | 日志/诊断 | — |
| `app/src/test/java/com/chaomixian/vflow/core/logging/ExecutionLogFilesTest.kt` | 8 | 0.135s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/core/logging/ExecutionLoggerTest.kt` | 4 | 0.156s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/core/logging/LogManagerTest.kt` | 2 | 0.243s | 保留 | 日志/诊断 | — |
| `app/src/test/java/com/chaomixian/vflow/core/logging/LogMessageFormatterTest.kt` | 3 | 0.007s | 保留 | 日志/诊断 | — |
| `app/src/test/java/com/chaomixian/vflow/core/logging/LogTailTest.kt` | 3 | 0.045s | 保留 | 日志/诊断 | — |
| `app/src/test/java/com/chaomixian/vflow/core/module/LegacyEnumNormalizationTest.kt` | 14 | 0.054s | 保留 | 迁移/导入/枚举归一化兼容 | — |
| `app/src/test/java/com/chaomixian/vflow/core/module/ModuleIdUniquenessTest.kt` | 2 | 0.134s | 保留 | 架构门禁（源码扫描/边界） | — |
| `app/src/test/java/com/chaomixian/vflow/core/module/ModuleRegistryDuplicateTest.kt` | 2 | 0.000s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/module/ModuleRegistryTest.kt` | 3 | 0.005s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/module/RecentModulesManagerTest.kt` | 6 | 1.414s | 保留 | 存储并发/损坏备份/缓存回退 | — |
| `app/src/test/java/com/chaomixian/vflow/core/module/VariableUtilsTest.kt` | 4 | 0.001s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/types/VObjectPropertyTest.kt` | 34→18 | 0.030s | 合并 | 同文件别名/同义断言合并：length、uppercase、int、not、abs、trim、removeSpaces、VFile、VNumber length；所有断言保留。 | 合并后的 `VObjectPropertyTest` 18 个测试 |
| `app/src/test/java/com/chaomixian/vflow/core/types/parser/NamedVariableReferenceRewriterTest.kt` | 1 | 0.003s | 保留 | 协议/编解码/解析；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/core/types/parser/TemplateParserTest.kt` | 5 | 0.002s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/types/parser/VariablePathParserTest.kt` | 9 | 0.003s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/types/serialization/VObjectGsonAdapterTest.kt` | 3 | 0.005s | 保留 | 模块/界面行为；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/core/utils/VirtualDisplayManagerTest.kt` | 8 | 1.737s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/FolderManagerTest.kt` | 5 | 0.273s | 保留 | 存储并发/损坏备份/缓存回退 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/GlobalVariableStoreTest.kt` | 5 | 0.605s | 保留 | 存储并发/损坏备份/缓存回退 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/TileManagerTest.kt` | 5 | 0.174s | 保留 | 存储并发/损坏备份/缓存回退 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowEnumMigrationTest.kt` | 2 | 0.009s | 保留 | 迁移/导入/枚举归一化兼容 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowImportCommitTest.kt` | 6 | 0.067s | 保留 | 迁移/导入/枚举归一化兼容 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowImportInputTest.kt` | 5 | 0.011s | 保留 | 迁移/导入/枚举归一化兼容 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowJsonImportParserTest.kt` | 7 | 0.006s | 保留 | 迁移/导入/枚举归一化兼容 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowJumpReferenceUpdaterTest.kt` | 3 | 0.002s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowManagerJsonNormalizationTest.kt` | 1 | 0.000s | 保留 | 迁移/导入/枚举归一化兼容；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowNormalizerTest.kt` | 6 | 0.002s | 保留 | 迁移/导入/枚举归一化兼容 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowRepositoryTest.kt` | 5 | 0.114s | 保留 | 存储并发/损坏备份/缓存回退 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowStorageAccessTest.kt` | 1 | 0.111s | 保留 | 架构门禁（源码扫描/边界） | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/WorkflowVisualsTest.kt` | 4 | 0.004s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/model/WorkflowReentryBehaviorTest.kt` | 2 | 0.000s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/ModuleOutputEnumNormalizationTest.kt` | 6 | 0.020s | 保留 | 迁移/导入/枚举归一化兼容 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/ShellCommandModuleOutputTest.kt` | 2→1 | 0.003s | 合并 | Shizuku/Core 两个 shell 模块的 exit_code 输出断言合并。 | `ShellCommandModuleOutputTest.shell command modules expose a numeric exit code output` |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/boundary/ComplexTypeBoundaryTest.kt` | 4 | 0.022s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/data/Base64EncodeOrDecodeModuleTest.kt` | 2 | 0.008s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/data/CreateVariableModuleTest.kt` | 6 | 0.011s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/data/FileOperationModulePathResolutionTest.kt` | 2 | 0.001s | 保留 | 权限/安全/路径校验 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/data/GetCurrentTimeModuleTest.kt` | 1 | 0.003s | 保留 | 模块/界面行为；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/data/ParseXmlModuleTest.kt` | 5 | 0.152s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/data/TextProcessingModuleTest.kt` | 4→3 | 0.010s | 合并 | regex group=0 与 group=1 输出合并，全分组与输出定义测试保留。 | `TextProcessingModuleTest.executeRegex_returnsFullMatchOrSelectedCapturingGroup` |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/data/htmlxpath/HtmlXPathEngineTest.kt` | 37 | 0.877s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/interaction/AgentModuleTest.kt` | 3→2 | 0.002s | 合并 | 无效 JSON 与 null 值保留合并，嵌套结构测试保留。 | `AgentModuleTest.parse agent tool arguments handles invalid json and preserves null values` |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/interaction/FindImageModuleTest.kt` | 11 | 0.071s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/logic/ConditionEvaluatorTest.kt` | 67→29 | 0.016s | 合并 | 按弱类型等于、严格等于、数字比较、空值、文本、布尔、存在性分组；同文件近邻断言合并，所有断言保留。 | 合并后的 `ConditionEvaluatorTest` 按操作符分组测试 |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/logic/JumpModuleTest.kt` | 2 | 0.004s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/logic/LoopModuleTest.kt` | 2 | 0.008s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/FeishuGetMessageHistoryModuleTest.kt` | 3 | 0.009s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/FeishuMediaUploadModuleTest.kt` | 3 | 0.003s | 保留 | 模块/界面行为；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/HttpRequestModuleTest.kt` | 1 | 0.042s | 保留 | 模块/界面行为；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/PushModulesTest.kt` | 11 | 0.016s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewCookiesTest.kt` | 18 | 0.025s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewInputValidatorTest.kt` | 5 | 0.009s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewJsTest.kt` | 20 | 0.015s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewNavigationTest.kt` | 8 | 0.003s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewOutputTest.kt` | 15 | 0.201s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewRelayTest.kt` | 20 | 0.084s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewRequestTest.kt` | 15 | 0.022s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/network/webview/WebViewUrlPolicyTest.kt` | 5 | 0.007s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/scripted/ModuleManifestTest.kt` | 1 | 0.001s | 保留 | 协议/编解码/解析；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/AudioPlaybackTest.kt` | 11 | 0.054s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/DelayModuleTest.kt` | 4→3 | 0.007s | 合并 | 随机偏移的 validate 拒绝与 execute 成功合并。 | `DelayModuleTest.randomOffsetParametersAreValidatedAndExecuted` |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/DeviceMediaSupportTest.kt` | 21→11 | 0.023s | 合并 | 路径成功/失败、媒体扫描、相机选择、失败文案的近邻断言合并。 | `DeviceMediaSupportTest` 保留的路径/扫描/相机/清理测试 |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/DoNotDisturbModuleTest.kt` | 9→5 | 0.022s | 合并 | toggle 双向、legacy on/off、legacy toggle 双向与权限断言合并。 | `DoNotDisturbModuleTest` 的 actions/toggle/legacy 映射测试 |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/GetBatteryStatusModuleTest.kt` | 6→3 | 0.001s | 合并 | 电量、充电状态、温度的合法/非法输入配对合并。 | `GetBatteryStatusModuleTest` 的 3 个测试 |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/InstalledAppSearchSupportTest.kt` | 5→4 | 0.012s | 合并 | activity class 与 description 匹配合并。 | `InstalledAppSearchSupportTest.rankCandidates_canMatchActivityClassNameAndDescription` |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/InvokeModuleTest.kt` | 9→3 | 0.008s | 合并 | coerce 类型断言合为两组，uri/各 mode/null step 的权限断言合为一组。 | `InvokeModuleTest` 的 coerce 与权限测试 |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/LaunchAppModuleTest.kt` | 6→5 | 0.005s | 合并 | 默认 intent 路径与缺失/非布尔 useAdb 合并。 | `LaunchAppModuleTest.default app launch keeps intent path without shell privileges` |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/LaunchShortcutModuleTest.kt` | 4 | 0.005s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/LocationRangeCheckModuleTest.kt` | 4 | 0.005s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/RecordAudioModuleTest.kt` | 10→5 | 0.005s | 合并 | 模块元数据、输入输出、选项默认值合并且保留 legacy 归一化。 | `RecordAudioModuleTest` 的元数据/IO/选项/归一化测试 |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/ScreenRotationModuleTest.kt` | 3→2 | 0.003s | 合并 | 方向回退与系统旋转映射合并，可见性测试保留。 | `ScreenRotationModuleTest` 的方向映射测试 |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/SpeechToTextModuleTest.kt` | 7→5 | 0.010s | 合并 | engine legacy/canonical 合并；sherpa 专用参数与 auto 回退合并。 | `SpeechToTextModuleTest` 的 engine 与 sherpa language 测试 |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/TakePhotoModuleTest.kt` | 11→6 | 0.004s | 合并 | 模块元数据、输入输出、相机/闪光选项合并且保留 legacy 归一化。 | `TakePhotoModuleTest` 的元数据/IO/选项/归一化测试 |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/system/WakeAndUnlockScreenModuleTest.kt` | 5 | 0.004s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/triggers/AppStartTriggerModuleTest.kt` | 3 | 0.005s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/triggers/PoseTriggerMathTest.kt` | 5 | 0.004s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/triggers/TriggerHandlerEnumNormalizationTest.kt` | 7 | 0.027s | 保留 | 迁移/导入/枚举归一化兼容 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/triggers/handlers/AlarmTriggerSchedulerTest.kt` | 13→9 | 0.011s | 合并 | API 34/36 重复 case 合并为循环；time/interval 的授权、回退、异常、成功配对合并。 | `AlarmTriggerSchedulerTest` 的授权/回退/调度计算测试 |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/triggers/handlers/GKDSubscriptionTest.kt` | 8 | 0.640s | 保留 | 存储并发/损坏备份/缓存回退 | — |
| `app/src/test/java/com/chaomixian/vflow/core/workflow/module/ui/components/UiListPickerModuleTest.kt` | 9→5 | 0.002s | 合并 | 元数据断言与 parseOptions 的换行/空行/空格近邻断言合并。 | `UiListPickerModuleTest` 的元数据/输入/parseOptions 测试 |
| `app/src/test/java/com/chaomixian/vflow/data/settings/AppSettingsSourceGateTest.kt` | 5 | 0.339s | 保留 | 架构门禁（源码扫描/边界） | — |
| `app/src/test/java/com/chaomixian/vflow/data/settings/AppSettingsTest.kt` | 11 | 0.003s | 保留 | 模块/界面行为；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/data/settings/AppearanceManagerTest.kt` | 3→1 | 0.000s | 合并 | 上下界与区间内缩放断言合并。 | `AppearanceManagerTest` 的 clamp 测试 |
| `app/src/test/java/com/chaomixian/vflow/data/settings/CoreLaunchPolicyTest.kt` | 7 | 0.001s | 保留 | 保活/开机/启动策略 | — |
| `app/src/test/java/com/chaomixian/vflow/data/settings/OemSurvivalGuideTest.kt` | 9→7 | 0.002s | 合并 | Redmi 品牌识别并入大小写/空格匹配；空身份兜底并入未知厂商测试。 | `OemSurvivalGuideTest` 的厂商识别与通用兜底测试 |
| `app/src/test/java/com/chaomixian/vflow/data/settings/OverlayUiPreferencesTest.kt` | 2 | 0.048s | 保留 | Robolectric 覆盖 `Context -> SharedPreferences` 默认值与往返；生产 API 只接受 `Context`，纯 JVM fake 需复制 Context/SharedPreferences 管道，暂无更便宜的等价覆盖。 | — |
| `app/src/test/java/com/chaomixian/vflow/data/settings/UiOwnershipGateTest.kt` | 2 | 0.003s | 保留 | 架构门禁（源码扫描/边界） | — |
| `app/src/test/java/com/chaomixian/vflow/data/storage/JsonPrefsListStoreTest.kt` | 6 | 0.141s | 保留 | 存储并发/损坏备份/缓存回退 | — |
| `app/src/test/java/com/chaomixian/vflow/data/storage/ListPrefsStorageAccessTest.kt` | 1 | 0.006s | 保留 | 架构门禁（源码扫描/边界） | — |
| `app/src/test/java/com/chaomixian/vflow/extension/ExternalModuleRegistrationPlanTest.kt` | 3 | 0.004s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/extension/RejectedModuleFormatterTest.kt` | 4 | 0.001s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/integration/feishu/FeishuModuleConfigTest.kt` | 8→5 | 0.006s | 合并 | cached token 有效/缺失、access token 独立性、过期计算上下界合并。 | `FeishuModuleConfigTest` 的 token 有效性与过期计算测试 |
| `app/src/test/java/com/chaomixian/vflow/keepalive/KeepAliveRetryPolicyTest.kt` | 5 | 0.003s | 保留 | 保活/开机/启动策略 | — |
| `app/src/test/java/com/chaomixian/vflow/services/AccessibilityServiceStatusTest.kt` | 2 | 0.002s | 保留 | 权限/安全/路径校验；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/services/AccessibilityStateHeuristicsTest.kt` | 3→2 | 0.001s | 删除部分 | `containsServiceId_remains_caseInsensitive` 与另一文件断言完全重复，删除；权限 ID 与 replaceServiceId 保留。 | `AccessibilityServiceStatusTest.containsServiceId_matchesCaseInsensitiveColonSeparatedList` / `...returnsFalseForNullBlankOrPartialValue` |
| `app/src/test/java/com/chaomixian/vflow/services/BootStartupPlanTest.kt` | 5 | 0.001s | 保留 | 保活/开机/启动策略 | — |
| `app/src/test/java/com/chaomixian/vflow/services/CoreLaunchFailureTest.kt` | 4 | 0.002s | 保留 | 保活/开机/启动策略 | — |
| `app/src/test/java/com/chaomixian/vflow/services/CoreLauncherSourceGateTest.kt` | 2 | 0.002s | 保留 | 架构门禁（源码扫描/边界） | — |
| `app/src/test/java/com/chaomixian/vflow/services/CoreLogFilesTest.kt` | 4 | 0.005s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/services/ExecutionUIServiceTest.kt` | 2 | 0.004s | 保留 | 执行状态机/取消/资源清理；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/services/ExecutionUIServiceVisibilityTest.kt` | 2 | 0.039s | 保留 | 执行状态机/取消/资源清理 | — |
| `app/src/test/java/com/chaomixian/vflow/services/MainThreadUiDispatcherTest.kt` | 3 | 0.002s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/services/RootAvailabilityProbeTest.kt` | 10→4 | 0.002s | 合并 | 缓存 TTL、失败日志抑制、错误分类、结果摘要近邻断言合并。 | `RootAvailabilityProbeTest` 的缓存/分类/摘要测试 |
| `app/src/test/java/com/chaomixian/vflow/services/ShellArgumentTest.kt` | 2 | 0.000s | 保留 | 权限/安全/路径校验；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `app/src/test/java/com/chaomixian/vflow/services/ShellProcessResultExtensionsTest.kt` | 5 | 0.177s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/services/UiLaunchCoordinatorTest.kt` | 5 | 0.036s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/services/core/CoreTransportSelectorTest.kt` | 5 | 0.166s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/speech/voice/VoiceTemplateMatcherTest.kt` | 2 | 0.003s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/ui/chat/ChatAgentToolingTest.kt` | 29 | 0.021s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/ui/chat/ChatBenchmarkTest.kt` | 7 | 0.053s | 保留（改写） | 删除易碎的固定 `3 scenes / 18 cases` 常量断言，保留非空、base case、禁止项、tab/save 元数据不变量；评测器行为测试全部保留。 | — |
| `app/src/test/java/com/chaomixian/vflow/ui/chat/ChatEndpointResolverTest.kt` | 5 | 0.008s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/ui/chat/ChatLogPrivacyTest.kt` | 10 | 5.766s | 保留 | 权限/安全/路径校验 | — |
| `app/src/test/java/com/chaomixian/vflow/ui/settings/KeepAliveStatusTextTest.kt` | 3 | 0.018s | 保留 | 保活/开机/启动策略 | — |
| `app/src/test/java/com/chaomixian/vflow/ui/shortcut_picker/ShortcutPickerSupportTest.kt` | 2 | 0.002s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/ui/webview/WebViewUiLogicTest.kt` | 5 | 0.001s | 保留 | 协议/编解码/解析 | — |
| `app/src/test/java/com/chaomixian/vflow/ui/workflow_editor/ActionEditorUiModelBuilderTest.kt` | 5 | 0.008s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/ui/workflow_editor/MissingModuleNoticeTest.kt` | 4 | 0.002s | 保留 | 模块/界面行为 | — |
| `app/src/test/java/com/chaomixian/vflow/ui/workflow_editor/ParameterTreeEditorTest.kt` | 10→6 | 0.004s | 合并 | parse top/nested、set top/map、set list 有效/无效、clear map/list 合并。 | `ParameterTreeEditorTest` 的 parse/set/clear 测试 |
| `app/src/test/java/com/chaomixian/vflow/ui/workflow_editor/WorkflowAiGeneratorTest.kt` | 1 | 0.001s | 保留 | 模块/界面行为；考虑删除但保留（断言仍对应独立行为/适配器） | — |
| `core/src/test/java/com/chaomixian/vflow/server/CoreKeepAliveCommandTest.kt` | 2 | 0.086s | 保留 | 保活/开机/启动策略 | — |
| `core/src/test/java/com/chaomixian/vflow/server/CoreTransportBindingTest.kt` | 2 | 0.730s | 保留 | 协议/编解码/解析 | — |
| `core/src/test/java/com/chaomixian/vflow/server/MasterTransportResolutionTest.kt` | 6 | 0.015s | 保留 | 协议/编解码/解析 | — |
| `shell/src/test/java/com/chaomixian/vflow/shell/ShellProcessRunnerTest.kt` | 11 | 1.175s | 保留 | 协议/编解码/解析 | — |

## 删除/合并明细

| 文件 | 改动 | 替代覆盖 |
|---|---|---|
| `ExampleUnitTest` | 删除整个文件（1 个测试） | 无业务行为，不需要替代 |
| `AccessibilityStateHeuristicsTest` | 删除 `containsServiceId_remains_caseInsensitive` | `AccessibilityServiceStatusTest` 的正向/空值/部分匹配断言完全一致 |
| `ConditionEvaluatorTest` | 67→29：按操作符分组，合并同文件近邻断言 | 合并后的 29 个测试保留原全部断言 |
| `VObjectPropertyTest` | 34→18：别名、同义属性、trim/removeSpaces、VFile、VNumber length 合并 | 合并后的 18 个测试保留原全部断言 |
| `DeviceMediaSupportTest` | 21→11：路径成功/失败、扫描、相机、失败文案合并 | 合并后的 11 个测试 |
| `InvokeModuleTest` | 9→3：coerce 类型与权限断言合并 | 合并后的 3 个测试 |
| `RootAvailabilityProbeTest` | 10→4：缓存/日志抑制/分类/摘要合并 | 合并后的 4 个测试 |
| `ParameterTreeEditorTest` | 10→6：parse/set/clear 近邻断言合并 | 合并后的 6 个测试 |
| `AlarmTriggerSchedulerTest` | 13→9：API 34/36 重复 case 与授权/回退配对合并 | 合并后的 9 个测试 |
| `RecordAudioModuleTest` / `TakePhotoModuleTest` / `UiListPickerModuleTest` | 10→5、11→6、9→5：模块元数据/IO/选项合并 | 各文件保留的元数据、IO、选项与归一化测试 |
| `DoNotDisturbModuleTest` / `GetBatteryStatusModuleTest` / `ScreenRotationModuleTest` | 9→5、6→3、3→2：双向/有效无效/映射断言合并 | 各文件保留的映射与输入测试 |
| `SpeechToTextModuleTest` / `LaunchAppModuleTest` / `DelayModuleTest` | 7→5、6→5、4→3：成对输入/执行断言合并 | 各文件保留的 engine、intent、random offset 测试 |
| `FeishuModuleConfigTest` / `OemSurvivalGuideTest` | 8→5、9→7：token/品牌识别近邻断言合并 | 各文件保留的 token 与厂商识别测试 |
| `AppearanceManagerTest` / `ShellCommandModuleOutputTest` / `TextProcessingModuleTest` / `InstalledAppSearchSupportTest` / `AgentModuleTest` | 3→1、2→1、4→3、5→4、3→2 | 各文件合并后的测试 |

独立删除项只有两处，其余减少均来自同文件合并（断言全部保留）：

- `ExampleUnitTest.kt::addition_isCorrect`：测语言本身（B），无业务行为，不需要替代。
- `AccessibilityStateHeuristicsTest.kt::containsServiceId_remains_caseInsensitive`：与 `AccessibilityServiceStatusTest.kt::containsServiceId_matchesCaseInsensitiveColonSeparatedList` 及 `...returnsFalseForNullBlankOrPartialValue` 同输入同输出（A/D）。

未删除任何 `*GateTest`、`*Migration*`、`*Concurrency*`、`*KeepAlive*`、`*Boot*`、`*Execution*`、`*Transport*` 类中的测试；上述类别中唯一被触碰的是与本文件外断言完全重复的 `AccessibilityStateHeuristicsTest`（非受保护类）。

## 保留的不可删测试清单

- 架构门禁：`ExecutionApiOwnershipTest`、`PackageDirectoryConsistencyTest`、`CoreUiDependencyGateTest`、`ModuleIdUniquenessTest`、`WorkflowStorageAccessTest`、`ListPrefsStorageAccessTest`、`AppSettingsSourceGateTest`、`UiOwnershipGateTest`、`CoreLauncherSourceGateTest`、`CoreTransportSelectorTest`。
- 保活/开机/重试：`KeepAliveStatusTest`、`KeepAliveRetryPolicyTest`、`BootStartupPlanTest`、`CoreKeepAliveCommandTest`、`CoreLaunchFailureTest`、`CoreLaunchPolicyTest`、`KeepAliveStatusTextTest`。
- 执行状态机/取消：`WorkflowExecutorTest`、`ExecutionManagerTest`、`ExecutionLoggerTest`、`ExecutionLogFilesTest`、`ExecutionContextTypedHelpersTest`、`WorkflowLogTimestampTest`、`ExecutionUIServiceTest`、`ExecutionUIServiceVisibilityTest`、`AudioPlaybackTest`、`VirtualDisplayManagerTest`、`FindImageModuleTest`。
- 存储并发/损坏备份：`GlobalVariableStoreTest`、`TileManagerTest`、`WorkflowRepositoryTest`、`JsonPrefsListStoreTest`、`RecentModulesManagerTest`、`FolderManagerTest`、`GKDSubscriptionTest`。
- 迁移/导入兼容：`LegacyEnumNormalizationTest`、`WorkflowEnumMigrationTest`、`WorkflowNormalizerTest`、`WorkflowJsonImportParserTest`、`WorkflowImportCommitTest`、`WorkflowImportInputTest`、`ModuleOutputEnumNormalizationTest`、`TriggerHandlerEnumNormalizationTest`、`AppSettingsTest`。
- Core 传输/协议：`CoreTransportBindingTest`、`MasterTransportResolutionTest`、`ShellProcessRunnerTest`、`RequestBodyTest`、`ImportExportHandlerTest`、`VObjectGsonAdapterTest`、全部 `WebView*Test`、`HtmlXPathEngineTest`、`ParseXmlModuleTest`。
- 权限/安全：`RateLimiterTest`、`ChatLogPrivacyTest`、`RootAvailabilityProbeTest`、`AccessibilityServiceStatusTest`、`ShellArgumentTest`、`WebViewUrlPolicyTest`、`WebViewInputValidatorTest`。

## 考虑删除但保留

- `VObjectGsonAdapterTest`：测试自定义 `VObjectGsonAdapter` 的包装类型往返，不是 Gson 解析 data class 本身。
- `ModuleManifestTest`、`WorkflowManagerJsonNormalizationTest`、`FeishuMediaUploadModuleTest`、`GetCurrentTimeModuleTest`、`HttpRequestModuleTest`、`NamedVariableReferenceRewriterTest`、`WorkflowAiGeneratorTest`：单测数量少，但各自对应独立解析/生成路径，删除后无同断言替代。
- `ShellArgumentTest`、`AppSettingsTest`、`AccessibilityServiceStatusTest`、`ExecutionUIServiceTest`：属于权限/偏好/执行边界，保留以防回归。

## 验证记录

- 基线：`TZ=UTC TMPDIR=/tmp/vflow-230-baseline ./gradlew :app:testDebugUnitTest :core:test :shell:test` → BUILD SUCCESSFUL（4m42s 冷启动）。
- 瘦身后：`TZ=UTC TMPDIR=/tmp/vflow-230-after ./gradlew :app:testDebugUnitTest :core:test :shell:test` → BUILD SUCCESSFUL（23s，热缓存）。
- XML 汇总：905 → 781 tests；139 → 138 classes；22.05s → 20.61s；failures/errors/skipped 均为 0。
- `TZ=UTC TMPDIR=/tmp/vflow-230-after ./gradlew :app:assembleDebug` → BUILD SUCCESSFUL。
