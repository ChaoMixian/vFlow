package com.chaomixian.vflow.core.workflow.module.triggers.handlers

import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import com.chaomixian.vflow.core.logging.DebugLogger
import com.chaomixian.vflow.core.types.complex.VScreenElement
import com.chaomixian.vflow.core.workflow.model.TriggerSpec
import com.chaomixian.vflow.core.workflow.module.triggers.GKDTriggerState
import com.chaomixian.vflow.core.workflow.module.triggers.ResolvedGKDRule
import com.chaomixian.vflow.core.workflow.module.triggers.RuleExecutionState
import com.chaomixian.vflow.services.ServiceStateBus
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import li.songe.selector.FastQuery
import li.songe.selector.MatchOption
import li.songe.selector.QueryContext
import li.songe.selector.Selector
import li.songe.selector.Transform
import java.io.File

/**
 * GKD订阅触发器处理器
 * 解析 gkd 格式的订阅规则，监听页面变化并触发工作流
 */
class GKDTriggerHandler : BaseTriggerHandler() {

    companion object {
        private const val TAG = "GKDTriggerHandler"
    }

    // TriggerService can register triggers on either the main thread or its permission-recovery scope.
    private val lifecycleLock = Any()
    private val triggers = linkedMapOf<String, TriggerSpec>()
    private var listeningJob: Job? = null
    private var loadJob: Job? = null
    private var loadConnection: ServiceStateBus.AccessibilityConnection? = null

    @Volatile
    private var triggerStates = emptyList<GKDTriggerState>()

    private val transform = createTransform()

    override fun addTrigger(context: Context, trigger: TriggerSpec) {
        synchronized(lifecycleLock) {
            if (!triggerScope.isActive) return
            val previous = triggers.put(trigger.triggerId, trigger)
            if (previous != null) {
                triggerStates = triggerStates.filterNot { it.trigger.triggerId == trigger.triggerId }
                cancelLoad()
            }
            if (listeningJob == null) startListening(context)
            scheduleLoad()
        }
    }

    override fun removeTrigger(context: Context, triggerId: String) {
        synchronized(lifecycleLock) {
            if (triggers.remove(triggerId) == null) return
            triggerStates = triggerStates.filterNot { it.trigger.triggerId == triggerId }
            cancelLoad()
            if (triggers.isEmpty()) {
                listeningJob?.cancel()
                listeningJob = null
            } else {
                scheduleLoad()
            }
        }
    }

    override fun stop(context: Context) {
        synchronized(lifecycleLock) {
            super.stop(context)
            triggers.clear()
            triggerStates = emptyList()
            cancelLoad()
            listeningJob = null
        }
    }

    private fun startListening(context: Context) {
        listeningJob = triggerScope.launch {
            val listener = coroutineContext[Job]
            launch {
                ServiceStateBus.accessibilityConnection.collect {
                    synchronized(lifecycleLock) {
                        if (listeningJob === listener) scheduleLoad()
                    }
                }
            }
            launch {
                ServiceStateBus.windowChangeEventFlow.collect { (packageName, className) ->
                    DebugLogger.d(TAG, "收到窗口变化事件: $packageName / $className")
                    checkAndTriggerWorkflows(context, packageName, className)
                }
            }
            launch {
                ServiceStateBus.windowContentChangedFlow.collect { (packageName, className) ->
                    DebugLogger.d(TAG, "收到窗口内容变化事件: $packageName / $className")
                    checkAndTriggerWorkflows(context, packageName, className)
                }
            }
        }
    }

    // Called with lifecycleLock held. Failed subscriptions can retry on the next window event.
    private fun scheduleLoad() {
        val connection = ServiceStateBus.accessibilityConnection.value
        if (connection !== loadConnection) cancelLoad()
        if (loadJob?.isActive == true || triggers.size == triggerStates.size || connection?.isConnected == false) return

        loadConnection = connection
        val attemptedIds = triggerStates.mapTo(mutableSetOf()) { it.trigger.triggerId }
        loadJob = triggerScope.launch {
            while (true) {
                val trigger = synchronized(lifecycleLock) {
                    ensureActive()
                    if (connection !== ServiceStateBus.accessibilityConnection.value) return@launch
                    triggers.values.firstOrNull { it.triggerId !in attemptedIds }
                        ?: run {
                            loadJob = null
                            return@launch
                        }
                }
                attemptedIds.add(trigger.triggerId)
                val state = createTriggerState(trigger) ?: continue
                synchronized(lifecycleLock) {
                    ensureActive()
                    if (connection !== ServiceStateBus.accessibilityConnection.value) return@launch
                    triggerStates = triggerStates + state
                }
                DebugLogger.d(TAG, "加载工作流 '${trigger.workflowName}' 的 GKD 规则")
            }
        }
    }

