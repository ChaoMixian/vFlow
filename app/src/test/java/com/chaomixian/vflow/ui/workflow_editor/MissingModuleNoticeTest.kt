package com.chaomixian.vflow.ui.workflow_editor

import com.chaomixian.vflow.extension.RejectedModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MissingModuleNoticeTest {
    @Test
    fun `missing module without rejection is reported as not installed`() {
        val notices = MissingModuleNoticeFormatter.collectMissing(
            moduleIds = listOf("missing.module"),
            isRegistered = { false },
            rejectedModules = emptyList()
        )

        val notice = notices.single()
        assertEquals("missing.module", notice.moduleId)
        assertEquals(MissingModuleReason.NOT_INSTALLED, notice.reason)
        assertNull(notice.rejectedModule)
    }

    @Test
    fun `missing module with rejection keeps rejection details`() {
        val rejected = RejectedModule(
            moduleId = "shared.module",
            providerPackage = "com.example.z",
            providerClassName = "ZProvider",
            reason = "模块 ID 'shared.module' 已被排序靠前的 provider 占用",
            existingModuleSource = "external provider com.example.a/AProvider",
            existingProviderPackage = "com.example.a",
            existingProviderClassName = "AProvider"
        )

        val notices = MissingModuleNoticeFormatter.collectMissing(
            moduleIds = listOf("shared.module"),
            isRegistered = { false },
            rejectedModules = listOf(rejected)
        )

        val notice = notices.single()
        assertEquals(MissingModuleReason.REJECTED, notice.reason)
        assertEquals("com.example.z/ZProvider", notice.rejectedModule?.providerLabel)
        assertEquals("com.example.a/AProvider", notice.rejectedModule?.existingProviderLabel)
    }

    @Test
    fun `registered modules produce no notices`() {
        val notices = MissingModuleNoticeFormatter.collectMissing(
            moduleIds = listOf("known.module", "missing.module"),
            isRegistered = { it == "known.module" },
            rejectedModules = emptyList()
        )

        assertEquals(listOf("missing.module"), notices.map { it.moduleId })
    }

    @Test
    fun `empty workflow formatting stays empty`() {
        assertTrue(
            MissingModuleNoticeFormatter.collectMissing(
                moduleIds = emptyList(),
                isRegistered = { false },
                rejectedModules = emptyList()
            ).isEmpty()
        )
    }
}
