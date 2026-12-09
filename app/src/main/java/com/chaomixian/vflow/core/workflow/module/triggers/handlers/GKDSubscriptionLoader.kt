package com.chaomixian.vflow.core.workflow.module.triggers.handlers

import com.chaomixian.vflow.core.logging.DebugLogger
import com.chaomixian.vflow.core.utils.StorageManager
import com.chaomixian.vflow.core.workflow.module.triggers.ResolvedGKDRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import li.songe.json5.Json5
import li.songe.selector.Selector
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resumeWithException

internal object GKDSubscriptionLoader {
    private const val TAG = "GKDSubscriptionLoader"
    private const val CACHE_TTL_MS = 60 * 60 * 1000L
    internal const val MAX_SUBSCRIPTION_BYTES = 8L * 1024 * 1024

    private val client by lazy { OkHttpClient() }
    private val cacheMutex = Mutex()

    val rulesDirectory: File
        get() = File(StorageManager.tempDir, "gkd_rules")

    suspend fun loadRemote(url: String, rulesDir: File): List<ResolvedGKDRule> = withContext(Dispatchers.IO) {
        cacheMutex.withLock {
            val cache = File(rulesDir, "subscription_${url.hashCode()}.json")
            val fresh = cache.isFile && System.currentTimeMillis() - cache.lastModified() < CACHE_TTL_MS
            if (fresh) readParsedFile(cache)?.let { return@withLock it }

            val content = attempt("下载订阅失败") { download(url) }
            val rules = content?.let { parseSubscriptionContent(it) }
            if (rules != null) {
                attempt("写入订阅缓存失败: ${cache.absolutePath}") { replaceCache(cache, content) }
                return@withLock rules
            }

            if (fresh) emptyList() else readParsedFile(cache).orEmpty()
        }
    }

    suspend fun loadFile(file: File): List<ResolvedGKDRule> = withContext(Dispatchers.IO) {
        readParsedFile(file).orEmpty()
    }

    suspend fun downloadToFile(url: String, file: File) = withContext(Dispatchers.IO) {
        cacheMutex.withLock {
            val content = download(url)
            if (parseSubscriptionContent(content) == null) throw IOException("订阅格式无效")
            replaceCache(file, content)
        }
    }

    class HttpFailure(val statusCode: Int) : IOException("HTTP $statusCode")

    class EmptyResponse : IOException("订阅响应体为空")

    private suspend fun readParsedFile(file: File): List<ResolvedGKDRule>? {
        if (!file.isFile) return null
        val context = currentCoroutineContext()
        val content = attempt("读取规则文件失败: ${file.absolutePath}") {
            checkSize(file.length())
            file.source().buffer().use { source ->
                source.readSubscriptionBytes { context.ensureActive() }.toString(Charsets.UTF_8)
            }
        }
        return content?.let { parseSubscriptionContent(it) }
    }