    private fun cancelLoad() {
        loadJob?.cancel()
        loadJob = null
    }

    /**
     * 创建触发器状态
     */
    private suspend fun createTriggerState(trigger: TriggerSpec): GKDTriggerState? {
        val config = trigger.parameters

        val rules = mutableListOf<ResolvedGKDRule>()

        // 1. 从订阅 URL 下载
        val subscriptionUrl = config["subscriptionUrl"] as? String
        if (!subscriptionUrl.isNullOrBlank()) {
            DebugLogger.d(TAG, "工作流 '${trigger.workflowName}' 从订阅 URL 加载: $subscriptionUrl")
            val parsedRules = GKDSubscriptionLoader.loadRemote(subscriptionUrl, GKDSubscriptionLoader.rulesDirectory)
            DebugLogger.d(TAG, "工作流 '${trigger.workflowName}' 解析到 ${parsedRules.size} 条规则")
            rules.addAll(parsedRules)
        }

        // 2. 从文件加载
        currentCoroutineContext().ensureActive()
        val subscriptionFile = config["subscriptionFile"] as? String
        if (!subscriptionFile.isNullOrBlank()) {
            val file = if (subscriptionFile.startsWith("/")) {
                File(subscriptionFile)
            } else {
                File(GKDSubscriptionLoader.rulesDirectory, subscriptionFile)
            }
            val fileRules = GKDSubscriptionLoader.loadFile(file)
            rules.addAll(fileRules)
        }

        if (rules.isEmpty()) {
            DebugLogger.w(TAG, "工作流 '${trigger.workflowName}' 没有有效的 GKD 规则")
            return null
        }

        return GKDTriggerState(trigger = trigger, rules = rules)
    }

