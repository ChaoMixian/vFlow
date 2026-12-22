# ADR-0003：Core 仅监听 loopback TCP，并以 Unix domain socket 作为默认本地通道

- Status: Accepted
- Date: 2026-12-22
- Decision source: [#191](https://github.com/Chaomixian/vFlow/issues/191)
- Related: [#171](https://github.com/Chaomixian/vFlow/issues/171)、基线 `45bdfe53`（`origin/master`）

## Context

App 与 Core 当前使用手写 JSON 协议，没有 Token、握手或传输层认证。相关事实如下（均以 `origin/master` 的 `45bdfe53` 为准）：

- `Config.PORT_MASTER = 19999`，Worker 端口为 `20001`/`20002`，见 `core/src/main/java/com/chaomixian/vflow/server/common/Config.kt:28`、`:31`、`:32`。
- Worker 的 TCP 监听已经绑定 `Config.LOCALHOST`，见 `core/src/main/java/com/chaomixian/vflow/server/worker/BaseWorker.kt:81` 与 `:83`；本 ADR 要移除的 LAN 暴露来自 Master。
- `Config.LOCALHOST = "127.0.0.1"`，但 Master 绑定地址是 `BIND_ADDRESS = "0.0.0.0"`，注释明确写着“绑定所有网卡，允许远程连接”，见 `core/src/main/java/com/chaomixian/vflow/server/common/Config.kt:43` 与 `:44`。
- `Config` 已经定义 Unix socket 名称前缀和 Worker 名称规则，见 `core/src/main/java/com/chaomixian/vflow/server/common/Config.kt:45`、`:92` 与 `:98`；但 Master 传输默认值仍是 TCP，见 `core/src/main/java/com/chaomixian/vflow/server/VFlowCore.kt:38`。
- `VFlowCore` 支持 `--ipc-transport unix` 与 `--unix-socket-name` 参数，见 `core/src/main/java/com/chaomixian/vflow/server/VFlowCore.kt:66` 与 `:76`；Master 按参数二选一启动 TCP 或 Unix，见 `VFlowCore.kt:136`、`:137`、`:139`。
- TCP Master 直接绑定 `Config.BIND_ADDRESS:Config.PORT_MASTER`，见 `core/src/main/java/com/chaomixian/vflow/server/VFlowCore.kt:187` 与 `:189`；Unix Master 使用 Android 抽象命名空间，见 `VFlowCore.kt:208` 与 `:211`。
- TCP 与 Unix 客户端都进入同一明文 JSON 循环，按行读取 `target`/`method`，见 `core/src/main/java/com/chaomixian/vflow/server/VFlowCore.kt:252`、`:258`、`:270`；没有认证步骤。
- Master 的 Unix 名称为 `<sanitized-package>_vflow_core`，见 `core/src/main/java/com/chaomixian/vflow/server/VFlowCore.kt:275`、`:280`、`:281`。
- App 侧 `VFlowCoreBridge` 硬编码 `HOST = "127.0.0.1"` 与 `PORT = 19999`，见 `app/src/main/java/com/chaomixian/vflow/services/VFlowCoreBridge.kt:38`、`:39`。
- App 侧 Unix 开关默认关闭（`getBoolean(..., false)`），见 `app/src/main/java/com/chaomixian/vflow/services/VFlowCoreBridge.kt:142`、`:145`；连接选择只依据该开关，没有失败回退，见 `VFlowCoreBridge.kt:258`、`:260`。
- TCP 连接直接使用 `Socket(HOST, PORT)`，Unix 连接使用抽象命名空间，见 `app/src/main/java/com/chaomixian/vflow/services/VFlowCoreBridge.kt:270`、`:272`、`:283`、`:287`。
- 剪贴板事件流单独硬编码了同样的选择逻辑与 TCP/Unix 地址，见 `app/src/main/java/com/chaomixian/vflow/services/VFlowCoreBridge.kt:655`、`:661`、`:681`。
- `CoreLauncher` 根据同一开关拼启动参数：开启时传 `--ipc-transport unix`，否则传 `--ipc-transport tcp`，见 `app/src/main/java/com/chaomixian/vflow/services/CoreLauncher.kt:441`、`:442`、`:445`、`:447`。

后果是：Core 默认对整个局域网暴露明文 JSON；App HTTP API 的 Token 认证不保护 Core Socket；Unix 能力已经存在但默认关闭，且没有回退。Issue #191 已决定移除 `0.0.0.0`，以 Unix domain socket 作为默认本地通道，并保留 loopback TCP 作为兼容回退。

## Decision

1. **TCP 只允许 loopback**：Master 的 TCP 监听地址固定为 `127.0.0.1`，不再使用 `0.0.0.0`。任何 LAN 远程连接都不是支持场景，不引入 LAN Token、TLS 或反向代理来维持它。
2. **Unix domain socket 为默认本地通道**：App 与 Core 的默认连接使用 Android 抽象命名空间，名称为 `<sanitized-package>_vflow_core`；Worker 继续使用 `vflow_<sanitized-package>_worker_shell` 与 `vflow_<sanitized-package>_worker_root` 规则。抽象命名空间不创建文件，因此没有文件路径权限和残留 socket 文件问题。
3. **App 连接顺序**：先尝试 Unix，再回退 `127.0.0.1:19999` TCP。Unix 开关不再决定“用不用 Unix”，只作为过渡期的调试/禁用开关；最终删除该设置。
4. **Core 过渡期双监听**：在旧 App 兼容窗口内，Core 需要同时提供 Unix 与 loopback TCP 两个 Master 入口；实现方式可以是 `--ipc-transport both` 或内部同时启动两个 accept 循环，具体参数名待核实。兼容窗口结束后仍保留 loopback TCP 回退，直到另行决定移除最小支持版本。
5. **同一选择器覆盖所有连接**：普通请求、心跳/Ping、剪贴板事件流以及 Worker 路由必须共用同一传输选择逻辑，不能像现在这样在 `streamClipboardEvents` 里复制一套 TCP/Unix 分支。
6. **本轮不引入 Core Token**：安全边界从“网络可达”改为“本机进程可达”。抽象命名空间本身没有文件权限，任意本机进程如果知道名称仍可连接；因此把对端凭证校验（例如 Android `LocalSocket` 的 peer credentials，具体 API 与版本兼容待核实）列为阶段 2 的验收项。若机型/版本不支持，必须回退到文件 socket + 权限/SELinux 方案，而不是恢复 LAN 暴露。
7. **文件系统 socket 的路径与权限**：默认不创建 `/data/local/tmp/vflow/core.sock`。如果抽象命名空间在目标 ROM/SELinux 上不可用，文件 socket 方案必须由 Core 创建 `/data/local/tmp/vflow`，目录必须允许 App UID 穿越（例如 `0711`，或按 group 配置 `0770`），socket 权限至少允许 App UID 连接，并对 root/Shizuku 两种启动域分别验证 SELinux label。具体 `chown`/`chmod` 组合与 SELinux context 待真机核实；不能假设 root 创建的 `0700` 目录或 `0600` 文件能被普通 App 连接。
8. **启动参数与默认值**：App 默认不再传 `--ipc-transport tcp`；Core 在没有参数时也必须默认 Unix 优先/双监听，而不是当前默认 TCP。`Config.BIND_ADDRESS` 要么改为 `LOCALHOST`，要么删除并由 TCP 监听代码直接使用 `LOCALHOST`。

## Rejected alternatives

| 方案 | 结果 | 原因 |
|------|------|------|
| 保留 `0.0.0.0` 并增加 Token 认证 | 拒绝 | 需要设计认证、密钥分发和重放保护；LAN 不是产品需求，攻击面也不必要地扩大 |
| 只改 loopback，不引入 Unix | 拒绝 | 本机任意应用仍可连接 loopback 端口，且缺少跨 UID 的文件权限语义 |
| 只支持 Unix，立即删除 TCP | 拒绝 | 旧 App 只会 TCP；没有兼容窗口会直接断连 |
| 默认文件 socket `/data/local/tmp/vflow/core.sock` | 拒绝作为默认 | App 与 Core UID 不同，root 创建的文件权限和 SELinux label 很容易阻断连接；抽象命名空间更简单 |
| 在 TCP 上增加 TLS | 拒绝 | 本地 IPC 引入证书、信任和轮换成本，不能解决“本机其他应用可连接”的核心问题 |
| 让 Worker 继续只走 TCP | 拒绝 | Worker 与 Master 同属本地 IPC，保留 TCP 只会延长未认证攻击面 |
| Unix 失败时静默回退到 `0.0.0.0` | 拒绝 | 回退必须限定 loopback；不得以可用性为由恢复 LAN 暴露 |

## Migration plan

每个阶段都应能单独合并、单独回滚；回滚方式为还原该阶段提交，不涉及数据迁移。

### 阶段 1：只收紧 TCP 绑定地址

- 把 `Config.BIND_ADDRESS` 改为 `Config.LOCALHOST`，或在 TCP Master 监听处直接使用 `127.0.0.1`。
- 保留现有 Unix 开关和代码路径，不改变默认选择。
- 增加静态门禁：生产代码不得出现字面量 `"0.0.0.0"`；`VFlowCore` 的 TCP 监听不得使用非 loopback 地址。
- 兼容性：旧 App 的 `HOST` 本来就是 `127.0.0.1`，连接不受影响；远程 LAN 客户端被移除。
- 回滚：恢复绑定常量；无数据变化。

### 阶段 2：Unix 默认、双监听与回退

- Core 同时监听 Unix 与 loopback TCP，或通过明确的 `both` 模式启动两个监听器；保留 TCP 以兼容旧 App。
- `VFlowCoreBridge` 改为“Unix 优先、TCP loopback 回退”，连接失败只清理当前 transport，不把失败写回全局开关。
- 剪贴板事件流、Ping/心跳、Worker 路由复用同一连接选择器。
- `CoreLauncher` 默认传 Unix（或双监听）参数；旧设置仅在显式关闭 Unix 时生效。
- 增加单元测试覆盖选择顺序、Unix 失败后 TCP 成功、两者都失败；模拟器验证两种 transport。
- 回滚：恢复开关驱动的单 transport 选择；TCP 仍为 loopback，因此不会恢复 LAN 暴露。

### 阶段 3：删除 LAN 与重复路径

- 删除 `core_unix_socket_enabled` 设置及 UI 暴露的开关；旧值迁移为默认 Unix。
- 删除 `streamClipboardEvents` 内复制的 transport 分支，统一走选择器。
- 删除“对外/允许远程连接”的注释、文档和未使用常量；保留 loopback TCP 作为兼容回退。
- 增加门禁：禁止 `0.0.0.0`、禁止直接 `Socket("127.0.0.1", 19999)` 绕过选择器。
- 回滚：恢复阶段 2 的开关与分支；不改变绑定地址。

## Compatibility matrix

| App 版本 | Core 版本 | 预期行为 |
|----------|-----------|----------|
| 旧 App（只 TCP） | 新 Core（Unix + loopback TCP） | TCP loopback 成功；LAN 不再可用 |
| 新 App（Unix 优先） | 旧 Core（只 TCP，0.0.0.0 或已收紧 loopback） | Unix 失败后回退 TCP loopback 成功 |
| 新 App | 新 Core | Unix 成功；TCP 仅作为调试/回退 |
| 旧 App | 旧 Core | 维持旧 TCP 行为（可能是 0.0.0.0，取决于升级顺序） |
| 远程 LAN 客户端 | 任意新 Core | 不支持；阶段 1 起连接失败 |
| root 模式 Core | 旧/新 App | 通过 Unix 抽象命名空间或 loopback TCP 连接；SELinux 需验证 |
| Shizuku 模式 Core | 旧/新 App | 同上；Core UID 为 shell 域，App 连接需验证 |
| 文件 socket 回退模式 | 任意 App | 仅当抽象命名空间不可用并完成权限/SELinux 验证后启用 |

## Acceptance and evidence

验收标准：

- 生产代码中不存在 `0.0.0.0` 绑定；Core 的 TCP 监听地址为 `127.0.0.1`。
- 新 App 默认连接 Unix；Unix 不可用时能回退到 TCP loopback。
- 旧 App 能连接新 Core 的 loopback TCP。
- 剪贴板事件流与普通请求使用同一 transport，不出现 Unix 主连接 + TCP 事件流的分裂。
- root 与 Shizuku 两种启动模式下都能建立 Unix 连接，或给出明确的 SELinux/权限失败诊断。

需要的证据类型：

- **单元测试**：transport 选择顺序、回退、两路失败、开关迁移、名称生成唯一性。
- **静态门禁**：扫描生产代码禁止 `0.0.0.0` 和硬编码 `Socket` 地址；确保 `CoreLauncher` 与 `VFlowCoreBridge` 使用共享选择器。
- **模拟器证据**：`adb shell cat /proc/net/unix | grep <socket-name>` 验证抽象 socket；停掉 Unix 或强制 TCP 后验证回退；`adb shell cat /proc/net/tcp`/`ss` 验证只监听 `127.0.0.1`。
- **SELinux 证据**：`adb shell dmesg | grep -i avc`、`adb logcat -b all -d | grep -i avc`；root 模式用 `adb shell su -c 'id; cat /proc/net/unix'` 验证域与 socket。
- **真机缺口**：不同 OEM 的 SELinux 策略、root 管理器、Shizuku 版本和 IPv6 行为必须真机验证；模拟器不能证明文件 socket 权限方案。

## Risks and open questions

- 抽象命名空间没有文件权限，本机任意应用知道名称即可尝试连接。peer credentials 的具体 Android API、可用版本和 SELinux 行为待核实；若不可用，需要文件 socket + 权限方案。
- 文件 socket 的推荐路径、目录权限、socket `chmod`/`chown`、root/Shizuku SELinux domain 与 App UID 的对应关系待真机核实。
- Core 双监听会增加一个本地端口监听面；需要确保 TCP 只绑定 loopback，并在兼容窗口结束后评估是否移除。
- 旧 App 如果在升级前依赖 LAN 访问，会被主动破坏；这是 Issue #191 的决定，发布说明必须写明“不支持远程 Core 连接”。
- `127.0.0.1` 与 IPv6 `::1` 的关系未定；本 ADR 只承诺 IPv4 loopback，IPv6 不作为兼容要求。
- 抽象 socket 名称由包名派生；应用包名变更、调试包与正式包并存时的名称冲突/隔离需要测试。
- 双监听实现方式（`both` 参数、两个 accept 循环、还是一个循环复用）和启动器参数命名待实现时确定。
- 旧设置 `core_unix_socket_enabled` 的迁移默认值与回滚策略待核实；本 ADR 要求默认 Unix，但用户显式关闭的语义需要产品确认。

## 实施记录

### 阶段 1：TCP 只绑定 loopback（2026-12-22）

- Issue：[#193](https://github.com/Chaomixian/vFlow/issues/193)；PR：[#195](https://github.com/Chaomixian/vFlow/pull/195)；合并提交：[`efda205c`](https://github.com/Chaomixian/vFlow/commit/efda205ce36ab4930efd612b262b38949c319ebb)。
- 实现：`Config.BIND_ADDRESS` 改为 `Config.LOCALHOST`，TCP Master 监听仍使用 `Config.PORT_MASTER = 19999`；端口、路由表、协议、Unix socket 路径、启动参数与默认 transport 均未改变。
- 门禁：新增 `CoreTransportBindingTest`，断言绑定常量为 `127.0.0.1`，并扫描 `core/src/main` 与 `app/src/main` 的生产 Kotlin 源码禁止 `0.0.0.0` 字面量；PR CI 增加 `:core:test`。
- 验证（PR #195 实际执行）：`./gradlew :core:test --no-daemon --console=plain` 2 项、0 失败；`./gradlew :app:testDebugUnitTest --no-daemon --console=plain -q` 779 项、0 失败；`./gradlew :app:assembleDebug --no-daemon --console=plain -q` 通过。
- 设备证据（vflow36 AVD，`emulator-5554`，API 36，x86_64，adb root）：安装 `app-x86_64-debug.apk` 后以 UID 0 启动 Core；`ss -ltnp` 显示 `[::ffff:127.0.0.1]:19999`，`/proc/net/tcp6` 的 19999 监听行为 `0000000000000000FFFF00000100007F:4E1F`（IPv4-mapped `127.0.0.1`），无 `00000000:4E1F`，从 `eth0` 地址 `10.0.2.15:19999` 连接被拒绝；App 执行 Hello vFlow 两次均完成，Core `system/exec` 以 root 执行 `id` 返回 `uid=0(root)`，crash buffer 为空。
- 说明：Android API 36 的 libcore 以 IPv6 dual-stack socket 表示 IPv4 loopback，因此本机 `/proc/net/tcp` 无 `0100007F:4E1F` 字面量，实测落在 `/proc/net/tcp6` 的 `::ffff:127.0.0.1`；绑定仍限定 loopback。该镜像的 toybox `su` 不支持 `-c`，UI 的 Root 启动卡片显示不可用，因此本次经 ADB（adbd root）启动，Core 进程 UID 为 0。
- 回滚：恢复 `Config.BIND_ADDRESS` 的旧绑定值即可；无数据迁移。

### 阶段 2：Unix 默认、双监听与统一选择器（2026-12-22）

- Issue：[#193](https://github.com/Chaomixian/vFlow/issues/193)；PR：[#212](https://github.com/Chaomixian/vFlow/pull/212)；分支：`kiwi/193-core-transport-stage2`。
- Core：`MasterTransport` 增加 `BOTH`，`--ipc-transport both` 可识别；无参数默认 `BOTH`。BOTH 先绑定 Unix 抽象 socket 与 `127.0.0.1:19999`，任一绑定或 accept 失败都会打印带范围的诊断并以非 0 退出；绑定成功后 Worker 只启动一次，Worker 传输统一使用 Unix。参数解析抽成纯函数 `resolveMasterTransport(args)` / `resolveMasterTransportDecision(args)`，未知值回退 `BOTH` 并打印诊断。
- App：新增 `services/core/CoreTransportSelector` 作为唯一权威；默认顺序 `UNIX → TCP loopback`，仅当旧设置 `core_unix_socket_enabled` 在 prefs 中显式存在且为 `false` 时退化为仅 `TCP`。普通请求、Ping/心跳、剪贴板事件流全部通过选择器建立连接，失败只关闭当前尝试，不回写全局开关。`CoreLauncher` 默认传 `--ipc-transport both`，仅在显式禁用 Unix 时传 `--ipc-transport tcp`。
- UI 过渡语义：旧开关未设置时按启用处理，UI 默认显示开启；Shizuku 启动不再因 Unix 启用而被 UI 阻断，实际连接仍由选择器按 Unix → TCP 回退。阶段 3 再删除该设置和 UI。
- 测试：`:core:test` 8 项、0 失败，新增 6 项覆盖默认 BOTH、显式 tcp/unix/both、未知值与无关参数；`:app:testDebugUnitTest` 816 项、0 失败，新增 5 项覆盖 `null → [UNIX,TCP]`、`false → [TCP]`、`true → [UNIX,TCP]`、生产代码绕过选择器的静态门禁、`streamClipboardEvents` 无 transport 分支门禁；`:app:assembleDebug` 通过；`:core:buildDex` 生成 `app/src/main/assets/vFlowCore.dex`（该文件被 `app/.gitignore` 忽略，不提交）。
- 设备证据（vflow36 AVD，`emulator-5556`，API 36，x86_64，adb root）：以 root 启动 `--ipc-transport both` 后，`/proc/net/unix` 含 `@com_chaomixian_vflow_vflow_core`；`ss -ltn` 仅 `[::ffff:127.0.0.1]:19999`；App 日志为 `UNIX 连接建立成功`、`uid=0`；`Hello vFlow` 执行完毕，crash buffer 为空。重启 Core 为 `--ipc-transport tcp` 后 `/proc/net/unix` 无该名称，重启 App 日志为 `UNIX 连接失败: IOException - Connection refused` → `TCP 连接建立成功`，再次执行 `Hello vFlow` 成功，crash buffer 为空。
- 已知局限：抽象命名空间仍无文件权限或 peer credentials 校验，本机任意进程知道名称即可尝试连接；阶段 2 未实现 ADR 决策 6 的 peer credentials 验收。设备证据仅覆盖模拟器 root 域，OEM SELinux、Shizuku/shell 域、真机 IPv6 行为仍需补测。Android 36 libcore 将 IPv4 loopback 表示为 `::ffff:127.0.0.1`，绑定仍限定 loopback。
- 回滚：恢复开关驱动的单 transport 选择并删除 `BOTH` 启动分支；TCP 仍只绑定 loopback，不会恢复 LAN 暴露。

## References

- `core/src/main/java/com/chaomixian/vflow/server/common/Config.kt`
- `core/src/main/java/com/chaomixian/vflow/server/VFlowCore.kt`
- `app/src/main/java/com/chaomixian/vflow/services/VFlowCoreBridge.kt`
- `app/src/main/java/com/chaomixian/vflow/services/CoreLauncher.kt`
- `app/src/main/java/com/chaomixian/vflow/services/CoreManagementService.kt`
- `app/src/main/java/com/chaomixian/vflow/services/CoreManager.kt`
