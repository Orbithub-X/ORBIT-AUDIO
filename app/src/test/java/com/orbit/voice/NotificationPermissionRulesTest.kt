package com.orbit.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPermissionRulesTest {
    @Test fun preAndroid13DoesNotRequireRuntimeNotificationPermission() {
        assertFalse(NotificationPermissionRules.requiresRuntimeRequest(32))
        assertFalse(NotificationPermissionRules.shouldRequest(32, false))
        assertTrue(NotificationPermissionRules.ordinaryNotificationsAllowed(32, false))
    }

    @Test fun android13AndLaterRequireGrantForOrdinaryNotifications() {
        assertTrue(NotificationPermissionRules.requiresRuntimeRequest(33))
        assertTrue(NotificationPermissionRules.shouldRequest(33, false))
        assertFalse(NotificationPermissionRules.ordinaryNotificationsAllowed(33, false))
        assertFalse(NotificationPermissionRules.shouldRequest(34, true))
        assertTrue(NotificationPermissionRules.ordinaryNotificationsAllowed(34, true))
    }
}
