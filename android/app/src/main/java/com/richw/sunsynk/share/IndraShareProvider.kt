package com.richw.sunsynk.share

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import java.io.File

/**
 * Read-only share of the cached Indra sessions with the OBD app. Guarded by the signature
 * permission `com.richw.sunsynk.permission.READ_INDRA`, so only apps signed with the same key
 * can read it. Nothing else from this app (credentials, tokens, other data) is reachable.
 *
 *  content://com.richw.sunsynk.indra/sessions          one row per session (see [SESSION_COLUMNS])
 *  content://com.richw.sunsynk.indra/telemetry/{id}    time_ms, power_kw for one session
 */
class IndraShareProvider : ContentProvider() {
    companion object {
        const val AUTHORITY = "com.richw.sunsynk.indra"
        val SESSION_COLUMNS = arrayOf(
            "id", "start_ms", "end_ms", "energy_kwh", "cost_gbp",
            "power_on_ms", "power_off_ms", "peak_kw", "telemetry_kwh",
        )
    }

    private val dir get() = File(context!!.filesDir, "indraData")

    override fun onCreate() = true

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?,
    ): Cursor? {
        val seg = uri.pathSegments
        return when {
            seg == listOf("sessions") -> MatrixCursor(SESSION_COLUMNS).apply {
                IndraShare.sessions(dir).forEach { s ->
                    addRow(arrayOf<Any?>(s.id, s.startMs, s.endMs, s.energyKwh, s.costGbp,
                        s.powerOnMs, s.powerOffMs, s.peakKw, s.telemetryKwh))
                }
            }
            seg.size == 2 && seg[0] == "telemetry" -> MatrixCursor(arrayOf("time_ms", "power_kw")).apply {
                IndraShare.telemetry(dir, seg[1]).forEach { addRow(arrayOf<Any?>(it.timeMs, it.powerKw)) }
            }
            else -> null
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("read-only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("read-only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("read-only")
}
