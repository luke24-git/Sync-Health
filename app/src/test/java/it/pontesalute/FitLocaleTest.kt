package it.pontesalute

import org.junit.Test
import java.io.File

/** Con FIT_LOCALE=percorso legge un .fit vero e ne stampa il riassunto (il file non entra nel progetto). */
class FitLocaleTest {
    @Test
    fun leggiFileLocale() {
        val path = System.getenv("FIT_LOCALE") ?: return
        val f = File(path)
        val w = f.inputStream().use { ActivityFiles.parse(f.name, it, "k") }
        val out = buildString {
            appendLine("sport=${w.sport} nome=${w.name} dispositivo=${w.deviceName}")
            appendLine("inizio=${w.start} fuso=${w.offset} durata=${w.elapsedSec}s")
            appendLine("distanza=${w.distanceM} calorie=${w.calories} dislivello=${w.elevationGainM}")
            appendLine("punti GPS=${w.route.size} battito=${w.heartRate.size}")
            w.route.firstOrNull()?.let { appendLine("primo punto t=${it.t} alt=${it.alt}") }
            w.route.lastOrNull()?.let { appendLine("ultimo punto t=${it.t}") }
            if (w.heartRate.isNotEmpty()) appendLine("battito min=${w.heartRate.minOf { it.second }} max=${w.heartRate.maxOf { it.second }} ultimo t=${w.heartRate.last().first}")
        }
        File(System.getenv("FIT_RIASSUNTO") ?: return).writeText(out)
    }
}
