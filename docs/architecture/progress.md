# 架构治理进度

跟踪 Issue：[#171](https://github.com/Chaomixian/vFlow/issues/171)。

基线：审计提交 [`43cc2990`](https://github.com/Chaomixian/vFlow/commit/43cc2990175f935a63e08cbb709d05d4bbd5210a)；首批验证基准 [`a35bbe3a`](https://github.com/Chaomixian/vFlow/commit/a35bbe3a2c907a5093ed689443459591830bb282)。

## 批次表

| 批次 | Issue | PR | commit | 验证证据 | 状态 |
|------|-------|----|--------|----------|------|
| 1. WorkflowRepository 第一阶段 | [#170](https://github.com/Chaomixian/vFlow/issues/170) | [#172](https://github.com/Chaomixian/vFlow/pull/172) | [`a35bbe3a`](https://github.com/Chaomixian/vFlow/commit/a35bbe3a2c907a5093ed689443459591830bb282) | CI 通过；`:app:testDebugUnitTest` 743 项、0 失败；新增 7 项测试；`WorkflowStorageAccessTest` 静态门禁；vflow36 AVD 复制/冷启动持久化冒烟通过 | 已合并 |
| 2. 架构治理文档底座 | [#173](https://github.com/Chaomixian/vFlow/issues/173) | [#175](https://github.com/Chaomixian/vFlow/pull/175) | [`14598249`](https://github.com/Chaomixian/vFlow/commit/145982496013a8933ad2320efa943818a91a278a) | CI 通过；`git diff --check` 干净；文档 Issue/PR/commit 链接与源码事实核对 | 已合并 |
| 3. vFlowPrefs 关键设置读取权威（AppSettings） | [#174](https://github.com/Chaomixian/vFlow/issues/174) | [#176](https://github.com/Chaomixian/vFlow/pull/176) | [`c1d2cb15`](https://github.com/Chaomixian/vFlow/commit/c1d2cb15d68943e429ac082dad7751a04ffd4813) | CI 通过；`:app:testDebugUnitTest` 753 项、0 失败（仓库外副本）；新增 7 项 `AppSettingsTest` 与 3 项静态门禁；vflow36 安装后 Core 设置页与冷启动冒烟通过，无 FATAL | 已合并 |
| 4. ModuleCatalog + Trigger manifest | 待建，跟踪 [#171](https://github.com/Chaomixian/vFlow/issues/171) | - | - | 4a 已完成；合并双注册表、全量 ID 常量化与外部模块冲突策略待决策 | planned |
| 4a. 模块/触发器 ID 常量与重复检测（第一批） | [#177](https://github.com/Chaomixian/vFlow/issues/177) | [#178](https://github.com/Chaomixian/vFlow/pull/178) | [`8a2c2d57`](https://github.com/Chaomixian/vFlow/commit/8a2c2d57cc9f7c276127ffd835bf34d415c19604) | CI 通过；`./gradlew :app:testDebugUnitTest` 757 项、0 失败（仓库外副本）；新增 4 项测试与源码级 ID 唯一性/常量字面量门禁；vflow36 冷启动后 Local Modules 显示 Built-in Modules (190)，无 FATAL；`git diff --check` 干净 | 已合并 |
| 4b. ExecutionLogger 进程级幂等与顺序消费 | [#179](https://github.com/Chaomixian/vFlow/issues/179) | [#180](https://github.com/Chaomixian/vFlow/pull/180) | [`a17d6770`](https://github.com/Chaomixian/vFlow/commit/a17d67701c1f7f10328807091db349e35ff77e16) | CI 通过；`./gradlew :app:testDebugUnitTest` 761 项、0 失败（仓库外副本）；新增 4 项测试覆盖重复初始化、stop/重启、顺序消费与不去重；vflow36 连续执行 Hello vFlow 两次，日志恰好 2 条且无重复，无 FATAL；`git diff --check` 干净 | 已合并 |
| 4c. 共享 ShellProcessRunner | [#181](https://github.com/Chaomixian/vFlow/issues/181) | [#182](https://github.com/Chaomixian/vFlow/pull/182) | [`976d053b`](https://github.com/Chaomixian/vFlow/commit/976d053b6230e7cdcf56c8b7eccd873a45e6f41d) | CI 通过；`./gradlew :shell:test` 11 项、0 失败；`./gradlew :app:testDebugUnitTest` 755 项、0 失败；跨模块合计 766 项；`:app:assembleDebug` 通过；`vFlowCore.dex` 含 `com/chaomixian/vflow/shell/ShellProcessRunner`；vflow36 启动正常、Local Modules 190、Hello vFlow 执行成功且日志 +1，无 FATAL；`git diff --check` 干净 | 已合并 |
| 4d. 外观/Overlay 偏好迁出 UI 层 | [#183](https://github.com/Chaomixian/vFlow/issues/183) | [#184](https://github.com/Chaomixian/vFlow/pull/184) | [`f1cbcb21`](https://github.com/Chaomixian/vFlow/commit/f1cbcb2109e5552b8643ffd9ca47e6a5ab837af4) | CI 通过；`./gradlew :app:testDebugUnitTest` 762 项、0 失败（仓库外副本）；新增 7 项测试（UI 归属门禁 2、`clampAppScale` 边界 3、Overlay 默认值/写入读取 2）；`:app:assembleDebug` 通过；vflow36 设置页 Appearance/Scale 与锁屏选项正常，Hello vFlow 执行成功（日志 +1），无 FATAL；`git diff --check` 干净 | 已合并 |
| 4e. Folder/Tile 列表存储统一 | [#186](https://github.com/Chaomixian/vFlow/issues/186) | [#190](https://github.com/Chaomixian/vFlow/pull/190) | [`45bdfe53`](https://github.com/Chaomixian/vFlow/commit/45bdfe53738fd43ebe02cd576cf2ef69473bdb82) | 新增 `JsonPrefsListStore` 与 17 项测试；仓库外副本 `:app:testDebugUnitTest` 779 项、0 失败；`:app:assembleDebug` 通过；vflow36 新建文件夹并放入工作流后冷启动仍在，磁贴索引 1 映射重启后仍在，crash buffer 无 FATAL；`git diff --check` 干净 | 已合并 |
| 4f. vFlowPrefs 开关类设置集中到 AppSettings | [#189](https://github.com/Chaomixian/vFlow/issues/189) | [#200](https://github.com/Chaomixian/vFlow/pull/200) | [`41c8a1cc`](https://github.com/Chaomixian/vFlow/commit/41c8a1ccb8e6b4084c82aac6b570aee42fe7649b) | 5 个布尔键迁移到 `AppSettings`，默认值均为 `false`，新增 5 项单测/逐键源码门禁与 services 依赖门禁；仓库外副本 `:app:testDebugUnitTest` 799 项、0 失败；`:app:assembleDebug` 通过；vflow36 切换强制保活/核心自动启动/无障碍伪装后 force-stop 冷启动仍保持，TriggerService 运行，crash buffer 无 FATAL；无障碍守护开关因模拟器内 App 执行 `su` 返回 `error=13` 而禁用，已记录卡点 | 已合并 |
| 4g. RecentModulesManager 列表存储统一 | [#203](https://github.com/Chaomixian/vFlow/issues/203) | [#206](https://github.com/Chaomixian/vFlow/pull/206) | [`c5d41dbc`](https://github.com/Chaomixian/vFlow/commit/c5d41dbc6191afa0992333db48d544f5c29ca459) | CI 通过；迁移到 `JsonPrefsListStore`，删除 `Gson`/`TypeToken`/手写 try-catch 与重复写回；新增 6 项测试；`:app:testDebugUnitTest` 805 项、0 失败；`:app:assembleDebug` 通过；`emulator-5556` 安装 APK 后离线，动作选择器冷启动冒烟未完成；`git diff --check` 干净 | 进行中 |
| 5. CoreManager 生命周期收敛 | 待建，跟踪 [#171](https://github.com/Chaomixian/vFlow/issues/171) | - | - | 待定 | planned |
| 6. App-Core Protocol | 待建，跟踪 [#171](https://github.com/Chaomixian/vFlow/issues/171) | - | - | 待定 | planned |
| 7. ExecutionSession | 待建，跟踪 [#171](https://github.com/Chaomixian/vFlow/issues/171) | - | - | 待定 | planned |
| 7a. ExecutionSession 阶段 A：ExecutionManager 投影 ExecutionInstance | [#194](https://github.com/Chaomixian/vFlow/issues/194) | [#197](https://github.com/Chaomixian/vFlow/pull/197) | [`59b90c88`](https://github.com/Chaomixian/vFlow/commit/59b90c88068e30b44de3927cad7e7dd93b0d9673) | `:app:testDebugUnitTest` 788 项、0 失败；新增 9 项 `ExecutionManagerTest` 覆盖启动/终态映射/真实取消/先完成/取消超时/`async=false`/close 生命周期；`:app:assembleDebug` 通过；vflow36 API 执行 `running→completed`，临时 5 秒工作流转 `cancelled` 且执行日志 `EXECUTION_CANCELLED`，crash buffer 空；`git diff --check` 干净；阶段 B/C 待实施 | 已合并 |
| 7b. ExecutionSession 阶段 B：真实日志、错误摘要与 `currentStep` | [#199](https://github.com/Chaomixian/vFlow/issues/199) | [#205](https://github.com/Chaomixian/vFlow/pull/205) | - | 终态日志引用按行投影并支持 `limit`/`offset`，失败摘要来自真实 `ExecutionResult.Failure`；`outputs`/`variables` 仍为空对象（阶段 B 不提供）；`./gradlew :app:testDebugUnitTest` 804 项、0 失败（新增 5 项日志/错误/越界测试）；`:app:assembleDebug` 通过；vflow36 成功路径日志 8 行、失败路径 `status=failed` 且 `error.message` 非空、日志 6 行，crash buffer 无 FATAL；失败终态在关闭现有错误浮窗后发布，作为已知缺口记录 | 进行中 |
| 8. ADR-0002/0003/0004 架构决策 | [#191](https://github.com/Chaomixian/vFlow/issues/191) | [#192](https://github.com/Chaomixian/vFlow/pull/192) | [`e3894089`](https://github.com/Chaomixian/vFlow/commit/e3894089771ebee2ce56b472b17c0027a648abca) | 仅文档变更：三份 ADR 行号对照 `origin/master` 自查、`git diff --check`、链接解析、秘密扫描 | 已合并 |
| 8a. ADR-0003 阶段 1：Core Master 仅绑定 loopback TCP | [#193](https://github.com/Chaomixian/vFlow/issues/193) | [#195](https://github.com/Chaomixian/vFlow/pull/195) | [`efda205c`](https://github.com/Chaomixian/vFlow/commit/efda205ce36ab4930efd612b262b38949c319ebb) | `:core:test` 2 项、0 失败；`:app:testDebugUnitTest` 779 项、0 失败；`:app:assembleDebug` 通过；vflow36 以 root 启动 Core，`ss -ltnp` 为 `[::ffff:127.0.0.1]:19999`，`/proc/net/tcp6` 仅 `0000000000000000FFFF00000100007F:4E1F` 且无 `00000000:4E1F` wildcard（Android 36 libcore 将 IPv4 loopback 表示为 `::ffff:127.0.0.1`），从 `10.0.2.15:19999` 连接被拒；Hello vFlow 与 `id` 执行成功，crash buffer 空；阶段 2/3 待实施 | 已合并 |
| 8b. 外部模块 ID 冲突阶段 1 | [#196](https://github.com/Chaomixian/vFlow/issues/196) | [#198](https://github.com/Chaomixian/vFlow/pull/198) | [`d7090125`](https://github.com/Chaomixian/vFlow/commit/d7090125c3d9b74fffe6f057a30c856676633437) | `:app:testDebugUnitTest` 794 项、0 失败；新增 6 项测试覆盖注册结果、运行期拒绝、内建 fail-fast 与 provider 先到先得；`:app:assembleDebug` 通过；vflow36 安装 debug APK 后 Local Modules 显示 Built-in Modules (190)，动作选择器打开无崩溃，crash buffer 空；未做双 APK/冲突安装验证，阶段 2 UI 呈现待实施 | 已合并 |
| 8c. ADR-0003 阶段 2：Unix 默认、双监听与统一选择器 | [#193](https://github.com/Chaomixian/vFlow/issues/193) | [#212](https://github.com/Chaomixian/vFlow/pull/212) | - | `MasterTransport.BOTH` 为无参数默认，BOTH 只启动一次 Worker 并同时监听 Unix 抽象 socket 与 loopback TCP；新增纯函数解析与 6 项 `:core:test`；新增 `CoreTransportSelector`（Unix→TCP，显式 false→仅 TCP），普通请求/Ping/事件流统一走选择器，`CoreLauncher` 默认 `--ipc-transport both`；`:core:test` 8 项、App 816 项、0 失败，`:app:assembleDebug` 通过；vflow36 `emulator-5556` root 模式证明抽象 socket、19999 仅 loopback、UNIX 连接与 `Hello vFlow`，TCP-only 重启后回退连接与执行成功，crash buffer 空；阶段 3 待实施 | 进行中 |
| 9. 源文件目录与 package 一致性门禁 | [#187](https://github.com/Chaomixian/vFlow/issues/187) | [#204](https://github.com/Chaomixian/vFlow/pull/204) | - | 2 个纯 rename（`ModuleRegistry`、`OverlayUIActivity`）；新增 `PackageDirectoryConsistencyTest` 扫描 `app/src/{main,test}/java` 752 个 `.kt`；临时不匹配探针确认门禁失败后已删除；仓库外副本 `:app:testDebugUnitTest` 800 项、0 失败；`:app:assembleDebug` 通过；vflow36 AVD（emulator-5556）冷启动 → 工作流列表 → `Hello vFlow` → Add Action 选择器正常，crash buffer 无 FATAL；`git diff --check` 干净 | 进行中 |

### 证据口径

按批次列出可复核测试与设备证据；同一事实以 PR 正文、`origin/master` 提交和仓库测试为准。

- 批次 1（#170/PR [#172](https://github.com/Chaomixian/vFlow/pull/172)）：743 项单测、0 失败，新增 read-your-writes、并发 save/delete/import、损坏数据保留、codec 一致性和直接 prefs 访问测试；`WorkflowStorageAccessTest` 静态门禁；CI 通过。
- 批次 2（#173/PR [#175](https://github.com/Chaomixian/vFlow/pull/175)）：`git diff --check` 干净；文档 Issue/PR/commit 链接与源码事实核对；CI 通过。
- 批次 3（#174/PR [#176](https://github.com/Chaomixian/vFlow/pull/176)）：753 项单测、0 失败；新增 7 项 `AppSettingsTest` 与 3 项静态门禁；CI 通过；vflow36 安装 debug APK 后 Core 设置页与冷启动冒烟通过，无 FATAL。
- 批次 4a（#177/PR [#178](https://github.com/Chaomixian/vFlow/pull/178)）：757 项单测、0 失败；新增 4 项测试覆盖源码级 ID 唯一性、常量字面量门禁与重复检测；CI 通过；vflow36 冷启动后 Local Modules 显示 Built-in Modules (190)，无 FATAL。
- 批次 4b（#179/PR [#180](https://github.com/Chaomixian/vFlow/pull/180)）：761 项单测、0 失败；新增 4 项测试覆盖重复初始化、stop/重启、顺序消费与不去重；CI 通过；vflow36 连续执行 Hello vFlow 两次，`vFlowLogPrefs` 恰好 2 条 `Execution completed`，无重复，无 FATAL。
- 批次 4c（#181/PR [#182](https://github.com/Chaomixian/vFlow/pull/182)）：`:shell:test` 11 项、0 失败；`:app:testDebugUnitTest` 755 项、0 失败；跨模块合计 766 项；`:app:assembleDebug` 通过；`vFlowCore.dex` 含 `com/chaomixian/vflow/shell/ShellProcessRunner`；CI 通过；vflow36 启动正常、Local Modules 190、Hello vFlow 执行成功且日志 +1，无 FATAL。
- 批次 4d（#183/PR [#184](https://github.com/Chaomixian/vFlow/pull/184)）：762 项单测、0 失败；新增 7 项测试（UI 归属门禁 2、`clampAppScale` 边界 3、Overlay 默认值/写入读取 2）；`:app:assembleDebug` 通过；CI 通过；vflow36 设置页 Appearance/Scale 与锁屏选项正常，Hello vFlow 执行成功（日志 +1），无 FATAL。
- 批次 4e（#186/PR [#190](https://github.com/Chaomixian/vFlow/pull/190)）：779 项单测、0 失败（仓库外副本，基线 762 + 新增 17）；新增 `JsonPrefsListStoreTest` 6 项、`FolderManagerTest` 5 项、`TileManagerTest` 5 项、静态门禁 1 项；`:app:assembleDebug` 通过；vflow36 新建 `SmokeFolder186` 并移入 `Hello vFlow (副本)` 后 `force-stop` 冷启动，文件夹仍显示 1 个工作流；磁贴索引 1 映射重启后仍显示 `Hello vFlow (副本)`；`adb logcat -b crash -d` 为空；`git diff --check` 干净。
- 批次 4f（#189/PR [#200](https://github.com/Chaomixian/vFlow/pull/200)）：799 项单测、0 失败（基线 794 + 新增 5 项）；新增 5 项测试覆盖默认值、读写往返、旧键名兼容、逐键源码门禁与 services 依赖门禁；`:app:assembleDebug` 通过；vflow36 切换强制保活/核心自动启动/无障碍伪装后 `force-stop` 冷启动，`vFlowPrefs.xml` 中 3 个键仍为 `true`，TriggerService 运行，crash buffer 无 FATAL；无障碍守护开关因模拟器内 App 执行 `su` 返回 `error=13` 而禁用，无法通过 UI 切换（该键缺失，符合默认 `false`），由单测覆盖。
- 批次 7a（#194/PR [#197](https://github.com/Chaomixian/vFlow/pull/197)）：788 项单测、0 失败（基线 779 + 新增 9 项 `ExecutionManagerTest`）；`:app:assembleDebug` 通过；`ExecutionManager.close()` 按 scope 所有权释放，`ApiService` 在重启与停止路径关闭旧实例；vflow36 安装 `app-x86_64-debug.apk` 后 API 8080 监听正常，设备 token 认证执行 `Hello vFlow` 返回 `running`、`execution_id` 为 `<workflowId>_<uuid>`，轮询至 `completed`；临时 5 秒 Delay 工作流停止后返回并投影为 `cancelled`，执行日志为 `EXECUTION_CANCELLED` / `Execution stopped`，临时工作流已删除；`adb logcat -b crash -d` 为空；`git diff --check` 干净。
- 批次 7b（#199/PR [#205](https://github.com/Chaomixian/vFlow/pull/205)）：`./gradlew :app:testDebugUnitTest --no-daemon --console=plain -q` 804 项、0 失败（master 基线 799 + 新增 5 项）；新增日志投影测试覆盖临时日志文件→终态投影→`getExecutionLogs`、`limit`/`offset`、无法判定级别/步骤时不过滤、缺失与非法引用返回空 `total=0`，并覆盖 `Failure(errorMessage)`→`ExecutionDetail.error.message` 与 `currentStep` 越界；`:app:assembleDebug` 通过；vflow36 成功路径 `Hello vFlow` 返回 `completed`、`currentStep` 为最后一步、`/logs` 8 行真实执行记录，失败路径（临时 `math_expression` 工作流表达式 `1+`）返回 `failed`、`error.message` 为真实求值错误、`/logs` 6 行，临时工作流已删除，`adb logcat -b crash -d` 为空；`outputs`/`variables` 仍为空对象，阶段 B 不提供；已知缺口：失败终态需先关闭现有错误浮窗才会发布。
- 批次 8a（#193/PR [#195](https://github.com/Chaomixian/vFlow/pull/195)）：`./gradlew :core:test --no-daemon --console=plain` 2 项、0 失败；新增 `CoreTransportBindingTest`，覆盖 Master 绑定常量 `127.0.0.1` 与 `core/src/main`、`app/src/main` 生产 Kotlin 源码的 `0.0.0.0` 字面量门禁；`./gradlew :app:testDebugUnitTest --no-daemon --console=plain -q` 779 项、0 失败；`./gradlew :app:assembleDebug --no-daemon --console=plain -q` 通过；vflow36 端口与功能证据见下。
- 批次 8b（#196/PR [#198](https://github.com/Chaomixian/vFlow/pull/198)）：`./gradlew :app:testDebugUnitTest --no-daemon --console=plain -q` 794 项、0 失败；新增 `ModuleRegistryTest` 3 项（新 ID 成功、运行期重复保留原实例、初始化期重复抛异常）与 `ExternalModuleRegistrationPlanTest` 3 项（跨 provider 同 ID 先到先得、同包名按类名排序、内建冲突不产生注册项）；`./gradlew :app:assembleDebug --no-daemon --console=plain -q` 通过；vflow36 冷启动后 Local Modules 显示 Built-in Modules (190)，动作选择器可打开，`adb logcat -b crash -d` 为空；未做双 APK/冲突安装验证。
- 批次 9（#187）：`ModuleRegistry.kt` 从 `core/workflow/module/` 迁到 `core/module/`，`OverlayUIActivity.kt` 从 `services/` 迁到 `ui/common/`，均为纯 rename，package 与 import 未改，`rg -n "core\.workflow\.module\.ModuleRegistry|services\.OverlayUIActivity" app core` 无命中；新增 `PackageDirectoryConsistencyTest`，扫描 `app/src/{main,test}/java` 下 752 个 `.kt` 并要求首个 `package` 与目录一致；临时创建 `app/src/main/java/com/chaomixian/vflow/tmp/TmpPackageProbe.kt`（声明 `com.chaomixian.vflow.tmp.wrong`）时测试失败，失败信息为 `expected package 'com.chaomixian.vflow.tmp', actual 'com.chaomixian.vflow.tmp.wrong'`，删除探针后恢复通过；仓库外副本 `./gradlew :app:testDebugUnitTest --no-daemon --console=plain -q` 800 项、0 失败，`./gradlew :app:assembleDebug --no-daemon --console=plain -q` 通过；`git diff --check` 干净。
- 设备冒烟记录（2026-12-22，vflow36 AVD，API 36，x86_64；批次 1–8b 使用 emulator-5554，批次 9 使用 emulator-5556）：
  - 批次 1：安装由 PR #172 head `021518aa` 构建的 debug APK；完成 onboarding 后 Home 显示 Total Workflows = 1（Hello vFlow）；Workflows 页对 Hello vFlow 执行 Duplicate，列表出现 Hello vFlow (副本)，计数 2；`adb shell am force-stop` 后 monkey 冷启动，两条工作流均持久化；logcat crash buffer 无 FATAL / AndroidRuntime 崩溃。
  - 批次 4a：冷启动后 Local Modules 显示 Built-in Modules (190)，无 FATAL。
  - 批次 4b：连续执行 Hello vFlow 两次，`vFlowLogPrefs` 恰好 2 条 `Execution completed`，无重复，无 FATAL。
  - 批次 4c：启动正常、Local Modules 190、Hello vFlow 执行成功且日志 +1，无 FATAL。
  - 批次 4d：设置页 Appearance/Scale 与锁屏选项正常，Hello vFlow 执行成功（日志 +1），无 FATAL。
  - 批次 4e：新建 `SmokeFolder186`，将 `Hello vFlow (副本)` 移入后 `am force-stop` 并冷启动，文件夹仍显示 1 个工作流；通过 “Add to Control Center” 绑定磁贴索引 1，再次冷启动后 Tile 2 仍显示 `Hello vFlow (副本)`；crash buffer 无 FATAL。
  - 批次 4f：设置页与 Core 设置页切换「强制保活」「核心自动启动」「无障碍伪装」后 `am force-stop` 冷启动，`vFlowPrefs.xml` 中 3 个键仍为 `true`，重新进入页面开关仍为开启；TriggerService 正常运行，crash buffer 无 FATAL；「无障碍守护」因模拟器内 App 执行 `/system/xbin/su` 返回 `error=13` 而禁用，无法通过 UI 切换。
  - 批次 8a：安装 `app-x86_64-debug.apk`；因镜像的 toybox `su` 不支持 `-c`，UI Root 启动卡片不可用，改用 ADB（adbd root）以 UID 0 启动 Core。`ss -ltnp` 显示 `LISTEN 0 50 [::ffff:127.0.0.1]:19999`；`/proc/net/tcp` 无 19999 条目，`/proc/net/tcp6` 监听行为 `0000000000000000FFFF00000100007F:4E1F`（Android 36 libcore 将 IPv4 loopback 表示为 `::ffff:127.0.0.1`），无 `00000000:4E1F` wildcard；从 `eth0` 地址 `10.0.2.15:19999` 连接返回 `Connection refused`，loopback 连接成功。App 执行 Hello vFlow 两次均显示 `Execution completed`；Core `system/exec` 以 root 执行 `id` 返回 `uid=0(root)`；`adb logcat -b crash -d` 为空。
  - 批次 8b：安装 `app-x86_64-debug.apk`，冷启动进入 Repository → Local Modules，显示 Built-in Modules (190)；打开 Hello vFlow (副本) 后点击 Add Action，动作选择器正常弹出；`adb logcat -b crash -d` 为空。未安装外部 provider APK，未验证双 APK 同 ID 冲突与冲突诊断 UI。
  - 批次 7b：安装 `app-x86_64-debug.apk` 后打开 API 设置页，8080 监听正常；经 `adb forward tcp:18080 tcp:8080` 使用设备 token 执行 `Hello vFlow`，轮询至 `completed`，`currentStep` 为最后一步的 `显示Toast`，`/executions/{id}/logs` 返回 8 行真实执行记录（开始、步骤、进度、清理），`outputs`/`variables` 为 `{}`；临时创建 `math_expression` 表达式 `1+` 的失败工作流后执行，关闭错误浮窗后状态为 `failed`、`error.message` 为 `Invalid expression at position -1 in 1+`、`step_index=0`，日志 6 行且含 ERROR 级别记录，`limit=2&offset=1` 分页正确；临时工作流已删除；`adb logcat -b crash -d` 为空。以上为 vflow36 模拟器证据，不是 OEM 真机。
  - 批次 9：使用独立 vflow36 AVD（emulator-5556，API 36，x86_64）安装 `app-x86_64-debug.apk`；`am force-stop` 后冷启动，Home 显示 3 个工作流；进入 Workflows 列表并打开 `Hello vFlow`，点击 Add Action 后动作选择器显示 Featured Modules（Quick View、Screen Operation、Create Variable、Delay 等），证明 `ModuleRegistry` 目录迁移无影响；`adb logcat -b crash -d` 为空。首次冷启动曾出现一次 System UI ANR 对话框（非 vFlow 进程），选择 Wait 后正常。
  - 说明：以上为 vflow36 模拟器证据，不是 OEM 真机；批次 1 的 PR #172 正文「未做设备实测」指合并前未记录，本记录为合并后补做。

## 状态定义

| 状态 | 含义 |
|------|------|
| 已合并 | 代码、测试和防回归约束均已进入 `master` |
| 进行中 | 已开工，尚未合并 |
| planned | 已登记候选，尚未建立子 Issue 或排期 |
| 待决策 | 需要维护者先确认产品或兼容性取舍 |

## 待产品决策

以下事项来自 Issue [#171](https://github.com/Chaomixian/vFlow/issues/171)；已决策项保留记录并标注 ADR，未标注的条目在确认前不进入破坏性迁移：

1. Core TCP 绑定与认证：已决策（2026-12-22）为 TCP 仅 loopback、Unix 默认本地通道，移除无认证 LAN 暴露；见 [#191](https://github.com/Chaomixian/vFlow/issues/191) 与 [ADR-0003](ADR-0003-core-transport.md)。
2. Execution API 是否改为异步 job handle，是否保留旧响应字段：已决策（2026-12-22）为异步 job handle 并保留旧响应字段；见 [#191](https://github.com/Chaomixian/vFlow/issues/191) 与 [ADR-0002](ADR-0002-execution-session.md)。
3. 双向保活是否保留。
4. 工作流存储是否从 SharedPreferences 迁移到文件或 DB。
5. 外部模块 ID 冲突策略：已决策（2026-12-22）为重复即拒绝并显示原因；见 [#191](https://github.com/Chaomixian/vFlow/issues/191) 与 [ADR-0004](ADR-0004-external-module-id-conflicts.md)。
6. ActionModule 是否拆分执行/metadata/UI 契约。
7. ExecutionManager 公开 API 字段补齐或删除。
8. 日志保留与隐私策略。

## 更新规则

- 每批合并后更新对应行，填入真实 PR、commit 和可复核证据。
- 新候选先进入 [任务池](task-pool.md)，建立子 Issue 后再改为进行中。
- 涉及存储格式、协议、权限或公开 API 的批次必须先有 ADR 或产品决策记录。
