package it.pontesalute

import android.content.Context
import android.net.Uri
import androidx.health.connect.client.HealthConnectClient
import kotlinx.coroutines.CancellationException
import org.json.JSONException
import java.io.IOException
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class RunResult(
    val synced: Int,
    val skipped: Int,
    val remaining: Int,
    /** > 0: limite Strava raggiunto, si può riprendere tra questi secondi. */
    val waitSec: Long = 0,
    val error: String? = null,
    /** L'errore è temporaneo (rete, Health Connect occupato): conviene riprovare più tardi. */
    val retry: Boolean = false,
)

/** Esegue una sincronizzazione: legge dalla sorgente e scrive in ogni destinazione i dati scelti. */
object JobRunner {

    private fun usesHc(job: SyncJob) = job.source?.kind == Kind.HEALTH_CONNECT || AppRef.HEALTH_CONNECT in job.destinations
    private fun usesStrava(job: SyncJob) = job.source?.kind == Kind.STRAVA || AppRef.STRAVA in job.destinations
    private val CLOUDS = setOf(Kind.OURA, Kind.POLAR, Kind.WITHINGS)
    private fun usesIntervals(job: SyncJob) = job.source?.kind == Kind.INTERVALS || AppRef.INTERVALS in job.destinations

    /** Una parte con le sole destinazioni compatibili con la sua sorgente. */
    private fun partsOf(job: SyncJob) = job.parts().map { p -> p.copy(destinations = p.destinations.filter { p.whyNot(it) == null }.toSet()) }
        .filter { it.destinations.isNotEmpty() && it.types.isNotEmpty() }

    /** Cosa manca per poter eseguire la sincronizzazione (null = si può), per tutte le sue sorgenti. */
    fun requirement(context: Context, prefs: Prefs, job: SyncJob, granted: Set<String>): String? {
        job.problem()?.let { return it }
        if (job.typeSources.isEmpty()) return partRequirement(context, prefs, job, granted)
        return partsOf(job).firstNotNullOfOrNull { partRequirement(context, prefs, it, granted) }
    }

    private fun partRequirement(context: Context, prefs: Prefs, job: SyncJob, granted: Set<String>): String? {
        job.problem()?.let { return it }
        val src = job.source!!
        return when {
            usesStrava(job) && !prefs.isConnected -> "Collega Strava"
            usesIntervals(job) && prefs.intervalsKey == null -> "Collega Intervals.icu"
            src.kind in CLOUDS && !CloudAuth(prefs, Cloud.of(src.kind)).connected -> "Collega ${Cloud.of(src.kind).label}"
            AppRef.STRAVA in job.destinations && !prefs.canUploadToStrava ->
                "Ricollega Strava consentendo il caricamento delle attività"
            usesHc(job) && HcPermissions.sdkStatus(context) != HealthConnectClient.SDK_AVAILABLE -> "Health Connect non disponibile"
            src.kind == Kind.HEALTH_CONNECT && job.types.none { HcPermissions.read(it) in granted } ->
                "Concedi i permessi di lettura in Health Connect"
            AppRef.HEALTH_CONNECT in job.destinations && job.typesFor(AppRef.HEALTH_CONNECT).none { HcPermissions.write(it) in granted } ->
                "Concedi i permessi di scrittura in Health Connect"
            else -> null
        }
    }

    /**
     * @param maxSynced per la prova: si ferma dopo N elementi sincronizzati
     * @param maxChecks per la prova: quanti elementi esaminare al massimo
     * @param spread per la prova: comincia dal più vecchio, dal più recente e da uno a metà
     */
    suspend fun run(
        context: Context,
        job: SyncJob,
        maxSynced: Int = Int.MAX_VALUE,
        maxChecks: Int = Int.MAX_VALUE,
        spread: Boolean = false,
        ignoreDone: Boolean = false,
    ): RunResult {
        if (job.typeSources.isEmpty()) return runPart(context, job, maxSynced, maxChecks, spread, ignoreDone, job.title)
        // Una parte per sorgente; il totale è la somma. Ci si ferma al primo errore o limite.
        var total = RunResult(0, 0, 0)
        for (part in partsOf(job)) {
            val r = runPart(context, part, maxSynced, maxChecks, spread, ignoreDone, job.title)
            total = RunResult(total.synced + r.synced, total.skipped + r.skipped, total.remaining + r.remaining, r.waitSec, r.error, r.retry)
            if (r.error != null || r.waitSec > 0) return total
        }
        Prefs(context).setRemaining(job.id, total.remaining)
        return total
    }

