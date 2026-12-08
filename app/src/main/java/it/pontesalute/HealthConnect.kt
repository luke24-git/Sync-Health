package it.pontesalute

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.BloodGlucose
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Pressure
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.reflect.KClass

/**
 * Health Connect è il canale di Android tra le app di salute: Samsung Health, Zepp, Fitbit e molte
 * altre ci scrivono e ci leggono. Samsung Health non accetta scritture dirette da app non partner,
 * quindi per arrivarci si passa da qui.
 */
object HcPermissions {
    private fun w(c: KClass<out Record>) = HealthPermission.getWritePermission(c)
    private fun r(c: KClass<out Record>) = HealthPermission.getReadPermission(c)

    /** Record usati per ogni tipo di dati; il primo è quello indispensabile. */
    private val RECORDS: Map<DataType, List<KClass<out Record>>> = mapOf(
        DataType.WORKOUTS to listOf(
            ExerciseSessionRecord::class, DistanceRecord::class, TotalCaloriesBurnedRecord::class,
            HeartRateRecord::class, ElevationGainedRecord::class,
        ),
        DataType.STEPS to listOf(StepsRecord::class),
        DataType.HEART_RATE to listOf(HeartRateRecord::class),
        DataType.SLEEP to listOf(SleepSessionRecord::class),
        DataType.WEIGHT to listOf(WeightRecord::class),
        DataType.BODY_FAT to listOf(BodyFatRecord::class),
        DataType.BLOOD_PRESSURE to listOf(BloodPressureRecord::class),
        DataType.OXYGEN to listOf(OxygenSaturationRecord::class),
        DataType.GLUCOSE to listOf(BloodGlucoseRecord::class),
    )

    fun record(type: DataType) = RECORDS.getValue(type).first()
    fun read(type: DataType) = r(record(type))
    fun write(type: DataType) = w(record(type))

    const val HISTORY = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
    const val BACKGROUND = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

    val WRITE = RECORDS.values.flatten().map(::w).toSet() + HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE
    val READ = RECORDS.values.flatten().map(::r).toSet() + r(ActiveCaloriesBurnedRecord::class)

    fun sdkStatus(context: Context) = HealthConnectClient.getSdkStatus(context)

    /** Tutti i permessi utili su questo telefono (storico e background solo se supportati). */
    fun all(context: Context): Set<String> {
        val features = HealthConnectClient.getOrCreate(context).features
        fun available(f: Int) = features.getFeatureStatus(f) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        return WRITE + READ +
            (if (available(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)) setOf(HISTORY) else emptySet()) +
            (if (available(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)) setOf(BACKGROUND) else emptySet())
    }

    suspend fun granted(context: Context): Set<String> =
        HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
}

/** Scrive in Health Connect, da dove Samsung Health e le altre app leggono. */
class HealthConnectWriter(context: Context) {
    private val client = HealthConnectClient.getOrCreate(context)

    companion object {
        private val WATCH_WORDS = listOf("watch", "amazfit", "zepp", "band", "gtr", "gts", "garmin", "polar", "suunto", "coros")
        private val PHONE_WORDS = listOf("iphone", "android", "phone")

        /** ID stabile ("<chiave>-<tipo>"): riscrivere lo stesso allenamento lo aggiorna invece di duplicarlo. */
        private fun metadata(w: Workout, kind: String, version: Long): Metadata {
            val id = "${w.key}-$kind"
            if (w.manual) return Metadata.manualEntry(clientRecordId = id, clientRecordVersion = version)
            val name = w.deviceName
            val lower = name.orEmpty().lowercase()
            val type = when {
                WATCH_WORDS.any { it in lower } -> Device.TYPE_WATCH
                PHONE_WORDS.any { it in lower } -> Device.TYPE_PHONE
                else -> Device.TYPE_UNKNOWN
            }
            val device = Device(type = type, manufacturer = name?.substringBefore(' '), model = name)
            return Metadata.activelyRecorded(device = device, clientRecordId = id, clientRecordVersion = version)
        }
    }

