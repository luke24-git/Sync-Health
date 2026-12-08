package it.pontesalute

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream

/** Errore restituito da Intervals.icu (codice HTTP in [code]). */
class IntervalsException(msg: String, val code: Int = 0) : IOException(msg)

/**
 * Intervals.icu con la chiave API personale (Impostazioni → Developer Settings): accesso "Basic"
 * con utente API_KEY. L'atleta "0" è quello della chiave.
 */
class IntervalsApi(private val key: String) {
    companion object {
        private const val BASE = "https://intervals.icu/api/v1"
        private val DAY = DateTimeFormatter.ISO_LOCAL_DATE

        /** Tipi di dati che Intervals.icu tiene: gli allenamenti e i valori giornalieri del "wellness". */
        val TYPES = setOf(
            DataType.WORKOUTS, DataType.STEPS, DataType.RESTING_HEART_RATE, DataType.HRV, DataType.VO2_MAX,
            DataType.RESPIRATORY_RATE, DataType.BLOOD_PRESSURE, DataType.OXYGEN, DataType.GLUCOSE,
            DataType.WEIGHT, DataType.BODY_FAT,
        )
    }

    data class Activity(val id: String, val name: String, val start: Instant)

    suspend fun check(): String {
        val o = JSONObject(text("GET", "/athlete/0"))
        return o.str("name") ?: o.str("firstname") ?: "atleta"
    }

    suspend fun activities(oldest: LocalDate, newest: LocalDate): List<Activity> {
        val arr = JSONArray(text("GET", "/athlete/0/activities?oldest=${DAY.format(oldest)}&newest=${DAY.format(newest)}"))
        val zone = ZoneId.systemDefault()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val id = o.str("id") ?: return@mapNotNull null
            val start = o.str("start_date")?.let { runCatching { Instant.parse(it) }.getOrNull() }
                ?: o.str("start_date_local")?.let { runCatching { LocalDateTime.parse(it).atZone(zone).toInstant() }.getOrNull() }
                ?: return@mapNotNull null
            Activity(id, o.str("name") ?: "Attività Intervals.icu", start)
        }.sortedBy { it.start }
    }

    /** File FIT dell'attività (Intervals.icu lo genera anche se l'originale era GPX o TCX); null se non c'è. */
    suspend fun fit(id: String): ByteArray? = try {
        val raw = bytes("GET", "/activity/${enc(id)}/fit-file")
        if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) GZIPInputStream(ByteArrayInputStream(raw)).readBytes()
        else raw
    } catch (e: IntervalsException) {
        if (e.code == 404) null else throw e
    }

    /** Carica un allenamento come FIT. true = creato, false = c'era già. */
    suspend fun upload(w: Workout): Boolean {
        val boundary = "----sync${System.nanoTime()}"
        val body = ByteArrayOutputStream().apply {
            write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${w.key.replace(Regex("[^A-Za-z0-9-]"), "")}.fit\"\r\n".toByteArray())
            write("Content-Type: application/octet-stream\r\n\r\n".toByteArray())
            write(FitWriter.build(w))
            write("\r\n--$boundary--\r\n".toByteArray())
        }.toByteArray()
        val description = listOfNotNull(w.description, "Sincronizzato da ${w.deviceName ?: "un'altra app"}").joinToString("\n\n")
        val path = "/athlete/0/activities?name=${enc(w.name)}&description=${enc(description)}&external_id=${enc(w.key)}"
        val (code, _) = request("POST", path, body, "multipart/form-data; boundary=$boundary")
        return code == 201
    }

    suspend fun wellness(oldest: LocalDate, newest: LocalDate): JSONArray =
        JSONArray(text("GET", "/athlete/0/wellness?oldest=${DAY.format(oldest)}&newest=${DAY.format(newest)}"))

    /** Aggiorna più giorni: ogni oggetto ha "id" = data e solo i campi da cambiare. */
    suspend fun putWellness(days: JSONArray) {
        if (days.length() > 0) request("PUT", "/athlete/0/wellness-bulk", days.toString().toByteArray(), "application/json")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun text(method: String, path: String) = String(bytes(method, path), Charsets.UTF_8)

    private suspend fun bytes(method: String, path: String) = request(method, path).second

    private suspend fun request(
        method: String, path: String, body: ByteArray? = null, contentType: String? = null,
    ): Pair<Int, ByteArray> = withContext(Dispatchers.IO) {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            val auth = Base64.encodeToString("API_KEY:$key".toByteArray(), Base64.NO_WRAP)
            c.setRequestProperty("Authorization", "Basic $auth")
            c.setRequestProperty("User-Agent", "Sync-Health (Android)")
            c.setRequestProperty("Accept", "application/json, */*")
            if (body != null) {
                c.doOutput = true
                contentType?.let { c.setRequestProperty("Content-Type", it) }
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            if (code in 200..299) return@withContext code to c.inputStream.use { it.readBytes() }
            val err = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            throw when (code) {
                401, 403 -> IntervalsException("Intervals.icu rifiuta la chiave API: controllala nelle impostazioni", code)
                429 -> IntervalsException("troppe richieste a Intervals.icu, si riprova più tardi", code)
                else -> IntervalsException("Errore Intervals.icu $code: ${err.take(200)}", code)
            }
        } finally {
            c.disconnect()
        }
    }
}