    /**
     * 检查并触发匹配的工作流
     */
    private suspend fun checkAndTriggerWorkflows(context: Context, packageName: String, className: String) {
        val connection = ServiceStateBus.accessibilityConnection.value
        val pendingLoad = synchronized(lifecycleLock) {
            scheduleLoad()
            loadJob
        }
        // The event can be the first match for a newly added trigger.
        pendingLoad?.join()
        if (connection !== ServiceStateBus.accessibilityConnection.value) return

        val service = ServiceStateBus.getAccessibilityService() ?: return
        val rootNode = service.rootInActiveWindow ?: return

        val t = System.currentTimeMillis()
        val currentPackage = packageName
        val currentActivity = className

        for (state in triggerStates) {
            try {
                // 检测应用/Activity 切换，处理 resetMatch
                val oldPackage = state.currentPackage
                val oldActivity = state.currentActivity

                if (oldPackage != currentPackage || oldActivity != currentActivity) {
                    // 应用或 Activity 发生变化
                    DebugLogger.d(TAG, "应用/Activity 切换: $oldPackage/$oldActivity -> $currentPackage/$currentActivity")

                    // 检查每个规则是否需要重置
                    for (rule in state.rules) {
                        if (rule.shouldReset(oldPackage, oldActivity, currentPackage, currentActivity)) {
                            DebugLogger.d(TAG, "规则 '${rule.name}' 需要重置 (resetMatch=${rule.resetMatch})")
                            state.resetRule(rule)

                            // 如果规则有 key，从 matchedKeys 中移除
                            if (rule.key != null) {
                                state.matchedKeys.remove(rule.key)
                                DebugLogger.d(TAG, "  移除已匹配的 key: ${rule.key}")
                            }
                        }
                    }

                    // 更新当前的应用和 Activity
                    state.currentPackage = currentPackage
                    state.currentActivity = currentActivity
                }

                // 匹配规则
                for (rule in state.rules) {
                    val ruleState = state.getRuleState(rule)

                    // 检查规则状态
                    if (!ruleState.shouldTrigger()) {
                        continue
                    }

                    // 检查前置规则 (preRules) - 必须是最后触发的规则
                    if (rule.preKeys.isNotEmpty()) {
                        val lastTrigger = state.lastTriggerRule
                        if (lastTrigger == null || lastTrigger.key !in rule.preKeys) {
                            DebugLogger.d(TAG, "规则 '${rule.name}' 的前置规则未触发 (preKeys=${rule.preKeys}, lastTriggerKey=${lastTrigger?.key})")
                            continue
                        }
                    }

                    // 检查应用匹配
                    if (rule.appId != null && rule.appId != currentPackage) {
                        continue
                    }

                    // 检查 Activity 匹配
                    if (!matchActivity(rule.activityIds, rule.excludeActivityIds, currentActivity)) {
                        continue
                    }

                    // 获取匹配选项
                    val matchOption = MatchOption(fastQuery = rule.fastQuery ?: false)

                    // 查询匹配的节点 - 先尝试 anyMatches
                    var matchedNode = queryRuleSelectors(rootNode, rule.anyMatches, matchOption, false)
                        ?: queryRuleSelectors(rootNode, rule.matches, matchOption, true)

                    if (matchedNode == null) {
                        continue
                    }

                    // 检查排除条件
                    if (queryRuleSelectors(rootNode, rule.excludeMatches, matchOption, false) != null) {
                        continue
                    }
                    if (rule.excludeAllMatches.isNotEmpty()) {
                        val allExcluded = rule.excludeAllMatches.all { selector ->
                            queryRuleSelectors(rootNode, listOf(selector), matchOption, false) == null
                        }
                        if (!allExcluded) {
                            continue
                        }
                    }

                    // 记录匹配
                    ruleState.recordMatch(t)

                    // 如果规则有 key，添加到 matchedKeys
                    if (rule.key != null) {
                        state.matchedKeys.add(rule.key)
                        DebugLogger.d(TAG, "规则 '${rule.name}' 匹配成功，添加 key: ${rule.key}")
                    }

                    // 处理触发延迟
                    if (ruleState.actionDelay > 0) {
                        ruleState.startActionDelay(t)
                        val job = triggerScope.launch {
                            delay(ruleState.actionDelay)
                            performTrigger(context, state, rule, ruleState, matchedNode)
                        }
                        ruleState.actionDelayJob = job
                    } else {
                        performTrigger(context, state, rule, ruleState, matchedNode)
                    }
                    break // 触发后退出规则循环
                }
            } catch (e: Exception) {
                DebugLogger.e(TAG, "处理工作流 '${state.trigger.workflowName}' 时出错", e)
            }
        }
    }

    /**
     * 匹配 Activity
     */
    private fun matchActivity(
        activityIds: List<String>?,
        excludeActivityIds: List<String>?,
        currentActivity: String
    ): Boolean {
        // 检查排除
        if (excludeActivityIds != null) {
            if (excludeActivityIds.any { pattern ->
                    pattern == currentActivity || pattern == "*" || currentActivity.contains(pattern)
                }) {
                return false
            }
        }

        // 如果没有指定 activityIds，则匹配所有
        if (activityIds == null) return true

        // 检查是否匹配
        return activityIds.any { pattern ->
            pattern == currentActivity || pattern == "*" || currentActivity.contains(pattern)
        }
    }

    /**
     * 查询规则选择器匹配的节点
     * @param rootNode 根节点
     * @param selectors 选择器列表
     * @param matchOption 匹配选项
     * @param requireAll 是否要求全部匹配
     * @return 匹配的节点或 null
     */
    private fun queryRuleSelectors(
        rootNode: AccessibilityNodeInfo,
        selectors: List<Selector>,
        matchOption: MatchOption,
        requireAll: Boolean
    ): AccessibilityNodeInfo? {
        if (selectors.isEmpty()) return null

        return if (requireAll) {
            // 全部必须匹配
            var resultNode: AccessibilityNodeInfo? = null
            for (selector in selectors) {
                resultNode = transform.querySelectorAll(rootNode, selector, matchOption).firstOrNull()
                    ?: return null
            }
            resultNode
        } else {
            // 任一匹配即可
            for (selector in selectors) {
                transform.querySelectorAll(rootNode, selector, matchOption).firstOrNull()?.let {
                    return it
                }
            }
            null
        }
    }