    suspend fun write(w: Workout) {
        val granted = client.permissionController.getGrantedPermissions()
        fun can(cls: KClass<out Record>) = HealthPermission.getWritePermission(cls) in granted
        val version = System.currentTimeMillis()
        val start = w.start
        val end = w.end
        val off = w.offset
        val elapsed = w.elapsedSec.coerceAtLeast(1)
        val records = mutableListOf<Record>()

        // Percorso GPS: punti in ordine strettamente crescente, al massimo ~5000
        val route = if (HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted && w.route.size >= 2) {
            val step = maxOf(2L, elapsed / 5_000).toInt()
            val locations = mutableListOf<ExerciseRoute.Location>()
            var lastT = Int.MIN_VALUE / 2
            for (p in w.route) {
                if (p.t < 0 || p.t >= elapsed || p.t - lastT < step) continue
                if (p.lat !in -90.0..90.0 || p.lng !in -180.0..180.0) continue
                lastT = p.t
                locations += ExerciseRoute.Location(
                    time = start.plusSeconds(p.t.toLong()),
                    latitude = p.lat,
                    longitude = p.lng,
                    altitude = p.alt?.takeIf { !it.isNaN() }?.let { Length.meters(it) },
                )
            }
            locations.takeIf { it.size >= 2 }?.let { ExerciseRoute(it) }
        } else null

        records += ExerciseSessionRecord(
            startTime = start, startZoneOffset = off,
            endTime = end, endZoneOffset = off,
            exerciseType = w.sport.hc,
            title = w.name.take(1000),
            notes = listOfNotNull(w.description, "Sincronizzato da ${w.deviceName ?: "un'altra app"}").joinToString("\n\n").take(1000),
            exerciseRoute = route,
            metadata = metadata(w, "session", version),
        )

        if (w.distanceM > 0 && w.distanceM <= 1_000_000 && can(DistanceRecord::class)) records += DistanceRecord(
            startTime = start, startZoneOffset = off, endTime = end, endZoneOffset = off,
            distance = Length.meters(w.distanceM), metadata = metadata(w, "distance", version),
        )

        // Samsung Health legge le calorie dell'allenamento come "calorie totali"
        if (w.calories > 0 && can(TotalCaloriesBurnedRecord::class)) records += TotalCaloriesBurnedRecord(
            startTime = start, startZoneOffset = off, endTime = end, endZoneOffset = off,
            energy = Energy.kilocalories(w.calories), metadata = metadata(w, "calories", version),
        )

        if (w.elevationGainM > 0 && can(ElevationGainedRecord::class)) records += ElevationGainedRecord(
            startTime = start, startZoneOffset = off, endTime = end, endZoneOffset = off,
            elevation = Length.meters(w.elevationGainM), metadata = metadata(w, "elevation", version),
        )

        if (w.heartRate.isNotEmpty() && can(HeartRateRecord::class)) {
            val step = maxOf(5L, elapsed / 3_000).toInt()
            val samples = mutableListOf<HeartRateRecord.Sample>()
            var lastT = Int.MIN_VALUE / 2
            for ((t, bpm) in w.heartRate.sortedBy { it.first }) {
                if (t < 0 || t >= elapsed || t - lastT < step || bpm !in 1..300) continue
                lastT = t
                samples += HeartRateRecord.Sample(start.plusSeconds(t.toLong()), bpm.toLong())
            }
            if (samples.isNotEmpty()) records += HeartRateRecord(
                startTime = start, startZoneOffset = off, endTime = end, endZoneOffset = off,
                samples = samples, metadata = metadata(w, "heartrate", version),
            )
        }

        client.insertRecords(records)
    }

    /**
     * Scrive misure di un tipo (passi, battito, peso…). Ogni record ha un ID legato al tipo e al
     * momento: riscriverlo lo aggiorna invece di duplicarlo. Restituisce quanti record ha scritto.
     */
    suspend fun writeSamples(type: DataType, samples: List<Sample>): Int {
        val version = System.currentTimeMillis()
        val rules = ZoneId.systemDefault().rules
        fun off(s: Sample, t: Instant = s.start): ZoneOffset = s.offset ?: rules.getOffset(t)
        fun meta(id: String) = Metadata.manualEntry(clientRecordId = "${type.file}-$id", clientRecordVersion = version)
        fun at(s: Sample) = s.start.epochSecond.toString()

        val records: List<Record> = when (type) {
            DataType.STEPS -> samples.filter { it.end.isAfter(it.start) && it.value >= 1 }.map {
                StepsRecord(
                    startTime = it.start, startZoneOffset = off(it), endTime = it.end, endZoneOffset = off(it, it.end),
                    count = it.value.toLong().coerceIn(1, 1_000_000), metadata = meta("${at(it)}-${it.end.epochSecond}"),
                )
            }
            // Battiti raggruppati per ora: un record per ogni ora con misure
            DataType.HEART_RATE -> samples.filter { it.value in 1.0..300.0 }
                .groupBy { it.start.truncatedTo(ChronoUnit.HOURS) }
                .map { (hour, list) ->
                    HeartRateRecord(
                        startTime = hour, startZoneOffset = off(list.first(), hour),
                        endTime = hour.plus(1, ChronoUnit.HOURS), endZoneOffset = off(list.first(), hour),
                        samples = list.distinctBy { it.start }.sortedBy { it.start }
                            .map { HeartRateRecord.Sample(it.start, it.value.toLong()) },
                        metadata = meta(hour.epochSecond.toString()),
                    )
                }
            DataType.SLEEP -> sleepSessions(samples).map { (session, stages) ->
                SleepSessionRecord(
                    startTime = session.start, startZoneOffset = off(session),
                    endTime = session.end, endZoneOffset = off(session, session.end),
                    metadata = meta("${at(session)}-${session.end.epochSecond}"),
                    stages = stages.map { SleepSessionRecord.Stage(it.start, it.end, it.stage) },
                )
            }
            DataType.WEIGHT -> samples.filter { it.value > 0 && it.value <= 1000 }.map {
                WeightRecord(time = it.start, zoneOffset = off(it), weight = Mass.kilograms(it.value), metadata = meta(at(it)))
            }
            DataType.BODY_FAT -> samples.filter { it.value in 0.0..100.0 }.map {
                BodyFatRecord(time = it.start, zoneOffset = off(it), percentage = Percentage(it.value), metadata = meta(at(it)))
            }
            DataType.BLOOD_PRESSURE -> samples.filter { it.value in 20.0..200.0 && it.value2 in 10.0..180.0 }.map {
                BloodPressureRecord(
                    time = it.start, zoneOffset = off(it), metadata = meta(at(it)),
                    systolic = Pressure.millimetersOfMercury(it.value), diastolic = Pressure.millimetersOfMercury(it.value2),
                )
            }
            DataType.OXYGEN -> samples.filter { it.value in 0.0..100.0 }.map {
                OxygenSaturationRecord(time = it.start, zoneOffset = off(it), percentage = Percentage(it.value), metadata = meta(at(it)))
            }
            DataType.GLUCOSE -> samples.filter { it.value > 0 && it.value <= 50 }.map {
                BloodGlucoseRecord(
                    time = it.start, zoneOffset = off(it), metadata = meta(at(it)),
                    level = BloodGlucose.millimolesPerLiter(it.value),
                )
            }
            DataType.WORKOUTS -> throw IllegalArgumentException("gli allenamenti si scrivono con write()")
        }
        records.chunked(500).forEach { client.insertRecords(it) }
        return records.size
    }

    /** Sessioni di sonno con le loro fasi (ordinate, senza sovrapposizioni, dentro la sessione). */
    private fun sleepSessions(samples: List<Sample>): List<Pair<Sample, List<Sample>>> {
        val stages = samples.filter { it.stage != Sample.SESSION && it.end.isAfter(it.start) }.sortedBy { it.start }
        var sessions = samples.filter { it.stage == Sample.SESSION && it.end.isAfter(it.start) }
        if (sessions.isEmpty() && stages.isNotEmpty()) {
            // Solo fasi: una sessione per ogni gruppo di fasi senza pause più lunghe di un'ora
            val groups = mutableListOf(mutableListOf(stages.first()))
            for (s in stages.drop(1)) {
                if (Duration.between(groups.last().maxOf { it.end }, s.start) > Duration.ofHours(1)) groups += mutableListOf(s)
                else groups.last() += s
            }
            sessions = groups.map { g -> Sample(g.first().start, g.maxOf { it.end }, g.first().offset) }
        }
        return sessions.map { session ->
            var last = session.start
            val inside = mutableListOf<Sample>()
            for (s in stages) {
                val a = maxOf(s.start, last)
                val b = minOf(s.end, session.end)
                if (b.isAfter(a) && !a.isBefore(session.start)) {
                    inside += s.copy(start = a, end = b)
                    last = b
                }
            }
            session to inside
        }
    }
}

/** Legge da Health Connect i dati scritti dalle altre app (Samsung Health, Zepp, Fitbit…). */
class HealthConnectReader(context: Context, private val granted: Set<String>) {
    private val client = HealthConnectClient.getOrCreate(context)
    private val ownPackage = context.packageName

