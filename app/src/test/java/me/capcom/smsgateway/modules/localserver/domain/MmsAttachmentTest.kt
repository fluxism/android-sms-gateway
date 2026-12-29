package me.capcom.smsgateway.modules.localserver.domain

import com.google.gson.Gson
import me.capcom.smsgateway.modules.localserver.domain.messages.PostMessageRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MmsAttachmentTest {
    private fun attachment(fields: String) = Gson().fromJson(
        """{"phoneNumbers":["+15555550100"],"mmsMessage":{"attachments":[
            {"contentType":"image/png",$fields}
        ]}}""",
        PostMessageRequest::class.java
    ).validate().mmsMessage!!.attachments.single()

    @Test
    fun acceptsEitherAttachmentSource() {
        assertEquals("aGk=", attachment(""""data":"aGk="""").data)
        assertEquals("https://example.com/a.png", attachment(""""url":"https://example.com/a.png"""").url)
    }

    @Test
    fun rejectsMissingOrAmbiguousSource() {
        assertThrows(IllegalArgumentException::class.java) { attachment(""""data":null""") }
        assertThrows(IllegalArgumentException::class.java) {
            attachment(""""data":"aGk=","url":"https://example.com/a.png"""")
        }
    }
}
