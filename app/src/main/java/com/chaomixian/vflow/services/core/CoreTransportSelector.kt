package com.chaomixian.vflow.services.core

import android.content.Context
import android.content.SharedPreferences
import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.chaomixian.vflow.core.logging.DebugLogger
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * App 连接 Core 的传输类型。
 */
enum class CoreTransport {
    UNIX,
    TCP
}

/**
 * 一条已完成握手的 Core 连接。Reader/Writer 与底层 socket 生命周期绑定在一起。
 */
class CoreConnection internal constructor(
    val transport: CoreTransport,
    private val socket: Closeable,
    val reader: BufferedReader,
    val writer: PrintWriter
) : Closeable {
    private val closed = AtomicBoolean(false)

    val isClosed: Boolean
        get() = closed.get()

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { socket.close() }
        }
    }
}

/**
 * Core 传输的唯一权威选择器。
 *
 * - 默认顺序：Unix → TCP loopback。
 * - 旧设置 `core_unix_socket_enabled` 只有“显式 false”才会退化为仅 TCP（调试/禁用语义）。
 * - 未设置或 true：Unix 优先，并允许 TCP 回退。
 * - 连接失败只影响当前尝试，不回写任何全局开关。
 */
object CoreTransportSelector {
    private const val TAG = "CoreTransportSelector"
    private const val PREFS_NAME = "vFlowPrefs"
    const val PREF_UNIX_SOCKET_ENABLED = "core_unix_socket_enabled"
    private const val DEFAULT_PACKAGE = "com.chaomixian.vflow"
    private const val UNIX_SOCKET_SUFFIX = "_vflow_core"

    /** 仅供选择器使用；生产代码不得在其他位置硬编码该地址。 */
    private const val TCP_HOST = "127.0.0.1"
    private const val TCP_PORT = 19999

    /**
     * 纯函数：null 表示旧设置未写入；true/false 表示显式值。
     */
    fun transportOrder(unixPreference: Boolean?): List<CoreTransport> {
        return if (unixPreference == false) {
            listOf(CoreTransport.TCP)
        } else {
            listOf(CoreTransport.UNIX, CoreTransport.TCP)
        }
    }

    fun unixPreference(context: Context?): Boolean? {
        val prefs = resolvePrefs(context) ?: return null
        return readUnixPreference(prefs)
    }

    fun readUnixPreference(prefs: SharedPreferences): Boolean? {
        return if (prefs.contains(PREF_UNIX_SOCKET_ENABLED)) {
            prefs.getBoolean(PREF_UNIX_SOCKET_ENABLED, false)
        } else {
            null
        }
    }

    fun setUnixPreference(context: Context, enabled: Boolean) {
        resolvePrefs(context)?.edit()?.putBoolean(PREF_UNIX_SOCKET_ENABLED, enabled)?.apply()
    }

    fun resolveTransportOrder(context: Context?): List<CoreTransport> =
        transportOrder(unixPreference(context))

    fun isUnixExplicitlyDisabled(context: Context?): Boolean =
        unixPreference(context) == false

    fun isUnixEnabled(context: Context?): Boolean =
        !isUnixExplicitlyDisabled(context)

    fun unixSocketName(context: Context?): String {
        val packageName = context?.applicationContext?.packageName ?: DEFAULT_PACKAGE
        return "${packageName.replace('.', '_')}$UNIX_SOCKET_SUFFIX"
    }

    /**
     * 按选择顺序尝试连接；只返回第一条成功建立的连接。
     */
    fun connect(context: Context?): CoreConnection? {
        for (transport in resolveTransportOrder(context)) {
            try {
                return open(transport, context)
            } catch (e: Exception) {
                DebugLogger.w(
                    TAG,
                    "${transport.name} 连接失败: ${e.javaClass.simpleName} - ${e.message}"
                )
            }
        }
        return null
    }

    fun open(transport: CoreTransport, context: Context?): CoreConnection {
        return when (transport) {
            CoreTransport.TCP -> openTcp()
            CoreTransport.UNIX -> openUnix(unixSocketName(context))
        }
    }

    private fun openTcp(): CoreConnection {
        val socket = Socket(TCP_HOST, TCP_PORT).apply {
            soTimeout = 0
            keepAlive = true
            tcpNoDelay = true
        }
        return try {
            CoreConnection(
                transport = CoreTransport.TCP,
                socket = socket,
                reader = BufferedReader(InputStreamReader(socket.getInputStream())),
                writer = PrintWriter(socket.getOutputStream(), true)
            )
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }

    private fun openUnix(socketName: String): CoreConnection {
        val socket = LocalSocket(LocalSocket.SOCKET_STREAM)
        return try {
            socket.connect(LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT))
            socket.setSoTimeout(0)
            CoreConnection(
                transport = CoreTransport.UNIX,
                socket = socket,
                reader = BufferedReader(InputStreamReader(socket.inputStream)),
                writer = PrintWriter(socket.outputStream, true)
            )
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }

    private fun resolvePrefs(context: Context?): SharedPreferences? {
        return context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
}
