package com.richw.sunsynk.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.richw.sunsynk.EvSavingsUiState
import com.richw.sunsynk.EvSavingsViewModel
import com.richw.sunsynk.analysis.ChargeDetail
import com.richw.sunsynk.analysis.EvMonth
import com.richw.sunsynk.analysis.EvSavingsConfig
import com.richw.sunsynk.analysis.CustomCharge
import com.richw.sunsynk.analysis.EvCredit
import com.richw.sunsynk.analysis.Reimbursement
import com.richw.sunsynk.analysis.ExtraCharge
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val saving = Color(0xFF2E7D32)
private fun money(v: Double) = "£%,.0f".format(v)
private fun pence(v: Double) = "%.1fp".format(v)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EvSavingsScreen(vm: EvSavingsViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.onShown() }
    // Months opened to show their charges.
    var openMonths by rememberSaveable { mutableStateOf(listOf<String>()) }
    Scaffold(topBar = {
        TopAppBar(title = { Text("EV vs petrol") }, actions = {
            TextButton(onClick = { vm.refresh(force = true) }, enabled = state.busy == null) { Text("Refresh") }
        })
    }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            state.busy?.let { b -> item { Column { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(b, style = MaterialTheme.typography.bodySmall) } } }
            state.error?.let { e -> item { Text(e, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) } }
            val r = state.result
            if (r != null && r.months.isNotEmpty()) {
                item { SummaryCard(state) }
                item { MonthHeader() }
                items(r.months.reversed(), key = { it.month }) { m ->
                    val open = m.month in openMonths
                    Column {
                        MonthRow(m, open) { openMonths = if (open) openMonths - m.month else openMonths + m.month }
                        if (open) MonthDetails(r.details[m.month].orEmpty(), m)
                    }
                }
            }
            state.notice?.let { n -> item { Text(n, style = MaterialTheme.typography.bodyMedium) } }
            if (r != null && (state.mileage != null || state.mileageNote != null)) item { MileageCard(state, vm::useFits) }
            item { PublicCard(state, vm) }
            item { SettingsCard(state, vm) }
        }
    }
}

