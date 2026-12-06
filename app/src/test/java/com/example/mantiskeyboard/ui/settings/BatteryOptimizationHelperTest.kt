package com.example.mantiskeyboard.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryOptimizationHelperTest {

    @Test
    fun detectOemFamily_identifiesOppoColorOsFamily() {
        assertEquals(OemFamily.OPPO_COLOROS, BatteryOptimizationHelper.detectOemFamily("OPPO", "OPPO"))
        assertEquals(OemFamily.OPPO_COLOROS, BatteryOptimizationHelper.detectOemFamily("realme", "realme"))
        assertEquals(OemFamily.OPPO_COLOROS, BatteryOptimizationHelper.detectOemFamily("OnePlus", "OnePlus"))
        assertEquals(OemFamily.OPPO_COLOROS, BatteryOptimizationHelper.detectOemFamily("OPLUS", "oplus"))
    }

    @Test
    fun detectOemFamily_identifiesHonorMagicOsFamily() {
        assertEquals(OemFamily.HONOR_MAGICOS, BatteryOptimizationHelper.detectOemFamily("HONOR", "HONOR"))
        assertEquals(OemFamily.HONOR_MAGICOS, BatteryOptimizationHelper.detectOemFamily("HUAWEI", "HUAWEI"))
    }

    @Test
    fun detectOemFamily_identifiesOtherMajorOemsAndGeneric() {
        assertEquals(OemFamily.XIAOMI_HYPEROS, BatteryOptimizationHelper.detectOemFamily("Xiaomi", "Redmi"))
        assertEquals(OemFamily.XIAOMI_HYPEROS, BatteryOptimizationHelper.detectOemFamily("Xiaomi", "POCO"))
        assertEquals(OemFamily.SAMSUNG, BatteryOptimizationHelper.detectOemFamily("samsung", "samsung"))
        assertEquals(OemFamily.VIVO, BatteryOptimizationHelper.detectOemFamily("vivo", "iQOO"))
        assertEquals(OemFamily.GENERIC, BatteryOptimizationHelper.detectOemFamily("Google", "google"))
        assertEquals(OemFamily.GENERIC, BatteryOptimizationHelper.detectOemFamily("", ""))
    }

    @Test
    fun getOemAutoLaunchComponents_providesCandidatesForAggressiveOems() {
        assertTrue(BatteryOptimizationHelper.getOemAutoLaunchComponents(OemFamily.OPPO_COLOROS).isNotEmpty())
        assertTrue(BatteryOptimizationHelper.getOemAutoLaunchComponents(OemFamily.HONOR_MAGICOS).isNotEmpty())
        assertTrue(BatteryOptimizationHelper.getOemAutoLaunchComponents(OemFamily.XIAOMI_HYPEROS).isNotEmpty())
        assertTrue(BatteryOptimizationHelper.getOemAutoLaunchComponents(OemFamily.SAMSUNG).isNotEmpty())
        assertTrue(BatteryOptimizationHelper.getOemAutoLaunchComponents(OemFamily.VIVO).isNotEmpty())
        assertTrue(BatteryOptimizationHelper.getOemAutoLaunchComponents(OemFamily.GENERIC).isEmpty())
    }
}
