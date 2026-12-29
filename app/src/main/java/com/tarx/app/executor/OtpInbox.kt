package com.tarx.app.executor

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Waits up to 30 s for a fresh login code. The code stays on the phone. */
object OtpInbox {
    suspend fun await(c: Context): String {
        PhoneOps.need(c, android.Manifest.permission.READ_SMS, "Reading texts")
        repeat(15) {
            val texts = withContext(Dispatchers.IO) {
                val out = ArrayList<OtpCode.Text>()
                c.contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("body", "date"), null, null, "date DESC")?.use { cur ->
                    while (cur.moveToNext() && out.size < 10) out += OtpCode.Text(cur.getString(0).orEmpty(), cur.getLong(1))
                }
                out
            }
            when (val r = OtpCode.pick(texts)) {
                is OtpCode.Found -> return r.code
                OtpCode.Payment -> throw StepFailure("NOT FILLED: this is a payment or bank code. The user must type it.")
                OtpCode.None -> delay(2000)
            }
        }
        throw StepFailure("FAILED: no login code arrived by SMS.")
    }
}
