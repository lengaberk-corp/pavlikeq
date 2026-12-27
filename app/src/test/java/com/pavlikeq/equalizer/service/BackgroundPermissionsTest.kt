package com.pavlikeq.equalizer.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundPermissionsTest {

    @Test
    fun detectOemFamilyRecognizesMajorVendors() {
        assertEquals(OemFamily.XIAOMI, OemFamily.detect("Xiaomi", "Redmi"))
        assertEquals(OemFamily.XIAOMI, OemFamily.detect("POCO", "poco"))
        assertEquals(OemFamily.HUAWEI, OemFamily.detect("HUAWEI", "honor"))
        assertEquals(OemFamily.SAMSUNG, OemFamily.detect("samsung", "samsung"))
        assertEquals(OemFamily.ONEPLUS, OemFamily.detect("OnePlus", "OnePlus"))
        assertEquals(OemFamily.OPPO_REALME, OemFamily.detect("OPPO", "realme"))
        assertEquals(OemFamily.VIVO, OemFamily.detect("vivo", "iQOO"))
        assertEquals(OemFamily.ASUS, OemFamily.detect("asus", "ASUS"))
        assertEquals(OemFamily.MEIZU, OemFamily.detect("Meizu", "meizu"))
        assertEquals(OemFamily.TRANSSION, OemFamily.detect("TECNO", "Infinix"))
        assertEquals(OemFamily.GENERIC, OemFamily.detect("Google", "google"))
    }

    @Test
    fun permissionStatusCountsMissingEssentialItems() {
        val allGoodGeneric = PermissionStatus(
            notificationsGranted = true,
            ignoringBatteryOptimizations = true,
            backgroundRestricted = false,
            oemFamily = OemFamily.GENERIC,
            oemAutoStartAcknowledged = false
        )
        assertTrue(allGoodGeneric.allEssentialGranted)
        assertEquals(0, allGoodGeneric.missingEssentialCount)
        assertFalse(allGoodGeneric.hasSystemBackgroundWarning)

        val xiaomiMissingAll = PermissionStatus(
            notificationsGranted = false,
            ignoringBatteryOptimizations = false,
            backgroundRestricted = true,
            oemFamily = OemFamily.XIAOMI,
            oemAutoStartAcknowledged = false
        )
        assertFalse(xiaomiMissingAll.allEssentialGranted)
        assertEquals(4, xiaomiMissingAll.missingEssentialCount)
        assertTrue(xiaomiMissingAll.hasSystemBackgroundWarning)
        assertTrue(xiaomiMissingAll.oemAutoStartNeedsAttention)

        val xiaomiOnlyAutoStartLeft = xiaomiMissingAll.copy(
            notificationsGranted = true,
            ignoringBatteryOptimizations = true,
            backgroundRestricted = false
        )
        assertEquals(1, xiaomiOnlyAutoStartLeft.missingEssentialCount)
        assertFalse(xiaomiOnlyAutoStartLeft.hasSystemBackgroundWarning)
        assertTrue(xiaomiOnlyAutoStartLeft.oemAutoStartNeedsAttention)

        val xiaomiAck = xiaomiOnlyAutoStartLeft.copy(oemAutoStartAcknowledged = true)
        assertTrue(xiaomiAck.allEssentialGranted)
        assertEquals(0, xiaomiAck.missingEssentialCount)
    }
}
