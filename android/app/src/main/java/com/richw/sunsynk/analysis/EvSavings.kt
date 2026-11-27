package com.richw.sunsynk.analysis

import com.google.gson.JsonParser
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Settings for the EV-vs-petrol comparison (config.json "evSavings"). */
data class EvSavingsConfig(
    val mpg: Double = 50.0,                 // the petrol car it replaces (UK gallons)
    val milesPerKwh: Double = 3.9,          // the EVs, as the car reports it (battery side)
    val chargeEfficiency: Double = 0.9,     // AC charging: kWh into the battery per kWh at the charger
    /** Seasonal change in [milesPerKwh] (fraction): mid-July is this much above it, mid-January this
     *  much below, on a cosine through the year; [milesPerKwh] stays the annual average. 0 = flat. */
    val seasonalSwing: Double = 0.0,
    /** Use each home charge's own efficiency from the OBD app, where it has one, instead of [chargeEfficiency]. */
    val perChargeEfficiency: Boolean = true,
    /** Each car its own mi/kWh and swing ([cars]): home charging is split between the cars by the OBD
     *  app's charge assignments; anything it hasn't assigned uses [milesPerKwh] and [seasonalSwing]. */
    val perCarMileage: Boolean = false,
    val cars: List<CarMileage> = emptyList(),
    /** For a car's month with enough measured driving in the OBD app, its measured mi/kWh instead. */
    val measuredMilesPerKwh: Boolean = false,
    /** Seasonal change in the petrol car's mpg for home-charged miles (fraction, same cosine as
     *  [seasonalSwing]: best mid-July, worst mid-January). Public charging keeps [publicMpg] flat. */
    val mpgSwing: Double = 0.0,
    /** First month ("yyyy-MM") of the odometer mileage check; null = the month after the first one charged. */
    val mileageFrom: String? = null,
    /** Charging the charger never saw (e.g. before it was fitted), from bills: one entry per month. */
    val beforeCharger: List<ExtraCharge> = emptyList(),
    /** One-off EV credits (e.g. a supplier's free-miles bonus), taken off that month's charging cost. */
    val credits: List<EvCredit> = emptyList(),
    /** £ per € for public charging receipts in euros. */
    val eurToGbp: Double = 0.85,
    /** Public charging's own comparison (as ElectroFind's Trip tab): the petrol car's mpg (null =
     *  [mpg]) and a fixed fuel price per litre in [publicFuelCurrency] (null = local supermarket prices). */
    val publicMpg: Double? = null,
    /** Public charging miles per kWh at the charger (ElectroFind's evMilesPerKwh; null = milesPerKwh × chargeEfficiency). */
    val publicMilesPerKwh: Double? = null,
    val publicFuelPrice: Double? = null,
    val publicFuelCurrency: String = "GBP",
    /** Public charges without an Electroverse receipt (other networks), added by hand or from ElectroFind. */
    val customCharges: List<CustomCharge> = emptyList(),
    /** Money repaid for EV miles (e.g. per-mile expenses): covers public charging; the rest is profit. */
    val reimbursements: List<Reimbursement> = emptyList(),
    /** Edits laid over downloaded Electroverse receipts (by receipt pk), so they survive a re-download. */
    val receiptEdits: List<ReceiptEdit> = emptyList(),
)

/** Changes to one Electroverse receipt: null fields keep the receipt's own value. */
data class ReceiptEdit(val pk: Int, val date: String? = null, val name: String? = null, val kwh: Double? = null,
                       val cost: Double? = null, val currency: String? = null, val excluded: Boolean = false,
                       override val mpg: Double? = null, override val milesPerKwh: Double? = null,
                       override val fuelPrice: Double? = null, override val fuelCurrency: String? = null,
                       override val fuelNote: String? = null) : ChargeComparison

/** One public charge for the editable list: an Electroverse receipt (with any edit applied, [pk]
 *  set) or a custom charge ([customId] set). Cost in [currency]. */
data class PublicRow(val pk: Int?, val customId: String?, val date: String, val name: String, val kwh: Double,
                     val cost: Double, val currency: String, val excluded: Boolean, val edited: Boolean = false,
                     override val mpg: Double? = null, override val milesPerKwh: Double? = null,
                     override val fuelPrice: Double? = null, override val fuelCurrency: String? = null,
                     override val fuelNote: String? = null,
                     /** Share of [kwh] that reached the battery ([MileageFit.toBattery]). */
                     val toBattery: Double = MileageFit.DC_TO_BATTERY) : ChargeComparison {
    val source get() = if (pk != null) "Electroverse" else "Other"
}

