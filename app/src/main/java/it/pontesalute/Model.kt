package it.pontesalute

import androidx.health.connect.client.records.ExerciseSessionRecord.Companion as E
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** Sport in formato neutro, con i nomi usati da Strava, Health Connect e dai file TCX. */
enum class Sport(val label: String, val strava: String, val hc: Int, val tcx: String = "Other") {
    RUN("Corsa", "Run", E.EXERCISE_TYPE_RUNNING, "Running"),
    TRAIL_RUN("Trail", "TrailRun", E.EXERCISE_TYPE_RUNNING, "Running"),
    TREADMILL("Tapis roulant", "VirtualRun", E.EXERCISE_TYPE_RUNNING_TREADMILL, "Running"),
    RIDE("Bici", "Ride", E.EXERCISE_TYPE_BIKING, "Biking"),
    MTB("Mountain bike", "MountainBikeRide", E.EXERCISE_TYPE_BIKING, "Biking"),
    GRAVEL("Gravel", "GravelRide", E.EXERCISE_TYPE_BIKING, "Biking"),
    EBIKE("E-bike", "EBikeRide", E.EXERCISE_TYPE_BIKING, "Biking"),
    INDOOR_RIDE("Bici da interni", "VirtualRide", E.EXERCISE_TYPE_BIKING_STATIONARY, "Biking"),
    WALK("Camminata", "Walk", E.EXERCISE_TYPE_WALKING),
    HIKE("Escursione", "Hike", E.EXERCISE_TYPE_HIKING),
    SWIM_OPEN("Nuoto in acque libere", "Swim", E.EXERCISE_TYPE_SWIMMING_OPEN_WATER),
    SWIM_POOL("Nuoto in piscina", "Swim", E.EXERCISE_TYPE_SWIMMING_POOL),
    STRENGTH("Pesi", "WeightTraining", E.EXERCISE_TYPE_STRENGTH_TRAINING),
    CROSSFIT("Crossfit", "Crossfit", E.EXERCISE_TYPE_STRENGTH_TRAINING),
    HIIT("HIIT", "HighIntensityIntervalTraining", E.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING),
    YOGA("Yoga", "Yoga", E.EXERCISE_TYPE_YOGA),
    PILATES("Pilates", "Pilates", E.EXERCISE_TYPE_PILATES),
    ROWING("Canottaggio", "Rowing", E.EXERCISE_TYPE_ROWING),
    ROWING_MACHINE("Vogatore", "VirtualRow", E.EXERCISE_TYPE_ROWING_MACHINE),
    SKI("Sci", "AlpineSki", E.EXERCISE_TYPE_SKIING),
    NORDIC_SKI("Sci di fondo", "NordicSki", E.EXERCISE_TYPE_SKIING),
    SNOWBOARD("Snowboard", "Snowboard", E.EXERCISE_TYPE_SNOWBOARDING),
    SNOWSHOE("Ciaspole", "Snowshoe", E.EXERCISE_TYPE_SNOWSHOEING),
    ELLIPTICAL("Ellittica", "Elliptical", E.EXERCISE_TYPE_ELLIPTICAL),
    STAIRS("Stepper", "StairStepper", E.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE),
    KAYAK("Kayak", "Kayaking", E.EXERCISE_TYPE_PADDLING),
    CANOE("Canoa", "Canoeing", E.EXERCISE_TYPE_PADDLING),
    SUP("SUP", "StandUpPaddling", E.EXERCISE_TYPE_PADDLING),
    SAIL("Vela", "Sail", E.EXERCISE_TYPE_SAILING),
    SURF("Surf", "Surfing", E.EXERCISE_TYPE_SURFING),
    ICE_SKATE("Pattinaggio su ghiaccio", "IceSkate", E.EXERCISE_TYPE_ICE_SKATING),
    INLINE_SKATE("Pattini", "InlineSkate", E.EXERCISE_TYPE_SKATING),
    CLIMB("Arrampicata", "RockClimbing", E.EXERCISE_TYPE_ROCK_CLIMBING),
    TENNIS("Tennis", "Tennis", E.EXERCISE_TYPE_TENNIS),
    BADMINTON("Badminton", "Badminton", E.EXERCISE_TYPE_BADMINTON),
    TABLE_TENNIS("Ping pong", "TableTennis", E.EXERCISE_TYPE_TABLE_TENNIS),
    SQUASH("Squash", "Squash", E.EXERCISE_TYPE_SQUASH),
    SOCCER("Calcio", "Soccer", E.EXERCISE_TYPE_SOCCER),
    GOLF("Golf", "Golf", E.EXERCISE_TYPE_GOLF),
    WHEELCHAIR("Carrozzina", "Wheelchair", E.EXERCISE_TYPE_WHEELCHAIR),
    OTHER("Allenamento", "Workout", E.EXERCISE_TYPE_OTHER_WORKOUT);

