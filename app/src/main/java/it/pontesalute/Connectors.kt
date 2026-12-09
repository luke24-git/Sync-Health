package it.pontesalute

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.health.connect.client.records.ExerciseSessionRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Un elemento da sincronizzare: un allenamento, un mese di dati di un tipo, un file.
 * [final] = false se i dati possono ancora cambiare (il mese in corso): si riscrive al giro dopo.
 */
data class SourceItem(
    val key: String,
    val type: DataType,
    val name: String,
    val start: Instant,
    val payload: Any?,
    val final: Boolean = true,
)

/** Un intervallo di tempo da leggere. */
data class Period(val start: Instant, val end: Instant)

sealed interface Loaded {
    data class Ok(val payload: Payload) : Loaded
    data class Skip(val reason: String) : Loaded
    /** Niente da copiare (un mese senza dati, un file fuori dal periodo scelto): non va segnalato. */
    data object Empty : Loaded
}

/** App da cui leggere. */
interface Source {
    /** Richieste a Strava per caricare un elemento (per rispettare i limiti). */
    val stravaCost: Int
    suspend fun list(types: Set<DataType>, after: Instant, before: Instant): List<SourceItem>
    suspend fun load(item: SourceItem): Loaded
}

/** App in cui scrivere. */
interface Destination {
    val ref: AppRef
    val stravaCost: Int
    /** Scrive e restituisce una breve descrizione dell'esito. */
    suspend fun write(item: SourceItem, payload: Payload): String
}

/** Errore temporaneo di Health Connect (per esempio troppe scritture): si riprova più tardi. */
class HealthConnectBusy(cause: Exception) : IOException(cause.message, cause)

/** Manca un permesso per un tipo di dati: l'elemento resta da fare per quando lo si concede. */
class MissingPermission(message: String) : Exception(message)

private fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "app" }

/** Attività di Strava (solo allenamenti). */
class StravaSource(private val api: StravaApi) : Source {
    override val stravaCost = 2

    override suspend fun list(types: Set<DataType>, after: Instant, before: Instant) =
        if (DataType.WORKOUTS !in types) emptyList()
        else api.listActivities(after.epochSecond, before.epochSecond)
            .map { SourceItem("strava-${it.id}", DataType.WORKOUTS, it.name, it.start, it.id) }

    override suspend fun load(item: SourceItem): Loaded {
        val id = item.payload as Long
        val d = api.detail(id)
        val streams = if (d.optBoolean("manual", false)) null else api.streams(id)
        return Loaded.Ok(Payload.Training(StravaApi.parse(d, streams)))
    }
}

/** Dati che un'app (Samsung Health, Zepp, Fitbit…) ha scritto in Health Connect. */
class HealthConnectSource(
    private val reader: HealthConnectReader,
    private val pkg: String,
    private val appName: String,
) : Source {
    override val stravaCost = 0
    private val zone = ZoneId.systemDefault()

    /** Tipi scelti che non si possono leggere perché manca il permesso. */
    var unreadable: List<DataType> = emptyList()
        private set

    override suspend fun list(types: Set<DataType>, after: Instant, before: Instant): List<SourceItem> {
        unreadable = types.filterNot(reader::canRead)
        val out = mutableListOf<SourceItem>()
        if (DataType.WORKOUTS in types && reader.canRead(DataType.WORKOUTS)) {
            out += reader.sessions(after, before, pkg).map {
                SourceItem("hc-${it.metadata.id}", DataType.WORKOUTS, it.title ?: Sport.fromHc(it.exerciseType).label, it.startTime, it)
            }
        }
        // Gli altri dati si copiano un mese alla volta
        val now = Instant.now()
        val end = minOf(before, now)
        val monthName = DateTimeFormatter.ofPattern("MM/yyyy")
        for (type in types.filter { it != DataType.WORKOUTS && reader.canRead(it) }) {
            val first = reader.firstTime(type, after, end, pkg) ?: continue
            var month = YearMonth.from(first.atZone(zone))
            val last = YearMonth.from(end.atZone(zone))
            while (!month.isAfter(last)) {
                val a = maxOf(month.atDay(1).atStartOfDay(zone).toInstant(), after)
                val b = minOf(month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant(), before)
                if (b.isAfter(a)) out += SourceItem(
                    key = "hc-$pkg-${type.file}-$month",
                    type = type,
                    name = "${type.label} ${month.format(monthName)}",
                    start = a,
                    payload = Period(a, b),
                    final = b.isBefore(now.minus(Duration.ofDays(1))),
                )
                month = month.plusMonths(1)
            }
        }
        return out.sortedBy { it.start }
    }

    override suspend fun load(item: SourceItem): Loaded {
        if (item.type == DataType.WORKOUTS) return Loaded.Ok(Payload.Training(reader.toWorkout(item.payload as ExerciseSessionRecord)))
        val p = item.payload as Period
        val samples = reader.samples(item.type, p.start, p.end, pkg)
        if (samples.isEmpty()) return Loaded.Empty
        return Loaded.Ok(Payload.Series(item.type, samples, "${YearMonth.from(p.start.atZone(zone))}_${slug(appName)}"))
    }
}