/** A public charge with no Electroverse receipt; cost in [currency] ("GBP"/"EUR"), idle fees included. */
data class CustomCharge(val id: String, val date: String, val name: String, val kwh: Double, val cost: Double,
                        val currency: String = "GBP", val excluded: Boolean = false,
                        override val mpg: Double? = null, override val milesPerKwh: Double? = null,
                        override val fuelPrice: Double? = null, override val fuelCurrency: String? = null,
                        override val fuelNote: String? = null,
                        /** "DC" (rapid; the default), "AC" (the car's own charger), or "battery" ([kwh] worked
                         *  out from the car's own charge level, so already battery-side). */
                        val chargeType: String? = null) : ChargeComparison

/** One charge's own comparison: petrol mpg, EV miles per kWh at the charger, and fuel price per litre
 *  in [fuelCurrency] (with [fuelNote] saying where it came from); null = the public defaults. */
interface ChargeComparison {
    val mpg: Double?; val milesPerKwh: Double?; val fuelPrice: Double?; val fuelCurrency: String?; val fuelNote: String?
}

/** ElectroFind Trip tab settings: £ per €, petrol mpg, petrol £ per litre. */
data class ElectroFindSettings(val eurToGbp: Double?, val mpg: Double?, val fuelPrice: Double?, val milesPerKwh: Double? = null)

/** Money repaid for EV miles, £; with [miles] and [ratePence] when entered as a mileage claim (amount = miles × rate). */
data class Reimbursement(val id: String, val date: String, val amount: Double, val note: String = "",
                         val miles: Double? = null, val ratePence: Double? = null)

data class ExtraCharge(val month: String, val kwh: Double, val rate: Double,   // rate p/kWh inc VAT
                       /** Which car, where known ("kona", "fiat500e"), and the day ("yyyy-MM-dd"; else mid-month). */
                       val car: String? = null, val date: String? = null)

/** One car's battery-side mi/kWh (the year's average) and seasonal swing (fraction). */
data class CarMileage(val car: String, val milesPerKwh: Double, val seasonalSwing: Double,
                      /** The petrol car it replaced: its mpg for home-charged miles (null = [EvSavingsConfig.mpg]). */
                      val mpg: Double? = null)

data class EvCredit(val month: String, val amount: Double, val note: String = "")   // £ inc VAT

/** One day of home charging: kWh at the charger and what it cost (£, incl. export given up). */
data class EvDay(val date: String, val kwh: Double, val cost: Double, val public: Boolean = false,
                 val mpg: Double? = null, val milesPerKwh: Double? = null, val pence: Double? = null,   // per-charge overrides
                 /** That day's charging efficiency (pack ÷ wall kWh) from the OBD app; null = the setting. */
                 val efficiency: Double? = null,
                 /** Each car's share of the day's kWh ("" = not assigned), from the OBD app; null = unknown. */
                 val cars: Map<String, Double>? = null,
                 /** A public charge: the share of its kWh that reached the battery. */
                 val toBattery: Double? = null,
                 /** What to call it in the month's breakdown (a public charge's place; else worked out). */
                 val label: String? = null)

/** One row of a month's breakdown: a home charging day, a public charge or a before-the-charger month. */
data class ChargeDetail(
    val date: String, val label: String, val public: Boolean, val beforeCharger: Boolean,
    val kwh: Double, val cost: Double, val miles: Double, val litres: Double, val petrolCost: Double,
    /** Petrol price used, p/litre, and where it came from ("charge" = its own, "local", "national…"). */
    val pence: Double, val priceSource: String,
    /** Each car's share of a home day's charging, where the OBD app split it. */
    val cars: Map<String, Double>? = null,
    /** Charging efficiency used (home), or the share into the battery (public). */
    val efficiency: Double? = null,
) {
    val saved get() = petrolCost - cost
}

/** One home charge's charging efficiency from the OBD app: measured, or its fitted model's estimate. */
data class ChargeEfficiency(val id: String, val car: String?, val startMs: Long, val endMs: Long?,
                            val powerOnMs: Long?, val powerOffMs: Long?, val wallKwh: Double,
                            val efficiency: Double, val basis: String)

