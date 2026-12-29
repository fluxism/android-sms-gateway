package me.capcom.smsgateway.modules.gateway

import me.capcom.smsgateway.modules.messages.providers.FakeKeyValueStorage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayTransportTest {
    private val storage = FakeKeyValueStorage()
    private val settings = GatewaySettings(storage)
    private val device = GatewayApi.DeviceRegisterResponse("id", "token", "login", null)

    @Test
    fun pairedPhoneResumesStreamUntilFirebaseRegisters() {
        settings.registrationInfo = device
        assertFalse(settings.shouldUseSse)
        settings.enabled = true
        assertTrue(settings.shouldUseSse)
        settings.fcmToken = "registered"
        assertFalse(settings.shouldUseSse)
        storage.set("notification_channel", "SSE_ONLY")
        assertTrue(settings.shouldUseSse)
    }

    @Test
    fun missingRegistrationCannotStartStream() {
        settings.enabled = true
        assertFalse(settings.shouldUseSse)
        settings.registrationInfo = device.copy(token = "")
        assertFalse(settings.shouldUseSse)
    }
}
