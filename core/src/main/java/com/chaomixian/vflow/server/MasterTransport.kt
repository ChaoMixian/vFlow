package com.chaomixian.vflow.server

/**
 * Master 监听传输。
 *
 * BOTH 会同时监听 Unix 抽象命名空间与 loopback TCP；Worker 在 BOTH 下统一使用 Unix。
 */
enum class MasterTransport {
    TCP,
    UNIX,
    BOTH;

    /** Worker 是否应通过 Unix 抽象命名空间通信。BOTH 复用 Unix，避免重复启动 Worker。 */
    val usesUnixWorker: Boolean
        get() = this != TCP
}

/**
 * `--ipc-transport` 的解析结果。
 *
 * @param transport 最终采用的传输；缺省与未知值都回退到 [MasterTransport.BOTH]。
 * @param explicitValue 用户显式传入的原始值，未传入时为 null。
 * @param recognized 显式值是否被识别；用于在启动时打印诊断。
 */
data class MasterTransportDecision(
    val transport: MasterTransport,
    val explicitValue: String? = null,
    val recognized: Boolean = true
)

/**
 * 纯函数：只依赖参数列表，不读取 Android 状态，便于 JVM 单测。
 *
 * 无参数默认 BOTH；显式 `tcp`/`unix`/`both` 大小写不敏感；未知值回退 BOTH 并标记未识别。
 */
fun resolveMasterTransportDecision(args: Array<String>): MasterTransportDecision {
    var index = 0
    while (index < args.size) {
        if (args[index] == "--ipc-transport" && index + 1 < args.size) {
            val raw = args[index + 1]
            val transport = when (raw.lowercase()) {
                "tcp" -> MasterTransport.TCP
                "unix" -> MasterTransport.UNIX
                "both" -> MasterTransport.BOTH
                else -> null
            }
            return if (transport != null) {
                MasterTransportDecision(transport, raw, recognized = true)
            } else {
                MasterTransportDecision(MasterTransport.BOTH, raw, recognized = false)
            }
        }
        index++
    }
    return MasterTransportDecision(MasterTransport.BOTH)
}

fun resolveMasterTransport(args: Array<String>): MasterTransport =
    resolveMasterTransportDecision(args).transport