data class EvMonth(
    val month: String, val kwh: Double, val miles: Double, val evCost: Double,
    val litres: Double, val petrolCost: Double, val localDays: Int, val days: Int,
    val credit: Double = 0.0,        // one-off credits this month, £ (already taken off netCost)
    val publicKwh: Double = 0.0, val publicMiles: Double = 0.0,   // the public-charging share of the above
    val publicCost: Double = 0.0, val publicPetrolCost: Double = 0.0,
    val reimbursed: Double = 0.0,    // repaid for EV miles this month, £ (taken off netCost)
) {
    val netCost get() = evCost - credit - reimbursed
    val saved get() = petrolCost - netCost
    val pencePerLitre get() = if (litres > 0) petrolCost * 100 / litres else 0.0
}

data class PetrolPrice(val date: String, val pence: Double, val source: String)

/** A mileage repayment, for information only: a petrol car would have been paid the same, so it
 *  doesn't change the EV-vs-petrol total (the charging for its miles is already counted there).
 *  [petrolCost] = its miles at [pence]/litre and [mpg] (a public charge that day, else home);
 *  [chargingCost] = its miles at that month's EV £/mile. EV profit − petrol profit = the EV saving
 *  on those miles, which the total already holds. */
data class RepaymentCalc(val repayment: Reimbursement, val petrolCost: Double?, val pence: Double?, val mpg: Double?,
                         val priceFrom: String, val chargingCost: Double?) {
    val evProfit get() = chargingCost?.let { repayment.amount - it }
    val petrolProfit get() = petrolCost?.let { repayment.amount - it }
    val evSaving get() = if (petrolCost != null && chargingCost != null) petrolCost - chargingCost else null
}

data class EvSavingsResult(
    val months: List<EvMonth>,
    val offset: Double?,            // local supermarkets minus the national average, p/litre
    val offsetWeeks: Int,
    val latest: PetrolPrice?,
    /** How each repayment was counted (see [EvSavings.calculate]). */
    val repayments: List<RepaymentCalc> = emptyList(),
    /** Month ("yyyy-MM") to its charges, oldest first. */
    val details: Map<String, List<ChargeDetail>> = emptyMap(),
) {
    private fun sum(ms: List<EvMonth>) = EvMonth("", ms.sumOf { it.kwh }, ms.sumOf { it.miles }, ms.sumOf { it.evCost },
        ms.sumOf { it.litres }, ms.sumOf { it.petrolCost }, ms.sumOf { it.localDays }, ms.sumOf { it.days },
        ms.sumOf { it.credit }, ms.sumOf { it.publicKwh }, ms.sumOf { it.publicMiles }, ms.sumOf { it.publicCost },
        ms.sumOf { it.publicPetrolCost }, ms.sumOf { it.reimbursed })
    val total get() = sum(months)
    /** Repayments that covered public charging, and the excess over it (profit), over [ms]. */
    fun repaid(ms: List<EvMonth> = months): Pair<Double, Double> {
        val r = ms.sumOf { it.reimbursed }; val c = ms.sumOf { it.publicCost }
        return Pair(minOf(r, c), maxOf(0.0, r - c))
    }
    /** The last 12 complete months before [today]'s month. */
    fun last12(today: LocalDate = LocalDate.now()): EvMonth {
        val end = today.withDayOfMonth(1)
        val from = end.minusMonths(12).toString().substring(0, 7)
        return sum(months.filter { it.month >= from && it.month < end.toString().substring(0, 7) })
    }
}

/**
 * Home EV charging vs a petrol car doing the same miles. Miles = charger kWh × charging
 * efficiency × miles/kWh; petrol = miles / mpg × 4.54609 litres at the day's local supermarket
 * price: the mean of the configured stations' E10 prices (each held from its last change) on
 * days at least [minStations] of them have a price, else the national weekly average (DESNZ)
 * plus the mean local − national gap over the weeks both exist.
 */
object EvSavings {
    const val LITRES_PER_GALLON = 4.54609
    val ZONE: ZoneId = ZoneId.of("Europe/London")