/** Valori giornalieri di Intervals.icu ↔ tipi di dati dell'app. */
private object Wellness {
    /** Campo per i tipi con un solo valore al giorno. */
    val FIELD = mapOf(
        DataType.STEPS to "steps", DataType.RESTING_HEART_RATE to "restingHR", DataType.HRV to "hrv",
        DataType.VO2_MAX to "vo2max", DataType.RESPIRATORY_RATE to "respiration", DataType.OXYGEN to "spO2",
        DataType.GLUCOSE to "bloodGlucose", DataType.WEIGHT to "weight", DataType.BODY_FAT to "bodyFat",
    )
}

/** Attività e valori giornalieri da Intervals.icu. */
class IntervalsSource(private val api: IntervalsApi) : Source {
    override val stravaCost = 0
    private val zone = ZoneId.systemDefault()
    private val months = HashMap<YearMonth, JSONArray>()

    override suspend fun list(types: Set<DataType>, after: Instant, before: Instant): List<SourceItem> {
        val out = mutableListOf<SourceItem>()
        val now = Instant.now()
        val end = minOf(before, now.plus(Duration.ofDays(1)))
        // Intervals.icu esiste dal 2019: niente richieste per gli anni prima
        val from = maxOf(after, LocalDate.of(2010, 1, 1).atStartOfDay(zone).toInstant())
        if (DataType.WORKOUTS in types) {
            var month = YearMonth.from(from.atZone(zone))
            val last = YearMonth.from(end.atZone(zone))
            // Un anno per richiesta
            while (!month.isAfter(last)) {
                val until = minOf(month.plusMonths(11), last)
                api.activities(month.atDay(1), until.atEndOfMonth())
                    .filter { !it.start.isBefore(after) && it.start.isBefore(before) }
                    .forEach { out += SourceItem("icu-${it.id}", DataType.WORKOUTS, it.name, it.start, it) }
                month = until.plusMonths(1)
            }
        }
        val monthName = DateTimeFormatter.ofPattern("MM/yyyy")
        for (type in types.filter { it in Wellness.FIELD || it == DataType.BLOOD_PRESSURE }) {
            // Si parte dall'anno scorso se il periodo è "tutto lo storico", per non fare centinaia di richieste vuote
            val start = if (after == Instant.EPOCH) now.atZone(zone).minusYears(2).toInstant() else from
            var month = YearMonth.from(start.atZone(zone))
            val last = YearMonth.from(end.atZone(zone))
            while (!month.isAfter(last)) {
                val a = maxOf(month.atDay(1).atStartOfDay(zone).toInstant(), after)
                val b = minOf(month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant(), before)
                if (b.isAfter(a)) out += SourceItem(
                    key = "icu-${type.file}-$month", type = type, name = "${type.label} ${month.format(monthName)}",
                    start = a, payload = Period(a, b), final = b.isBefore(now.minus(Duration.ofDays(1))),
                )
                month = month.plusMonths(1)
            }
        }
        return out.sortedBy { it.start }
    }