    fun canRead(type: DataType) = HcPermissions.read(type) in granted

    /** Allenamenti iniziati nell'intervallo, dal più vecchio. [pkg] null = tutte le app. */
    suspend fun sessions(after: Instant, before: Instant, pkg: String?): List<ExerciseSessionRecord> =
        readAll(ExerciseSessionRecord::class, TimeRangeFilter.between(after, before), origin(pkg))
            .filter { it.metadata.dataOrigin.packageName != ownPackage }
            .sortedBy { it.startTime }

    /** App che hanno scritto dati in Health Connect, con i tipi di dati di ciascuna. */
    suspend fun appsWithData(): Map<String, Set<DataType>> {
        val out = mutableMapOf<String, MutableSet<DataType>>()
        val range = TimeRangeFilter.between(Instant.now().minus(Duration.ofDays(3650)), Instant.now().plus(Duration.ofDays(1)))
        for (type in DataType.entries) {
            if (!canRead(type)) continue
            val origins = try {
                val metric: AggregateMetric<*>? = when (type) {
                    DataType.WORKOUTS -> ExerciseSessionRecord.EXERCISE_DURATION_TOTAL
                    DataType.STEPS -> StepsRecord.COUNT_TOTAL
                    DataType.HEART_RATE -> HeartRateRecord.MEASUREMENTS_COUNT
                    DataType.SLEEP -> SleepSessionRecord.SLEEP_DURATION_TOTAL
                    DataType.WEIGHT -> WeightRecord.WEIGHT_AVG
                    DataType.BLOOD_PRESSURE -> BloodPressureRecord.SYSTOLIC_AVG
                    else -> null
                }
                if (metric != null) client.aggregate(AggregateRequest(setOf(metric), range)).dataOrigins.map { it.packageName }
                else client.readRecords(
                    ReadRecordsRequest(HcPermissions.record(type), range, ascendingOrder = false, pageSize = 1000)
                ).records.map { it.metadata.dataOrigin.packageName }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                emptyList()
            }
            origins.filter { it != ownPackage }.forEach { out.getOrPut(it) { mutableSetOf() } += type }
        }
        return out
    }

