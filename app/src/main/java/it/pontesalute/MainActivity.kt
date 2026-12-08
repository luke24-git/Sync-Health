package it.pontesalute

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Muted = Color(0xFF6B7280)
private val Line = Color(0xFFE5E7EB)
private val Ok = Color(0xFF15803D)
private val Bad = Color(0xFFB91C1C)
private val DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy")

/**
 * Una sola cosa: gli allenamenti di Zepp per iPhone in Samsung Health.
 *
 * Zepp su iPhone scrive in Salute di Apple; Salute esporta tutto in un file .zip. Sync-Health legge
 * quel file e scrive gli allenamenti in Health Connect, da cui Samsung Health li prende.
 */
class MainActivity : ComponentActivity() {

    private var hcStatus by mutableIntStateOf(HealthConnectClient.SDK_UNAVAILABLE)
    private var granted by mutableStateOf<Set<String>>(emptySet())
    /** App che hanno scritto in Health Connect (null = non ancora controllato). */
    private var apps by mutableStateOf<Map<String, Set<DataType>>?>(null)

    private var fileUri by mutableStateOf<Uri?>(null)
    private var found by mutableStateOf<List<AppleHealth.Found>?>(null)
    private val chosen = mutableStateMapOf<String, Boolean>()
    /** Cosa sta facendo l'app (null = niente). */
    private var busy by mutableStateOf<String?>(null)
    private var progress by mutableFloatStateOf(0f)
    private var result by mutableStateOf<String?>(null)
    private var error by mutableStateOf<String?>(null)

    private val permissionLauncher =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { refresh() }

