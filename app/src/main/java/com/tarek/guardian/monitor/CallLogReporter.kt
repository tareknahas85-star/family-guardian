package com.tarek.guardian.monitor

import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import androidx.core.content.ContextCompat
import com.tarek.guardian.data.CallRecord
import com.tarek.guardian.data.FirebaseRepo

/**
 * Reads call-log METADATA only: number, direction, time, duration.
 * Audio recording of calls is not possible on modern Android.
 */
object CallLogReporter {
    private const val PREFS = "call_log_prefs"
    private const val KEY_LAST_TS = "last_ts"

    fun reportRecent(ctx: Context, code: String) {
        if (ContextCompat.checkSelfPermission(
                ctx, android.Manifest.permission.READ_CALL_LOG
            ) != PackageManager.PERMISSION_GRANTED
        ) return

        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var lastTs = sp.getLong(KEY_LAST_TS, 0L)
        if (lastTs == 0L) {
            // First run: only look back 24 hours instead of uploading years of history.
            lastTs = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            sp.edit().putLong(KEY_LAST_TS, lastTs).apply()
        }

        val cols = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION
        )
        val cursor = ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            cols,
            "${CallLog.Calls.DATE} > ?",
            arrayOf(lastTs.toString()),
            "${CallLog.Calls.DATE} ASC"
        ) ?: return

        var newest = lastTs
        cursor.use { c ->
            val iNum = c.getColumnIndex(CallLog.Calls.NUMBER)
            val iType = c.getColumnIndex(CallLog.Calls.TYPE)
            val iDate = c.getColumnIndex(CallLog.Calls.DATE)
            val iDur = c.getColumnIndex(CallLog.Calls.DURATION)
            while (c.moveToNext()) {
                val date = c.getLong(iDate)
                FirebaseRepo.reportCall(
                    code,
                    CallRecord(
                        number = c.getString(iNum) ?: "",
                        type = typeName(c.getInt(iType)),
                        ts = date,
                        durationSec = c.getLong(iDur)
                    )
                )
                if (date > newest) newest = date
            }
        }
        if (newest > lastTs) {
            sp.edit().putLong(KEY_LAST_TS, newest).apply()
        }
    }

    private fun typeName(t: Int) = when (t) {
        CallLog.Calls.INCOMING_TYPE -> "incoming"
        CallLog.Calls.OUTGOING_TYPE -> "outgoing"
        CallLog.Calls.MISSED_TYPE -> "missed"
        CallLog.Calls.REJECTED_TYPE -> "rejected"
        else -> "other"
    }
}
