// 文件: main/java/com/chaomixian/vflow/ui/webview/WebViewUiLogic.kt
// 描述: 确认界面的纯展示逻辑（不依赖 Android 类，可在 JVM 中单测）。
//
// File: main/java/com/chaomixian/vflow/ui/webview/WebViewUiLogic.kt
// Description: Pure presentation logic of the confirmation screen (no
//      Android dependencies, unit-testable on the JVM).

package com.chaomixian.vflow.ui.webview

import com.chaomixian.vflow.core.workflow.module.network.webview.WebViewUrlPolicy

/**
 * 确认界面（非后台模式）的纯展示逻辑。
 *
 * Pure presentation logic of the confirmation screen (non-headless mode).
 */
object WebViewUiLogic {

    private const val MAX_SUBTITLE_CHARS = 80

    /**
     * 标题栏永远显示真实 URL（去掉 userinfo 与 fragment，保留
     * scheme/host/port/path/query），页面 `<title>` 不得替换 host。
     *
     * The app bar always shows the real URL (userinfo and fragment removed;
     * scheme/host/port/path/query kept); the page `<title>` may never
     * replace the host.
     */
    fun displayUrl(url: String?): String = WebViewUrlPolicy.sanitizeForDisplay(url)

    /** 页面标题只作为副标题显示，并限制长度。
     *  The page title is shown only as a bounded subtitle. */
    fun pageSubtitle(pageTitle: String?): String {
        val title = pageTitle?.trim().orEmpty()
        return if (title.length <= MAX_SUBTITLE_CHARS) title else title.take(MAX_SUBTITLE_CHARS) + "…"
    }

    fun isHttps(url: String?): Boolean = WebViewUrlPolicy.isHttps(url)

    /** 只有页面加载完成且中继链结束才允许确认。
     *  Confirmation is allowed only after page load finished and the relay
     *  chain ended. */
    fun canConfirm(pageFinished: Boolean, relayChainActive: Boolean): Boolean =
        pageFinished && !relayChainActive
}
