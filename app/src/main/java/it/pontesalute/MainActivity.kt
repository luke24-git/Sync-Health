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

    /** Il file è l'esportazione di Salute di Apple invece che quella di Zepp. */
    private var apple by mutableStateOf(false)
    private var needPassword by mutableStateOf(false)
    private var password by mutableStateOf("")
    /** Copiare anche gli allenamenti che un'altra app ha già scritto alla stessa ora. */
    private var copyAnyway by mutableStateOf(false)
    private var skippedOther by mutableStateOf(false)
    private var found by mutableStateOf<List<AppleHealth.Found>?>(null)
    private val chosen = mutableStateMapOf<String, Boolean>()
    /** Cosa sta facendo l'app (null = niente). */
    private var busy by mutableStateOf<String?>(null)
    private var progress by mutableFloatStateOf(0f)
    private var result by mutableStateOf<String?>(null)
    private var error by mutableStateOf<String?>(null)

    private val permissionLauncher =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { refresh() }

    private val fileLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) pick(uris)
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

    /** Copia del file scelto, nella cartella privata dell'app (lo zip con password va letto da un file). */
    private val imported get() = java.io.File(cacheDir, "importazione.zip")

    /** Legge la copia del file, aggiornando la barra di avanzamento. */
    private fun <T> openFile(block: (InputStream) -> T): T {
        val size = imported.length()
        return imported.inputStream().use {
            var shown = 0f
            block(AppleHealth.Counting(it.buffered(1 shl 16)) { n ->
                if (size > 0) {
                    val f = (n.toFloat() / size).coerceAtMost(1f)
                    if (f - shown >= 0.01f) { shown = f; progress = f }
                }
            })
        }
    }

    private fun displayName(uri: Uri): String =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    /** Uno zip (esportazione di Zepp o di Salute) oppure uno o più file di allenamento (.fit, .gpx, .tcx). */
    private fun pick(uris: List<Uri>) {
        val names = uris.map { displayName(it) }
        if (names.all { ActivityFiles.isActivity(it) }) readActivities(uris.zip(names))
        else if (uris.size == 1) readFile(uris[0])
        else {
            found = null
            result = null
            needPassword = false
            error = "Scegli uno zip da solo, oppure solo file di allenamento (.fit, .gpx, .tcx)."
        }
    }

    /** Legge i singoli file di allenamento: hanno tutto, percorso GPS e battito compresi. */
    private fun readActivities(files: List<Pair<Uri, String>>) {
        found = null
        result = null
        error = null
        needPassword = false
        apple = false
        lifecycleScope.launch {
            showBusy("Lettura dei file…")
            val list = mutableListOf<AppleHealth.Found>()
            val bad = mutableListOf<String>()
            for ((i, f) in files.withIndex()) {
                val (uri, name) = f
                progress = (i + 1f) / files.size
                try {
                    val w = withContext(Dispatchers.IO) {
                        contentResolver.openInputStream(uri)?.use { ActivityFiles.parse(name, it.buffered(), "file-$name") }
                            ?: throw IllegalStateException("file non disponibile")
                    }
                    list += AppleHealth.Found(w, w.deviceName ?: "File", null)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    bad += "$name (${e.message ?: e.javaClass.simpleName})"
                }
            }
            show(list.sortedBy { it.workout.start }, emptyList())
            if (bad.isNotEmpty()) error = "Non riesco a leggere: " + bad.take(5).joinToString("; ")
            showBusy(null)
        }
    }

    private fun readFile(uri: Uri) {
        found = null
        result = null
        error = null
        needPassword = false
        password = ""
        lifecycleScope.launch {
            showBusy("Lettura del file…")
            progress = 0f
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { input -> imported.outputStream().use { input.copyTo(it) } }
                        ?: throw IllegalStateException("file non disponibile")
                }
                apple = withContext(Dispatchers.IO) { ZeppExport.isAppleExport(imported) }
                if (apple) {
                    show(withContext(Dispatchers.IO) { openFile { AppleHealth.workouts(it) } }, emptyList())
                } else if (withContext(Dispatchers.IO) { ZeppExport.isEncrypted(imported) }) {
                    needPassword = true
                } else {
                    val r = withContext(Dispatchers.IO) { ZeppExport.read(imported, null) }
                    show(r.workouts, r.files)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = "Non riesco a leggere il file (${e.message ?: e.javaClass.simpleName}). Scegli lo zip " +
                    "che ti ha mandato Zepp, senza estrarlo, oppure file .fit, .gpx o .tcx."
            }
            showBusy(null)
        }
    }

    /** Apre lo zip di Zepp con la password che Zepp ha mostrato. */
    private fun unlock() {
        error = null
        lifecycleScope.launch {
            showBusy("Apertura del file…")
            try {
                val r = withContext(Dispatchers.IO) { ZeppExport.read(imported, password.trim()) }
                needPassword = false
                show(r.workouts, r.files)
            } catch (e: ZeppExport.WrongPassword) {
                error = "Password sbagliata. Usa quella che Zepp ha mostrato quando hai chiesto l'esportazione (è anche nell'email)."
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = "Non riesco ad aprire il file: controlla la password (${e.message ?: e.javaClass.simpleName})."
            }
            showBusy(null)
        }
    }

    private fun show(list: List<AppleHealth.Found>, files: List<String>) {
        chosen.clear()
        list.map { it.source }.distinct().forEach { chosen[it] = true }
        found = list
        copyAnyway = false
        skippedOther = false
        if (list.isEmpty()) error = if (apple || files.isEmpty()) "Nel file non ci sono allenamenti." else
            "Nel file non ho trovato allenamenti. File letti:\n" + files.take(12).joinToString("\n") +
                "\nFai uno screenshot di questa pagina: serve per riconoscere il formato."
    }

    private fun copy() {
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
            skippedOther = false
            try {
                progress = 0f
                val full = if (apple) {
                    showBusy("Lettura di battito e percorsi GPS…")
                    withContext(Dispatchers.IO) { openFile { AppleHealth.details(it, list) } }
                } else list.map { it.workout }
                val writer = HealthConnectWriter(this@MainActivity)
                val reader = HealthConnectReader(this@MainActivity, g)
                var written = 0
                var replaced = 0
                var skipped = 0
                var failed = 0
                var lastError: String? = null
                val skippedFrom = linkedSetOf<String>()
                for ((i, w) in full.withIndex()) {
                    showBusy("Copia in Health Connect: ${i + 1} di ${full.size}")
                    progress = (i + 1f) / full.size
                    var attempt = 0
                    while (true) {
                        try {
                            val old = reader.clash(w)
                            val richness = (if (w.route.size >= 2) 2 else 0) + (if (w.heartRate.isNotEmpty()) 1 else 0)
                            when {
                                old == null -> { writer.write(w); written++ }
                                // Già copiato da Sync-Health con meno dati (per esempio dallo zip di Zepp): si sostituisce
                                reader.isMine(old) && richness > reader.richness(old) -> {
                                    writer.deleteOwn(old); writer.write(w); replaced++
                                }
                                !reader.isMine(old) && copyAnyway -> { writer.write(w); written++ }
                                else -> {
                                    skipped++
                                    skippedFrom += if (reader.isMine(old)) "Sync-Health" else Apps.name(old.metadata.dataOrigin.packageName)
                                    if (!reader.isMine(old)) skippedOther = true
                                }
                            }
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
                    if (written > 0 || replaced == 0) append(if (written == 1) "Copiato 1 allenamento in Health Connect." else "Copiati $written allenamenti in Health Connect.")
                    if (replaced > 0) append(
                        (if (written > 0) " " else "") +
                            if (replaced == 1) "1 allenamento c'era già con meno dati ed è stato sostituito con quello completo."
                            else "$replaced allenamenti c'erano già con meno dati e sono stati sostituiti con quelli completi."
                    )
                    if (skipped > 0) append(
                        (if (skipped == 1) " 1 era già presente" else " $skipped erano già presenti") +
                            " (da ${skippedFrom.joinToString(", ")})" +
                            (if (skipped == 1) " ed è stato saltato." else " e sono stati saltati.")
                    )
                    if (failed > 0) append(if (failed == 1) " 1 non è stato scritto ($lastError)." else " $failed non sono stati scritti ($lastError).")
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
        

        Scaffold(containerColor = Color.White) { pad ->
            Column(
                Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Zepp → Samsung Health", fontSize = 24.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Zepp, anche sull'iPhone, ti manda tutti i tuoi dati in un file. Sync-Health lo legge su " +
                        "questo telefono e copia gli allenamenti in Health Connect, da cui Samsung Health li prende. " +
                        "Gratis, senza account né abbonamenti, senza l'app Salute.",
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

                Step("4", "Sull'iPhone: chiedi i tuoi dati a Zepp", list != null, if (list != null) "File ricevuto" else "Da fare sull'iPhone") {
                    Text(
                        "In Zepp: Profilo → Impostazioni → Account → Esporta dati. Zepp mostra una password: " +
                            "annotala. Zepp prepara il file e manda il link per email: possono volerci ore o " +
                            "qualche giorno, controlla anche lo spam. Basta una richiesta: contiene tutti gli allenamenti.",
                        fontSize = 13.sp,
                    )
                }

                Step("5", "Scarica il file su questo telefono", list != null, if (list != null) "File ricevuto" else "Da fare su questo telefono") {
                    Text(
                        "Apri l'email di Zepp su questo telefono e scarica il file .zip. Non serve estrarlo.",
                        fontSize = 13.sp,
                    )
                }

                Step("6", "Copia in Samsung Health", result != null && error == null, result ?: "Scegli il file scaricato") {
                    val working = busy != null
                    Text(
                        "Lo zip di Zepp con tutti i dati, oppure uno o più file di singoli allenamenti " +
                            "(.fit, .gpx, .tcx): questi hanno anche percorso GPS e battito.",
                        fontSize = 13.sp,
                    )
                    OutlinedButton(onClick = { fileLauncher.launch(arrayOf("*/*")) }, enabled = !working && hcOk) {
                        Text(if (list == null && !needPassword) "Scegli il file" else "Scegli un altro file")
                    }
                    if (needPassword) {
                        OutlinedTextField(
                            value = password, onValueChange = { password = it }, singleLine = true,
                            label = { Text("Password del file (da Zepp)") }, modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = ::unlock, enabled = !working && password.isNotBlank()) { Text("Apri il file") }
                    }
                    if (list != null && list.isNotEmpty()) {
                        Text(if (list.size == 1) "Trovato 1 allenamento, del ${day(list.first())}:" else "Trovati ${list.size} allenamenti, dal ${day(list.first())} al ${day(list.last())}:", fontSize = 14.sp)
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
                                Text("$src · $n " + if (n == 1) "allenamento" else "allenamenti", fontSize = 14.sp)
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
                    if (skippedOther || copyAnyway) {
                        Row(
                            Modifier.fillMaxWidth().toggleable(
                                value = copyAnyway, enabled = busy == null, onValueChange = { copyAnyway = it },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = copyAnyway, onCheckedChange = null, enabled = busy == null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Copia anche quelli che un'altra app ha già alla stessa ora, poi premi di nuovo " +
                                    "Copia (in Samsung Health potresti vederli due volte)",
                                fontSize = 13.sp,
                            )
                        }
                    }
                    if (result != null) {
                        Text(
                            "Apri Samsung Health: prende gli allenamenti da Health Connect quando si apre. Per quelli " +
                                "nuovi chiedi di nuovo i dati a Zepp: i già copiati non vengono doppiati.",
                            fontSize = 13.sp,
                        )
                        OutlinedButton(onClick = { openApp(Apps.SAMSUNG_HEALTH) }) { Text("Apri Samsung Health") }
                    }
                }

                HorizontalDivider(color = Line)
                Text(
                    "Da sapere: lo zip di Zepp contiene il riepilogo di ogni allenamento (sport, orario, durata, " +
                        "distanza, calorie), senza percorso GPS né battito; i file .fit, .gpx e .tcx li hanno. Samsung Health decide quali dati prendere " +
                        "da Health Connect e può cambiare da una versione all'altra.",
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