    companion object {
        private val STRAVA_ALIASES = mapOf(
            "BackcountrySki" to SKI, "RollerSki" to NORDIC_SKI, "EMountainBikeRide" to MTB,
            "Velomobile" to RIDE, "Handcycle" to RIDE, "Windsurf" to SAIL, "Kitesurf" to SAIL,
            "Skateboard" to INLINE_SKATE, "Racquetball" to SQUASH, "Pickleball" to SQUASH,
        )

        /** Parole chiave per riconoscere lo sport dal testo dei file GPX e TCX, in ordine di priorità. */
        private val WORDS = listOf(
            "trail" to TRAIL_RUN, "treadmill" to TREADMILL, "run" to RUN,
            "virtual" to INDOOR_RIDE, "indoor" to INDOOR_RIDE, "mountain" to MTB, "gravel" to GRAVEL,
            "ebike" to EBIKE, "e-bike" to EBIKE, "cycl" to RIDE, "bik" to RIDE, "ride" to RIDE,
            "walk" to WALK, "hik" to HIKE, "swim" to SWIM_OPEN, "row" to ROWING,
            "nordic" to NORDIC_SKI, "cross country" to NORDIC_SKI, "snowboard" to SNOWBOARD, "ski" to SKI,
            "yoga" to YOGA, "pilates" to PILATES, "strength" to STRENGTH, "weight" to STRENGTH,
            "hiit" to HIIT, "elliptical" to ELLIPTICAL, "kayak" to KAYAK, "canoe" to CANOE,
            "paddl" to SUP, "sail" to SAIL, "surf" to SURF, "skat" to INLINE_SKATE, "climb" to CLIMB,
            "tennis" to TENNIS, "soccer" to SOCCER, "football" to SOCCER, "golf" to GOLF,
        )

        fun fromStrava(type: String?): Sport =
            entries.firstOrNull { it.strava == type } ?: STRAVA_ALIASES[type] ?: OTHER

        fun fromHc(type: Int): Sport = entries.firstOrNull { it.hc == type } ?: OTHER

        /** Sport da un testo libero ("running", "Biking", "Ride"…). */
        fun fromText(text: String?): Sport {
            if (text.isNullOrBlank()) return OTHER
            entries.firstOrNull { it.strava.equals(text, ignoreCase = true) }?.let { return it }
            val t = text.lowercase()
            return WORDS.firstOrNull { it.first in t }?.second ?: OTHER
        }
    }
}

/** Famiglie di sport, per scegliere quali allenamenti sincronizzare. */
enum class SportFamily(val label: String) {
    RUNNING("Corsa"), CYCLING("Bici"), WALKING("Camminata ed escursioni"), SWIMMING("Nuoto"),
    GYM("Palestra e fitness"), WATER("Sport d'acqua"), WINTER("Sport invernali"), OTHER("Altri sport");