    /** Each saved analysis day's charging: EV import half-hours at the period's off-peak (inside
     *  its window) or peak rate, plus solar into the car at the export rate (the export given
     *  up), as the analysis's EV cost. Charger days before the first analysis day (from Indra's
     *  daily totals) are priced at the first period's off-peak rate. */
    fun evDays(history: HistoryDays, indraDaily: Map<String, Double> = emptyMap()): List<EvDay> {
        val out = mutableListOf<EvDay>()
        for ((date, v) in history.days) {
            val p = history.periods.firstOrNull { date >= it.dateFrom && date <= it.dateTo } ?: continue
            val (a, b) = windowSlots(p.window)
            var kwh = 0.0
            var cost = 0.0
            for (k in 0 until 48) {
                val ev = v[48 + k] / 1000.0
                kwh += ev
                cost += ev * (if (inWindow(k, a, b)) p.offPeak else p.peak) / 100
            }
            if (v.size >= 240) {
                val solar = (192 until 240).sumOf { v[it] } / 1000.0
                kwh += solar
                cost += solar * p.export / 100
            }
            if (kwh > 0) out.add(EvDay(date, kwh, cost))
        }
        val first = history.days.keys.minOrNull()
        val firstPeriod = history.periods.minByOrNull { it.dateFrom }
        if (first != null && firstPeriod != null) {
            for ((date, kwh) in indraDaily) if (date < first && kwh > 0)
                out.add(EvDay(date, kwh, kwh * firstPeriod.offPeak / 100))
        }
        return out.sortedBy { it.date }
    }

    private fun windowSlots(window: String): Pair<Int, Int> {
        fun slot(t: String) = t.substring(0, 2).toInt() * 2 + (if (t.substring(3, 5).toInt() >= 30) 1 else 0)
        val (a, b) = window.split("-")
        return Pair(slot(a), slot(b))
    }

    private fun inWindow(k: Int, a: Int, b: Int) = if (a <= b) k in a until b else (k >= a || k < b)

    /** Public charging receipts as EV days (local start date, £: GBP as billed, EUR at [eurToGbp];
     *  other currencies are left out). */
    fun publicDays(charges: List<com.richw.sunsynk.api.PublicCharge>, eurToGbp: Double,
                   custom: List<CustomCharge> = emptyList(), edits: List<ReceiptEdit> = emptyList()): List<EvDay> {
        fun gbp(v: Double, cur: String) = when (cur) { "GBP" -> v; "EUR" -> v * eurToGbp; else -> null }
        return publicRows(charges, custom, edits).filter { !it.excluded && it.kwh > 0 }.mapNotNull { r ->
            gbp(r.cost, r.currency)?.let {
                EvDay(r.date, r.kwh, it, public = true, mpg = r.mpg, milesPerKwh = r.milesPerKwh,
                    pence = r.fuelPrice?.let { p -> p * 100 * (if (r.fuelCurrency == "EUR") eurToGbp else 1.0) },
                    toBattery = r.toBattery, label = r.name)
            }
        }
    }

    /** Every public charge, receipts (edits applied) and custom, newest first. */
    fun publicRows(charges: List<com.richw.sunsynk.api.PublicCharge>, custom: List<CustomCharge>,
                   edits: List<ReceiptEdit>): List<PublicRow> {
        val byPk = edits.associateBy { it.pk }
        val receipts = charges.map { c ->
            val e = byPk[c.pk]
            PublicRow(c.pk, null, e?.date ?: c.start.atZone(ZONE).toLocalDate().toString(),
                e?.name ?: listOf(c.operator, c.address).filter { it.isNotBlank() }.joinToString(", "),
                e?.kwh ?: c.kwh, e?.cost ?: c.gross, e?.currency ?: c.currency, e?.excluded ?: false, edited = e != null,
                mpg = e?.mpg, milesPerKwh = e?.milesPerKwh, fuelPrice = e?.fuelPrice, fuelCurrency = e?.fuelCurrency,
                fuelNote = e?.fuelNote,
                toBattery = MileageFit.receiptToBattery(c.kwh, c.start, c.end))
        }
        val others = custom.map { PublicRow(null, it.id, it.date, it.name, it.kwh, it.cost, it.currency, it.excluded,
            mpg = it.mpg, milesPerKwh = it.milesPerKwh, fuelPrice = it.fuelPrice, fuelCurrency = it.fuelCurrency,
            fuelNote = it.fuelNote, toBattery = MileageFit.customToBattery(it.chargeType)) }
        return (receipts + others).sortedByDescending { it.date }
    }

