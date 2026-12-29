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
        seed("test", ProcessingState.Processed, listOf(phone to ProcessingState.Processed), processedAt = 1234L)
    }
    private val machine = fakeMachine(dao)
    private var result = SentSmsLookup.Result.Unavailable
    private var attempts = 0
    private var lookup: suspend () -> SentSmsLookup.Result = { result }
    private val service = MessagesService(
        fakeContext(), fakeMessagesSettings(), dao, fakeRepository(dao, machine),
        machine, fakeLogsService(), SendMessageProviderFactory(emptyList()),
        SentSmsLookup { destination, text, processedAt, _ ->
            assertEquals(phone, destination)
            assertEquals("test message", text)
            assertEquals(1234L, processedAt)
            attempts++
            lookup()
        }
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

    @Test
    fun completedProviderRowConfirmsAnEmptyReportOnce() = runTest {
        result = SentSmsLookup.Result.Complete
        service.processStateIntent(callback(EventsReceiver.ACTION_SENT), Activity.RESULT_OK)
        val report = callback(EventsReceiver.ACTION_DELIVERED)
        repeat(2) { service.processStateIntent(report, Activity.RESULT_OK) }
        assertEquals(ProcessingState.Delivered, dao.recipientState("test", phone))
        assertEquals(ProcessingState.Delivered, dao.storedState("test"))
        assertEquals(1, attempts)
    }

    @Test
    fun waitsBrieflyForProviderUpdate() = runTest {
        lookup = { if (attempts < 3) SentSmsLookup.Result.Pending else SentSmsLookup.Result.Complete }
        service.processStateIntent(callback(EventsReceiver.ACTION_SENT), Activity.RESULT_OK)
        service.processStateIntent(callback(EventsReceiver.ACTION_DELIVERED), Activity.RESULT_OK)
        assertEquals(3, attempts)
        assertEquals(ProcessingState.Delivered, dao.storedState("test"))
    }

    @Test
    fun uncertainOrUnreadableProviderLeavesSentAlone() = runTest {
        service.processStateIntent(callback(EventsReceiver.ACTION_SENT), Activity.RESULT_OK)
        val report = callback(EventsReceiver.ACTION_DELIVERED)
        result = SentSmsLookup.Result.Pending
        service.processStateIntent(report, Activity.RESULT_OK)
        assertEquals(3, attempts)
        result = SentSmsLookup.Result.Ambiguous
        service.processStateIntent(report, Activity.RESULT_OK)
        lookup = { throw SecurityException("Read denied") }
        service.processStateIntent(report, Activity.RESULT_OK)
        assertEquals(5, attempts)
        assertEquals(ProcessingState.Sent, dao.storedState("test"))
    }

    @Test
    fun failedDeliveryCallbackNeverConsultsProvider() = runTest {
        result = SentSmsLookup.Result.Complete
        service.processStateIntent(callback(EventsReceiver.ACTION_DELIVERED), Activity.RESULT_CANCELED)
        assertEquals(0, attempts)
        assertEquals(ProcessingState.Failed, dao.storedState("test"))
    }

    @Test
    fun skipsEncryptedOrUnrequestedReportsAndUnknownRecipients() = runTest {
        val report = callback(EventsReceiver.ACTION_DELIVERED)
        val original = dao.messages.getValue("test")
        dao.messages["test"] = original.copy(isEncrypted = true)
        service.processStateIntent(report, Activity.RESULT_OK)
        dao.messages["test"] = original.copy(withDeliveryReport = false)
        service.processStateIntent(report, Activity.RESULT_OK)
        dao.messages["test"] = original
        every { report.dataString } returns "test|other"
        service.processStateIntent(report, Activity.RESULT_OK)
        assertEquals(0, attempts)
    }
}