    companion object {
        fun of(s: Sport): SportFamily = when (s) {
            Sport.RUN, Sport.TRAIL_RUN, Sport.TREADMILL -> RUNNING
            Sport.RIDE, Sport.MTB, Sport.GRAVEL, Sport.EBIKE, Sport.INDOOR_RIDE -> CYCLING
            Sport.WALK, Sport.HIKE -> WALKING
            Sport.SWIM_OPEN, Sport.SWIM_POOL -> SWIMMING
            Sport.STRENGTH, Sport.CROSSFIT, Sport.HIIT, Sport.YOGA, Sport.PILATES,
            Sport.ROWING_MACHINE, Sport.ELLIPTICAL, Sport.STAIRS -> GYM
            Sport.ROWING, Sport.KAYAK, Sport.CANOE, Sport.SUP, Sport.SAIL, Sport.SURF -> WATER
            Sport.SKI, Sport.NORDIC_SKI, Sport.SNOWBOARD, Sport.SNOWSHOE, Sport.ICE_SKATE -> WINTER
            else -> OTHER
        }
    }
}

/** Quali allenamenti sincronizzare. Vuoto o zero = nessun limite. */
data class WorkoutFilter(
    val families: Set<SportFamily> = emptySet(),
    val minMinutes: Int = 0,
    val minKm: Double = 0.0,
) {
    val active: Boolean get() = families.isNotEmpty() || minMinutes > 0 || minKm > 0

    /** Perché [w] è escluso (null = va sincronizzato). */
    fun excludes(w: Workout): String? = when {
        families.isNotEmpty() && SportFamily.of(w.sport) !in families -> "${w.sport.label.lowercase()} non è tra gli sport scelti"
        minMinutes > 0 && w.elapsedSec < minMinutes * 60L -> "dura meno di $minMinutes minuti"
        minKm > 0 && w.distanceM < minKm * 1000 -> "è più corto di ${fmtKm(minKm)} km"
        else -> null
    }

    fun describe(): String = listOfNotNull(
        families.takeIf { it.isNotEmpty() }?.sortedBy { it.ordinal }?.joinToString(", ") { it.label.lowercase() },
        minMinutes.takeIf { it > 0 }?.let { "da $it minuti" },
        minKm.takeIf { it > 0 }?.let { "da ${fmtKm(it)} km" },
    ).joinToString(", ")

    fun toJson(): JSONObject = JSONObject()
        .put("families", JSONArray(families.map { it.name }))
        .put("minMinutes", minMinutes)
        .put("minKm", minKm)

    companion object {
        fun fmtKm(km: Double) = if (km % 1.0 == 0.0) km.toLong().toString() else km.toString().replace('.', ',')

        fun fromJson(o: JSONObject?): WorkoutFilter {
            if (o == null) return WorkoutFilter()
            val a = o.optJSONArray("families")
            return WorkoutFilter(
                families = a?.let { (0 until it.length()).mapNotNull { i -> SportFamily.entries.firstOrNull { f -> f.name == a.getString(i) } } }
                    .orEmpty().toSet(),
                minMinutes = o.optInt("minMinutes", 0).coerceAtLeast(0),
                minKm = o.optDouble("minKm", 0.0).takeIf { it.isFinite() && it > 0 } ?: 0.0,
            )
        }
    }
}

/** Gruppi in cui si mostrano i tipi di dati. */
enum class Group(val label: String) {
    ACTIVITY("Attività"),
    VITALS("Parametri vitali"),
    SLEEP("Sonno"),
    BODY("Corpo"),
    FOOD("Alimentazione"),
}

/**
 * Forma delle misure di un tipo: un istante con un valore (peso, battito…), un intervallo con un
 * valore (passi, acqua bevuta…), il sonno con le fasi, un pasto con calorie e macronutrienti.
 */
enum class Shape { WORKOUT, INSTANT, INTERVAL, SLEEP, NUTRITION }