    /** Indra's daily kWh from the cached monthly reports (indraData/month-YYYY-MM.json). */
    fun indraDailyKwh(dir: File): Map<String, Double> {
        val out = sortedMapOf<String, Double>()
        val files = dir.listFiles()?.filter { Regex("month-\\d{4}-\\d{2}\\.json").matches(it.name) } ?: return out
        for (f in files) {
            val reports = runCatching { JsonParser.parseString(f.readText()).asJsonObject.getAsJsonArray("dailyReports") }
                .getOrNull() ?: continue
            for (r in reports) {
                val o = r.asJsonObject
                val date = o.get("date")?.asString?.take(10) ?: continue
                out[date] = o.getAsJsonObject("totals")?.get("energyImportedKwh")?.asDouble ?: 0.0
            }
        }
        return out
    }

    /** {date: (stations priced, mean p/litre)} from each station's price changes, each held
     *  from its change until the next, for [from]..[to] (local dates). */
    fun localDaily(stations: Map<String, List<Pair<Instant, Double>>>, from: LocalDate, to: LocalDate,
                   zone: ZoneId = ZONE): Map<String, Pair<Int, Double>> {
        val byDay = sortedMapOf<String, MutableList<Double>>()
        for (changes in stations.values) {
            val sorted = changes.filter { it.second in 100.0..250.0 }.sortedBy { it.first }
            var i = 0
            var cur: Double? = null
            var d = from
            while (!d.isAfter(to)) {
                while (i < sorted.size && !sorted[i].first.atZone(zone).toLocalDate().isAfter(d)) cur = sorted[i++].second
                cur?.let { byDay.getOrPut(d.toString()) { mutableListOf() }.add(it) }
                d = d.plusDays(1)
            }
        }
        return byDay.mapValues { (_, v) -> Pair(v.size, v.average()) }
    }

    /** DESNZ weekly road fuel CSV → [(week date, ULSP pump p/litre)], oldest first. */
    fun parseNational(csv: String): List<Pair<LocalDate, Double>> {
        val fmt = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")
        return csv.lineSequence().drop(1).mapNotNull { line ->
            val cols = line.trim().trimStart('﻿').split(",")
            if (cols.size < 2) return@mapNotNull null
            val date = runCatching { LocalDate.parse(cols[0].trim(), fmt) }.getOrNull() ?: return@mapNotNull null
            val p = cols[1].trim().toDoubleOrNull() ?: return@mapNotNull null
            Pair(date, p)
        }.sortedBy { it.first }.toList()
    }

    /** Mean (local − national) over national weeks with a well-covered local price. */
    fun offset(national: List<Pair<LocalDate, Double>>, local: Map<String, Pair<Int, Double>>,
               minStations: Int): Pair<Double, Int>? {
        val diffs = national.mapNotNull { (d, p) -> local[d.toString()]?.takeIf { it.first >= minStations }?.let { it.second - p } }
        return if (diffs.isEmpty()) null else Pair(diffs.average(), diffs.size)
    }

    fun minStations(stationCount: Int) = maxOf(1, (2 * stationCount + 2) / 3)

    fun petrolPrice(date: String, national: List<Pair<LocalDate, Double>>, local: Map<String, Pair<Int, Double>>,
                    offset: Double?, minStations: Int): PetrolPrice? {
        local[date]?.takeIf { it.first >= minStations }?.let { return PetrolPrice(date, it.second, "local") }
        val d = LocalDate.parse(date)
        val week = national.lastOrNull { !it.first.isAfter(d) } ?: return null
        return PetrolPrice(date, week.second + (offset ?: 0.0), if (offset != null) "national-adjusted" else "national")
    }

    /** Estimated petrol cost (£) of one public charge's miles: kWh × mi/kWh, at its mpg and fuel price
     *  (per-charge, else the public defaults, else [localPence] for its date). */
    fun publicRowPetrol(r: PublicRow, cfg: EvSavingsConfig, localPence: Double?): Double? {
        val mpk = r.milesPerKwh ?: cfg.publicMilesPerKwh ?: cfg.chargeEfficiency * milesPerKwhOn(cfg, r.date)
        val mpg = r.mpg ?: cfg.publicMpg ?: cfg.mpg
        val pence = r.fuelPrice?.let { it * 100 * (if (r.fuelCurrency == "EUR") cfg.eurToGbp else 1.0) }
            ?: publicPence(cfg) ?: localPence ?: return null
        return r.kwh * mpk / mpg * LITRES_PER_GALLON * pence / 100
    }