/**
 * File in una cartella (e nelle sue sottocartelle): GPX, TCX e FIT per gli allenamenti, CSV per gli
 * altri dati (il nome dice il tipo: peso_….csv, battito_….csv…).
 */
class FileSource(private val context: Context, private val folder: Uri) : Source {
    override val stravaCost = 0
    private var after = Instant.EPOCH
    private var before = Instant.MAX

    override suspend fun list(types: Set<DataType>, after: Instant, before: Instant): List<SourceItem> = withContext(Dispatchers.IO) {
        this@FileSource.after = after
        this@FileSource.before = before
        val out = mutableListOf<SourceItem>()
        walk(DocumentsContract.getTreeDocumentId(folder), 0) { id, name, modified ->
            val type = when {
                ActivityFiles.isActivity(name) -> DataType.WORKOUTS
                name.lowercase().endsWith(".csv") -> DataType.fromFileName(name)
                else -> null
            }
            if (type != null && type in types) {
                val key = "file-${name.take(60)}-${Integer.toHexString(id.hashCode())}"
                out += SourceItem(key, type, name, Instant.ofEpochMilli(modified), id)
            }
        }
        out.sortedBy { it.name.lowercase() }
    }

    private fun walk(parentId: String, depth: Int, onFile: (id: String, name: String, modified: Long) -> Unit) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, parentId)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED)
        context.contentResolver.query(children, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                if (c.getString(2) == Document.MIME_TYPE_DIR) {
                    if (depth < 3) walk(id, depth + 1, onFile)
                } else onFile(id, name, if (c.isNull(3)) 0 else c.getLong(3))
            }
        }
    }

    override suspend fun load(item: SourceItem): Loaded = withContext(Dispatchers.IO) {
        try {
            val uri = DocumentsContract.buildDocumentUriUsingTree(folder, item.payload as String)
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("impossibile aprire il file")
            input.use {
                if (item.type == DataType.WORKOUTS) {
                    val w = ActivityFiles.parse(item.name, it, item.key)
                    if (w.start.isBefore(after) || !w.start.isBefore(before)) Loaded.Empty
                    else Loaded.Ok(Payload.Training(w))
                } else {
                    val all = Csv.read(item.type, it.readBytes().toString(Charsets.UTF_8), Instant.EPOCH, Instant.MAX)
                    val samples = all.filter { s -> !s.end.isBefore(after) && s.start.isBefore(before) }
                    when {
                        all.isEmpty() -> Loaded.Skip("nessuna riga valida: controlla colonne e formato delle date")
                        samples.isEmpty() -> Loaded.Empty
                        else -> Loaded.Ok(Payload.Series(item.type, samples, item.name.substringBeforeLast('.')))
                    }
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException || e is SecurityException) throw e
            // File rovinato o non leggibile: si salta solo questo
            throw IllegalArgumentException(e.message ?: e.javaClass.simpleName)
        }
    }
}

