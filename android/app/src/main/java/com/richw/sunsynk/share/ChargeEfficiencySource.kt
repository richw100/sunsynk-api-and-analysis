package com.richw.sunsynk.share

import android.content.Context
import android.net.Uri
import com.richw.sunsynk.analysis.ChargeEfficiency

/**
 * Each home charge's charging efficiency from the OBD app (com.richw.konaobd): measured where it
 * read the car either side, else its fitted charging model's estimate. Same provider and signature
 * permission as [MileageSource]; the figures are as of the last time the OBD app was opened.
 */
object ChargeEfficiencySource {
    val CHARGES: Uri = Uri.parse("content://com.richw.konaobd.mileage/charges")

    fun load(context: Context): Result<List<ChargeEfficiency>> = runCatching {
        context.contentResolver.query(CHARGES, null, null, null, null)?.use { c ->
            fun col(n: String) = c.getColumnIndexOrThrow(n)
            fun long(n: String) = col(n).let { if (c.isNull(it)) null else c.getLong(it) }
            val out = ArrayList<ChargeEfficiency>()
            while (c.moveToNext()) {
                out += ChargeEfficiency(
                    id = c.getString(col("id")),
                    car = col("car").let { if (c.isNull(it)) null else c.getString(it) },
                    startMs = c.getLong(col("start_ms")),
                    endMs = long("end_ms"), powerOnMs = long("power_on_ms"), powerOffMs = long("power_off_ms"),
                    wallKwh = c.getDouble(col("wall_kwh")),
                    efficiency = c.getDouble(col("efficiency")),
                    basis = c.getString(col("basis")),
                )
            }
            out
        } ?: throw Exception("The OBD app isn't installed, or hasn't granted this app its charges")
    }
}
