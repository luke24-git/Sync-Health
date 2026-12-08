package it.pontesalute

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.FilterInputStream
import java.io.InputStream
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream

/**
 * Legge l'esportazione di Salute di Apple (Salute → foto profilo → Esporta tutti i dati sanitari):
 * un file .zip con export.xml (o esportazione.xml, secondo la lingua) e i percorsi GPS in
 * file .gpx della cartella workout-routes. Zepp per iPhone scrive lì i suoi allenamenti.
 */
object AppleHealth {

    /** Un allenamento trovato, con l'app che l'ha scritto in Salute e il file del percorso, se c'è. */
    class Found(val workout: Workout, val source: String, val routePath: String?)

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z")

    fun date(s: String?): OffsetDateTime? =
        s?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { OffsetDateTime.parse(it, DATE) }.getOrNull() }

    fun seconds(v: Double, unit: String?): Double = when (unit?.lowercase()) {
        "s", "sec" -> v
        "hr", "h" -> v * 3600
        else -> v * 60 // "min", l'unità usata da Salute
    }

    fun meters(v: Double, unit: String?): Double = when (unit) {
        "m" -> v
        "cm" -> v / 100
        "mi" -> v * 1609.344
        "yd" -> v * 0.9144
        "ft" -> v * 0.3048
        else -> v * 1000 // "km"
    }

    fun kcal(v: Double, unit: String?): Double = if (unit.equals("kJ", ignoreCase = true)) v / 4.184 else v

    /** Sport da HKWorkoutActivityType…; [indoor] distingue tapis roulant e bici da interni. */
    fun sport(type: String?, indoor: Boolean, openWater: Boolean): Sport = when (type?.removePrefix("HKWorkoutActivityType")) {
        "Running" -> if (indoor) Sport.TREADMILL else Sport.RUN
        "Cycling", "HandCycling" -> if (indoor) Sport.INDOOR_RIDE else Sport.RIDE
        "Walking" -> Sport.WALK
        "Hiking" -> Sport.HIKE
        "Swimming" -> if (openWater) Sport.SWIM_OPEN else Sport.SWIM_POOL
        "TraditionalStrengthTraining", "FunctionalStrengthTraining", "CoreTraining" -> Sport.STRENGTH
        "CrossTraining", "MixedCardio", "MixedMetabolicCardioTraining" -> Sport.CROSSFIT
        "HighIntensityIntervalTraining" -> Sport.HIIT
        "Yoga", "MindAndBody", "Flexibility" -> Sport.YOGA
        "Pilates", "Barre" -> Sport.PILATES
        "Rowing" -> if (indoor) Sport.ROWING_MACHINE else Sport.ROWING
        "DownhillSkiing", "SnowSports" -> Sport.SKI
        "CrossCountrySkiing" -> Sport.NORDIC_SKI
        "Snowboarding" -> Sport.SNOWBOARD
        "Elliptical" -> Sport.ELLIPTICAL
        "StairClimbing", "Stairs", "StepTraining" -> Sport.STAIRS
        "PaddleSports" -> Sport.KAYAK
        "Sailing" -> Sport.SAIL
        "SurfingSports" -> Sport.SURF
        "SkatingSports" -> Sport.INLINE_SKATE
        "Climbing" -> Sport.CLIMB
        "Tennis" -> Sport.TENNIS
        "Badminton" -> Sport.BADMINTON
        "TableTennis" -> Sport.TABLE_TENNIS
        "Squash", "Racquetball", "Pickleball" -> Sport.SQUASH
        "Soccer" -> Sport.SOCCER
        "Golf" -> Sport.GOLF
        "WheelchairRunPace", "WheelchairWalkPace" -> Sport.WHEELCHAIR
        else -> Sport.OTHER
    }

    /** Il file principale dell'esportazione: un .xml nella prima cartella, non quello clinico (_cda). */
    fun isMainXml(entry: String): Boolean {
        val n = entry.lowercase()
        return n.endsWith(".xml") && "cda" !in n && n.trimStart('/').count { it == '/' } <= 1
    }

    /** Conta i byte letti, per la barra di avanzamento. */
    class Counting(input: InputStream, private val onRead: (Long) -> Unit) : FilterInputStream(input) {
        private var total = 0L
        override fun read(): Int = super.read().also { if (it >= 0) onRead(++total) }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { if (it > 0) { total += it; onRead(total) } }
    }

    private fun parser(input: InputStream): XmlPullParser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(input, "UTF-8")
    }

    private fun XmlPullParser.attr(name: String): String? = getAttributeValue(null, name)

    /** Primo passaggio: tutti gli allenamenti, dal più vecchio. */
    fun workouts(zip: InputStream): List<Found> {
        val out = mutableListOf<Found>()
        ZipInputStream(zip).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory && isMainXml(e.name)) readWorkouts(z, out)
            }
        }
        return out.sortedBy { it.workout.start }
    }

    private fun readWorkouts(input: InputStream, out: MutableList<Found>) {
        val p = parser(input)
        var attrs: Map<String, String>? = null
        var distance = 0.0
        var energy = 0.0
        var route: String? = null
        val meta = mutableMapOf<String, String>()
        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) break
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "Workout" -> {
                        attrs = (0 until p.attributeCount).associate { p.getAttributeName(it) to p.getAttributeValue(it) }
                        distance = 0.0; energy = 0.0; route = null; meta.clear()
                    }
                    "WorkoutStatistics" -> if (attrs != null) {
                        val type = p.attr("type").orEmpty()
                        val sum = p.attr("sum")?.toDoubleOrNull()
                        if (sum != null && type.startsWith("HKQuantityTypeIdentifierDistance")) distance += meters(sum, p.attr("unit"))
                        if (sum != null && type == "HKQuantityTypeIdentifierActiveEnergyBurned") energy += kcal(sum, p.attr("unit"))
                    }
                    "MetadataEntry" -> if (attrs != null) {
                        val k = p.attr("key"); val v = p.attr("value")
                        if (k != null && v != null) meta[k] = v
                    }
                    "FileReference" -> if (attrs != null) route = p.attr("path")
                }
            } else if (ev == XmlPullParser.END_TAG && p.name == "Workout") {
                val a = attrs ?: continue
                attrs = null
                build(a, distance, energy, meta, route)?.let(out::add)
            }
        }
    }

    private fun build(a: Map<String, String>, statDistance: Double, statEnergy: Double, meta: Map<String, String>, route: String?): Found? {
        val start = date(a["startDate"]) ?: return null
        val end = date(a["endDate"])
        val elapsed = a["duration"]?.toDoubleOrNull()?.let { seconds(it, a["durationUnit"]) }
            ?: end?.let { (it.toEpochSecond() - start.toEpochSecond()).toDouble() }
            ?: return null
        if (elapsed <= 0) return null
        val distance = statDistance.takeIf { it > 0 }
            ?: a["totalDistance"]?.toDoubleOrNull()?.let { meters(it, a["totalDistanceUnit"]) } ?: 0.0
        val energy = statEnergy.takeIf { it > 0 }
            ?: a["totalEnergyBurned"]?.toDoubleOrNull()?.let { kcal(it, a["totalEnergyBurnedUnit"]) } ?: 0.0
        val elevation = meta["HKElevationAscended"]?.trim()?.split(' ')?.let { parts ->
            parts.firstOrNull()?.toDoubleOrNull()?.let { meters(it, parts.getOrNull(1) ?: "m") }
        } ?: 0.0
        val type = a["workoutActivityType"]
        val sport = sport(type, meta["HKIndoorWorkout"] == "1", meta["HKSwimmingLocationType"] == "2")
        val source = a["sourceName"]?.trim()?.takeIf { it.isNotEmpty() } ?: "Salute"
        val device = a["device"]?.let { Regex("name:([^,>]+)").find(it)?.groupValues?.get(1)?.trim() } ?: source
        val w = Workout(
            key = "apple-${start.toEpochSecond()}-${type?.removePrefix("HKWorkoutActivityType") ?: "x"}",
            name = sport.label,
            sport = sport,
            start = start.toInstant(),
            offset = start.offset,
            elapsedSec = elapsed.toLong(),
            distanceM = distance,
            elevationGainM = elevation,
            calories = energy,
            deviceName = device,
        )
        return Found(w, source, route)
    }

    /**
     * Secondo passaggio: battito durante gli allenamenti (dai Record di Salute) e percorsi GPS.
     * Restituisce gli allenamenti completati, nello stesso ordine.
     */
    fun details(zip: InputStream, found: List<Found>): List<Workout> {
        val list = found.sortedBy { it.workout.start }
        val starts = list.map { it.workout.start.epochSecond }
        val hr = Array(list.size) { mutableListOf<Pair<Int, Int>>() }
        val routes = arrayOfNulls<List<RoutePoint>>(list.size)
        val byRoute = list.withIndex().filter { it.value.routePath != null }
            .associate { it.value.routePath!!.trimStart('/').lowercase() to it.index }

        fun indexAt(t: Long): Int {
            var lo = 0; var hi = starts.size - 1; var best = -1
            while (lo <= hi) {
                val mid = (lo + hi) / 2
                if (starts[mid] <= t) { best = mid; lo = mid + 1 } else hi = mid - 1
            }
            if (best < 0) return -1
            val w = list[best].workout
            return if (t < w.start.epochSecond + w.elapsedSec) best else -1
        }

        ZipInputStream(zip).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val name = e.name.lowercase()
                if (isMainXml(e.name) && list.isNotEmpty()) {
                    val p = parser(z)
                    while (true) {
                        val ev = p.next()
                        if (ev == XmlPullParser.END_DOCUMENT) break
                        if (ev != XmlPullParser.START_TAG || p.name != "Record") continue
                        if (p.attr("type") != "HKQuantityTypeIdentifierHeartRate") continue
                        val t = date(p.attr("startDate"))?.toEpochSecond() ?: continue
                        val i = indexAt(t)
                        if (i < 0) continue
                        val bpm = p.attr("value")?.toDoubleOrNull()?.toInt() ?: continue
                        hr[i] += (t - starts[i]).toInt() to bpm
                    }
                } else if (name.endsWith(".gpx")) {
                    val i = byRoute.entries.firstOrNull { name.endsWith(it.key) }?.value ?: continue
                    val g = runCatching { ActivityFiles.parse(e.name, NoClose(z), "route") }.getOrNull() ?: continue
                    val shift = (g.start.epochSecond - starts[i]).toInt()
                    routes[i] = g.route.map { it.copy(t = it.t + shift) }
                }
            }
        }
        return list.mapIndexed { i, f ->
            f.workout.copy(
                heartRate = hr[i].sortedBy { it.first }.distinctBy { it.first },
                route = routes[i] ?: emptyList(),
            )
        }
    }

    /** Il parser non deve chiudere lo zip mentre legge un solo file. */
    private class NoClose(input: InputStream) : FilterInputStream(input) {
        override fun close() {}
    }
}