/** Scrive in Health Connect: da lì leggono Samsung Health e le altre app collegate. */
class HealthConnectDestination(
    private val writer: HealthConnectWriter,
    private val reader: HealthConnectReader,
    private val granted: Set<String>,
) : Destination {
    override val ref = AppRef.HEALTH_CONNECT
    override val stravaCost = 0

    override suspend fun write(item: SourceItem, payload: Payload): String {
        val type = (payload as? Payload.Series)?.type ?: DataType.WORKOUTS
        if (HcPermissions.write(type) !in granted) throw MissingPermission("manca il permesso di scrivere «${type.label}» in Health Connect")
        return try {
            when (payload) {
                is Payload.Training -> {
                    val existing = reader.existingWorkout(payload.workout)
                    if (existing != null) "Health Connect: già presente ($existing)"
                    else {
                        writer.write(payload.workout)
                        "Health Connect: scritto"
                    }
                }
                is Payload.Series -> {
                    val fresh = reader.withoutExisting(payload.type, payload.samples)
                    val n = if (fresh.isEmpty()) 0 else writer.writeSamples(payload.type, fresh)
                    val dup = payload.samples.size - fresh.size
                    val note = when {
                        dup == 1 -> " (1 valore già presente da un'altra app)"
                        dup > 1 -> " ($dup valori già presenti da altre app)"
                        else -> ""
                    }
                    "Health Connect: $n record$note"
                }
            }
        } catch (e: Exception) {
            when (e) {
                is CancellationException, is SecurityException, is IllegalArgumentException -> throw e
                else -> throw HealthConnectBusy(e)
            }
        }
    }
}

/** Carica gli allenamenti su Strava. */
class StravaDestination(private val api: StravaApi) : Destination {
    override val ref = AppRef.STRAVA
    override val stravaCost = 15 // controllo doppioni + caricamento + attesa elaborazione + correzione sport

    override suspend fun write(item: SourceItem, payload: Payload): String = when (payload) {
        is Payload.Training -> api.upload(payload.workout)
        is Payload.Series -> throw IllegalArgumentException("Strava accetta solo allenamenti")
    }
}

/**
 * Salva i dati in una cartella: per ogni allenamento un file in ciascuno dei [formats] scelti
 * (TCX, GPX, FIT) e un CSV per tipo di dati e mese.
 */
class FileDestination(
    private val context: Context,
    private val folder: Uri,
    private val formats: Set<WorkoutFormat> = setOf(WorkoutFormat.TCX),
) : Destination {
    override val ref = AppRef.FILES
    override val stravaCost = 0
    private val parentId = DocumentsContract.getTreeDocumentId(folder)

    /** Nome → id dei file già nella cartella: si riscrivono invece di crearne copie. */
    private val existing: MutableMap<String, String> by lazy {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, parentId)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
        val map = HashMap<String, String>()
        context.contentResolver.query(children, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) map[c.getString(1)] = c.getString(0)
        }
        map
    }

    override suspend fun write(item: SourceItem, payload: Payload): String = withContext(Dispatchers.IO) {
        when (payload) {
            is Payload.Training -> {
                val w = payload.workout
                val date = w.start.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm"))
                val base = "${date}_${w.sport.name.lowercase()}_${w.key.replace(Regex("[^A-Za-z0-9-]"), "")}"
                val saved = mutableListOf<String>()
                val missing = mutableListOf<String>()
                for (f in formats.sortedBy { it.ordinal }) {
                    val bytes = f.build(w)
                    if (bytes == null) { missing += f.label; continue }
                    save("$base.${f.ext}", f.mime, bytes)
                    saved += f.label
                }
                val note = if (missing.isEmpty()) "" else " (${missing.joinToString("/")} non creato: allenamento senza GPS)"
                "file ${saved.joinToString("+")}$note: $base".let { if (saved.isEmpty()) "nessun file$note" else it }
            }
            is Payload.Series -> {
                val name = "${payload.type.file}_${payload.label}.csv"
                save(name, "text/csv", Csv.write(payload.type, payload.samples).toByteArray(Charsets.UTF_8))
                "file: $name"
            }
        }
    }

    private fun save(name: String, mime: String, bytes: ByteArray) {
        val resolver = context.contentResolver
        val old = existing[name]?.let { DocumentsContract.buildDocumentUriUsingTree(folder, it) }
        val rewritten = old != null && runCatching { resolver.openOutputStream(old, "wt")?.use { it.write(bytes) } != null }
            .getOrDefault(false)
        if (rewritten) return
        val parent = DocumentsContract.buildDocumentUriUsingTree(folder, parentId)
        val doc = DocumentsContract.createDocument(resolver, parent, mime, name)
            ?: throw IOException("Impossibile creare $name nella cartella scelta")
        existing[name] = DocumentsContract.getDocumentId(doc)
        resolver.openOutputStream(doc)?.use { it.write(bytes) } ?: throw IOException("Impossibile scrivere $name")
    }
}
