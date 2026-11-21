package com.richw.sunsynk

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.richw.sunsynk.analysis.EvSavings
import com.richw.sunsynk.analysis.EvSavingsConfig
import com.richw.sunsynk.analysis.EvSavingsResult
import com.richw.sunsynk.api.FuelPriceSource
import com.richw.sunsynk.api.FuelStation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

data class EvSavingsUiState(
    val result: EvSavingsResult? = null,
    val config: EvSavingsConfig = EvSavingsConfig(),
    val stations: List<FuelStation> = emptyList(),
    val daysSavedAt: String? = null,        // the analysis run the charging comes from
    val petrolUpdated: Long = 0,            // when petrol prices were last fetched (epoch ms)
    val busy: String? = null,
    val notice: String? = null,
    val receipts: List<com.richw.sunsynk.api.PublicCharge> = emptyList(),   // downloaded Electroverse receipts
    val localPence: Map<String, Double> = emptyMap(),   // local petrol p/litre by date, for the public charges' estimates
    val error: String? = null,
    /** Odometer readings from the OBD app, and the estimate checked against them (null = not available). */
    val odometer: List<com.richw.sunsynk.analysis.OdoPoint> = emptyList(),
    val mileage: com.richw.sunsynk.analysis.MileageComparison? = null,
    val mileageNote: String? = null,
    /** Where home charging's efficiency came from (per charge from the OBD app, or the setting). */
    val efficiencyNote: String? = null,
)

/**
 * EV tab: home charging (the last analysis run's days, tariffDays.json, plus Indra days before
 * them and the configured before-charger months) vs a petrol car doing the same miles at local
 * supermarket prices ([FuelPriceSource]). Recomputed whenever a new analysis run is saved or
 * petrol prices are refreshed (automatically when over 12 hours old).
 */
class EvSavingsViewModel(private val context: Context) : ViewModel() {
    private val prefs = PrefsStore(context)
    private val configStore = ConfigStore(context)
    private val fuel = FuelPriceSource(File(context.filesDir, "fuelData"))
    private var job: Job? = null

    private val _state = MutableStateFlow(EvSavingsUiState(config = configStore.load().evSavings, stations = prefs.fuelStations))
    val state = _state.asStateFlow()

    init { reload(fetchIfStale = true) }

    /** Recompute from what's saved; with [fetchIfStale], top up petrol prices first when old. */
    fun reload(fetchIfStale: Boolean = false) {
        val stale = System.currentTimeMillis() - fuel.lastUpdated() > FuelPriceSource.MAX_AGE_HOURS * 3600_000
        if (fetchIfStale && stale) refresh() else launch(null) { compute(fetch = false) }
    }

    /** The tab became visible: pick up a newer analysis run. */
    fun onShown() {
        val saved = maxOf(File(context.filesDir, "tariffDays.json").lastModified(),
            File(context.filesDir, "electroverseData/payments.json").lastModified())
        val shownAt = _state.value.daysSavedAt
        if (shownAt == null || saved > lastDaysModified) reload(fetchIfStale = true)
    }

    fun refresh(force: Boolean = false) = launch("Fetching petrol prices…") { compute(fetch = true, force = force) }

    fun findStations(postcode: String, radiusMiles: Double) = launch("Finding supermarket forecourts…") {
        val (lat, lon) = fuel.locate(postcode.trim())
        val found = fuel.findStations(lat, lon, radiusMiles)
        if (found.isEmpty()) throw Exception("No Tesco, Asda, Sainsbury's or Morrisons forecourts within $radiusMiles miles")
        prefs.fuelStations = found
        _state.value = _state.value.copy(stations = found, busy = "Fetching prices for ${found.size} forecourts…")
        compute(fetch = true)
    }

    fun saveConfig(cfg: EvSavingsConfig) {
        configStore.save(configStore.load().copy(evSavings = cfg))
        _state.value = _state.value.copy(config = cfg)
        launch(null) { compute(fetch = false) }
    }

    private var lastDaysModified = 0L
    @Volatile private var receipts: List<com.richw.sunsynk.api.PublicCharge> = emptyList()
    @Volatile private var localPenceByDate: Map<String, Double> = emptyMap()