/** Tipi di dati che si possono sincronizzare. [file] è il nome usato per i file CSV. */
enum class DataType(val label: String, val file: String, val alias: String, val group: Group, val shape: Shape) {
    WORKOUTS("Allenamenti", "allenamenti", "workouts", Group.ACTIVITY, Shape.WORKOUT),
    STEPS("Passi", "passi", "steps", Group.ACTIVITY, Shape.INTERVAL),
    DISTANCE("Distanza", "distanza", "distance", Group.ACTIVITY, Shape.INTERVAL),
    ACTIVE_CALORIES("Calorie attive", "calorie_attive", "active_calories", Group.ACTIVITY, Shape.INTERVAL),
    FLOORS("Piani saliti", "piani", "floors", Group.ACTIVITY, Shape.INTERVAL),
    HEART_RATE("Frequenza cardiaca", "battito", "heart_rate", Group.VITALS, Shape.INSTANT),
    RESTING_HEART_RATE("Battito a riposo", "battito_a_riposo", "resting_heart_rate", Group.VITALS, Shape.INSTANT),
    HRV("Variabilità cardiaca (HRV)", "hrv", "heart_rate_variability", Group.VITALS, Shape.INSTANT),
    VO2_MAX("VO2 max", "vo2max", "vo2_max", Group.VITALS, Shape.INSTANT),
    RESPIRATORY_RATE("Frequenza respiratoria", "respirazione", "respiratory_rate", Group.VITALS, Shape.INSTANT),
    BODY_TEMPERATURE("Temperatura corporea", "temperatura", "body_temperature", Group.VITALS, Shape.INSTANT),
    BLOOD_PRESSURE("Pressione sanguigna", "pressione", "blood_pressure", Group.VITALS, Shape.INSTANT),
    OXYGEN("Ossigeno nel sangue", "ossigeno", "oxygen", Group.VITALS, Shape.INSTANT),
    GLUCOSE("Glicemia", "glicemia", "glucose", Group.VITALS, Shape.INSTANT),
    SLEEP("Sonno", "sonno", "sleep", Group.SLEEP, Shape.SLEEP),
    WEIGHT("Peso", "peso", "weight", Group.BODY, Shape.INSTANT),
    BODY_FAT("Grasso corporeo", "grasso_corporeo", "body_fat", Group.BODY, Shape.INSTANT),
    LEAN_MASS("Massa magra", "massa_magra", "lean_mass", Group.BODY, Shape.INSTANT),
    BONE_MASS("Massa ossea", "massa_ossea", "bone_mass", Group.BODY, Shape.INSTANT),
    BODY_WATER("Acqua corporea", "acqua_corporea", "body_water", Group.BODY, Shape.INSTANT),
    BMR("Metabolismo basale", "metabolismo_basale", "basal_metabolic_rate", Group.BODY, Shape.INSTANT),
    HEIGHT("Altezza", "altezza", "height", Group.BODY, Shape.INSTANT),
    NUTRITION("Pasti e calorie", "alimentazione", "nutrition", Group.FOOD, Shape.NUTRITION),
    HYDRATION("Acqua bevuta", "idratazione", "hydration", Group.FOOD, Shape.INTERVAL);

    companion object {
        /**
         * Tipo di dati di un file CSV dal suo nome (es. "passi_2026-11.csv"). Vince il nome più lungo:
         * "battito_a_riposo_….csv" è battito a riposo, non battito.
         */
        fun fromFileName(name: String): DataType? {
            val n = name.lowercase()
            return entries.filter { it != WORKOUTS }
                .flatMap { listOf(it.file to it, it.alias to it) }
                .filter { n.startsWith(it.first) }
                .maxByOrNull { it.first.length }?.second
        }
    }
}

/** Allenamento in formato neutro, comune a tutte le app. */
data class Workout(
    /** Chiave stabile ("strava-123", "hc-<id>", "file-<nome>"): serve a non creare doppioni. */
    val key: String,
    val name: String,
    val sport: Sport,
    val start: Instant,
    val offset: ZoneOffset,
    val elapsedSec: Long,
    val distanceM: Double = 0.0,
    val elevationGainM: Double = 0.0,
    val calories: Double = 0.0,
    val description: String? = null,
    val deviceName: String? = null,
    val manual: Boolean = false,
    /** (secondi dall'inizio, bpm) */
    val heartRate: List<Pair<Int, Int>> = emptyList(),
    val route: List<RoutePoint> = emptyList(),
) {
    val end: Instant get() = start.plusSeconds(elapsedSec.coerceAtLeast(1))
}

/** Punto GPS: secondi dall'inizio, latitudine, longitudine, altitudine (se presente). */
data class RoutePoint(val t: Int, val lat: Double, val lng: Double, val alt: Double?)