    private suspend fun runPart(
        context: Context,
        job: SyncJob,
        maxSynced: Int,
        maxChecks: Int,
        spread: Boolean,
        ignoreDone: Boolean,
        logTitle: String,
    ): RunResult {
        val prefs = Prefs(context)
        var synced = 0
        var skippedCount = 0
        var remaining = prefs.remaining(job.id)
        fun log(msg: String) = prefs.appendLog("[$logTitle] $msg")
        fun result(error: String? = null, retry: Boolean = false, waitSec: Long = 0): RunResult {
            error?.let { log("Errore: $it") }
            return RunResult(synced, skippedCount, remaining, waitSec, error, retry)
        }

        val granted = if (usesHc(job) && HcPermissions.sdkStatus(context) == HealthConnectClient.SDK_AVAILABLE)
            HcPermissions.granted(context) else emptySet()
        partRequirement(context, prefs, job, granted)?.let { return result(it) }

        val src = job.source!!
        val api = StravaApi(prefs)
        val reader by lazy { HealthConnectReader(context, granted) }
        val icu by lazy { IntervalsApi(prefs.intervalsKey.orEmpty()) }
        val source: Source = when (src.kind) {
            Kind.STRAVA -> StravaSource(api)
            Kind.INTERVALS -> IntervalsSource(icu)
            Kind.OURA -> OuraSource(CloudAuth(prefs, Cloud.OURA))
            Kind.POLAR -> PolarSource(CloudAuth(prefs, Cloud.POLAR))
            Kind.WITHINGS -> WithingsSource(CloudAuth(prefs, Cloud.WITHINGS))
            Kind.HEALTH_CONNECT -> HealthConnectSource(reader, src.pkg!!, job.sourceLabel)
            Kind.FILES -> FileSource(context, Uri.parse(job.importFolder!!))
        }
        val destinations: List<Destination> = job.destinations.sortedBy { it.kind }.map {
            when (it.kind) {
                Kind.HEALTH_CONNECT -> HealthConnectDestination(HealthConnectWriter(context), reader, granted)
                Kind.STRAVA -> StravaDestination(api)
                Kind.INTERVALS -> IntervalsDestination(icu)
                // Le loro API non accettano dati da altre app: nell'app non compaiono tra le destinazioni
                Kind.OURA, Kind.POLAR, Kind.WITHINGS -> return result("${Apps.label(it)} non può essere una destinazione")
                Kind.FILES -> FileDestination(context, Uri.parse(job.exportFolder!!), job.formats)
            }
        }
        val accepted = destinations.associateWith { job.typesFor(it.ref) }
        val types = accepted.values.flatten().toSet()

        val zone = ZoneId.systemDefault()
        val after = job.fromDay?.let { LocalDate.ofEpochDay(it).atStartOfDay(zone).toInstant() } ?: Instant.EPOCH
        val before = job.untilDay?.let { LocalDate.ofEpochDay(it).plusDays(1).atStartOfDay(zone).toInstant() }
            ?: Instant.now().plus(1, ChronoUnit.DAYS)
        // Risincronizzazione: si riesamina tutto il periodo, anche quello già fatto (i doppioni li evitano le destinazioni)
        val done = destinations.associateWith { if (ignoreDone) mutableSetOf() else prefs.done(job.id, it.ref).toMutableSet() }
        val skipped = if (ignoreDone) mutableSetOf() else prefs.skipped(job.id).toMutableSet()
        val empty = if (ignoreDone) mutableSetOf() else prefs.empty(job.id).toMutableSet()
        // In risincronizzazione lo stato salvato si integra, non si sostituisce
        fun saveDone(d: Destination) =
            prefs.setDone(job.id, d.ref, if (ignoreDone) prefs.done(job.id, d.ref) + done.getValue(d) else done.getValue(d))
        fun saveSkipped() = prefs.setSkipped(job.id, if (ignoreDone) prefs.skipped(job.id) + skipped else skipped)
        fun saveEmpty() = prefs.setEmpty(job.id, if (ignoreDone) prefs.empty(job.id) + empty else empty)
        fun saveRemaining() { if (!ignoreDone) prefs.setRemaining(job.id, remaining) }
        fun pending(item: SourceItem) = destinations.filter { item.type in accepted.getValue(it) && item.key !in done.getValue(it) }

        try {
            var todo = source.list(types, after, before).filter { it.key !in skipped && it.key !in empty && pending(it).isNotEmpty() }
            (source as? HealthConnectSource)?.unreadable?.takeIf { it.isNotEmpty() }?.let { list ->
                log("Manca il permesso di leggere: ${list.joinToString(", ") { it.label }}")
            }
            remaining = todo.size
            saveRemaining()
            if (spread && todo.size > 2) {
                val first = listOf(0, todo.lastIndex, todo.size / 2).distinct()
                todo = first.map { todo[it] } + todo.filterIndexed { i, _ -> i !in first }
            }

            var checks = 0
            for (item in todo) {
                if (synced >= maxSynced || checks >= maxChecks) break
                val targets = pending(item)
                val cost = (if (item.type == DataType.WORKOUTS) source.stravaCost else 0) + targets.sumOf { it.stravaCost }
                if (cost > 0) api.waitSeconds(cost).let { if (it > 0) throw RateLimitException(it) }

                val loaded = try {
                    source.load(item)
                } catch (e: Exception) {
                    Loaded.Skip("dati non leggibili (${itemError(e) ?: throw e})")
                }
                // Allenamento escluso dai filtri: si ricorda come "vuoto", senza scriverlo nel registro
                // (cambiando i filtri l'elenco si azzera e viene riesaminato)
                val excluded = ((loaded as? Loaded.Ok)?.payload as? Payload.Training)?.workout?.let(job.filter::excludes)
                if (excluded != null) {
                    empty += item.key
                    saveEmpty()
                    remaining--
                    saveRemaining()
                    continue
                }
                if (loaded != Loaded.Empty) checks++
                when (loaded) {
                    Loaded.Empty -> {
                        // Niente da copiare: non si segnala; il mese in corso si riguarda al giro dopo
                        if (item.final) {
                            empty += item.key
                            saveEmpty()
                        }
                    }
                    is Loaded.Skip -> {
                        // Un elemento non ancora definitivo si riprova al giro dopo
                        if (item.final) {
                            skipped += item.key
                            saveSkipped()
                        }
                        skippedCount++
                        log("Saltato \"${item.name}\" del ${fmtDate(item.start)}: ${loaded.reason}")
                    }
                    is Loaded.Ok -> {
                        val outcomes = mutableListOf<String>()
                        var ok = false
                        for (d in targets) {
                            try {
                                outcomes += d.write(item, loaded.payload)
                                ok = true
                                if (item.final) done.getValue(d).add(item.key)
                            } catch (e: MissingPermission) {
                                outcomes += "${Apps.label(d.ref)}: ${e.message}"
                            } catch (e: Exception) {
                                // Rifiutato per i dati di questo elemento: lo si segna e si va avanti
                                outcomes += "${Apps.label(d.ref)}: non riuscito (${itemError(e) ?: throw e})"
                                if (item.final) done.getValue(d).add(item.key)
                            }
                            saveDone(d)
                        }
                        if (ok) synced++
                        log("${if (ok) "✓" else "✗"} ${describe(item, loaded.payload)} → ${outcomes.joinToString("; ")}")
                    }
                }
                remaining--
                saveRemaining()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RateLimitException) {
            val resumeAt = System.currentTimeMillis() + e.waitSec * 1000
            log("Limite richieste Strava raggiunto ($synced sincronizzati in questo giro): si può riprendere ${fmtWhen(resumeAt)}")
            return result(waitSec = e.waitSec)
        } catch (e: SecurityException) {
            return result(
                "accesso negato (Health Connect o cartella). Controlla i permessi; per lavorare con l'app chiusa " +
                    "Health Connect chiede anche l'accesso in background."
            )
        } catch (e: HealthConnectBusy) {
            return result("Health Connect: ${e.message}", retry = true)
        } catch (e: StravaException) {
            return result(e.message, retry = e.code >= 500)
        } catch (e: IntervalsException) {
            return result(e.message, retry = e.code >= 500 || e.code == 429)
        } catch (e: CloudException) {
            return result(e.message, retry = e.code >= 500 || e.code == 429)
        } catch (e: IOException) {
            return result("Problema di rete: ${e.message}", retry = true)
        } catch (e: Exception) {
            return result(e.message ?: e.javaClass.simpleName)
        }
        return result()
    }

    private fun describe(item: SourceItem, payload: Payload): String = when (payload) {
        is Payload.Training -> {
            val w = payload.workout
            val km = "%.1f".format(w.distanceM / 1000)
            "${w.name} del ${fmtDate(w.start)} · ${w.sport.label} · $km km"
        }
        is Payload.Series -> {
            val n = payload.samples.count { payload.type != DataType.SLEEP || it.stage == Sample.SESSION }
            val unit = when {
                payload.type == DataType.SLEEP -> if (n == 1) "notte" else "notti"
                payload.type == DataType.NUTRITION -> if (n == 1) "pasto" else "pasti"
                else -> if (n == 1) "valore" else "valori"
            }
            "${item.name} ($n $unit)"
        }
    }

    /** Errori dovuti ai dati di un solo elemento (lo si salta); null = errore da non ignorare. */
    private fun itemError(e: Exception): String? = when (e) {
        is CancellationException, is SecurityException, is RateLimitException, is HealthConnectBusy -> null
        is IllegalArgumentException, is JSONException, is DateTimeException, is ClassCastException, is ArithmeticException ->
            e.message ?: e.javaClass.simpleName
        is StravaException -> if (e.code in 400..499 && e.code != 401) e.message else null
        is IntervalsException -> if (e.code in 400..499 && e.code !in setOf(401, 403, 429)) e.message else null
        is CloudException -> if (e.code in 400..499 && e.code !in setOf(401, 403, 429)) e.message else null
        else -> null
    }
}