    /** Save an edited public charge: a custom charge is replaced; a receipt gets an edit holding only
     *  the fields that differ from the download (no edit left = the receipt as downloaded). */
    fun savePublicRow(row: com.richw.sunsynk.analysis.PublicRow) {
        val cfg = _state.value.config
        if (row.customId != null) {
            saveConfig(cfg.copy(customCharges = cfg.customCharges.map {
                if (it.id == row.customId) it.copy(date = row.date, name = row.name, kwh = row.kwh, cost = row.cost,
                    currency = row.currency, excluded = row.excluded, mpg = row.mpg, milesPerKwh = row.milesPerKwh,
                    fuelPrice = row.fuelPrice, fuelCurrency = row.fuelCurrency, fuelNote = row.fuelNote) else it
            }.sortedBy { it.date }))
            return
        }
        val pk = row.pk ?: return
        val orig = _state.value.receipts.firstOrNull { it.pk == pk } ?: return
        val origDate = orig.start.atZone(EvSavings.ZONE).toLocalDate().toString()
        val origName = listOf(orig.operator, orig.address).filter { it.isNotBlank() }.joinToString(", ")
        val edit = com.richw.sunsynk.analysis.ReceiptEdit(pk,
            date = row.date.takeIf { it != origDate }, name = row.name.takeIf { it != origName },
            kwh = row.kwh.takeIf { it != orig.kwh }, cost = row.cost.takeIf { it != orig.gross },
            currency = row.currency.takeIf { it != orig.currency }, excluded = row.excluded,
            mpg = row.mpg, milesPerKwh = row.milesPerKwh, fuelPrice = row.fuelPrice, fuelCurrency = row.fuelCurrency,
            fuelNote = row.fuelNote)
        val keep = edit != com.richw.sunsynk.analysis.ReceiptEdit(pk)
        saveConfig(cfg.copy(receiptEdits = cfg.receiptEdits.filter { it.pk != pk } + listOfNotNull(edit.takeIf { keep })))
    }

    fun resetReceipt(pk: Int) {
        val cfg = _state.value.config
        saveConfig(cfg.copy(receiptEdits = cfg.receiptEdits.filter { it.pk != pk }))
    }

    fun deleteCustom(id: String) {
        val cfg = _state.value.config
        saveConfig(cfg.copy(customCharges = cfg.customCharges.filter { it.id != id }))
    }