    /**
     * Each local date's charging efficiency from [charges]: every charge's wall kWh is spread evenly
     * over the time the charger delivered power (else plug-in to unplug) and split between dates,
     * then each date's efficiency is its pack kWh ÷ its wall kWh.
     */
    fun dailyEfficiency(charges: List<ChargeEfficiency>, zone: ZoneId = ZONE): Map<String, Double> {
        val wall = HashMap<String, Double>(); val pack = HashMap<String, Double>()
        for (c in charges) {
            if (c.wallKwh <= 0 || c.efficiency !in 0.5..1.0) continue
            val a = c.powerOnMs ?: c.startMs
            val b = (c.powerOffMs ?: c.endMs)?.takeIf { it > a } ?: a
            var t = a
            while (true) {
                val day = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
                val next = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val end = minOf(next, b)
                val share = if (b == a) 1.0 else (end - t).toDouble() / (b - a)
                val k = day.toString()
                wall[k] = (wall[k] ?: 0.0) + c.wallKwh * share
                pack[k] = (pack[k] ?: 0.0) + c.wallKwh * share * c.efficiency
                if (end >= b) break
                t = end
            }
        }
        return wall.filterValues { it > 0 }.mapValues { (k, w) -> pack.getValue(k) / w }
    }

    /** Each local date's split of home charging between the cars ("" = not assigned): wall kWh spread
     *  over each charge's time as in [dailyEfficiency], as shares of the date's total. */
    fun dailyCarShares(charges: List<ChargeEfficiency>, zone: ZoneId = ZONE): Map<String, Map<String, Double>> {
        val wall = HashMap<String, HashMap<String, Double>>()
        for (c in charges) {
            if (c.wallKwh <= 0) continue
            val a = c.powerOnMs ?: c.startMs
            val b = (c.powerOffMs ?: c.endMs)?.takeIf { it > a } ?: a
            var t = a
            while (true) {
                val day = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
                val next = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val end = minOf(next, b)
                val share = if (b == a) 1.0 else (end - t).toDouble() / (b - a)
                val m = wall.getOrPut(day.toString()) { HashMap() }
                m[c.car ?: ""] = (m[c.car ?: ""] ?: 0.0) + c.wallKwh * share
                if (end >= b) break
                t = end
            }
        }
        return wall.mapValues { (_, m) -> val tot = m.values.sum(); m.mapValues { it.value / tot } }.filterValues { it.isNotEmpty() }
    }

    /** A mi/kWh averaging [base] over the year, with [swing] applied on [date]. */
    fun seasonal(base: Double, swing: Double, date: String): Double {
        if (swing == 0.0) return base
        val day = runCatching { LocalDate.parse(date.take(10)).dayOfYear }.getOrNull() ?: return base
        return base * (1 + swing * Math.cos(2 * Math.PI * (day - SEASON_PEAK_DAY) / 365.25))
    }

    /**
     * [car]'s mi/kWh on [date]: its measured month from [measured] (car → "yyyy-MM" → mi/kWh) if that's
     * switched on and there is one, else its own setting if per-car is on, else the shared setting.
     */
    fun milesPerKwhFor(cfg: EvSavingsConfig, car: String?, date: String,
                       measured: Map<String, Map<String, Double>> = emptyMap()): Double {
        if (!car.isNullOrEmpty()) {
            if (cfg.measuredMilesPerKwh) measured[car]?.get(date.take(7))?.let { return it }
            if (cfg.perCarMileage) cfg.cars.firstOrNull { it.car == car }?.let { return seasonal(it.milesPerKwh, it.seasonalSwing, date) }
        }
        return milesPerKwhOn(cfg, date)
    }

    /** The petrol car [car]'s EV replaced: its mpg on [date] (its own if per-car is on, else the shared one), with the swing. */
    fun mpgFor(cfg: EvSavingsConfig, car: String?, date: String): Double {
        val base = (if (cfg.perCarMileage && !car.isNullOrEmpty()) cfg.cars.firstOrNull { it.car == car }?.mpg else null) ?: cfg.mpg
        return seasonal(base, cfg.mpgSwing, date)
    }