@Composable
private fun SummaryCard(state: EvSavingsUiState) {
    val r = state.result ?: return
    val t = r.total
    val y = r.last12()
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Saved vs petrol since ${r.months.first().month}", style = MaterialTheme.typography.titleSmall)
            Text(money(t.saved), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = saving)
            Text("%,.0f miles: %s of electricity%s instead of %s of petrol".format(t.miles, money(t.netCost),
                if (t.credit + t.reimbursed > 0) " (after ${money(t.credit + t.reimbursed)} of credits and repayments)" else "",
                money(t.petrolCost)),
                style = MaterialTheme.typography.bodyMedium)
            if (t.publicMiles > 0) {
                val homeMiles = t.miles - t.publicMiles
                Text("Home: %,.0f miles for %s vs %s petrol".format(homeMiles, money(t.evCost - t.publicCost - t.credit),
                    money(t.petrolCost - t.publicPetrolCost)), style = MaterialTheme.typography.bodySmall)
                Text("Public: %,.0f miles for %s vs %s petrol — %s/kWh".format(t.publicMiles,
                    money(t.publicCost), money(t.publicPetrolCost), pence(t.publicCost * 100 / t.publicKwh)),
                    style = MaterialTheme.typography.bodySmall)
            }
            if (r.repayments.isNotEmpty()) {
                val ev = r.repayments.mapNotNull { it.evProfit }.sum(); val pet = r.repayments.mapNotNull { it.petrolProfit }.sum()
                Text("Mileage repaid %s: profit ≈ %s electric vs %s petrol (not added: a petrol car is paid too)".format(
                    money(r.repayments.sumOf { it.repayment.amount }), money(ev), money(pet)), style = MaterialTheme.typography.bodySmall)
            }
            if (y.days > 0) Text("Last 12 full months: ${money(y.saved)} saved over %,.0f miles".format(y.miles),
                style = MaterialTheme.typography.bodyMedium)
            betweenReadings(state)?.let { (odo, est, span) ->
                Text("Odometers: %,.0f miles between readings %s vs %,.0f estimated (%+.1f%%)".format(odo, span, est, (est - odo) * 100 / odo),
                    style = MaterialTheme.typography.bodySmall)
            } ?: state.mileage?.let { c -> c.diffPct?.let { d ->
                Text("Odometers: %,.0f miles %s–%s vs %,.0f estimated (%+.1f%%)".format(c.odometer, c.from, c.to, c.estimated, d),
                    style = MaterialTheme.typography.bodySmall)
            } }
            state.efficiencyNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            val last = r.months.last()
            if (last.miles > 0) Text("${last.month}: ${pence(last.evCost * 100 / last.miles)}/mile electric vs " +
                "${pence(last.petrolCost * 100 / last.miles)}/mile petrol — ${money(last.saved)} saved so far",
                style = MaterialTheme.typography.bodyMedium)
            r.latest?.let { p ->
                val src = when (p.source) {
                    "local" -> "${state.stations.size} local supermarkets"
                    "national-adjusted" -> "UK average %+.1fp local adjustment".format(r.offset ?: 0.0)
                    else -> "UK average"
                }
                Text("Petrol now: ${pence(p.pence)}/litre ($src)", style = MaterialTheme.typography.bodySmall)
            }
            val updated = if (state.petrolUpdated > 0) DateTimeFormatter.ofPattern("d MMM HH:mm")
                .format(Instant.ofEpochMilli(state.petrolUpdated).atZone(ZoneId.systemDefault())) else "never"
            Text("Charging from the analysis run ${state.daysSavedAt ?: "—"}; petrol prices updated $updated" +
                (r.offset?.let { "; local supermarkets average %+.1fp/litre vs UK over %d weeks".format(it, r.offsetWeeks) } ?: ""),
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MonthHeader() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        listOf("Month" to 1.2f, "Miles" to 1f, "EV" to 1f, "Petrol" to 1f, "p/L" to 0.9f, "Saved" to 1f).forEach { (h, w) ->
            Text(h, Modifier.weight(w), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
    }
    Text("Tap a month to see its charges.", Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val DAY_FMT = DateTimeFormatter.ofPattern("EEE d")

private fun carName(car: String) = when (car) { "kona" -> "Kona"; "fiat500e" -> "Fiat"; "" -> "unassigned"; else -> car }

/** A month's charges: each home charging day (with the OBD app's car split), public charge and
 *  before-the-charger entry, with the miles, petrol and saving each was counted as. */
@Composable
private fun MonthDetails(details: List<ChargeDetail>, m: EvMonth) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (details.isEmpty()) { Text("No charges recorded.", style = MaterialTheme.typography.bodySmall); return@Column }
        details.forEach { d ->
            val day = runCatching { java.time.LocalDate.parse(d.date).format(DAY_FMT) }.getOrDefault(d.date)
            val who = when {
                d.public -> d.label
                d.cars == null -> d.label
                d.cars.size == 1 -> "${d.label}: ${carName(d.cars.keys.first())}"
                else -> "${d.label}: " + d.cars.entries.sortedByDescending { it.value }
                    .joinToString(" + ") { "${carName(it.key)} %.0f%%".format(it.value * 100) }
            }
            val price = "%.1fp%s".format(d.pence, when (d.priceSource) {
                "charge" -> ", its own price"; "local" -> " local"; else -> " UK avg adjusted" })
            // Home: the charging efficiency used; public: the miles per kWh paid for that the miles come from.
            val eff = if (d.public) (if (d.kwh > 0) ", %.2f mi/kWh".format(d.miles / d.kwh) else "")
                else d.efficiency?.let { ", %.1f%% charging".format(it * 100) } ?: ""
            Column {
                Text("%s · %s%s".format(day, if (d.public) "Public: " else "", who), style = MaterialTheme.typography.labelMedium)
                Text("%.1f kWh%s → %,.0f mi · %s vs %s petrol (%.1f L at %s) · saved %s".format(
                    d.kwh, eff, d.miles, money2(d.cost), money2(d.petrolCost), d.litres, price, money2(d.saved)),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (m.credit > 0 || m.reimbursed > 0) Text("Credits and repayments this month: %s (taken off the month's total, not any one charge)"
            .format(money2(m.credit + m.reimbursed)), style = MaterialTheme.typography.bodySmall)
    }
}

private fun money2(v: Double) = "£%,.2f".format(v)

@Composable
private fun MonthRow(m: EvMonth, open: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 2.dp)) {
        val s = MaterialTheme.typography.bodySmall
        Text((if (open) "▾ " else "▸ ") + m.month, Modifier.weight(1.2f), style = s)
        Text("%,.0f".format(m.miles) + if (m.publicMiles > 0) "‡" else "", Modifier.weight(1f), style = s)
        Text(money(m.netCost) + if (m.credit > 0) "†" else "", Modifier.weight(1f), style = s)
        Text(money(m.petrolCost), Modifier.weight(1f), style = s)
        Text("%.1f%s".format(m.pencePerLitre, if (m.localDays == m.days) "" else "*"), Modifier.weight(0.9f), style = s)
        Text(money(m.saved), Modifier.weight(1f), style = s, color = saving)
    }
}

/** Estimated (charging) miles per month against the odometer readings shared by the OBD app. */
@Composable
private fun MileageCard(state: EvSavingsUiState, onUse: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val r = state.result ?: return
    val c = state.mileage
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Text("Mileage check", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            state.mileageNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (c == null) return@Column
            betweenReadings(state)?.let { (odo, est, span) ->
                Text("Between each car's readings (%s) the odometers show %,.0f miles; charging estimates %,.0f (%+.1f%%). Allows for the battery's charge level at each reading where it was noted."
                    .format(span, odo, est, (est - odo) * 100 / odo), style = MaterialTheme.typography.bodyMedium)
            }
            c.diffPct?.let { d ->
                Text("By calendar month %s–%s (odometers on a straight line between readings, so the ends are guesses): %,.0f miles vs %,.0f estimated (%+.1f%%).".format(
                    c.from, c.to, c.odometer, c.estimated, d), style = MaterialTheme.typography.bodySmall)
            }
            state.carNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (state.fits.isNotEmpty()) FitSection(state, onUse)
            if (!open) return@Column
            if (state.fits.isNotEmpty()) FitGaps(state)
            MeasuredSection(state)
            Text("Months: estimate vs odometer. ~ = spread across readings over ${com.richw.sunsynk.analysis.MileageCheck.MAX_GAP_DAYS} " +
                "days apart, so only the total over the gap is exact; ? = not every car's odometer covers the month. " +
                "Charging often lands a day after the driving, so single months can differ either way.",
                style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth()) {
                listOf("Month" to 1.2f, "Est" to 1f, "Odo" to 1f, "Diff" to 1f).forEach { (h, w) ->
                    Text(h, Modifier.weight(w), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
            r.months.reversed().forEach { m ->
                val o = c.byMonth[m.month] ?: return@forEach
                val s = MaterialTheme.typography.bodySmall
                Row(Modifier.fillMaxWidth()) {
                    Text(m.month, Modifier.weight(1.2f), style = s)
                    Text("%,.0f".format(m.miles), Modifier.weight(1f), style = s)
                    Text("%,.0f%s".format(o.miles, when { !o.complete -> "?"; o.interpolated -> "~"; else -> "" }), Modifier.weight(1f), style = s)
                    Text(if (o.miles > 0) "%+.0f%%".format((m.miles - o.miles) * 100 / o.miles) else "—", Modifier.weight(1f), style = s)
                }
            }
            HorizontalDivider()
            Text("Odometer readings (from the OBD app)", style = MaterialTheme.typography.labelLarge)
            val fmt = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm")
            state.odometer.groupBy { it.car }.forEach { (car, pts) ->
                Text(if (car == "kona") "Kona" else if (car == "fiat500e") "Fiat 500e" else car,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                // OBD readings can be many: show the hand-entered ones and the latest OBD reading.
                val shown = pts.filter { it.source != "obd" } + listOfNotNull(pts.lastOrNull { it.source == "obd" })
                shown.sortedBy { it.timeMs }.forEach { p ->
                    Text("%s  %,.0f mi%s  %s%s".format(fmt.format(Instant.ofEpochMilli(p.timeMs).atZone(ZoneId.systemDefault())),
                        p.miles, p.socPct?.let { " (%.0f%%)".format(it) } ?: "",
                        when (p.source) { "start" -> "start"; "obd" -> "OBD"; else -> "dash" },
                        if (p.note.isNotBlank()) ": ${p.note}" else ""), style = MaterialTheme.typography.bodySmall)
                }
                val obd = pts.count { it.source == "obd" }
                if (obd > 1) Text("…and ${obd - 1} earlier OBD readings", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/**
 * Both cars' odometer miles and estimated miles (with the current settings) over the gaps between
 * their own readings, and the span they cover ("Feb 2025–Nov 2026"); null without per-car fits.
 */
private fun betweenReadings(state: EvSavingsUiState): Triple<Double, Double, String>? {
    val gaps = state.fits.values.flatMap { it.gaps }
    if (gaps.isEmpty()) return null
    val fmt = DateTimeFormatter.ofPattern("MMM yyyy")
    fun d(ms: Long) = fmt.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    return Triple(gaps.sumOf { it.odoMiles }, gaps.sumOf { it.estMiles }, "${d(gaps.minOf { it.fromMs })}–${d(gaps.maxOf { it.toMs })}")
}

private fun carLabel(car: String) = when (car) { "kona" -> "Kona"; "fiat500e" -> "Fiat 500e"; else -> car }

/** Each car's mi/kWh and swing fitted to its own odometer gaps, against the current settings, and a button to use them. */
@Composable
private fun FitSection(state: EvSavingsUiState, onUse: () -> Unit) {
    HorizontalDivider()
    Text("Per car, fitted to each car's odometer readings", style = MaterialTheme.typography.labelLarge)
    state.fits.values.sortedBy { it.car }.forEach { f ->
        Text(carLabel(f.car), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text("%d gaps, %,.0f odometer miles. Current settings: %,.0f (%+.1f%%; ±%.1f%% per gap).".format(
            f.gaps.size, f.odoMiles, f.estMiles, (f.estMiles - f.odoMiles) * 100 / f.odoMiles, f.rmsPctNow),
            style = MaterialTheme.typography.bodySmall)
        Text("Recommended: %.2f mi/kWh, swing ±%.0f%%%s → %,.0f (%+.1f%%; ±%.1f%% per gap).".format(
            f.milesPerKwh, f.seasonalSwing * 100, if (f.swingFitted) "" else " (kept: the gaps don't span the seasons enough to fit it)",
            f.fitMiles, (f.fitMiles - f.odoMiles) * 100 / f.odoMiles, f.rmsPctFit),
            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
    }
    Text("Battery-side mi/kWh. Public charging counts as the Kona's: %.0f%% of a rapid charge's kWh into the battery, %.0f%% of AC (%.0f%% when slow; by each receipt's average power), all of a charge worked out from the car's own %%; a change in charge level between readings is allowed for where both have one."
        .format(com.richw.sunsynk.analysis.MileageFit.DC_TO_BATTERY * 100, com.richw.sunsynk.analysis.MileageFit.AC_TO_BATTERY * 100,
            com.richw.sunsynk.analysis.MileageFit.SLOW_AC_TO_BATTERY * 100), style = MaterialTheme.typography.bodySmall)
    Button(onClick = onUse) { Text("Use these per-car values") }
}

/** The gaps behind the fit: dates, odometer miles, and what the current settings and the fit give. */
@Composable
private fun FitGaps(state: EvSavingsUiState) {
    val fmt = DateTimeFormatter.ofPattern("d MMM yy")
    fun d(ms: Long) = fmt.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    state.fits.values.sortedBy { it.car }.forEach { f ->
        Text("${carLabel(f.car)} gaps: odometer / now / fitted", style = MaterialTheme.typography.labelMedium)
        f.gaps.forEach { g ->
            Text("%s–%s  %,.0f / %,.0f / %,.0f%s".format(d(g.fromMs), d(g.toMs), g.odoMiles, g.estMiles, g.fitMiles,
                if (g.socKnown) "" else " (no charge level)"), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** What the OBD app measured, by car and month. */
@Composable
private fun MeasuredSection(state: EvSavingsUiState) {
    if (state.measured.isEmpty()) return
    Text("Measured by the OBD app (battery side, net of regen)", style = MaterialTheme.typography.labelMedium)
    state.measured.groupBy { it.car }.forEach { (car, ms) ->
        Text("%s: %s".format(carLabel(car), ms.joinToString(", ") { "%s %.2f (%,.0f mi)".format(it.month, it.milesPerKwh, it.miles) }),
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SettingsCard(state: EvSavingsUiState, vm: EvSavingsViewModel) {
    var open by rememberSaveable { mutableStateOf(state.stations.isEmpty()) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Text("Settings", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            Text("* = some days priced from the UK weekly average adjusted to your local supermarkets " +
                "(local prices start Jan 2026). † = after one-off credits. ‡ = includes public charging.", style = MaterialTheme.typography.bodySmall)
            if (!open) return@Column
            CarFields(state.config, vm::saveConfig)
            HorizontalDivider()
            CreditFields(state.config, vm::saveConfig)
            HorizontalDivider()
            StationFields(state, vm)
        }
    }
}

@Composable
private fun CarFields(cfg: EvSavingsConfig, onSave: (EvSavingsConfig) -> Unit) {
    var mpg by remember(cfg) { mutableStateOf(cfg.mpg.toString()) }
    var mpk by remember(cfg) { mutableStateOf(cfg.milesPerKwh.toString()) }
    var eff by remember(cfg) { mutableStateOf((cfg.chargeEfficiency * 100).toString()) }
    var swing by remember(cfg) { mutableStateOf("%.0f".format(cfg.seasonalSwing * 100)) }
    var perCharge by remember(cfg) { mutableStateOf(cfg.perChargeEfficiency) }
    var extra by remember(cfg) { mutableStateOf(cfg.beforeCharger.joinToString("\n") {
        listOfNotNull(it.month, it.kwh, it.rate, it.car, it.date).joinToString(" ") }) }
    var perCar by remember(cfg) { mutableStateOf(cfg.perCarMileage) }
    var measured by remember(cfg) { mutableStateOf(cfg.measuredMilesPerKwh) }
    fun carVal(car: String, f: (com.richw.sunsynk.analysis.CarMileage) -> Double, def: Double) =
        cfg.cars.firstOrNull { it.car == car }?.let(f) ?: def
    var konaMpk by remember(cfg) { mutableStateOf(carVal("kona", { it.milesPerKwh }, cfg.milesPerKwh).toString()) }
    var konaSwing by remember(cfg) { mutableStateOf("%.0f".format(carVal("kona", { it.seasonalSwing }, cfg.seasonalSwing) * 100)) }
    var fiatMpk by remember(cfg) { mutableStateOf(carVal("fiat500e", { it.milesPerKwh }, cfg.milesPerKwh).toString()) }
    var fiatSwing by remember(cfg) { mutableStateOf("%.0f".format(carVal("fiat500e", { it.seasonalSwing }, cfg.seasonalSwing) * 100)) }
    var konaMpg by remember(cfg) { mutableStateOf(carVal("kona", { it.mpg ?: cfg.mpg }, cfg.mpg).toString()) }
    var fiatMpg by remember(cfg) { mutableStateOf(carVal("fiat500e", { it.mpg ?: cfg.mpg }, cfg.mpg).toString()) }
    var mpgSwing by remember(cfg) { mutableStateOf("%.0f".format(cfg.mpgSwing * 100)) }
    val num = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(mpg, { mpg = it }, Modifier.weight(1f), label = { Text("Petrol mpg") }, singleLine = true, keyboardOptions = num)
        OutlinedTextField(mpk, { mpk = it }, Modifier.weight(1f), label = { Text("EV mi/kWh") }, singleLine = true, keyboardOptions = num)
        OutlinedTextField(eff, { eff = it }, Modifier.weight(1f), label = { Text("Charging %") }, singleLine = true, keyboardOptions = num)
    }
    Row(Modifier.fillMaxWidth().clickable { perCharge = !perCharge }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(perCharge, { perCharge = it })
        Text("Use each charge's efficiency from the OBD app (Charging % where it has none)",
            style = MaterialTheme.typography.bodyMedium)
    }
    OutlinedTextField(swing, { swing = it }, Modifier.fillMaxWidth(), label = { Text("Seasonal mi/kWh swing ±%") }, singleLine = true,
        keyboardOptions = num, supportingText = {
            val s = swing.toDoubleOrNull(); val m = mpk.toDoubleOrNull()
            Text(if (s != null && m != null && s > 0) "EV mi/kWh is the year's average: %.2f in mid-July, %.2f in mid-January".format(
                m * (1 + s / 100), m * (1 - s / 100)) else "0 = the same all year")
        })
    OutlinedTextField(mpgSwing, { mpgSwing = it }, Modifier.fillMaxWidth(), label = { Text("Seasonal petrol mpg swing ±%") }, singleLine = true,
        keyboardOptions = num, supportingText = {
            Text("Home-charged miles only: public charging (long journeys) keeps its own mpg. 0 = the same all year")
        })
    Row(Modifier.fillMaxWidth().clickable { perCar = !perCar }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(perCar, { perCar = it })
        Text("Separate figures for each car: its mi/kWh and swing, and the mpg of the petrol car it replaced " +
            "(home charging split by the OBD app's charge assignments; unassigned and public charging use the settings above)",
            style = MaterialTheme.typography.bodyMedium)
    }
    if (perCar) {
        data class CarRow(val name: String, val mpk: Pair<String, (String) -> Unit>, val swing: Pair<String, (String) -> Unit>,
                          val mpg: Pair<String, (String) -> Unit>)
        listOf(CarRow("Kona", konaMpk to { v -> konaMpk = v }, konaSwing to { v -> konaSwing = v }, konaMpg to { v -> konaMpg = v }),
            CarRow("Fiat 500e", fiatMpk to { v -> fiatMpk = v }, fiatSwing to { v -> fiatSwing = v }, fiatMpg to { v -> fiatMpg = v }))
            .forEach { c ->
                Text(c.name, style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(c.mpk.first, c.mpk.second, Modifier.weight(1f), label = { Text("mi/kWh") }, singleLine = true, keyboardOptions = num)
                    OutlinedTextField(c.swing.first, c.swing.second, Modifier.weight(1f), label = { Text("swing ±%") }, singleLine = true, keyboardOptions = num)
                    OutlinedTextField(c.mpg.first, c.mpg.second, Modifier.weight(1f), label = { Text("petrol mpg") }, singleLine = true, keyboardOptions = num)
                }
            }
    }
    Row(Modifier.fillMaxWidth().clickable { measured = !measured }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(measured, { measured = it })
        Text("Use the OBD app's measured mi/kWh for a car's month when it logged at least %.0f miles of it"
            .format(com.richw.sunsynk.share.DrivingEfficiencySource.MIN_MILES), style = MaterialTheme.typography.bodyMedium)
    }
    OutlinedTextField(extra, { extra = it }, Modifier.fillMaxWidth(),
        label = { Text("Charging before the charger: month kWh p/kWh [car] [date]") },
        supportingText = { Text("e.g. 2026-08 42.9 3.99 kona 2026-08-25 (car and date optional)") }, minLines = 2)
    val parsed = runCatching {
        cfg.copy(mpg = mpg.toDouble(), milesPerKwh = mpk.toDouble(), chargeEfficiency = eff.toDouble() / 100,
            perChargeEfficiency = perCharge,
            seasonalSwing = swing.toDouble().also { require(it in 0.0..50.0) } / 100,
            mpgSwing = mpgSwing.toDouble().also { require(it in 0.0..50.0) } / 100,
            perCarMileage = perCar, measuredMilesPerKwh = measured,
            cars = if (!perCar) cfg.cars else listOf(
                com.richw.sunsynk.analysis.CarMileage("fiat500e", fiatMpk.toDouble(), fiatSwing.toDouble().also { require(it in 0.0..50.0) } / 100,
                    fiatMpg.toDouble().also { require(it > 0) }),
                com.richw.sunsynk.analysis.CarMileage("kona", konaMpk.toDouble(), konaSwing.toDouble().also { require(it in 0.0..50.0) } / 100,
                    konaMpg.toDouble().also { require(it > 0) })),
            beforeCharger = extra.lines().filter { it.isNotBlank() }.map { l ->
                val t = l.trim().split(Regex("\\s+"))
                require(t.size in 3..5 && Regex("\\d{4}-\\d{2}").matches(t[0]))
                val car = t.getOrNull(3)?.also { require(it in listOf("kona", "fiat500e")) }
                val date = t.getOrNull(4)?.also { require(Regex("\\d{4}-\\d{2}-\\d{2}").matches(it) && it.startsWith(t[0])) }
                ExtraCharge(t[0], t[1].toDouble(), t[2].toDouble(), car, date)
            })
    }.getOrNull()
    Button(onClick = { parsed?.let(onSave) }, enabled = parsed != null && parsed != cfg) { Text("Save") }
}

/** One-off credits (e.g. a supplier's free-miles bonus): a row per credit with a delete button,
 *  and month / £ / note boxes to add another. Adding or deleting saves straight away. */
@Composable
private fun CreditFields(cfg: EvSavingsConfig, onSave: (EvSavingsConfig) -> Unit) {
    Text("One-off credits", style = MaterialTheme.typography.titleSmall)
    Text("Taken off that month's charging cost, e.g. a supplier's free-miles bonus (£ including VAT).",
        style = MaterialTheme.typography.bodySmall)
    cfg.credits.forEachIndexed { i, c ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(c.month, Modifier.weight(0.9f), style = MaterialTheme.typography.bodyMedium)
            Text("£%,.2f".format(c.amount), Modifier.weight(0.8f), style = MaterialTheme.typography.bodyMedium)
            Text(c.note, Modifier.weight(2f), style = MaterialTheme.typography.bodySmall)
            IconButton(onClick = { onSave(cfg.copy(credits = cfg.credits.filterIndexed { j, _ -> j != i })) }) {
                Icon(Icons.Default.Delete, contentDescription = "Delete credit")
            }
        }
    }
    var month by rememberSaveable { mutableStateOf(java.time.YearMonth.now().toString()) }
    var amount by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(month, { month = it }, Modifier.weight(1.1f), label = { Text("Month") }, singleLine = true,
            placeholder = { Text("YYYY-MM") }, isError = !Regex("\\d{4}-(0[1-9]|1[0-2])").matches(month),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        OutlinedTextField(amount, { amount = it }, Modifier.weight(1f), label = { Text("£") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Note (optional)") }, singleLine = true)
    val value = amount.removePrefix("£").toDoubleOrNull()
    Button(onClick = {
        onSave(cfg.copy(credits = (cfg.credits + EvCredit(month, value!!, note.trim())).sortedBy { it.month }))
        amount = ""; note = ""
    }, enabled = Regex("\\d{4}-(0[1-9]|1[0-2])").matches(month) && value != null && value > 0) { Text("Add credit") }
}

@Composable
private fun StationFields(state: EvSavingsUiState, vm: EvSavingsViewModel) {
    var postcode by remember { mutableStateOf("") }
    var radius by rememberSaveable { mutableStateOf("20") }
    Text(if (state.stations.isEmpty()) "No petrol stations chosen: the UK weekly average is used."
         else "${state.stations.size} supermarket forecourts: " + state.stations.joinToString { it.name.lowercase()
            .split(" ").joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) } }.take(300),
        style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(postcode, { postcode = it }, Modifier.weight(1.4f), label = { Text("Postcode (not saved)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
        OutlinedTextField(radius, { radius = it }, Modifier.weight(1f), label = { Text("Miles") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    Button(onClick = { vm.findStations(postcode, radius.toDoubleOrNull() ?: 20.0) },
        enabled = state.busy == null && postcode.isNotBlank() && radius.toDoubleOrNull() != null) {
        Text("Find Tesco / Asda / Sainsbury's / Morrisons forecourts")
    }
}

/** Public charging, as ElectroFind's Trip tab: its own € rate, mpg and fuel price; charges with no
 *  Electroverse receipt (typed in, or imported from ElectroFind); and money repaid for EV miles. */
@Composable
private fun PublicCard(state: EvSavingsUiState, vm: EvSavingsViewModel) {
    val cfg = state.config
    var open by rememberSaveable { mutableStateOf(false) }
    val num = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importElectroFind) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Text("Public charging", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            val t = state.result?.total
            if (t != null && t.publicKwh > 0) Text("%,.0f kWh, %,.0f miles: %s vs %s petrol".format(t.publicKwh, t.publicMiles,
                money(t.publicCost), money(t.publicPetrolCost)), style = MaterialTheme.typography.bodySmall)
            Text("Electroverse receipts (Data sources) + ${cfg.customCharges.count { !it.excluded }} other charges; " +
                "${cfg.reimbursements.size} repayments", style = MaterialTheme.typography.bodySmall)
            if (!open) return@Column

            // ── comparison settings
            var eur by remember(cfg) { mutableStateOf(cfg.eurToGbp.toString()) }
            var mpg by remember(cfg) { mutableStateOf(cfg.publicMpg?.toString() ?: "") }
            var price by remember(cfg) { mutableStateOf(cfg.publicFuelPrice?.toString() ?: "") }
            var cur by remember(cfg) { mutableStateOf(cfg.publicFuelCurrency) }
            Text("Comparison", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(eur, { eur = it }, Modifier.weight(1f), label = { Text("£ per €") }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(mpg, { mpg = it }, Modifier.weight(1f), label = { Text("mpg") }, placeholder = { Text("%g".format(cfg.mpg)) },
                    singleLine = true, keyboardOptions = num)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(price, { price = it }, Modifier.weight(1f), label = { Text("Fuel per litre") },
                    placeholder = { Text("blank = local prices") }, singleLine = true, keyboardOptions = num)
                FilterChip(selected = cur == "GBP", onClick = { cur = "GBP" }, label = { Text("£") })
                FilterChip(selected = cur == "EUR", onClick = { cur = "EUR" }, label = { Text("€") })
            }
            val parsed = runCatching {
                cfg.copy(eurToGbp = eur.toDouble(), publicMpg = mpg.takeIf { it.isNotBlank() }?.toDouble(),
                    publicFuelPrice = price.takeIf { it.isNotBlank() }?.toDouble(), publicFuelCurrency = cur)
            }.getOrNull()
            Button(onClick = { parsed?.let(vm::saveConfig) }, enabled = parsed != null && parsed != cfg) { Text("Save") }

            // ── every public charge: Electroverse receipts and other charges, tap to edit
            HorizontalDivider()
            val allRows = com.richw.sunsynk.analysis.EvSavings.publicRows(state.receipts, cfg.customCharges, cfg.receiptEdits)
            var listOpen by rememberSaveable { mutableStateOf(true) }
            var monthsBack by rememberSaveable { mutableIntStateOf(0) }          // 0 = all
            val since = if (monthsBack == 0) "" else java.time.LocalDate.now().minusMonths(monthsBack.toLong()).toString()
            val rows = allRows.filter { it.date >= since }
            Row(Modifier.fillMaxWidth().clickable { listOpen = !listOpen }, verticalAlignment = Alignment.CenterVertically) {
                Text("All public charges (${rows.size}${if (rows.size != allRows.size) " of ${allRows.size}" else ""})",
                    Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Icon(if (listOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            var editing by remember { mutableStateOf<com.richw.sunsynk.analysis.PublicRow?>(null) }
            val defMpg = cfg.publicMpg ?: cfg.mpg
            val defMpk = cfg.publicMilesPerKwh ?: (cfg.chargeEfficiency * cfg.milesPerKwh)
            fun fuelText(price: Double?, cur: String?) = price?.let { "%s%.3f/L".format(if (cur == "EUR") "€" else "£", it) }
                ?: cfg.publicFuelPrice?.let { "%s%.3f/L".format(if (cfg.publicFuelCurrency == "EUR") "€" else "£", it) }
                ?: "local £/L"
            if (listOpen) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(1 to "1 m", 3 to "3 m", 6 to "6 m", 12 to "12 m", 0 to "All").forEach { (m, label) ->
                    FilterChip(selected = monthsBack == m, onClick = { monthsBack = m }, label = { Text(label) })
                }
            }
            Text("Untick to leave one out; tap to edit. Receipt edits are kept apart from the download, so they " +
                "survive a re-download.", style = MaterialTheme.typography.bodySmall)
            val shownEv = rows.filter { !it.excluded }.sumOf { it.cost * (if (it.currency == "EUR") cfg.eurToGbp else 1.0) }
            val shownPetrol = rows.filter { !it.excluded }.sumOf {
                com.richw.sunsynk.analysis.EvSavings.publicRowPetrol(it, cfg, state.localPence[it.date]) ?: 0.0 }
            Text("These: %s charging vs ≈ %s petrol — %s saved".format(money(shownEv), money(shownPetrol), money(shownPetrol - shownEv)),
                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
            rows.forEach { r ->
                Row(Modifier.fillMaxWidth().clickable { editing = r }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = !r.excluded, onCheckedChange = { on -> vm.savePublicRow(r.copy(excluded = !on)) })
                    Column(Modifier.weight(1f)) {
                        Text("${r.date}  ${r.name.ifBlank { r.source }}", style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        val sym = if (r.currency == "EUR") "€" else "£"
                        Text("%.1f kWh, %s%.2f (%s) — %s%s".format(r.kwh, sym, r.cost,
                            if (r.kwh > 0) (if (r.currency == "EUR") "%.1fc/kWh" else "%.1fp/kWh").format(r.cost * 100 / r.kwh) else "—",
                            r.source, if (r.edited) " (edited)" else ""), style = MaterialTheme.typography.bodySmall)
                        val petrol = com.richw.sunsynk.analysis.EvSavings.publicRowPetrol(r, cfg, state.localPence[r.date])
                        val evGbp = r.cost * (if (r.currency == "EUR") cfg.eurToGbp else 1.0)
                        Text(petrol?.let { "Petrol ≈ %s vs %s charging — %s %s".format(money(it), money(evGbp),
                            money(kotlin.math.abs(it - evGbp)), if (it >= evGbp) "saved" else "dearer") } ?: "Petrol: no price for this date",
                            style = MaterialTheme.typography.bodySmall, color = if ((petrol ?: 0.0) >= evGbp) saving else MaterialTheme.colorScheme.error)
                        Text("%.1f mpg, %.1f mi/kWh, %s%s".format(r.mpg ?: defMpg, r.milesPerKwh ?: defMpk, fuelText(r.fuelPrice, r.fuelCurrency),
                            r.fuelNote?.let { " — $it" } ?: ""), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            }
            editing?.let { r -> PublicChargeEditor(r, defMpg, defMpk, onDismiss = { editing = null },
                onSave = { vm.savePublicRow(it); editing = null },
                onReset = r.pk?.takeIf { r.edited }?.let { pk -> { vm.resetReceipt(pk); editing = null } },
                onDelete = r.customId?.let { id -> { vm.deleteCustom(id); editing = null } }) }
            Text("Add another charge", style = MaterialTheme.typography.titleSmall)
            var date by rememberSaveable { mutableStateOf(java.time.LocalDate.now().toString()) }
            var name by rememberSaveable { mutableStateOf("") }
            var kwh by rememberSaveable { mutableStateOf("") }
            var cost by rememberSaveable { mutableStateOf("") }
            var ccur by rememberSaveable { mutableStateOf("GBP") }
            val dateOk = runCatching { java.time.LocalDate.parse(date) }.isSuccess
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(date, { date = it }, Modifier.weight(1.2f), label = { Text("Date") }, placeholder = { Text("YYYY-MM-DD") },
                    singleLine = true, isError = !dateOk)
                OutlinedTextField(name, { name = it }, Modifier.weight(1f), label = { Text("Where") }, singleLine = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(kwh, { kwh = it }, Modifier.weight(1f), label = { Text("kWh") }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(cost, { cost = it }, Modifier.weight(1f), label = { Text("Cost") }, singleLine = true, keyboardOptions = num)
                FilterChip(selected = ccur == "GBP", onClick = { ccur = "GBP" }, label = { Text("£") })
                FilterChip(selected = ccur == "EUR", onClick = { ccur = "EUR" }, label = { Text("€") })
            }
            val k = kwh.toDoubleOrNull(); val c = cost.removePrefix("£").removePrefix("€").toDoubleOrNull()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    vm.saveConfig(cfg.copy(customCharges = (cfg.customCharges + CustomCharge(java.util.UUID.randomUUID().toString(),
                        date, name.trim(), k!!, c!!, ccur)).sortedBy { it.date }))
                    name = ""; kwh = ""; cost = ""
                }, enabled = dateOk && k != null && k > 0 && c != null && c >= 0) { Text("Add charge") }
                OutlinedButton(onClick = { picker.launch(arrayOf("application/json", "*/*")) }, enabled = state.busy == null) {
                    Text("Import from ElectroFind")
                }
            }
            Text("Import reads ElectroFind's auto-backup (Download/ElectroFind/electrofind-auto-backup.json): its custom " +
                "charges and Trip tab € rate, mpg and fuel price.", style = MaterialTheme.typography.bodySmall)

            // ── repayments
            HorizontalDivider()
            Text("Repaid for EV miles", style = MaterialTheme.typography.titleSmall)
            Text("Mileage you've been paid. A petrol car would have been paid the same, so this doesn't change the " +
                "saving; it shows what you made on the claim each way. Petrol price from a public charge that day, else home; " +
                "charging at that month's EV cost per mile.", style = MaterialTheme.typography.bodySmall)
            val calcs = state.result?.repayments?.associateBy { it.repayment.id } ?: emptyMap()
            // EV £/mile per month (home + public), to estimate what a claim's miles cost to charge
            val perMile = state.result?.months?.associate { it.month to (if (it.miles > 0) it.evCost / it.miles else null) } ?: emptyMap()
            val overall = state.result?.total?.let { if (it.miles > 0) it.evCost / it.miles else null }
            cfg.reimbursements.forEach { r ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val claim = if (r.miles != null && r.ratePence != null) "%,.0f mi × %gp = %s".format(r.miles, r.ratePence, money(r.amount))
                                    else money(r.amount)
                        Text("${r.date}  $claim", style = MaterialTheme.typography.bodyMedium)
                        calcs[r.id]?.let { c ->
                            if (c.petrolCost != null && c.chargingCost != null) {
                                Text("Electric: %s − charging ≈ %s = %s profit".format(money(c.repayment.amount), money(c.chargingCost),
                                    money(c.evProfit!!)), style = MaterialTheme.typography.bodySmall, color = saving)
                                Text("Petrol: %s − fuel ≈ %s (%.1fp/L, %.1f mpg, %s) = %s profit".format(money(c.repayment.amount),
                                    money(c.petrolCost), c.pence, c.mpg, c.priceFrom, money(c.petrolProfit!!)),
                                    style = MaterialTheme.typography.bodySmall)
                                Text("EV saving on these miles ≈ %s (already in the total)".format(money(c.evSaving!!)),
                                    style = MaterialTheme.typography.bodySmall)
                            } else Text("Add the miles to compare electric and petrol (${c.priceFrom})", style = MaterialTheme.typography.bodySmall)
                        }
                        if (r.note.isNotBlank()) Text(r.note, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { vm.saveConfig(cfg.copy(reimbursements = cfg.reimbursements.filter { it.id != r.id })) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete repayment")
                    }
                }
            }
            var rdate by rememberSaveable { mutableStateOf(java.time.LocalDate.now().toString()) }
            var ramount by rememberSaveable { mutableStateOf("") }
            var rmiles by rememberSaveable { mutableStateOf("") }
            var rrate by rememberSaveable { mutableStateOf("45") }
            var rnote by rememberSaveable { mutableStateOf("") }
            val rdateOk = runCatching { java.time.LocalDate.parse(rdate) }.isSuccess
            val rm = rmiles.toDoubleOrNull(); val rr = rrate.removeSuffix("p").toDoubleOrNull()
            val ra = if (rm != null && rr != null) rm * rr / 100 else ramount.removePrefix("£").toDoubleOrNull()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(rdate, { rdate = it }, Modifier.weight(1.2f), label = { Text("Date") }, singleLine = true, isError = !rdateOk)
                OutlinedTextField(rmiles, { rmiles = it }, Modifier.weight(1f), label = { Text("Miles") }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(rrate, { rrate = it }, Modifier.weight(1f), label = { Text("p/mile") }, singleLine = true, keyboardOptions = num)
            }
            if (rm == null) OutlinedTextField(ramount, { ramount = it }, Modifier.fillMaxWidth(),
                label = { Text("…or an amount paid (£)") }, singleLine = true, keyboardOptions = num)
            else Text("Paid: ${money(ra ?: 0.0)}", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(rnote, { rnote = it }, Modifier.fillMaxWidth(), label = { Text("Note (e.g. 600 miles at 45p)") }, singleLine = true)
            Button(onClick = {
                vm.saveConfig(cfg.copy(reimbursements = (cfg.reimbursements + Reimbursement(java.util.UUID.randomUUID().toString(),
                    rdate, ra!!, rnote.trim(), miles = rm, ratePence = if (rm != null) rr else null)).sortedBy { it.date }))
                ramount = ""; rnote = ""; rmiles = ""
            }, enabled = rdateOk && ra != null && ra > 0) { Text("Add repayment") }
        }
    }
}

@Composable
private fun PublicChargeEditor(row: com.richw.sunsynk.analysis.PublicRow, defMpg: Double, defMpk: Double, onDismiss: () -> Unit,
                               onSave: (com.richw.sunsynk.analysis.PublicRow) -> Unit,
                               onReset: (() -> Unit)?, onDelete: (() -> Unit)?) {
    var date by remember { mutableStateOf(row.date) }
    var name by remember { mutableStateOf(row.name) }
    var kwh by remember { mutableStateOf(row.kwh.toString()) }
    var cost by remember { mutableStateOf("%.2f".format(row.cost)) }
    var cur by remember { mutableStateOf(row.currency) }
    var included by remember { mutableStateOf(!row.excluded) }
    var mpg by remember { mutableStateOf(row.mpg?.toString() ?: "") }
    var mpk by remember { mutableStateOf(row.milesPerKwh?.toString() ?: "") }
    var fuel by remember { mutableStateOf(row.fuelPrice?.toString() ?: "") }
    var fcur by remember { mutableStateOf(row.fuelCurrency ?: "GBP") }
    val num = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    val dateOk = runCatching { java.time.LocalDate.parse(date) }.isSuccess
    val k = kwh.toDoubleOrNull(); val c = cost.removePrefix("£").removePrefix("€").toDoubleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${row.source} charge") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(date, { date = it }, label = { Text("Date") }, singleLine = true, isError = !dateOk)
                OutlinedTextField(name, { name = it }, label = { Text("Where") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(kwh, { kwh = it }, Modifier.weight(1f), label = { Text("kWh") }, singleLine = true, keyboardOptions = num)
                    OutlinedTextField(cost, { cost = it }, Modifier.weight(1f), label = { Text("Cost") }, singleLine = true, keyboardOptions = num)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = cur == "GBP", onClick = { cur = "GBP" }, label = { Text("£") })
                    FilterChip(selected = cur == "EUR", onClick = { cur = "EUR" }, label = { Text("€") })
                    Spacer(Modifier.weight(1f))
                    Text("Include")
                    Switch(checked = included, onCheckedChange = { included = it })
                }
                Text("Comparison (blank = the public defaults)", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(mpg, { mpg = it }, Modifier.weight(1f), label = { Text("mpg") },
                        placeholder = { Text("%.1f".format(defMpg)) }, singleLine = true, keyboardOptions = num)
                    OutlinedTextField(mpk, { mpk = it }, Modifier.weight(1f), label = { Text("mi/kWh") },
                        placeholder = { Text("%.1f".format(defMpk)) }, singleLine = true, keyboardOptions = num)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(fuel, { fuel = it }, Modifier.weight(1f), label = { Text("Fuel per litre") }, singleLine = true,
                        keyboardOptions = num)
                    FilterChip(selected = fcur == "GBP", onClick = { fcur = "GBP" }, label = { Text("£") })
                    FilterChip(selected = fcur == "EUR", onClick = { fcur = "EUR" }, label = { Text("€") })
                }
                row.fuelNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    onReset?.let { TextButton(onClick = it) { Text("Reset to receipt") } }
                    onDelete?.let { TextButton(onClick = it) { Text("Delete", color = MaterialTheme.colorScheme.error) } }
                }
            }
        },
        confirmButton = {
            val fuelV = fuel.takeIf { it.isNotBlank() }?.removePrefix("£")?.removePrefix("€")?.toDoubleOrNull()
            val okOpt = (mpg.isBlank() || mpg.toDoubleOrNull() != null) && (mpk.isBlank() || mpk.toDoubleOrNull() != null) &&
                (fuel.isBlank() || fuelV != null)
            TextButton(onClick = { onSave(row.copy(date = date, name = name.trim(), kwh = k!!, cost = c!!, currency = cur,
                excluded = !included, mpg = mpg.toDoubleOrNull(), milesPerKwh = mpk.toDoubleOrNull(),
                fuelPrice = fuelV, fuelCurrency = if (fuelV != null) fcur else null,
                // a typed price replaces an automatic one's note
                fuelNote = if (fuelV != null && fuelV == row.fuelPrice && fcur == row.fuelCurrency) row.fuelNote else null)) },
                enabled = dateOk && k != null && k >= 0 && c != null && c >= 0 && okOpt) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
