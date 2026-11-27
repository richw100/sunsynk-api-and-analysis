package com.richw.sunsynk.share

import android.content.Context
import android.net.Uri

/** One car's measured driving in a month from the OBD app: battery-side miles and net kWh. */
data class MeasuredMonth(val car: String, val month: String, val miles: Double, val kwh: Double, val segments: Int) {
    val milesPerKwh get() = miles / kwh
}

/**
 * Each car's measured mi/kWh by month from the OBD app (com.richw.konaobd): its odometer against
 * the battery's net energy (discharged less regen) over driving with no charge in it. Same
 * provider and signature permission as [MileageSource].
 */
object DrivingEfficiencySource {
    val EFFICIENCY: Uri = Uri.parse("content://com.richw.konaobd.mileage/efficiency")
    /** A month needs this much measured driving to stand in for the setting. */
    const val MIN_MILES = 150.0

    fun load(context: Context): Result<List<MeasuredMonth>> = runCatching {
        context.contentResolver.query(EFFICIENCY, null, null, null, null)?.use { c ->
            fun col(n: String) = c.getColumnIndexOrThrow(n)
            val out = ArrayList<MeasuredMonth>()
            while (c.moveToNext()) {
                out += MeasuredMonth(c.getString(col("car")), c.getString(col("month")), c.getDouble(col("miles")),
                    c.getDouble(col("kwh")), c.getInt(col("segments")))
            }
            out
        } ?: throw Exception("The OBD app isn't installed or is out of date")
    }

    /** car → "yyyy-MM" → mi/kWh, for months with at least [MIN_MILES] measured. */
    fun byMonth(months: List<MeasuredMonth>): Map<String, Map<String, Double>> =
        months.filter { it.miles >= MIN_MILES && it.kwh > 0 }.groupBy { it.car }
            .mapValues { (_, l) -> l.associate { it.month to it.milesPerKwh } }
}