    /** Primo dato di un tipo scritto da [pkg] nell'intervallo (null = nessuno). */
    suspend fun firstTime(type: DataType, after: Instant, before: Instant, pkg: String): Instant? {
        if (!canRead(type)) return null
        val r = client.readRecords(
            ReadRecordsRequest(HcPermissions.record(type), TimeRangeFilter.between(after, before), origin(pkg), pageSize = 1)
        ).records.firstOrNull() ?: return null
        return start(r)
    }

    /** Misure di un tipo nell'intervallo. [pkg] null = di tutte le app tranne questa. */
    suspend fun samples(type: DataType, after: Instant, before: Instant, pkg: String?): List<Sample> {
        val range = TimeRangeFilter.between(after, before)
        val o = origin(pkg)
        fun mine(r: Record) = r.metadata.dataOrigin.packageName == ownPackage
        val list: List<Sample> = when (type) {
            DataType.STEPS -> readAll(StepsRecord::class, range, o).filterNot(::mine)
                .map { Sample(it.startTime, it.endTime, it.startZoneOffset, it.count.toDouble()) }
            DataType.HEART_RATE -> readAll(HeartRateRecord::class, range, o).filterNot(::mine).flatMap { r ->
                r.samples.filter { !it.time.isBefore(after) && it.time.isBefore(before) }
                    .map { Sample(it.time, it.time, r.startZoneOffset, it.beatsPerMinute.toDouble()) }
            }
            DataType.SLEEP -> readAll(SleepSessionRecord::class, range, o).filterNot(::mine).flatMap { s ->
                listOf(Sample(s.startTime, s.endTime, s.startZoneOffset)) +
                    s.stages.map { Sample(it.startTime, it.endTime, s.startZoneOffset, stage = it.stage) }
            }
            DataType.WEIGHT -> readAll(WeightRecord::class, range, o).filterNot(::mine)
                .map { Sample(it.time, it.time, it.zoneOffset, it.weight.inKilograms) }
            DataType.BODY_FAT -> readAll(BodyFatRecord::class, range, o).filterNot(::mine)
                .map { Sample(it.time, it.time, it.zoneOffset, it.percentage.value) }
            DataType.BLOOD_PRESSURE -> readAll(BloodPressureRecord::class, range, o).filterNot(::mine).map {
                Sample(it.time, it.time, it.zoneOffset, it.systolic.inMillimetersOfMercury, it.diastolic.inMillimetersOfMercury)
            }
            DataType.OXYGEN -> readAll(OxygenSaturationRecord::class, range, o).filterNot(::mine)
                .map { Sample(it.time, it.time, it.zoneOffset, it.percentage.value) }
            DataType.GLUCOSE -> readAll(BloodGlucoseRecord::class, range, o).filterNot(::mine)
                .map { Sample(it.time, it.time, it.zoneOffset, it.level.inMillimolesPerLiter) }
            DataType.WORKOUTS -> emptyList()
        }
        return list.sortedWith(compareBy({ it.start }, { it.stage }))
    }