    /** Merge ElectroFind's custom charges (by id; a re-import replaces) and adopt its Trip tab
     *  € rate, mpg and fuel price (£/litre) for public charging. */
    fun importElectroFind(uri: android.net.Uri) = launch("Importing from ElectroFind…") {
        val text = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        } ?: throw Exception("Couldn't read that file")
        val (charges, st) = EvSavings.parseElectroFind(text)
        if (charges.isEmpty() && st == null) throw Exception("No ElectroFind trip log in that file")
        val cur = _state.value.config
        val ids = charges.map { it.id }.toSet()
        val cfg = cur.copy(
            customCharges = (cur.customCharges.filter { it.id !in ids } + charges).sortedBy { it.date },
            eurToGbp = st?.eurToGbp ?: cur.eurToGbp,
            publicMpg = st?.mpg ?: cur.publicMpg,
            publicMilesPerKwh = st?.milesPerKwh ?: cur.publicMilesPerKwh,
            publicFuelPrice = st?.fuelPrice ?: cur.publicFuelPrice,
            publicFuelCurrency = if (st?.fuelPrice != null) "GBP" else cur.publicFuelCurrency)
        configStore.save(configStore.load().copy(evSavings = cfg))
        _state.value = _state.value.copy(config = cfg)
        compute(fetch = false)
        _state.value = _state.value.copy(error = null, notice = "Imported ${charges.size} charges from ElectroFind" +
            (st?.let { " and its settings (€ rate ${it.eurToGbp}, ${it.mpg} mpg, ${it.milesPerKwh} mi/kWh, £${it.fuelPrice}/litre)" } ?: ""))
    }

    private fun launch(busy: String?, block: suspend () -> Unit) {
        job?.cancel()
        job = viewModelScope.launch {
            _state.value = _state.value.copy(busy = busy, error = null)
            try {
                block()
                _state.value = _state.value.copy(busy = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(busy = null, error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private suspend fun compute(fetch: Boolean, force: Boolean = false) {
        val stations = _state.value.stations
        val cfg = _state.value.config
        val (national, histories) = withContext(Dispatchers.IO) {
            val csv = if (fetch) fuel.nationalCsv(force) else runCatching { File(context.filesDir, "fuelData/national.csv").readText() }.getOrDefault("")
            val h = stations.associate { s ->
                s.id to (if (fetch) runCatching { fuel.history(s.id, force) }.getOrElse { fuel.cachedHistory(s.id) }
                         else fuel.cachedHistory(s.id))
            }
            Pair(EvSavings.parseNational(csv), h)
        }
        val daysFile = File(context.filesDir, "tariffDays.json")
        var effNote: String? = null
        val (result, savedAt) = withContext(Dispatchers.Default) {
            val history = TariffHistoryDaysStore(context).load()
            val flat = if (history == null) emptyList()
                else EvSavings.evDays(history, EvSavings.indraDailyKwh(File(context.filesDir, "indraData")))
            // Each day's own charging efficiency from the OBD app's charges, where it has them.
            val home = if (!cfg.perChargeEfficiency) { effNote = null; flat } else {
                val got = com.richw.sunsynk.share.ChargeEfficiencySource.load(context)
                val daily = EvSavings.dailyEfficiency(got.getOrNull().orEmpty())
                val withEff = flat.map { d -> daily[d.date]?.let { d.copy(efficiency = it) } ?: d }
                val n = withEff.filter { it.efficiency != null }
                effNote = got.exceptionOrNull()?.let { "Per-charge efficiency unavailable (${it.message}); using %.1f%%".format(cfg.chargeEfficiency * 100) }
                    ?: if (n.isEmpty()) "No per-charge efficiencies from the OBD app yet (open it once); using %.1f%%".format(cfg.chargeEfficiency * 100)
                    else "Charging efficiency per charge from the OBD app on %d of %d home days (%.1f%% overall), %.1f%% on the rest".format(
                        n.size, withEff.size, n.sumOf { it.kwh * it.efficiency!! } * 100 / n.sumOf { it.kwh }, cfg.chargeEfficiency * 100)
                withEff
            }
            receipts = com.richw.sunsynk.api.ElectroverseClient.loadCharges(File(context.filesDir, "electroverseData"))
            val public = EvSavings.publicDays(receipts, cfg.eurToGbp, cfg.customCharges, cfg.receiptEdits)
            val days = home + public
            val from = (histories.values.flatten().minOfOrNull { it.first }?.atZone(EvSavings.ZONE)?.toLocalDate())
                ?: LocalDate.now()
            val local = EvSavings.localDaily(histories, from, LocalDate.now())
            localPenceByDate = EvSavings.localPrices(public.map { it.date }.toSet() +
                cfg.customCharges.map { it.date } + receipts.map { it.start.atZone(EvSavings.ZONE).toLocalDate().toString() },
                national, local, stations.size)
            Pair(EvSavings.calculate(days, cfg, national, local, stations.size), history?.savedAt)
        }
        lastDaysModified = maxOf(daysFile.lastModified(), File(context.filesDir, "electroverseData/payments.json").lastModified())
        val odo = withContext(Dispatchers.IO) { com.richw.sunsynk.share.MileageSource.load(context) }
        val points = odo.getOrNull().orEmpty()
        val mileage = if (points.isEmpty()) null else
            com.richw.sunsynk.analysis.MileageCheck.compare(result.months, points, EvSavings.ZONE, System.currentTimeMillis(), cfg.mileageFrom)
        _state.value = _state.value.copy(receipts = receipts, localPence = localPenceByDate, result = result, daysSavedAt = savedAt ?: "", petrolUpdated = fuel.lastUpdated(),
            odometer = points, mileage = mileage, efficiencyNote = effNote,
            mileageNote = odo.exceptionOrNull()?.let { "Odometer readings unavailable: ${it.message ?: it.javaClass.simpleName}" },
            error = if (savedAt == null) "Run the analysis first: it saves the charging days this uses" else null)
    }

    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            EvSavingsViewModel(context.applicationContext) as T
    }
}
