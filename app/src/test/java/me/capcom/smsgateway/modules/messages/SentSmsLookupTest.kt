package me.capcom.smsgateway.modules.messages

import android.database.Cursor
import android.provider.Telephony.Sms
import io.mockk.every
import io.mockk.mockk
import me.capcom.smsgateway.modules.messages.SentSmsLookup.Result
import me.capcom.smsgateway.modules.messages.providers.fakeContext
import org.junit.Assert.assertEquals
import org.junit.Test

class SentSmsLookupTest {
    private val lookup = AndroidSentSmsLookup(fakeContext())
    private data class Row(val status: Int?, val address: String = "123", val text: String = "hello")

    private fun match(vararg rows: Row): Result {
        val cursor = mockk<Cursor>()
        var index = -1
        every { cursor.moveToNext() } answers { ++index < rows.size }
        every { cursor.getString(0) } answers { rows[index].address }
        every { cursor.getString(1) } answers { rows[index].text }
        every { cursor.isNull(2) } answers { rows[index].status == null }
        every { cursor.getInt(2) } answers { rows[index].status ?: 0 }
        return lookup.match(cursor, "123", "hello")
    }

    @Test
    fun requiresOneExactMatchIncludingTextAndFullRecipient() {
        val wrongPhone = Row(0, address = "0123")
        val wrongText = Row(0, text = "Hello")
        assertEquals(Result.Pending, match(wrongPhone, wrongText))
        assertEquals(Result.Complete, match(wrongPhone, Row(Sms.STATUS_COMPLETE), wrongText))
        assertEquals(Result.Ambiguous, match(Row(0), Row(0)))
        assertEquals(Result.Ambiguous, match(Row(Sms.STATUS_PENDING), Row(0)))
    }

    @Test
    fun neverInterpretsNullUnknownOrFailedStatusAsComplete() {
        assertEquals(Result.Pending, match())
        assertEquals(Result.Pending, match(Row(Sms.STATUS_PENDING)))
        for (status in listOf(null, Sms.STATUS_NONE, Sms.STATUS_FAILED, 1)) {
            assertEquals(Result.Unavailable, match(Row(status)))
        }
    }
}