    /**
     * Toglie le misure che un'altra app ha già scritto in Health Connect per lo stesso momento o
     * periodo, così Samsung Health non le conta due volte.
     */
    suspend fun withoutExisting(type: DataType, samples: List<Sample>): List<Sample> {
        if (samples.isEmpty() || !canRead(type)) return samples
        val from = samples.minOf { it.start }.minusSeconds(60)
        val to = samples.maxOf { it.end }.plusSeconds(60)
        val existing = samples(type, from, to, null)
        if (existing.isEmpty()) return samples
        return when (type) {
            DataType.STEPS -> {
                val taken = Spans(existing)
                samples.filter { !taken.overlaps(it) }
            }
            DataType.SLEEP -> {
                val taken = Spans(existing.filter { it.stage == Sample.SESSION })
                val sessions = samples.filter { it.stage == Sample.SESSION }
                if (sessions.isEmpty()) samples.filter { !taken.overlaps(it) }
                else {
                    // Si tengono le sessioni libere e le fasi che stanno dentro una di quelle
                    val kept = sessions.filter { !taken.overlaps(it) }
                    samples.filter { s ->
                        if (s.stage == Sample.SESSION) s in kept
                        else kept.any { !s.start.isBefore(it.start) && !s.end.isAfter(it.end) }
                    }
                }
            }
            else -> {
                val times = existing.map { it.start.epochSecond }.sorted()
                samples.filter { s ->
                    val t = s.start.epochSecond
                    val i = times.binarySearch(t - 60).let { if (it < 0) -it - 1 else it }
                    i >= times.size || times[i] > t + 60
                }
            }
        }
    }

    /** Intervalli già occupati, uniti e ordinati, per controllare le sovrapposizioni in fretta. */
    private class Spans(list: List<Sample>) {
        private val spans: List<LongArray>

        init {
            val out = mutableListOf<LongArray>()
            for (s in list.sortedBy { it.start }) {
                val a = s.start.toEpochMilli()
                val b = maxOf(s.end.toEpochMilli(), a + 1)
                val last = out.lastOrNull()
                if (last != null && a <= last[1]) last[1] = max(last[1], b) else out += longArrayOf(a, b)
            }
            spans = out
        }

        fun overlaps(s: Sample): Boolean {
            val a = s.start.toEpochMilli()
            val b = maxOf(s.end.toEpochMilli(), a + 1)
            var lo = 0
            var hi = spans.size
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (spans[mid][1] <= a) lo = mid + 1 else hi = mid
            }
            return lo < spans.size && spans[lo][0] < b
        }
    }

    /**
     * Allenamento già presente in Health Connect con lo stesso orario (scritto da un'altra app, o
     * da questa ma da un'altra sorgente): nome dell'app che l'ha scritto, null se non c'è.
     */
    suspend fun existingWorkout(w: Workout): String? {
        if (!canRead(DataType.WORKOUTS)) return null
        val myId = "${w.key}-session"
        val clash = readAll(
            ExerciseSessionRecord::class,
            TimeRangeFilter.between(w.start.minusSeconds(6 * 3600), w.end.plusSeconds(3600)), emptySet(),
        ).firstOrNull { s ->
            if (s.metadata.clientRecordId == myId) return@firstOrNull false
            val overlap = Duration.between(maxOf(s.startTime, w.start), minOf(s.endTime, w.end)).seconds
            val shorter = min(Duration.between(s.startTime, s.endTime).seconds, w.elapsedSec).coerceAtLeast(1)
            abs(Duration.between(s.startTime, w.start).seconds) <= 120 || overlap >= max(60L, shorter / 2)
        } ?: return null
        val pkg = clash.metadata.dataOrigin.packageName
        return if (pkg == ownPackage) "da un'altra sincronizzazione" else "da ${Apps.name(pkg)}"
    }