    /**
     * 查询所有匹配的节点
     */
    private fun queryAllMatchedNodes(
        rootNode: AccessibilityNodeInfo,
        rule: ResolvedGKDRule
    ): List<AccessibilityNodeInfo> {
        val matchOption = MatchOption(fastQuery = rule.fastQuery ?: false)
        val nodes = mutableSetOf<AccessibilityNodeInfo>()

        // 添加 anyMatches 匹配的节点
        for (selector in rule.anyMatches) {
            nodes.addAll(transform.querySelectorAll(rootNode, selector, matchOption))
        }

        // 添加 matches 匹配的节点
        for (selector in rule.matches) {
            nodes.addAll(transform.querySelectorAll(rootNode, selector, matchOption))
        }

        return nodes.toList()
    }

    /**
     * 执行触发
     */
    private fun performTrigger(
        context: Context,
        state: GKDTriggerState,
        rule: ResolvedGKDRule,
        ruleState: RuleExecutionState,
        node: AccessibilityNodeInfo
    ) {
        if (triggerStates.none { it === state } || !ruleState.shouldTrigger()) {
            return
        }

        // 更新状态
        ruleState.recordTrigger(System.currentTimeMillis())

        // 更新最后触发的规则（用于 preRules 检查）
        state.lastTriggerRule = rule

        // 创建 VScreenElement
        val element = VScreenElement.fromAccessibilityNode(node, calculateDepth(node))

        // 查询所有匹配的节点
        val allNodes = queryAllMatchedNodes(node, rule)
        val allElements = allNodes.map { VScreenElement.fromAccessibilityNode(it, calculateDepth(it)) }

        DebugLogger.d(
            TAG,
            "GKD订阅触发: 规则=${rule.name}, " +
                    "element=${element.asString()}, " +
                    "key=${rule.key}, " +
                    "actionCount=${ruleState.actionCount}"
        )

        executeTrigger(
            context = context,
            trigger = state.trigger,
            triggerData = GKDTriggerData(
                element = element,
                allElements = allElements,
                ruleName = rule.name,
                ruleGroup = rule.groupName
            )
        )
    }

    /**
     * 创建 Transform 实例
     */
    private fun createTransform(): Transform<AccessibilityNodeInfo> {
        return Transform(
            getAttr = { target, name ->
                when (target) {
                    is QueryContext<*> -> when (name) {
                        "prev" -> target.prev
                        "current" -> target.current
                        else -> getNodeAttr(target.current as AccessibilityNodeInfo, name)
                    }
                    is AccessibilityNodeInfo -> getNodeAttr(target, name)
                    else -> null
                }
            },
            getInvoke = getInvoke@{ target, name, args ->
                when (target) {
                    is QueryContext<*> -> getNodeInvoke(target.current as AccessibilityNodeInfo, name, args)
                    is AccessibilityNodeInfo -> getNodeInvoke(target, name, args)
                    else -> null
                }
            },
            getName = { node -> node.className?.toString() },
            getChildren = { node ->
                sequence {
                    for (i in 0 until node.childCount) {
                        node.getChild(i)?.let { yield(it) }
                    }
                }
            },
            getParent = { node -> node.parent },
            traverseFastQueryDescendants = { rootNode, fastQueryList ->
                fastQueryDescendants(rootNode, fastQueryList)
            }
        )
    }

