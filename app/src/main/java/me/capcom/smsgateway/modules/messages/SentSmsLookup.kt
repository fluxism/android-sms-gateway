package me.capcom.smsgateway.modules.messages

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.Telephony.Sms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.capcom.smsgateway.helpers.SubscriptionsHelper

/** Evidence from the phone's sent folder, never inferred from RESULT_OK alone. */
fun interface SentSmsLookup {
    enum class Result { Complete, Pending, Ambiguous, Unavailable }

    suspend fun find(phone: String, body: String, processedAt: Long, simNumber: Int?): Result
}

internal class AndroidSentSmsLookup(private val context: Context) : SentSmsLookup {
    override suspend fun find(
        phone: String,
        body: String,
        processedAt: Long,
        simNumber: Int?,
    ): SentSmsLookup.Result = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext SentSmsLookup.Result.Unavailable
        }
        val subscription = if (simNumber != null) {
            SubscriptionsHelper.getSubscriptionId(context, simNumber - 1)
                ?: return@withContext SentSmsLookup.Result.Unavailable
        } else null

        // DATE is the original send time. DATE_SENT can change when the delivery
        // report arrives, possibly hours later. Keep pending rows in the match
        // set so a completed earlier copy cannot win a tie.
        val selection = "${Sms.CREATOR} = ? AND ${Sms.DATE} BETWEEN ? AND ?" +
            if (subscription != null) " AND ${Sms.SUBSCRIPTION_ID} = ?" else ""
        val args = listOfNotNull(
            context.packageName,
            (processedAt - WINDOW_MS).toString(),
            (processedAt + WINDOW_MS).toString(),
            subscription?.toString(),
        )
        context.contentResolver.query(
            Sms.Sent.CONTENT_URI,
            arrayOf(Sms.ADDRESS, Sms.BODY, Sms.STATUS),
            selection, args.toTypedArray(), null
        )?.use { rows -> match(rows, phone, body) } ?: SentSmsLookup.Result.Unavailable
    }

    internal fun match(rows: Cursor, phone: String, body: String): SentSmsLookup.Result {
        var match: SentSmsLookup.Result? = null
        while (rows.moveToNext()) {
            if (rows.getString(0) != phone || rows.getString(1) != body) continue
            if (match != null) return SentSmsLookup.Result.Ambiguous
            // Cursor.getInt also yields zero for SQL NULL on some devices.
            match = when {
                rows.isNull(2) -> SentSmsLookup.Result.Unavailable
                rows.getInt(2) == Sms.STATUS_COMPLETE -> SentSmsLookup.Result.Complete
                rows.getInt(2) == Sms.STATUS_PENDING -> SentSmsLookup.Result.Pending
                else -> SentSmsLookup.Result.Unavailable
            }
        }
        return match ?: SentSmsLookup.Result.Pending
    }

    private companion object {
        const val WINDOW_MS = 3_000L
    }
}
