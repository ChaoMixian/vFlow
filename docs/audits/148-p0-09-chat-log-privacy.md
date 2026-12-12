# #148 P0-09 / Item 19：Chat 日志与错误文本边界

- 基线：`origin/master` `01e76c77b5c8095f8588164b117688abf5541eb3`
- 分支：`ChaoMixian/Kiwi-148-chat-log-privacy`
- 范围：仅 Chat 日志格式、HTTP 错误文本和工具异常文本；未改 Chat UI，未处理 P1 持久化/队列上限。

## 行为变化

- Chat 日志只保留可关联元数据：provider、model、conversation/message/tool/request id、状态、HTTP status、安全错误 code、字符数、行数、是否为空。
- URL 日志只保留 scheme、host、port、path；userinfo、query、fragment 不进入日志。
- HTTP 响应正文不进入 Logcat、导出日志或异常文本。错误只保留受控提示和关联信息（`status`、`code`、`requestId`、`bodyChars`、`bodyHash`）。
- 错误提示区分认证失败、限流/额度、服务暂不可用、非法 JSON、空响应、网络不可达和一般请求被拒绝。
- 工具结果数据模型和正常成功输出不变；工具异常进入模型可见结果时只保留工具名、状态和受控原因，不再拼接原始异常字符串。
- `DebugLogger` 未全局关闭，非 Chat 模块日志未改动。

## JVM 证据

命令：

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

结果：725 个测试，0 failures，0 errors，0 skipped（99 个测试结果 XML）。

新增 `ChatLogPrivacyTest` 8 个测试，覆盖：

- URL userinfo/query/fragment 脱敏；
- 用户正文、模型回复、工具参数/输出只输出字符数/行数；
- 虚假 key、`user@example.com`、用户消息、工具输出 sentinel 不进入日志或错误文本；
- 401/503/非法 JSON/空响应的受控提示及 `status`/`code`/`bodyChars`/`bodyHash` 关联字段；
- 工具异常不回显原始异常消息；
- HTTP 调用取消继续抛出 `CancellationException`。

## 设备证据

- AVD：`vflow36`（adb serial `emulator-5554`），Android API 36。
- 安装包：`app/build/outputs/apk/debug/app-x86_64-debug.apk`
- SHA-256：`59c9e98c500b5bae8d058bd1063fb88fdf00720fe2e3055dbcb75677e54c195f`
- 安装命令：`adb -s emulator-5554 install -r -t app/build/outputs/apk/debug/app-x86_64-debug.apk`
- 测试端点：本机 Python fake endpoint（host `18080`），命令 `adb -s emulator-5554 reverse tcp:8080 tcp:18080`；Chat 使用 Ollama provider，base URL `http://127.0.0.1:8080/v1`。

| 场景 | UI 结果 | 日志关联字段 |
| --- | --- | --- |
| 401 认证失败 | 认证失败提示 | `status=401 code=invalid_api_key requestId=req_device_401 bodyChars=181 bodyHash=...` |
| 503 服务错误 | 服务暂时不可用提示 | `status=503 code=server_error requestId=req_device_503` |
| 非法 JSON | 无法解析 JSON 提示 | `status=200 bodyChars=105 bodyHash=...` |
| 空响应 | 空响应提示 | `status=200 requestId=...` |
| 离线（移除 reverse） | 无法连接提示 | `category=network requestId=...` |
| 取消（slow endpoint + Stop） | `已停止。`，无错误消息 | 仅 request 元数据；无 response、无失败日志 |

检查结果：

- `adb logcat` 与导出日志中均未出现虚假 key、`user@example.com`、用户消息正文或工具输出 sentinel。
- 导出日志：`vflow_log_20261212_085419.txt`，122 行 / 16109 字节，sentinel 扫描为空。
- 原始设备证据保存于工作区 `/tmp/kiwi148-evidence-final2/`（UI dump、分场景 logcat、导出日志），未提交到仓库。

## 局限

- 设备测试使用本地 fake endpoint，未调用真实 provider；provider 特定错误字段仅按通用 `error.code/type/status` 提取。
- 设备场景未实际触发工具执行；工具输出/异常脱敏由 JVM 测试覆盖。
- 未覆盖 P1 持久化、队列上限或 Chat UI 重做。
- PR 尚未合并，发布状态以 PR/CI 为准。