    /** A home day's miles and the petrol the replaced cars would have used for them, car by car. */
    fun homeMilesAndLitres(cfg: EvSavingsConfig, d: EvDay, measured: Map<String, Map<String, Double>> = emptyMap()): Pair<Double, Double> {
        val eff = d.efficiency ?: cfg.chargeEfficiency
        var miles = 0.0; var litres = 0.0
        for ((car, share) in d.cars ?: mapOf("" to 1.0)) {
            val m = d.kwh * share * eff * milesPerKwhFor(cfg, car, d.date, measured)
            miles += m; litres += m / mpgFor(cfg, car, d.date) * LITRES_PER_GALLON
        }
        return miles to litres
    }

    /** A home day's mi/kWh: its cars' figures weighted by their shares of the day's charging. */
    fun dayMilesPerKwh(cfg: EvSavingsConfig, d: EvDay, measured: Map<String, Map<String, Double>> = emptyMap()): Double {
        val shares = d.cars ?: return milesPerKwhOn(cfg, d.date)
        return shares.entries.sumOf { (car, share) -> share * milesPerKwhFor(cfg, car, d.date, measured) }
    }

    /** Day of the year mi/kWh peaks (15 July), half a year from the trough (mid-January). */
    const val SEASON_PEAK_DAY = 196

    /** [EvSavingsConfig.milesPerKwh] on [date] ("yyyy-MM-dd"), with the seasonal swing applied. */
    fun milesPerKwhOn(cfg: EvSavingsConfig, date: String): Double {
        return seasonal(cfg.milesPerKwh, cfg.seasonalSwing, date)
    }

    /** The fixed public fuel price in pence per litre (in £), or null to use local prices. */
    fun publicPence(cfg: EvSavingsConfig): Double? = cfg.publicFuelPrice?.let {
        it * 100 * (if (cfg.publicFuelCurrency == "EUR") cfg.eurToGbp else 1.0)
    }

    /** Custom charges and trip settings from an ElectroFind backup (electrofind-auto-backup.json). */
    fun parseElectroFind(json: String): Pair<List<CustomCharge>, ElectroFindSettings?> {
        val trip = JsonParser.parseString(json).asJsonObject.getAsJsonObject("tripLog") ?: return Pair(emptyList(), null)
        val charges = trip.getAsJsonArray("customCharges")?.map { e ->
            val o = e.asJsonObject
            CustomCharge(
                id = "ef-" + o.get("id").asString,
                date = java.time.Instant.ofEpochMilli(o.get("dateEpochMillis").asLong).atZone(ZONE).toLocalDate().toString(),
                name = o.get("name")?.asString ?: "",
                kwh = o.get("kwh")?.asDouble ?: 0.0,
                cost = (o.get("cost")?.asDouble ?: 0.0) + (o.get("idleCost")?.asDouble ?: 0.0),
                currency = o.get("currency")?.asString ?: "GBP",
                excluded = o.get("excluded")?.asBoolean ?: false)
        } ?: emptyList()
        val st = trip.getAsJsonObject("settings")?.let {
            ElectroFindSettings(it.get("eurToGbpRate")?.asDouble, it.get("iceMpg")?.asDouble, it.get("petrolPricePerLitre")?.asDouble,
                it.get("evMilesPerKwh")?.asDouble)
        }
        return Pair(charges, st)
    }

    /** Local petrol price (p/litre) per date for [dates], as [calculate] prices them. */
    fun localPrices(dates: Collection<String>, national: List<Pair<LocalDate, Double>>,
                    local: Map<String, Pair<Int, Double>>, stationCount: Int): Map<String, Double> {
        val min = minStations(stationCount)
        val off = offset(national, local, min)?.first
        return dates.mapNotNull { d -> petrolPrice(d, national, local, off, min)?.let { d to it.pence } }.toMap()
    }

