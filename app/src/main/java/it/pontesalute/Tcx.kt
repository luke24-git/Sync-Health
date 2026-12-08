package it.pontesalute

import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** File TCX (Garmin Training Center): lo leggono Strava, Garmin Connect e molte altre app. */
object Tcx {
    fun build(w: Workout): String {
        val iso = DateTimeFormatter.ISO_INSTANT
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<TrainingCenterDatabase xmlns=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2\">\n")
        sb.append("<Activities><Activity Sport=\"${w.sport.tcx}\">\n")
        sb.append("<Id>${iso.format(w.start)}</Id>\n")
        sb.append("<Lap StartTime=\"${iso.format(w.start)}\">")
        sb.append("<TotalTimeSeconds>${w.elapsedSec}</TotalTimeSeconds>")
        sb.append("<DistanceMeters>${String.format(Locale.US, "%.1f", w.distanceM)}</DistanceMeters>")
        sb.append("<Calories>${w.calories.roundToInt()}</Calories>")
        sb.append("<Intensity>Active</Intensity><TriggerMethod>Manual</TriggerMethod>\n<Track>\n")

        val hr = w.heartRate.toMap()
        val pos = w.route.associateBy { it.t }
        for (t in (hr.keys + pos.keys).filter { it in 0..w.elapsedSec }.toSortedSet()) {
            sb.append("<Trackpoint><Time>${iso.format(w.start.plusSeconds(t.toLong()))}</Time>")
            pos[t]?.let { p ->
                sb.append("<Position><LatitudeDegrees>${p.lat}</LatitudeDegrees><LongitudeDegrees>${p.lng}</LongitudeDegrees></Position>")
                p.alt?.let { sb.append("<AltitudeMeters>$it</AltitudeMeters>") }
            }
            hr[t]?.let { sb.append("<HeartRateBpm><Value>$it</Value></HeartRateBpm>") }
            sb.append("</Trackpoint>\n")
        }
        sb.append("</Track></Lap>\n")
        sb.append("<Notes>${escape(listOfNotNull(w.name, w.description).joinToString("\n"))}</Notes>\n")
        sb.append("</Activity></Activities></TrainingCenterDatabase>\n")
        return sb.toString()
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}