    private suspend fun download(url: String): String = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        continuation.context.ensureActive()
                        if (!it.isSuccessful) throw HttpFailure(it.code)
                        val body = it.body ?: throw EmptyResponse()
                        checkSize(body.contentLength())
                        // Preserve OkHttp's charset and BOM handling for subscriptions.
                        body.source().readSubscriptionBytes { continuation.context.ensureActive() }
                            .toResponseBody(body.contentType()).string()
                            .ifEmpty { throw EmptyResponse() }
                    }
                }
                continuation.resumeWith(result)
            }
        })
    }

    private inline fun BufferedSource.readSubscriptionBytes(checkCancellation: () -> Unit): ByteArray {
        val bytes = Buffer()
        while (true) {
            checkCancellation()
            val read = read(bytes, minOf(8192L, MAX_SUBSCRIPTION_BYTES + 1 - bytes.size))
            if (read == -1L) return bytes.readByteArray()
            checkSize(bytes.size)
        }
    }

    private fun checkSize(size: Long) {
        if (size > MAX_SUBSCRIPTION_BYTES) throw IOException("订阅超过 $MAX_SUBSCRIPTION_BYTES 字节")
    }

    private suspend fun replaceCache(cache: File, content: String) {
        val context = currentCoroutineContext()
        context.ensureActive()
        val bytes = content.toByteArray(Charsets.UTF_8)
        checkSize(bytes.size.toLong())
        val directory = cache.parentFile!!
        Files.createDirectories(directory.toPath())
        val temp = File.createTempFile("gkd_", ".tmp", directory)
        try {
            temp.writeBytes(bytes)
            context.ensureActive()
            Files.move(temp.toPath(), cache.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private inline fun <T> attempt(error: String, block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DebugLogger.w(TAG, error, e)
        null
    }

    private suspend fun parseSubscriptionContent(content: String): List<ResolvedGKDRule>? {
        val context = currentCoroutineContext()
        context.ensureActive()
        return attempt("解析订阅内容失败") {
            val root = Json5.parseToJson5Element(content.trim()) as? JsonObject
                ?: throw IOException("订阅根元素不是对象")
            context.ensureActive()
            val apps = root["apps"]?.takeUnless { it == JsonNull }
            val globalGroups = root["globalGroups"]?.takeUnless { it == JsonNull }
            // Accept empty subscriptions with just their metadata, and legacy partially populated rule lists.
            if (apps !is JsonArray && globalGroups !is JsonArray) {
                val hasMetadata = root["id"]?.jsonPrimitive?.intOrNull != null &&
                    root["version"]?.jsonPrimitive?.intOrNull != null
                if (apps != null || globalGroups != null || !hasMetadata) {
                    throw IOException("订阅缺少规则列表或标识")
                }
            }
            parseJsonElement(root, context)
        }
    }

    /**
     * 解析 JSON 元素
     */
    private fun parseJsonElement(rootObj: JsonObject, context: CoroutineContext): List<ResolvedGKDRule> {
        val rules = mutableListOf<ResolvedGKDRule>()

        DebugLogger.d(TAG, "解析根对象，字段: ${rootObj.keys}")

        // 解析 apps
        val appsElement = rootObj["apps"]
        if (appsElement is JsonArray) {
            DebugLogger.d(TAG, "apps 数组元素数量: ${appsElement.size}")
            appsElement.forEachIndexed { index, appJson ->
                context.ensureActive()
                if (appJson !is JsonObject) {
                    DebugLogger.w(TAG, "app[$index] 不是对象")
                    return@forEachIndexed
                }
                val appObj = appJson

                // 检查 app 级别的启用状态
                val appEnable = appObj["enable"]?.jsonPrimitive?.booleanOrNull
                if (appEnable != null && !appEnable) {
                    DebugLogger.d(TAG, "app[$index] 已禁用，跳过")
                    return@forEachIndexed
                }

                val appId = appObj["id"]?.jsonPrimitive?.content ?: run {
                    DebugLogger.w(TAG, "app[$index] 缺少 id 字段")
                    return@forEachIndexed
                }
                val appName = appObj["name"]?.jsonPrimitive?.content

                val groupsElement = appObj["groups"]
                if (groupsElement is JsonArray) {
                    groupsElement.forEachIndexed { gIndex, groupJson ->
                        context.ensureActive()
                        if (groupJson !is JsonObject) {
                            DebugLogger.w(TAG, "app[$appId].groups[$gIndex] 不是对象")
                            return@forEachIndexed
                        }
                        val groupObj = groupJson

                        // 检查 group 级别的启用状态
                        val groupEnable = groupObj["enable"]?.jsonPrimitive?.booleanOrNull
                        if (groupEnable != null && !groupEnable) {
                            DebugLogger.d(TAG, "app[$appId].groups[$gIndex] 已禁用，跳过")
                            return@forEachIndexed
                        }

                        val groupName = groupObj["name"]?.jsonPrimitive?.content ?: "未命名"

                        val rulesElement = groupObj["rules"]
                        if (rulesElement is JsonArray) {
                            rulesElement.forEachIndexed { rIndex, ruleJson ->
                                context.ensureActive()
                                if (ruleJson !is JsonObject) {
                                    DebugLogger.w(TAG, "app[$appId].$groupName.rules[$rIndex] 不是对象")
                                    return@forEachIndexed
                                }
                                val ruleObj = ruleJson

                                // 检查 rule 级别的启用状态
                                val ruleEnable = ruleObj["enable"]?.jsonPrimitive?.booleanOrNull
                                if (ruleEnable != null && !ruleEnable) {
                                    DebugLogger.d(TAG, "app[$appId].$groupName.rules[$rIndex] 已禁用，跳过")
                                    return@forEachIndexed
                                }

                                val rule = parseRule(ruleObj, groupName, appId)
                                if (rule != null) {
                                    rules.add(rule)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            DebugLogger.w(TAG, "apps 字段不是数组或为空: ${appsElement?.javaClass?.simpleName}")
        }

        // 解析 globalGroups
        val globalGroupsElement = rootObj["globalGroups"]
        if (globalGroupsElement is JsonArray) {
            DebugLogger.d(TAG, "globalGroups 数组元素数量: ${globalGroupsElement.size}")
            globalGroupsElement.forEachIndexed { index, groupJson ->
                context.ensureActive()
                if (groupJson !is JsonObject) {
                    DebugLogger.w(TAG, "globalGroups[$index] 不是对象")
                    return@forEachIndexed
                }
                val groupObj = groupJson

                // 检查 globalGroup 级别的启用状态
                val groupEnable = groupObj["enable"]?.jsonPrimitive?.booleanOrNull
                if (groupEnable != null && !groupEnable) {
                    DebugLogger.d(TAG, "globalGroups[$index] 已禁用，跳过")
                    return@forEachIndexed
                }

                val groupName = groupObj["name"]?.jsonPrimitive?.content ?: "全局"

                val rulesElement = groupObj["rules"]
                if (rulesElement is JsonArray) {
                    rulesElement.forEachIndexed { rIndex, ruleJson ->
                        context.ensureActive()
                        if (ruleJson !is JsonObject) {
                            DebugLogger.w(TAG, "globalGroups.$groupName.rules[$rIndex] 不是对象")
                            return@forEachIndexed
                        }
                        val ruleObj = ruleJson

                        // 检查 rule 级别的启用状态
                        val ruleEnable = ruleObj["enable"]?.jsonPrimitive?.booleanOrNull
                        if (ruleEnable != null && !ruleEnable) {
                            DebugLogger.d(TAG, "globalGroups.$groupName.rules[$rIndex] 已禁用，跳过")
                            return@forEachIndexed
                        }

                        val rule = parseRule(ruleObj, groupName, null)
                        if (rule != null) {
                            rules.add(rule)
                        }
                    }
                }
            }
        }

        DebugLogger.d(TAG, "共解析到 ${rules.size} 条规则")
        return rules
    }

    /**
     * 解析规则
     */
    private fun parseRule(
        ruleObj: JsonObject,
        groupName: String,
        appId: String?
    ): ResolvedGKDRule? {
        val ruleName = ruleObj["name"]?.jsonPrimitive?.content ?: "未命名规则"
        val ruleKey = ruleObj["key"]?.jsonPrimitive?.int

        // 解析 preKeys（可能是单个数字或数组）
        val preKeys = when (val preKeysElement = ruleObj["preKeys"]) {
            null -> emptyList()
            is JsonArray -> preKeysElement.mapNotNull { it.jsonPrimitive.int }
            else -> {
                // 尝试作为单个数字解析
                listOfNotNull(preKeysElement.jsonPrimitive.int)
            }
        }

        // 解析 resetMatch
        val resetMatch = ruleObj["resetMatch"]?.jsonPrimitive?.content

        // 解析选择器
        val matches = parseSelectors(ruleObj["matches"])
        val anyMatches = parseSelectors(ruleObj["anyMatches"])
        val excludeMatches = parseSelectors(ruleObj["excludeMatches"])
        val excludeAllMatches = parseSelectors(ruleObj["excludeAllMatches"])

        // 如果没有有效的选择器，跳过
        if (matches.isEmpty() && anyMatches.isEmpty()) {
            return null
        }

        return ResolvedGKDRule(
            name = ruleName,
            groupName = groupName,
            appId = appId,
            activityIds = parseStringArray(ruleObj["activityIds"]),
            excludeActivityIds = parseStringArray(ruleObj["excludeActivityIds"]),
            matches = matches,
            anyMatches = anyMatches,
            excludeMatches = excludeMatches,
            excludeAllMatches = excludeAllMatches,
            key = ruleKey,
            preKeys = preKeys,
            resetMatch = resetMatch,
            actionCd = ruleObj["actionCd"]?.jsonPrimitive?.long,
            actionDelay = ruleObj["actionDelay"]?.jsonPrimitive?.long,
            matchDelay = ruleObj["matchDelay"]?.jsonPrimitive?.long,
            matchTime = ruleObj["matchTime"]?.jsonPrimitive?.long,
            matchRoot = ruleObj["matchRoot"]?.jsonPrimitive?.boolean,
            fastQuery = ruleObj["fastQuery"]?.jsonPrimitive?.boolean,
            actionMaximum = ruleObj["actionMaximum"]?.jsonPrimitive?.int,
            // 新增字段
            actionCdKey = ruleObj["actionCdKey"]?.jsonPrimitive?.int,
            actionMaximumKey = ruleObj["actionMaximumKey"]?.jsonPrimitive?.int,
            forcedTime = ruleObj["forcedTime"]?.jsonPrimitive?.long,
            priorityTime = ruleObj["priorityTime"]?.jsonPrimitive?.long,
            priorityActionMaximum = ruleObj["priorityActionMaximum"]?.jsonPrimitive?.int
        )
    }

    /**
     * 解析选择器列表
     */
    private fun parseSelectors(element: JsonElement?): List<Selector> {
        if (element == null) return emptyList()
        return when (element) {
            is JsonArray -> {
                element.mapNotNull { item ->
                    (item as? kotlinx.serialization.json.JsonPrimitive)?.content?.let { source ->
                        try {
                            Selector.parse(source)
                        } catch (e: Exception) {
                            DebugLogger.w(TAG, "解析选择器失败: $source")
                            null
                        }
                    }
                }
            }
            is kotlinx.serialization.json.JsonPrimitive -> {
                element.content?.let { source ->
                    try {
                        listOf(Selector.parse(source))
                    } catch (e: Exception) {
                        DebugLogger.w(TAG, "解析选择器失败: $source")
                        emptyList()
                    }
                } ?: emptyList()
            }
            else -> emptyList()
        }
    }

    /**
     * 解析字符串数组
     */
    private fun parseStringArray(element: JsonElement?): List<String>? {
        if (element == null) return null
        return when (element) {
            is JsonArray -> {
                element.mapNotNull { item -> (item as? kotlinx.serialization.json.JsonPrimitive)?.content }
            }
            is kotlinx.serialization.json.JsonPrimitive -> {
                element.content?.let { listOf(it) }
            }
            else -> null
        }
    }

}