    /**
     * 快速查询后代节点 - 使用 Android Accessibility API
     */
    private fun fastQueryDescendants(
        rootNode: AccessibilityNodeInfo,
        fastQueryList: List<FastQuery>
    ): Sequence<AccessibilityNodeInfo> {
        return sequence {
            for (fq in fastQueryList) {
                when (fq) {
                    is FastQuery.Text -> {
                        // 使用 findAccessibilityNodeInfosByText
                        val nodes = rootNode.findAccessibilityNodeInfosByText(fq.value)
                        for (node in nodes) {
                            // 验证节点是否是 rootNode 的后代
                            if (isDescendantOf(rootNode, node)) {
                                yield(node)
                            }
                        }
                    }
                    is FastQuery.Id -> {
                        // 使用 findAccessibilityNodeInfosByViewId
                        val nodes = rootNode.findAccessibilityNodeInfosByViewId(fq.value)
                        for (node in nodes) {
                            // 验证节点是否是 rootNode 的后代
                            if (isDescendantOf(rootNode, node)) {
                                yield(node)
                            }
                        }
                    }
                    is FastQuery.Vid -> {
                        // vid 需要拼接包名
                        val pkg = rootNode.packageName?.toString()
                        val vid = if (pkg != null && fq.value.startsWith(pkg)) {
                            fq.value
                        } else if (pkg != null) {
                            "$pkg:id/${fq.value}"
                        } else {
                            fq.value
                        }
                        val nodes = rootNode.findAccessibilityNodeInfosByViewId(vid)
                        DebugLogger.d(TAG, "fastQuery vid=$vid, 找到 ${nodes.size} 个节点")
                        for (node in nodes) {
                            // 验证节点是否是 rootNode 的后代
                            if (isDescendantOf(rootNode, node)) {
                                DebugLogger.d(TAG, "  ✓ 节点是后代，添加到候选: ${node.viewIdResourceName}")
                                yield(node)
                            } else {
                                DebugLogger.d(TAG, "  ✗ 节点不是后代，跳过: ${node.viewIdResourceName}")
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 检查节点是否是另一个节点的后代
     */
    private fun isDescendantOf(ancestor: AccessibilityNodeInfo, node: AccessibilityNodeInfo): Boolean {
        if (ancestor == node) return false
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            val parent = current.parent
            if (parent == ancestor) return true
            // 防止无限循环（虽然理论上不应该发生）
            if (parent == node) break
            current = parent
        }
        return false
    }

    /**
     * 获取节点属性
     */
    private fun getNodeAttr(node: AccessibilityNodeInfo, name: String): Any? {
        return when (name) {
            "id" -> node.viewIdResourceName
            "vid" -> {
                // vid 处理：提取 viewIdResourceName 中的简短形式
                val id = node.viewIdResourceName ?: return null
                val pkg = node.packageName?.toString()
                if (pkg != null && id.startsWith(pkg) && id.contains(":id/")) {
                    id.substringAfterLast(":id/")
                } else {
                    id
                }
            }

            "name", "class", "className" -> node.className?.toString()
            "text" -> node.text?.toString()
            "desc", "contentDescription" -> node.contentDescription?.toString()

            "clickable" -> node.isClickable
            "focusable" -> node.isFocusable
            "checkable" -> node.isCheckable
            "checked" -> {
                // 使用 compatChecked 逻辑
                when (node.isChecked) {
                    true -> true
                    false -> false
                    else -> null  // CHECKED_STATE_PARTIAL
                }
            }

            "editable" -> node.isEditable
            "longClickable" -> node.isLongClickable
            "visibleToUser" -> node.isVisibleToUser
            "scrollable" -> node.isScrollable
            "selected" -> node.isSelected
            "focused" -> node.isFocused

            "childCount" -> node.childCount

            "index" -> getNodeIndex(node)

            else -> null
        }
    }

    /**
     * 获取节点在父节点中的索引
     */
    private fun getNodeIndex(node: AccessibilityNodeInfo): Int {
        val parent = node.parent ?: return -1
        for (i in 0 until parent.childCount) {
            if (parent.getChild(i) == node) {
                return i
            }
        }
        return -1
    }

    private fun getNodeInvoke(node: AccessibilityNodeInfo, name: String, args: List<Any>): Any? {
        return when (name) {
            "getChild" -> {
                val index = args.firstOrNull()?.toString()?.toIntOrNull() ?: 0
                if (index in 0 until node.childCount) node.getChild(index) else null
            }
            "getParent" -> node.parent
            else -> null
        }
    }

    private fun calculateDepth(node: AccessibilityNodeInfo): Int {
        var depth = 0
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            current = current.parent
            depth++
        }
        return depth
    }
}