    override suspend fun load(item: SourceItem): Loaded {
        if (item.type == DataType.WORKOUTS) {
            val a = item.payload as IntervalsApi.Activity
            val fit = api.fit(a.id) ?: return Loaded.Skip("attività senza file (inserita a mano)")
            val w = ActivityFiles.parse("${a.id}.fit", ByteArrayInputStream(fit), "icu-${a.id}")
            return Loaded.Ok(Payload.Training(w.copy(key = "icu-${a.id}", name = a.name)))
        }
        val p = item.payload as Period
        val month = YearMonth.from(p.start.atZone(zone))
        val days = months.getOrPut(month) { api.wellness(month.atDay(1), month.atEndOfMonth()) }
        val samples = mutableListOf<Sample>()
        for (i in 0 until days.length()) {
            val d = days.getJSONObject(i)
            val date = d.str("id")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: continue
            val dayStart = date.atStartOfDay(zone).toInstant()
            if (dayStart.isBefore(p.start) || !dayStart.isBefore(p.end)) continue
            // Le misure del giorno senza ora: alle 8 del mattino
            val morning = date.atTime(8, 0).atZone(zone)
            fun num(k: String) = if (d.isNull(k)) null else d.optDouble(k).takeIf { it.isFinite() && it > 0 }
            when (item.type) {
                DataType.STEPS -> num("steps")?.let {
                    samples += Sample(dayStart, date.plusDays(1).atStartOfDay(zone).toInstant(), morning.offset, it)
                }
                DataType.BLOOD_PRESSURE -> {
                    val sys = num("systolic"); val dia = num("diastolic")
                    if (sys != null && dia != null) samples += Sample(morning.toInstant(), morning.toInstant(), morning.offset, sys, dia)
                }
                else -> num(Wellness.FIELD.getValue(item.type))?.let {
                    samples += Sample(morning.toInstant(), morning.toInstant(), morning.offset, it)
                }
            }
        }
        return if (samples.isEmpty()) Loaded.Empty
        else Loaded.Ok(Payload.Series(item.type, samples, "intervals_${month}"))
    }
}

/** Scrive in Intervals.icu: allenamenti come file FIT, gli altri dati come valori giornalieri. */
class IntervalsDestination(private val api: IntervalsApi) : Destination {
    override val ref = AppRef.INTERVALS
    override val stravaCost = 0
    private val zone = ZoneId.systemDefault()

    override suspend fun write(item: SourceItem, payload: Payload): String = when (payload) {
        is Payload.Training -> if (api.upload(payload.workout)) "Intervals.icu: caricata" else "Intervals.icu: già presente"
        is Payload.Series -> {
            val type = payload.type
            val byDay = payload.samples.groupBy { it.start.atZone(it.offset ?: zone.rules.getOffset(it.start)).toLocalDate() }
            val days = JSONArray()
            for ((date, list) in byDay.toSortedMap()) {
                val sorted = list.sortedBy { it.start }
                val o = JSONObject().put("id", date.toString())
                when (type) {
                    DataType.STEPS -> o.put("steps", sorted.sumOf { it.value }.toLong())
                    DataType.BLOOD_PRESSURE -> sorted.last().let { o.put("systolic", it.value.toInt()).put("diastolic", it.value2.toInt()) }
                    DataType.RESTING_HEART_RATE -> o.put("restingHR", sorted.minOf { it.value }.toInt())
                    DataType.HRV, DataType.OXYGEN, DataType.RESPIRATORY_RATE, DataType.GLUCOSE ->
                        o.put(Wellness.FIELD.getValue(type), Math.round(sorted.map { it.value }.average() * 10) / 10.0)
                    DataType.WEIGHT, DataType.BODY_FAT, DataType.VO2_MAX ->
                        o.put(Wellness.FIELD.getValue(type), Math.round(sorted.last().value * 10) / 10.0)
                    else -> throw IllegalArgumentException("Intervals.icu non accetta ${type.label.lowercase()}")
                }
                days.put(o)
            }
            api.putWellness(days)
            "Intervals.icu: ${days.length()} giorni"
        }
    }
}