    private val fileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readFile(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Le sincronizzazioni delle versioni precedenti non servono più.
        WorkManager.getInstance(this).cancelAllWork()
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF1E6FD9),
                    background = Color.White,
                    surface = Color.White,
                ),
            ) { Screen() }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private val sessionWrite = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
    private val sessionRead = HealthPermission.getReadPermission(ExerciseSessionRecord::class)

    /** Scrivere gli allenamenti (con distanza, calorie, battito, dislivello e percorso) e leggere per controllare. */
    private fun neededPermissions(): Set<String> {
        val write = listOf(
            ExerciseSessionRecord::class, DistanceRecord::class, TotalCaloriesBurnedRecord::class,
            HeartRateRecord::class, ElevationGainedRecord::class,
        ).map { HealthPermission.getWritePermission(it) } + HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE
        val read = HcPermissions.all(this).filter { ".READ_" in it && it != HcPermissions.BACKGROUND }
        return (write + read).toSet()
    }

    private val permissionsOk get() = sessionWrite in granted && sessionRead in granted

    private fun refresh() {
        hcStatus = HcPermissions.sdkStatus(this)
        if (hcStatus != HealthConnectClient.SDK_AVAILABLE) return
        lifecycleScope.launch {
            val g = HcPermissions.granted(this@MainActivity)
            granted = g
            apps = if (DataType.entries.none { HcPermissions.read(it) in g }) null else try {
                HealthConnectReader(this@MainActivity, g).appsWithData()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                emptyMap()
            }
        }
    }

    private fun openApp(pkg: String) {
        try {
            startActivity(packageManager.getLaunchIntentForPackage(pkg) ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
        } catch (e: Exception) {
            Toast.makeText(this, "App non trovata", Toast.LENGTH_SHORT).show()
        }
    }

    private fun installHealthConnect() {
        runCatching {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding"))
            )
        }
    }

    private fun showBusy(text: String?) {
        busy = text
        if (text != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Apre il file scelto e lo passa a [block], aggiornando la barra di avanzamento. */
    private fun <T> openFile(uri: Uri, block: (InputStream) -> T): T {
        val size = contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
        } ?: 0L
        val raw = contentResolver.openInputStream(uri) ?: throw IllegalStateException("file non disponibile")
        return raw.use {
            var shown = 0f
            block(AppleHealth.Counting(it.buffered(1 shl 16)) { n ->
                if (size > 0) {
                    val f = (n.toFloat() / size).coerceAtMost(1f)
                    if (f - shown >= 0.01f) { shown = f; progress = f }
                }
            })
        }
    }

    private fun readFile(uri: Uri) {
        fileUri = uri
        found = null
        result = null
        error = null
        lifecycleScope.launch {
            showBusy("Lettura del file…")
            progress = 0f
            try {
                val list = withContext(Dispatchers.IO) { openFile(uri) { AppleHealth.workouts(it) } }
                chosen.clear()
                list.map { it.source }.distinct().forEach { chosen[it] = true }
                found = list
                if (list.isEmpty()) error = "Nel file non ci sono allenamenti. Controlla in Salute che Zepp li abbia " +
                    "scritti (passo 4) e che il file sia l'esportazione di Salute."
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = "Non riesco a leggere il file (${e.message ?: e.javaClass.simpleName}). Scegli il file .zip " +
                    "esportato da Salute, senza estrarlo."
            }
            showBusy(null)
        }
    }

    private fun copy() {
        val uri = fileUri ?: return
        val list = found?.filter { chosen[it.source] == true }.orEmpty()
        if (list.isEmpty()) return
        lifecycleScope.launch {
            val g = HcPermissions.granted(this@MainActivity)
            granted = g
            if (sessionWrite !in g) {
                permissionLauncher.launch(neededPermissions())
                return@launch
            }
            result = null
            error = null
            try {
                showBusy("Lettura di battito e percorsi GPS…")
                progress = 0f
                val full = withContext(Dispatchers.IO) { openFile(uri) { AppleHealth.details(it, list) } }
                val writer = HealthConnectWriter(this@MainActivity)
                val reader = HealthConnectReader(this@MainActivity, g)
                var written = 0
                var skipped = 0
                var failed = 0
                var lastError: String? = null
                for ((i, w) in full.withIndex()) {
                    showBusy("Copia in Health Connect: ${i + 1} di ${full.size}")
                    progress = (i + 1f) / full.size
                    var attempt = 0
                    while (true) {
                        try {
                            if (reader.existingWorkout(w) != null) skipped++ else { writer.write(w); written++ }
                            break
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            val msg = e.message.orEmpty().lowercase()
                            if (attempt < 3 && ("rate" in msg || "quota" in msg)) {
                                attempt++
                                showBusy("Health Connect chiede una pausa: riprendo tra un minuto (${i + 1} di ${full.size})")
                                delay(60_000)
                                continue
                            }
                            failed++
                            lastError = e.message ?: e.javaClass.simpleName
                            break
                        }
                    }
                }
                result = buildString {
                    append("Copiati $written allenamenti in Health Connect.")
                    if (skipped > 0) append(" $skipped erano già presenti e sono stati saltati.")
                    if (failed > 0) append(" $failed non sono stati scritti ($lastError).")
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = "Copia interrotta: ${e.message ?: e.javaClass.simpleName}"
            }
            showBusy(null)
            refresh()
        }
    }

    private fun day(f: AppleHealth.Found) = f.workout.start.atZone(ZoneId.systemDefault()).format(DAY)

    @Composable
    private fun Screen() {
        val hcOk = hcStatus == HealthConnectClient.SDK_AVAILABLE
        val samsung = apps?.get(Apps.SAMSUNG_HEALTH) != null
        val list = found
        val zeppFound = list?.any { "zepp" in it.source.lowercase() || "amazfit" in it.source.lowercase() } == true

        Scaffold(containerColor = Color.White) { pad ->
            Column(
                Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Zepp (iPhone) → Samsung Health", fontSize = 24.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Zepp sull'iPhone scrive gli allenamenti in Salute di Apple. Salute li esporta in un file: " +
                        "Sync-Health lo legge e copia gli allenamenti in Health Connect, da cui Samsung Health li " +
                        "prende. Gratis, senza account né abbonamenti.",
                    fontSize = 14.sp, color = Muted,
                )
                HorizontalDivider(color = Line)

                Step(
                    "1", "Health Connect", hcOk,
                    when (hcStatus) {
                        HealthConnectClient.SDK_AVAILABLE -> "Presente sul telefono"
                        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "Da installare o aggiornare"
                        else -> "Questo telefono non supporta Health Connect"
                    },
                ) {
                    if (hcStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
                        Button(onClick = ::installHealthConnect) { Text("Installa Health Connect") }
                    }
                }

                Step(
                    "2", "Permessi", permissionsOk,
                    if (permissionsOk) "Sync-Health può scrivere gli allenamenti in Health Connect"
                    else "Servono per scrivere gli allenamenti in Health Connect e controllare i collegamenti",
                ) {
                    if (hcOk && !permissionsOk) Button(onClick = { permissionLauncher.launch(neededPermissions()) }) {
                        Text("Consenti")
                    }
                }

                Step(
                    "3", "Samsung Health collegato a Health Connect", samsung,
                    when {
                        samsung -> "Collegato"
                        apps == null -> "Da controllare dopo il passo 2"
                        else -> "Non risulta collegato"
                    },
                ) {
                    Text(
                        "In Samsung Health: menu (☰ o ⋮) → Impostazioni → Health Connect. Consenti a Samsung Health " +
                            "di leggere tutti i dati, in particolare gli allenamenti. Samsung chiede anche la " +
                            "sincronizzazione con Samsung Cloud attiva.",
                        fontSize = 13.sp,
                    )
                    OutlinedButton(onClick = { openApp(Apps.SAMSUNG_HEALTH) }) { Text("Apri Samsung Health") }
                }

                Step("4", "Sull'iPhone: Zepp → Salute", zeppFound, if (zeppFound) "Allenamenti di Zepp trovati nel file" else "Da fare sull'iPhone") {
                    Text(
                        "In Zepp: Profilo → Aggiungi account (o Collega account di terze parti) → Salute di Apple, e " +
                            "consenti la scrittura degli allenamenti. Poi in Salute apri Sfoglia → Attività → " +
                            "Allenamenti → Mostra tutti i dati e controlla che ci siano gli allenamenti passati.",
                        fontSize = 13.sp,
                    )
                }

                Step("5", "Sull'iPhone: esporta da Salute", list != null, if (list != null) "File ricevuto" else "Da fare sull'iPhone") {
                    Text(
                        "In Salute tocca la tua foto in alto a destra → Esporta tutti i dati sanitari → Esporta " +
                            "(può volerci qualche minuto). Manda il file .zip a questo telefono: per esempio salvalo " +
                            "su Google Drive, mandalo per email a te stesso o con WhatsApp, poi scaricalo qui. " +
                            "Non serve estrarlo.",
                        fontSize = 13.sp,
                    )
                }

                Step("6", "Copia in Samsung Health", result != null && error == null, result ?: "Scegli il file ricevuto") {
                    val working = busy != null
                    OutlinedButton(onClick = { fileLauncher.launch(arrayOf("*/*")) }, enabled = !working && hcOk) {
                        Text(if (list == null) "Scegli il file esportato" else "Scegli un altro file")
                    }
                    if (list != null && list.isNotEmpty()) {
                        Text("Trovati ${list.size} allenamenti, dal ${day(list.first())} al ${day(list.last())}:", fontSize = 14.sp)
                        list.groupingBy { it.source }.eachCount().entries.sortedByDescending { it.value }.forEach { (src, n) ->
                            Row(
                                Modifier.fillMaxWidth().toggleable(
                                    value = chosen[src] == true, enabled = !working,
                                    onValueChange = { chosen[src] = it },
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = chosen[src] == true, onCheckedChange = null, enabled = !working)
                                Spacer(Modifier.width(8.dp))
                                Text("$src · $n allenamenti", fontSize = 14.sp)
                            }
                        }
                        Button(onClick = ::copy, enabled = !working && permissionsOk && chosen.values.any { it }) {
                            Text("Copia in Samsung Health")
                        }
                        if (!permissionsOk) Text("Prima concedi i permessi (passo 2).", fontSize = 13.sp, color = Bad)
                    }
                    busy?.let {
                        Text(it, fontSize = 13.sp)
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    error?.let { Text(it, fontSize = 13.sp, color = Bad) }
                    if (result != null) {
                        Text(
                            "Apri Samsung Health: prende gli allenamenti da Health Connect quando si apre. Per quelli " +
                                "nuovi ripeti l'esportazione: i già copiati non vengono doppiati.",
                            fontSize = 13.sp,
                        )
                        OutlinedButton(onClick = { openApp(Apps.SAMSUNG_HEALTH) }) { Text("Apri Samsung Health") }
                    }
                }

                HorizontalDivider(color = Line)
                Text(
                    "Da sapere: Samsung Health decide quali dati prendere da Health Connect e può cambiare da una " +
                        "versione all'altra. Vengono copiati tipo di sport, orari, durata, distanza, calorie, " +
                        "dislivello, battito e percorso GPS, se Salute li ha.",
                    fontSize = 12.sp, color = Muted,
                )
            }
        }
    }

    @Composable
    private fun Step(n: String, title: String, done: Boolean, status: String, content: @Composable ColumnScope.() -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (done) "✓" else n,
                    color = if (done) Ok else MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold, fontSize = 18.sp,
                )
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            }
            Text(status, fontSize = 13.sp, color = if (done) Ok else Muted)
            content()
        }
    }
}
