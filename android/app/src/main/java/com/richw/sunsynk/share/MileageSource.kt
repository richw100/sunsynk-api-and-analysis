package com.richw.sunsynk.share

import android.content.Context
import android.net.Uri
import com.richw.sunsynk.analysis.OdoPoint

/**
 * Both cars' odometer readings from the OBD app (com.richw.konaobd), through its provider guarded
 * by the signature permission `com.richw.konaobd.permission.READ_MILEAGE`.
 */
object MileageSource {
    val POINTS: Uri = Uri.parse("content://com.richw.konaobd.mileage/points")

    fun load(context: Context): Result<List<OdoPoint>> = runCatching {
        context.contentResolver.query(POINTS, null, null, null, null)?.use { c ->
            fun col(n: String) = c.getColumnIndexOrThrow(n)
            val out = ArrayList<OdoPoint>()
            while (c.moveToNext()) {
                out += OdoPoint(
                    car = c.getString(col("car")),
                    timeMs = c.getLong(col("time_ms")),
                    miles = c.getDouble(col("miles")),
                    source = c.getString(col("source")),
                    note = c.getString(col("note")) ?: "",
                    socPct = col("soc_pct").let { if (c.isNull(it)) null else c.getDouble(it) },
                )
            }
            out
        } ?: throw Exception("The OBD app isn't installed, or hasn't granted this app its mileage")
    }
}
