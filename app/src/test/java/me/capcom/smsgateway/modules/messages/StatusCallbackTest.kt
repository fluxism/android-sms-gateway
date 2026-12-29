package me.capcom.smsgateway.modules.messages

import android.app.Activity
import android.content.Intent
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import me.capcom.smsgateway.domain.ProcessingState
import me.capcom.smsgateway.modules.messages.providers.*
import me.capcom.smsgateway.receivers.EventsReceiver
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusCallbackTest {
    private val phone = "+15555550100"
    private val dao = FakeMessagesDao().apply {
        seed("test", ProcessingState.Processed, listOf(phone to ProcessingState.Processed))
    }
    private val machine = fakeMachine(dao)
    private val service = MessagesService(
        fakeContext(), fakeMessagesSettings(), dao, fakeRepository(dao, machine),
        machine, fakeLogsService(), SendMessageProviderFactory(emptyList())
    )

    private fun callback(event: String) = mockk<Intent>(relaxed = true) {
        every { action } returns event
        every { dataString } returns "test|$phone"
        every { data } returns mockk<Uri>()
        every { extras } returns null
        every { getStringExtra("format") } returns null
        every { hasExtra("uri") } returns false
    }

    @Test
    fun successfulCallbackWithoutUriExtraAdvancesOnce() = runTest {
        val intent = callback(EventsReceiver.ACTION_SENT)
        repeat(2) { service.processStateIntent(intent, Activity.RESULT_OK) }
        assertEquals(ProcessingState.Sent, dao.recipientState("test", phone))
    }

    @Test
    fun missingDeliveryPduDoesNotCrashOrInventDelivery() = runTest {
        service.processStateIntent(callback(EventsReceiver.ACTION_SENT), Activity.RESULT_OK)
        service.processStateIntent(callback(EventsReceiver.ACTION_DELIVERED), Activity.RESULT_OK)
        assertEquals(ProcessingState.Sent, dao.recipientState("test", phone))
    }
}