    suspend fun toWorkout(s: ExerciseSessionRecord): Workout {
        val origin = setOf(s.metadata.dataOrigin)
        val pkg = s.metadata.dataOrigin.packageName
        val range = TimeRangeFilter.between(s.startTime, s.endTime)
        val elapsed = Duration.between(s.startTime, s.endTime).seconds

        val hr = readAll(HeartRateRecord::class, range, origin)
            .flatMap { it.samples }
            .filter { !it.time.isBefore(s.startTime) && it.time.isBefore(s.endTime) }
            .map { Duration.between(s.startTime, it.time).seconds.toInt() to it.beatsPerMinute.toInt() }
            .distinctBy { it.first }
            .sortedBy { it.first }
        val calories = total(readAll(TotalCaloriesBurnedRecord::class, range, origin).map { Span(it.startTime, it.endTime, it.energy.inKilocalories) }, s)
            .takeIf { it > 0 }
            ?: total(readAll(ActiveCaloriesBurnedRecord::class, range, origin).map { Span(it.startTime, it.endTime, it.energy.inKilocalories) }, s)
        val route = (s.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute?.route.orEmpty().map {
            RoutePoint(Duration.between(s.startTime, it.time).seconds.toInt(), it.latitude, it.longitude, it.altitude?.inMeters)
        }
        val device = s.metadata.device?.let { listOfNotNull(it.manufacturer, it.model).joinToString(" ") }?.takeIf { it.isNotBlank() }
        val sport = Sport.fromHc(s.exerciseType)

        return Workout(
            key = "hc-${s.metadata.id}",
            name = s.title?.takeIf { it.isNotBlank() } ?: "${sport.label} (${Apps.name(pkg)})",
            sport = sport,
            start = s.startTime,
            offset = s.startZoneOffset ?: ZoneId.systemDefault().rules.getOffset(s.startTime),
            elapsedSec = elapsed,
            distanceM = total(readAll(DistanceRecord::class, range, origin).map { Span(it.startTime, it.endTime, it.distance.inMeters) }, s),
            elevationGainM = total(readAll(ElevationGainedRecord::class, range, origin).map { Span(it.startTime, it.endTime, it.elevation.inMeters) }, s),
            calories = calories,
            description = s.notes,
            deviceName = device ?: Apps.name(pkg),
            manual = s.metadata.recordingMethod == Metadata.RECORDING_METHOD_MANUAL_ENTRY,
            heartRate = hr,
            route = route,
        )
    }

    /**
     * Totale di un valore per l'allenamento: se c'è un record che copre esattamente l'allenamento
     * si usa quello, altrimenti si sommano i record contenuti (evita di contare due volte).
     */
    private data class Span(val start: Instant, val end: Instant, val value: Double)

    private fun total(spans: List<Span>, s: ExerciseSessionRecord): Double {
        fun near(a: Instant, b: Instant) = abs(Duration.between(a, b).seconds) <= 60
        val exact = spans.filter { near(it.start, s.startTime) && near(it.end, s.endTime) }
        if (exact.isNotEmpty()) return exact.maxOf { it.value }
        return spans.filter { !it.start.isBefore(s.startTime.minusSeconds(1)) && !it.end.isAfter(s.endTime.plusSeconds(1)) }
            .sumOf { it.value }
    }

    private fun origin(pkg: String?) = pkg?.let { setOf(DataOrigin(it)) } ?: emptySet()

    private fun start(r: Record): Instant? = when (r) {
        is ExerciseSessionRecord -> r.startTime
        is StepsRecord -> r.startTime
        is HeartRateRecord -> r.startTime
        is SleepSessionRecord -> r.startTime
        is WeightRecord -> r.time
        is BodyFatRecord -> r.time
        is BloodPressureRecord -> r.time
        is OxygenSaturationRecord -> r.time
        is BloodGlucoseRecord -> r.time
        else -> null
    }

    private suspend fun <T : Record> readAll(type: KClass<T>, range: TimeRangeFilter, origin: Set<DataOrigin>): List<T> {
        if (HealthPermission.getReadPermission(type) !in granted) return emptyList()
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val response = client.readRecords(
                ReadRecordsRequest(
                    recordType = type, timeRangeFilter = range, dataOriginFilter = origin,
                    ascendingOrder = true, pageSize = 1000, pageToken = token,
                )
            )
            out += response.records
            token = response.pageToken
        } while (token != null)
        return out
    }
}
