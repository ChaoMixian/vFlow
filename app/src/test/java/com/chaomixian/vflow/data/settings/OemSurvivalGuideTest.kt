package com.chaomixian.vflow.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OemSurvivalGuideTest {

    @Test
    fun `xiaomi manufacturer exposes all checklist items and candidates`() {
        val guide = OemSurvivalGuide.forManufacturer("Xiaomi", "Redmi")

        assertEquals(OemFamily.XIAOMI, guide.family)
        assertEquals("Xiaomi / Redmi", guide.vendorName)
        assertEquals(OemSurvivalItemType.entries.toSet(), guide.items.map { it.type }.toSet())

        val autostart = guide.items.first { it.type == OemSurvivalItemType.AUTOSTART }
        assertTrue(
            autostart.intentCandidates.any {
                it.componentPackage == "com.miui.securitycenter" &&
                    it.componentClass == "com.miui.permcenter.autostart.AutoStartManagementActivity"
            }
        )

        val associated = guide.items.first { it.type == OemSurvivalItemType.ASSOCIATED_START }
        assertTrue(associated.intentCandidates.any { it.packageNameExtraKey == "extra_pkgname" })
    }

    @Test
    fun `redmi brand alone is detected as xiaomi`() {
        val guide = OemSurvivalGuide.forManufacturer("unknown", "Redmi")

        assertEquals(OemFamily.XIAOMI, guide.family)
    }

    @Test
    fun `oppo realme and oneplus map to coloros`() {
        listOf("OPPO", "realme", "OnePlus").forEach { manufacturer ->
            val guide = OemSurvivalGuide.forManufacturer(manufacturer, null)

            assertEquals(manufacturer, OemFamily.COLOR_OS, guide.family)
            assertTrue(guide.items.any { it.type == OemSurvivalItemType.AUTOSTART })
            assertTrue(
                guide.items.first { it.type == OemSurvivalItemType.AUTOSTART }
                    .intentCandidates.isNotEmpty()
            )
        }
    }

    @Test
    fun `vivo and iqoo map to vivo guide`() {
        listOf("vivo", "iQOO").forEach { manufacturer ->
            val guide = OemSurvivalGuide.forManufacturer(manufacturer, null)

            assertEquals(manufacturer, OemFamily.VIVO, guide.family)
            assertTrue(
                guide.items.first { it.type == OemSurvivalItemType.AUTOSTART }
                    .intentCandidates.any { it.componentPackage == "com.vivo.permissionmanager" }
            )
        }
    }

    @Test
    fun `huawei and honor map to huawei guide`() {
        listOf("HUAWEI", "HONOR").forEach { manufacturer ->
            val guide = OemSurvivalGuide.forManufacturer(manufacturer, null)

            assertEquals(manufacturer, OemFamily.HUAWEI, guide.family)
            assertTrue(guide.items.any { it.type == OemSurvivalItemType.AUTOSTART })
            assertTrue(guide.items.none { it.type == OemSurvivalItemType.BACKGROUND_POPUP })
        }
    }

    @Test
    fun `unknown vendor only exposes generic power saving item`() {
        val guide = OemSurvivalGuide.forManufacturer("Samsung", "Galaxy")

        assertEquals(OemFamily.GENERIC, guide.family)
        assertEquals("Unknown", guide.vendorName)
        assertEquals(listOf(OemSurvivalItemType.POWER_SAVING), guide.items.map { it.type })
        assertTrue(guide.items.single().intentCandidates.isEmpty())
    }

    @Test
    fun `blank and null identity falls back to generic guide`() {
        listOf(
            OemSurvivalGuide.forManufacturer(null, null),
            OemSurvivalGuide.forManufacturer("  ", "")
        ).forEach { guide ->
            assertEquals(OemFamily.GENERIC, guide.family)
        }
    }

    @Test
    fun `manufacturer and brand matching ignores case and surrounding spaces`() {
        val guide = OemSurvivalGuide.forManufacturer("  xIaOmI ", "  POCO ")

        assertEquals(OemFamily.XIAOMI, guide.family)
    }

    @Test
    fun `oem candidates are explicit intents or actions`() {
        val guides = listOf(
            OemSurvivalGuide.forManufacturer("Xiaomi", null),
            OemSurvivalGuide.forManufacturer("OPPO", null),
            OemSurvivalGuide.forManufacturer("vivo", null),
            OemSurvivalGuide.forManufacturer("Huawei", null)
        )

        guides.flatMap { it.items }.flatMap { it.intentCandidates }.forEach { candidate ->
            assertTrue(
                !candidate.action.isNullOrBlank() ||
                    (!candidate.componentPackage.isNullOrBlank() &&
                        !candidate.componentClass.isNullOrBlank())
            )
        }
    }
}