    fun calculate(days: List<EvDay>, cfg: EvSavingsConfig, national: List<Pair<LocalDate, Double>>,
                  local: Map<String, Pair<Int, Double>>, stationCount: Int,
                  today: LocalDate = LocalDate.now(),
                  /** car → "yyyy-MM" → measured mi/kWh, for [EvSavingsConfig.measuredMilesPerKwh]. */
                  measured: Map<String, Map<String, Double>> = emptyMap()): EvSavingsResult {
        val min = minStations(stationCount)
        val off = offset(national, local, min)
        val all = days + cfg.beforeCharger.map {
            EvDay(it.date ?: "${it.month}-15", it.kwh, it.kwh * it.rate / 100, cars = it.car?.let { c -> mapOf(c to 1.0) },
                label = "Before the charger" + (if (it.date == null) " (the month's bill)" else ""))
        }
        val months = sortedMapOf<String, MutableList<Pair<EvDay, PetrolPrice>>>()
        for (d in all) {
            val p = petrolPrice(d.date, national, local, off?.first, min) ?: continue
            months.getOrPut(d.date.substring(0, 7)) { mutableListOf() }.add(Pair(d, p))
        }
        val details = HashMap<String, List<ChargeDetail>>()
        val rows = months.map { (m, list) ->
            val detail = ArrayList<ChargeDetail>()
            var miles = 0.0; var litres = 0.0; var petrol = 0.0
            var pubMiles = 0.0; var pubPetrol = 0.0
            for ((d, p) in list) {
                val (mi, l) = if (d.public || d.milesPerKwh != null || d.mpg != null) {
                    val m = d.kwh * (d.milesPerKwh ?: (if (d.public) cfg.publicMilesPerKwh else null)
                        ?: (d.efficiency ?: cfg.chargeEfficiency) * dayMilesPerKwh(cfg, d, measured))
                    m to m / (d.mpg ?: (if (d.public) cfg.publicMpg else null) ?: mpgFor(cfg, null, d.date)) * LITRES_PER_GALLON
                } else homeMilesAndLitres(cfg, d, measured)
                val pence = d.pence ?: (if (d.public) publicPence(cfg) else null) ?: p.pence
                miles += mi; litres += l; petrol += l * pence / 100
                if (d.public) { pubMiles += mi; pubPetrol += l * pence / 100 }
                val before = !d.public && d.label != null
                detail += ChargeDetail(d.date, d.label ?: "Home", d.public, before, d.kwh, d.cost, mi, l, l * pence / 100, pence,
                    if (d.pence != null || (d.public && publicPence(cfg) != null)) "charge" else p.source,
                    d.cars, if (d.public) d.toBattery else d.efficiency ?: cfg.chargeEfficiency)
            }
            details[m] = detail.sortedBy { it.date }
            val pub = list.filter { it.first.public }.map { it.first }
            EvMonth(m, list.sumOf { it.first.kwh }, miles, list.sumOf { it.first.cost }, litres, petrol,
                list.count { it.second.source == "local" }, list.size,
                publicKwh = pub.sumOf { it.kwh }, publicMiles = pubMiles, publicCost = pub.sumOf { it.cost },
                publicPetrolCost = pubPetrol)
        }.associateBy { it.month }.toSortedMap()
        for ((m, cs) in cfg.credits.groupBy { it.month }) {
            val row = rows[m] ?: EvMonth(m, 0.0, 0.0, 0.0, 0.0, 0.0, 0, 0)
            rows[m] = row.copy(credit = row.credit + cs.sumOf { it.amount })
        }
        // Repayments are information only (see RepaymentCalc): the payment is the same for a petrol car.
        val calcs = cfg.reimbursements.map { r ->
            val miles = r.miles ?: return@map RepaymentCalc(r, null, null, null, "no miles given", null)
            val pub = all.firstOrNull { it.public && it.date == r.date }
            val pence = pub?.let { it.pence ?: publicPence(cfg) } ?: petrolPrice(r.date, national, local, off?.first, min)?.pence
            val mpg = if (pub != null) pub.mpg ?: cfg.publicMpg ?: cfg.mpg else cfg.mpg
            val month = rows[r.date.take(7)]
            val perMile = month?.takeIf { it.miles > 0 }?.let { it.evCost / it.miles }
            RepaymentCalc(r, pence?.let { miles / mpg * LITRES_PER_GALLON * it / 100 }, pence, mpg,
                if (pub != null) "public charge that day" else "home price", perMile?.let { miles * it })
        }
        val latest = petrolPrice(today.toString(), national, local, off?.first, min)
            ?: local.entries.lastOrNull { it.value.first >= min }?.let { PetrolPrice(it.key, it.value.second, "local") }
        return EvSavingsResult(rows.values.toList(), off?.first, off?.second ?: 0, latest, calcs, details)
    }
}