/**
 * Una misura: passi in un intervallo, un battito, un peso, una pressione (value = sistolica,
 * value2 = diastolica)… Per il sonno c'è una riga per la sessione ([stage] = [SESSION]) e una per fase.
 * Per un pasto: value = kcal, value2 = proteine, value3 = grassi, value4 = carboidrati (in grammi,
 * NaN se mancano), [stage] = tipo di pasto, [text] = nome.
 */
data class Sample(
    val start: Instant,
    val end: Instant = start,
    val offset: ZoneOffset? = null,
    val value: Double = 0.0,
    val value2: Double = 0.0,
    val stage: Int = SESSION,
    val value3: Double = 0.0,
    val value4: Double = 0.0,
    val text: String? = null,
) {
    companion object {
        const val SESSION = -1
    }
}

/** Dati letti da una sorgente, pronti da scrivere. */
sealed interface Payload {
    data class Training(val workout: Workout) : Payload
    data class Series(val type: DataType, val samples: List<Sample>, val label: String) : Payload
}

/** Come si raggiunge un'app. */
enum class Kind { HEALTH_CONNECT, STRAVA, INTERVALS, OURA, POLAR, WITHINGS, FILES }

/**
 * Un'app sorgente o destinazione. Come sorgente Health Connect ha [pkg]: l'app che ha scritto i dati
 * (Samsung Health, Zepp, Fitbit…). Come destinazione [pkg] è null: si scrive in Health Connect e da lì
 * leggono Samsung Health e le altre app collegate.
 */
data class AppRef(val kind: Kind, val pkg: String? = null) {
    val id: String get() = if (pkg == null) kind.name else "${kind.name}:$pkg"

    companion object {
        val HEALTH_CONNECT = AppRef(Kind.HEALTH_CONNECT)
        val STRAVA = AppRef(Kind.STRAVA)
        val FILES = AppRef(Kind.FILES)
        val INTERVALS = AppRef(Kind.INTERVALS)

        fun parse(id: String) = AppRef(Kind.valueOf(id.substringBefore(':')), id.substringAfter(':', "").ifEmpty { null })
    }
}

/** Nomi e possibilità delle app. */
object Apps {
    const val SAMSUNG_HEALTH = "com.sec.android.app.shealth"
    const val ZEPP = "com.huami.watch.hmwatchmanager"
    const val STRAVA_APP = "com.strava"
    const val OURA_APP = "com.ouraring.oura"
    const val POLAR_APP = "fi.polar.polarflow"
    const val WITHINGS_APP = "com.withings.wiscale2"

    /**
     * App che scrivono da sole in Health Connect: si leggono da lì senza chiavi né abbonamenti,
     * basta collegarle a Health Connect dalle loro impostazioni. Pacchetto → cosa scrivono.
     */
    val VIA_HEALTH_CONNECT = mapOf(
        STRAVA_APP to "allenamenti con GPS (durata, distanza, calorie)",
        OURA_APP to "sonno, battito, passi, allenamenti…",
        POLAR_APP to "allenamenti, battito, sonno…",
        WITHINGS_APP to "peso, composizione corporea, pressione, passi…",
    )

    private val names = mapOf(
        SAMSUNG_HEALTH to "Samsung Health",
        ZEPP to "Zepp",
        "com.xiaomi.hm.health" to "Zepp Life",
        "com.google.android.apps.fitness" to "Google Fit",
        "com.fitbit.FitbitMobile" to "Fitbit",
        "com.garmin.android.apps.connectmobile" to "Garmin Connect",
        STRAVA_APP to "Strava (app)",
        POLAR_APP to "Polar Flow (app)",
        "com.stt.android.suunto" to "Suunto",
        OURA_APP to "Oura (app)",
        WITHINGS_APP to "Withings (app)",
        "com.mi.health" to "Mi Fitness",
        "com.huawei.health" to "Huawei Health",
        "com.myfitnesspal.android" to "MyFitnessPal",
    )

    /** Nomi letti dal telefono per le app che non sono nell'elenco sopra. */
    val learned = mutableMapOf<String, String>()

    fun name(pkg: String): String = names[pkg] ?: learned[pkg] ?: pkg

