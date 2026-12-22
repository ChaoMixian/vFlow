package com.chaomixian.vflow.extension

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RejectedModuleFormatterTest {
    @Test
    fun `built-in conflict is labelled separately`() {
        val display = RejectedModuleFormatter.format(
            RejectedModule(
                moduleId = "vflow.device.click",
                providerPackage = "com.example.provider",
                providerClassName = "ProviderService",
                reason = "模块 ID 'vflow.device.click' 已被内建模块占用",
                existingModuleSource = "com.chaomixian.vflow.core.workflow.module.device.ClickModule"
            )
        )

        assertEquals(RejectedModuleConflict.BUILT_IN, display.conflict)
        assertEquals("vflow.device.click", display.moduleId)
        assertEquals("com.example.provider/ProviderService", display.providerLabel)
        assertEquals(
            "com.chaomixian.vflow.core.workflow.module.device.ClickModule",
            display.existingSource
        )
        assertNull(display.existingProviderLabel)
    }

    @Test
    fun `provider conflict exposes both provider identities`() {
        val display = RejectedModuleFormatter.format(
            RejectedModule(
                moduleId = "shared.module",
                providerPackage = "com.example.z",
                providerClassName = "ZProvider",
                reason = "模块 ID 'shared.module' 已被排序靠前的 provider 占用",
                existingModuleSource = "external provider com.example.a/AProvider",
                existingProviderPackage = "com.example.a",
                existingProviderClassName = "AProvider"
            )
        )

        assertEquals(RejectedModuleConflict.EXTERNAL_PROVIDER, display.conflict)
        assertEquals("com.example.z/ZProvider", display.providerLabel)
        assertEquals("com.example.a/AProvider", display.existingProviderLabel)
        assertEquals("com.example.a", display.existingProviderPackage)
        assertEquals("AProvider", display.existingProviderClassName)
    }

    @Test
    fun `empty list formats to empty list`() {
        assertTrue(RejectedModuleFormatter.formatAll(emptyList()).isEmpty())
    }

    @Test
    fun `unknown rejection without an existing source stays unknown`() {
        val display = RejectedModuleFormatter.format(
            RejectedModule(
                moduleId = "orphan.module",
                providerPackage = "com.example.provider",
                providerClassName = "ProviderService",
                reason = "模块 ID 在加载过程中已被注册"
            )
        )

        assertEquals(RejectedModuleConflict.UNKNOWN, display.conflict)
    }
}