    fun label(ref: AppRef): String = when (ref.kind) {
        Kind.HEALTH_CONNECT -> ref.pkg?.let(::name) ?: "Samsung Health e Health Connect"
        Kind.STRAVA -> "Strava"
        Kind.INTERVALS -> "Intervals.icu"
        Kind.OURA, Kind.POLAR, Kind.WITHINGS -> Cloud.of(ref.kind).label
        Kind.FILES -> "File"
    }

    /** Dati che si possono leggere da [ref] (e scrivere, è lo stesso insieme). Strava ha solo allenamenti. */
    fun types(ref: AppRef): Set<DataType> = when (ref.kind) {
        Kind.STRAVA -> setOf(DataType.WORKOUTS)
        Kind.INTERVALS -> IntervalsApi.TYPES
        Kind.OURA, Kind.POLAR, Kind.WITHINGS -> Cloud.of(ref.kind).types
        else -> DataType.entries.toSet()
    }
}

/** Stringa JSON opzionale: null se manca, è vuota o vale null. */
internal fun JSONObject.str(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

/** Una sincronizzazione: una sorgente, una o più destinazioni, i dati scelti e un periodo. */
data class SyncJob(
    val id: String = UUID.randomUUID().toString(),
    val source: AppRef? = null,
    /** Nome della sorgente com'era al momento della scelta (per i titoli). */
    val sourceName: String = "",
    val destinations: Set<AppRef> = emptySet(),
    val types: Set<DataType> = setOf(DataType.WORKOUTS),
    /** Primo giorno (epoch day), null = tutto lo storico. */
    val fromDay: Long? = null,
    /** Ultimo giorno (epoch day), null = fino a oggi. */
    val untilDay: Long? = null,
    /** Ripete la sincronizzazione ogni 15 minuti per i dati nuovi. */
    val auto: Boolean = false,
    /** Cartella da cui importare i file (sorgente File). */
    val importFolder: String? = null,
    /** Cartella in cui salvare i file (destinazione File). */
    val exportFolder: String? = null,
    /** Quali allenamenti copiare. */
    val filter: WorkoutFilter = WorkoutFilter(),
    /** Formati dei file degli allenamenti (destinazione File). */
    val formats: Set<WorkoutFormat> = setOf(WorkoutFormat.TCX),
    /** Tipi di dati letti da un'altra sorgente invece di [source] (es. il sonno da Oura, i passi da Samsung Health). */
    val typeSources: Map<DataType, AppRef> = emptyMap(),
    /** Dati storici: fin dove andare indietro (epoch day), null = nessuno storico oltre [fromDay]. */
    val historyFromDay: Long? = null,
) {
    /** Sorgente da cui si legge [type]. */
    fun sourceOf(type: DataType): AppRef? = typeSources[type] ?: source

    /**
     * La configurazione divisa per sorgente: una parte per ogni sorgente usata, con i suoi tipi di dati.
     * La parte della sorgente principale ha lo stesso id (e lo stesso stato salvato) della configurazione.
     */
    fun parts(): List<SyncJob> {
        val main = source ?: return listOf(this)
        val bySource = types.groupBy { sourceOf(it) ?: main }
        return bySource.map { (src, ts) ->
            if (src == main) copy(types = ts.toSet(), typeSources = emptyMap())
            else copy(
                id = "$id|${src.id}", source = src, sourceName = Apps.label(src), types = ts.toSet(),
                typeSources = emptyMap(), importFolder = if (src.kind == Kind.FILES) importFolder else null,
            )
        }.sortedBy { it.id != id }
    }

    val sourceLabel: String get() = sourceName.ifBlank { source?.let(Apps::label) ?: "?" }
    val title: String get() {
        val others = typeSources.values.toSet() - setOfNotNull(source)
        val from = if (others.isEmpty()) sourceLabel else "$sourceLabel + " + others.joinToString(" + ") { Apps.label(it) }
        return "$from → " + destinations.sortedBy { it.kind }.joinToString(", ") { Apps.label(it) }
    }

    /** Perché [dest] non si può scegliere con questa sorgente (null = si può). */
    fun whyNot(dest: AppRef): String? = when {
        source == null || dest.kind != source.kind -> null
        dest.kind == Kind.HEALTH_CONNECT ->
            "$sourceLabel scrive già in Health Connect: Samsung Health e le altre app collegate leggono i suoi dati da lì"
        dest.kind == Kind.STRAVA -> "la sorgente è già Strava"
        dest.kind == Kind.INTERVALS -> "la sorgente è già Intervals.icu"
        else -> "la sorgente è già una cartella di file"
    }

    /** Dati che arrivano davvero in [dest]: quelli scelti che la loro sorgente ha e [dest] accetta. */
    fun typesFor(dest: AppRef): Set<DataType> {
        if (source == null) return emptySet()
        return types.filter { t -> sourceOf(t)?.let { t in Apps.types(it) && it != dest } == true && t in Apps.types(dest) }.toSet()
    }

    /** Toglie le destinazioni non compatibili con la sorgente. */
    fun sanitized() = copy(destinations = destinations.filter { whyNot(it) == null }.toSet())

    /** Cosa manca perché la sincronizzazione abbia senso (null = va bene). */
    fun problem(): String? {
        val src = source ?: return "Scegli da dove leggere i dati"
        val empty = destinations.firstOrNull { typesFor(it).isEmpty() }
        return when {
            types.isEmpty() -> "Scegli almeno un tipo di dati"
            types.none { t -> sourceOf(t)?.let { t in Apps.types(it) } == true } -> "${sourceLabel} non ha nessuno dei dati scelti"
            destinations.isEmpty() -> "Scegli almeno una destinazione"
            empty != null -> "${Apps.label(empty)} non accetta nessuno dei dati scelti"
            src.kind == Kind.FILES && importFolder == null -> "Scegli la cartella da cui importare"
            AppRef.FILES in destinations && exportFolder == null -> "Scegli la cartella in cui salvare i file"
            fromDay != null && untilDay != null && fromDay > untilDay -> "La data di inizio è dopo quella di fine"
            else -> null
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("source", source?.id)
        .put("sourceName", sourceName)
        .put("destinations", JSONArray(destinations.map { it.id }))
        .put("types", JSONArray(types.map { it.name }))
        .put("fromDay", fromDay)
        .put("untilDay", untilDay)
        .put("auto", auto)
        .put("importFolder", importFolder)
        .put("exportFolder", exportFolder)
        .put("filter", filter.toJson())
        .put("formats", JSONArray(formats.map { it.name }))
        .put("typeSources", JSONObject().also { o -> typeSources.forEach { (t, r) -> o.put(t.name, r.id) } })
        .put("historyFromDay", historyFromDay)

    companion object {
        fun fromJson(o: JSONObject): SyncJob {
            fun day(k: String) = if (o.isNull(k) || !o.has(k)) null else o.getLong(k)
            fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            return SyncJob(
                id = o.getString("id"),
                source = o.str("source")?.let(AppRef::parse),
                sourceName = o.str("sourceName").orEmpty(),
                destinations = list("destinations").map(AppRef::parse).toSet(),
                types = list("types").mapNotNull { n -> DataType.entries.firstOrNull { it.name == n } }.toSet(),
                fromDay = day("fromDay"),
                untilDay = day("untilDay"),
                auto = o.optBoolean("auto", false),
                importFolder = o.str("importFolder"),
                exportFolder = o.str("exportFolder"),
                filter = WorkoutFilter.fromJson(o.optJSONObject("filter")),
                formats = list("formats").mapNotNull { n -> WorkoutFormat.entries.firstOrNull { it.name == n } }.toSet()
                    .ifEmpty { setOf(WorkoutFormat.TCX) },
                typeSources = o.optJSONObject("typeSources")?.let { ts ->
                    ts.keys().asSequence().mapNotNull { k ->
                        val t = DataType.entries.firstOrNull { it.name == k } ?: return@mapNotNull null
                        t to AppRef.parse(ts.getString(k))
                    }.toMap()
                }.orEmpty(),
                historyFromDay = day("historyFromDay"),
            )
        }
    }
}
