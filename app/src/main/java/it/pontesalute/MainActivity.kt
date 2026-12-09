package it.pontesalute

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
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
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Muted = Color(0xFF6B7280)
private val Line = Color(0xFFE5E7EB)
private val Ok = Color(0xFF15803D)
private val Bad = Color(0xFFB91C1C)
private val DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy")

/** Un file CSV letto: passi, battito, pesoâ€¦ ([type] dal nome del file). */
private class CsvFile(val name: String, val type: DataType, val samples: List<Sample>) {
    /** Una riga per giorno (come i totali giornalieri dei passi). */
    val daily = samples.all { Duration.between(it.start, it.end).toHours() in 23..25 }
    val unit get() = if (daily) "giorni" else "valori"
}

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

    /** Il file Ã¨ l'esportazione di Salute di Apple invece che quella di Zepp. */
    private var apple by mutableStateOf(false)
    private var needPassword by mutableStateOf(false)
    private var password by mutableStateOf("")
    /** Copiare anche gli allenamenti che un'altra app ha giÃ  scritto alla stessa ora. */
    private var copyAnyway by mutableStateOf(false)
    private var skippedOther by mutableStateOf(false)
    private var found by mutableStateOf<List<AppleHealth.Found>?>(null)
    /** Dati dai file CSV scelti insieme agli allenamenti. */
    private var csvFiles by mutableStateOf<List<CsvFile>>(emptyList())
    /** File CSV che non si sa a che dati corrispondono (per esempio un riepilogo). */
    private var ignored by mutableStateOf<List<String>>(emptyList())
    private var showZeppHelp by mutableStateOf(false)
    /** Fonte degli allenamenti oppure "csv:<nome file>" â†’ da copiare. */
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

    private val folderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) readFolder(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Le sincronizzazioni delle versioni precedenti non servono piÃ¹.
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
        // Anche i passi, che arrivano dai file CSV
        return (write + read + HcPermissions.write(DataType.STEPS)).toSet()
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

    private fun isCsv(name: String) = name.lowercase().endsWith(".csv")

    /** File che si leggono uno per uno: allenamenti (.fit, .gpx, .tcx, anche .gz) e dati in .csv. */
    private fun usable(name: String) = ActivityFiles.isActivity(name) || isCsv(name)

    private fun reset() {
        found = null
        csvFiles = emptyList()
        ignored = emptyList()
        result = null
        error = null
        needPassword = false
    }

    /** Uno zip (esportazione di Zepp o di Salute) oppure uno o piÃ¹ file di allenamento e CSV. */
    private fun pick(uris: List<Uri>) {
        val names = uris.map { displayName(it) }
        if (names.all(::usable)) readFiles(uris.zip(names))
        else if (uris.size == 1) readFile(uris[0])
        else {
            reset()
            error = "Scegli uno zip da solo, oppure file .fit, .gpx, .tcx e .csv (o tutta la cartella)."
        }
    }

    /** Tutti i file utili di una cartella e delle sue sottocartelle. */
    private fun readFolder(tree: Uri) {
        reset()
        lifecycleScope.launch {
            showBusy("Ricerca dei file nella cartellaâ€¦")
            val files = withContext(Dispatchers.IO) {
                val out = mutableListOf<Pair<Uri, String>>()
                val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
                fun walk(parent: String, depth: Int) {
                    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
                    contentResolver.query(children, columns, null, null, null)?.use { c ->
                        while (c.moveToNext()) {
                            val id = c.getString(0) ?: continue
                            val name = c.getString(1) ?: continue
                            if (c.getString(2) == Document.MIME_TYPE_DIR) {
                                if (depth < 3) walk(id, depth + 1)
                            } else if (usable(name)) out += DocumentsContract.buildDocumentUriUsingTree(tree, id) to name
                        }
                    }
                }
                runCatching { walk(DocumentsContract.getTreeDocumentId(tree), 0) }
                out.sortedBy { it.second.lowercase() }
            }
            showBusy(null)
            if (files.isEmpty()) error = "Nella cartella non ci sono file .fit, .gpx, .tcx o .csv."
            else readFiles(files)
        }
    }

    /**
     * Legge i singoli file: gli allenamenti hanno tutto, percorso GPS e battito compresi; i CSV
     * contengono passi o altri dati, riconosciuti dal nome (passi_â€¦.csv, peso_â€¦.csvâ€¦).
     */
    private fun readFiles(files: List<Pair<Uri, String>>) {
        reset()
        apple = false
        lifecycleScope.launch {
            showBusy("Lettura dei fileâ€¦")
            val list = mutableListOf<AppleHealth.Found>()
            val csv = mutableListOf<CsvFile>()
            val unknown = mutableListOf<String>()
            val bad = mutableListOf<String>()
            for ((i, f) in files.withIndex()) {
                val (uri, name) = f
                progress = (i + 1f) / files.size
                try {
                    if (isCsv(name)) {
                        val type = DataType.fromFileName(name)
                        if (type == null || type == DataType.WORKOUTS) {
                            unknown += name
                            continue
                        }
                        val samples = withContext(Dispatchers.IO) {
                            contentResolver.openInputStream(uri)?.use {
                                Csv.read(type, it.readBytes().toString(Charsets.UTF_8), Instant.EPOCH, Instant.MAX)
                            } ?: throw IllegalStateException("file non disponibile")
                        }
                        if (samples.isEmpty()) bad += "$name (nessuna riga valida: controlla colonne e date)"
                        else csv += CsvFile(name, type, samples.sortedBy { it.start })
                        continue
                    }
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
            show(list.sortedBy { it.workout.start }, emptyList(), csv)
            ignored = unknown
            if (bad.isNotEmpty()) error = "Non riesco a leggere: " + bad.take(5).joinToString("; ") +
                if (bad.size > 5) " e altri ${bad.size - 5}" else ""
            showBusy(null)
        }
    }

    private fun readFile(uri: Uri) {
        reset()
        password = ""
        lifecycleScope.launch {
            showBusy("Lettura del fileâ€¦")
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
            showBusy("Apertura del fileâ€¦")
            try {
                val r = withContext(Dispatchers.IO) { ZeppExport.read(imported, password.trim()) }
                needPassword = false
                show(r.workouts, r.files)
            } catch (e: ZeppExport.WrongPassword) {
                error = "Password sbagliata. Usa quella che Zepp ha mostrato quando hai chiesto l'esportazione (Ã¨ anche nell'email)."
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = "Non riesco ad aprire il file: controlla la password (${e.message ?: e.javaClass.simpleName})."
            }
            showBusy(null)
        }
    }

    private fun show(list: List<AppleHealth.Found>, files: List<String>, csv: List<CsvFile> = emptyList()) {
        chosen.clear()
        list.map { it.source }.distinct().forEach { chosen[it] = true }
        csv.forEach { chosen["csv:${it.name}"] = true }
        found = list
        csvFiles = csv
        copyAnyway = false
        skippedOther = false
        if (list.isEmpty() && csv.isEmpty()) error = if (apple || files.isEmpty()) "Nei file scelti non ci sono allenamenti nÃ© dati." else
            "Nel file non ho trovato allenamenti. File letti:\n" + files.take(12).joinToString("\n") +
                "\nFai uno screenshot di questa pagina: serve per riconoscere il formato."
    }

    private fun copy() {
        val list = found?.filter { chosen[it.source] == true }.orEmpty()
        val csv = csvFiles.filter { chosen["csv:${it.name}"] == true }
        if (list.isEmpty() && csv.isEmpty()) return
        lifecycleScope.launch {
            val g = HcPermissions.granted(this@MainActivity)
            granted = g
            val csvWrite = csv.map { HcPermissions.write(it.type) }.toSet()
            if ((list.isNotEmpty() && sessionWrite !in g) || !g.containsAll(csvWrite)) {
                permissionLauncher.launch(neededPermissions() + csvWrite)
                return@launch
            }
            result = null
            error = null
            skippedOther = false
            try {
                progress = 0f
                val full = if (list.isEmpty()) emptyList() else if (apple) {
                    showBusy("Lettura di battito e percorsi GPSâ€¦")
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
                                // GiÃ  copiato da Sync-Health con meno dati (per esempio dallo zip di Zepp): si sostituisce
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
                // Dati dei CSV: si saltano i periodi che un'altra app ha giÃ  scritto (per esempio i passi
                // contati dal telefono), cosÃ¬ Samsung Health non li somma due volte
                val csvLines = mutableListOf<String>()
                for ((i, f) in csv.withIndex()) {
                    showBusy("Copia di ${f.type.label.lowercase()}: file ${i + 1} di ${csv.size}")
                    progress = (i + 1f) / csv.size
                    var attempt = 0
                    while (true) {
                        try {
                            val fresh = reader.withoutExisting(f.type, f.samples)
                            val n = if (fresh.isEmpty()) 0 else writer.writeSamples(f.type, fresh)
                            val other = f.samples.size - n
                            csvLines += "${f.type.label}: copiati $n ${f.unit} su ${f.samples.size}" +
                                if (other > 0) " (gli altri c'erano giÃ  o non erano validi, per esempio i giorni a zero)." else "."
                            break
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            val msg = e.message.orEmpty().lowercase()
                            if (attempt < 3 && ("rate" in msg || "quota" in msg)) {
                                attempt++
                                showBusy("Health Connect chiede una pausa: riprendo tra un minuto")
                                delay(60_000)
                                continue
                            }
                            csvLines += "${f.type.label}: non copiati (${e.message ?: e.javaClass.simpleName})."
                            break
                        }
                    }
                }
                result = buildString {
                    if (list.isEmpty()) {
                        append(csvLines.joinToString("\n"))
                        return@buildString
                    }
                    if (written > 0 || replaced == 0) append(if (written == 1) "Copiato 1 allenamento in Health Connect." else "Copiati $written allenamenti in Health Connect.")
                    if (replaced > 0) append(
                        (if (written > 0) " " else "") +
                            if (replaced == 1) "1 allenamento c'era giÃ  con meno dati ed Ã¨ stato sostituito con quello completo."
                            else "$replaced allenamenti c'erano giÃ  con meno dati e sono stati sostituiti con quelli completi."
                    )
                    if (skipped > 0) append(
                        (if (skipped == 1) " 1 era giÃ  presente" else " $skipped erano giÃ  presenti") +
                            " (da ${skippedFrom.joinToString(", ")})" +
                            (if (skipped == 1) " ed Ã¨ stato saltato." else " e sono stati saltati.")
                    )
                    if (failed > 0) append(if (failed == 1) " 1 non Ã¨ stato scritto ($lastError)." else " $failed non sono stati scritti ($lastError).")
                    csvLines.forEach { append("\n").append(it) }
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
                Text("Zepp â†’ Samsung Health", fontSize = 24.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Copia in Samsung Health i tuoi allenamenti e i passi, dai file sul telefono. " +
                        "Gratis, senza account.",
                    fontSize = 14.sp, color = Muted,
                )
                HorizontalDivider(color = Line)

                val ready = hcOk && permissionsOk
                Step(
                    "1", "Prepara il telefono", ready,
                    when {
                        hcStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "Serve l'app Health Connect"
                        !hcOk -> "Questo telefono non supporta Health Connect"
                        !permissionsOk -> "Consenti a Sync-Health di scrivere in Health Connect, da cui Samsung Health legge"
                        else -> "Pronto"
                    },
                ) {
                    if (hcStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
                        Button(onClick = ::installHealthConnect) { Text("Installa Health Connect") }
                    } else if (hcOk && !permissionsOk) Button(onClick = { permissionLauncher.launch(neededPermissions()) }) {
                        Text("Consenti")
                    }
                }

                Step(
                    "2", "Collega Samsung Health", samsung,
                    when {
                        samsung -> "Collegato"
                        apps == null -> "Si controlla dopo il passo 1"
                        else -> "In Samsung Health: menu â†’ Impostazioni â†’ Health Connect, poi consenti di leggere tutto"
                    },
                ) {
                    if (!samsung) OutlinedButton(onClick = { openApp(Apps.SAMSUNG_HEALTH) }) { Text("Apri Samsung Health") }
                }

                Step("3", "Scegli i file e copia", result != null && error == null, result ?: "Allenamenti .fit, .gpx o .tcx, passi in .csv, oppure lo zip di Zepp") {
                    val working = busy != null
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { folderLauncher.launch(null) }, enabled = !working && hcOk) {
                            Text("Scegli una cartella")
                        }
                        OutlinedButton(onClick = { fileLauncher.launch(arrayOf("*/*")) }, enabled = !working && hcOk) {
                            Text("Scegli file")
                        }
                    }
                    if (list == null && csvFiles.isEmpty()) Text(
                        "Android non lascia scegliere la cartella Download intera: metti i file in una sua sottocartella.",
                        fontSize = 12.sp, color = Muted,
                    )
                    if (needPassword) {
                        OutlinedTextField(
                            value = password, onValueChange = { password = it }, singleLine = true,
                            label = { Text("Password del file (da Zepp)") }, modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = ::unlock, enabled = !working && password.isNotBlank()) { Text("Apri il file") }
                    }
                    val csv = csvFiles
                    if (!list.isNullOrEmpty() || csv.isNotEmpty()) {
                        if (!list.isNullOrEmpty()) Text(
                            if (list.size == 1) "Trovato 1 allenamento, del ${day(list.first())}:"
                            else "Trovati ${list.size} allenamenti, dal ${day(list.first())} al ${day(list.last())}:",
                            fontSize = 14.sp,
                        )
                        list.orEmpty().groupingBy { it.source }.eachCount().entries.sortedByDescending { it.value }.forEach { (src, n) ->
                            Choice(src, "$src Â· $n " + if (n == 1) "allenamento" else "allenamenti", working)
                        }
                        csv.forEach { f ->
                            val from = f.samples.first().start.atZone(ZoneId.systemDefault()).format(DAY)
                            val to = f.samples.last().start.atZone(ZoneId.systemDefault()).format(DAY)
                            Choice("csv:${f.name}", "${f.type.label} Â· ${f.samples.size} ${f.unit}, dal $from al $to", working)
                        }
                        Button(
                            onClick = ::copy, enabled = !working && permissionsOk && chosen.values.any { it },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Copia in Samsung Health") }
                        if (!permissionsOk) Text("Prima completa il passo 1.", fontSize = 13.sp, color = Bad)
                    }
                    if (ignored.isNotEmpty()) Text(
                        "Non usati, perchÃ© dal nome non si capisce che dati contengono: " + ignored.take(3).joinToString(", ") +
                            ". Per i passi il nome deve iniziare con passi_ o steps_.",
                        fontSize = 12.sp, color = Muted,
                    )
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
                                "Copia anche quelli che un'altra app ha giÃ  alla stessa ora, poi premi di nuovo " +
                                    "Copia (in Samsung Health potresti vederli due volte)",
                                fontSize = 13.sp,
                            )
                        }
                    }
                    if (result != null) {
                        Text(
                            "Apri Samsung Health: prende i dati da Health Connect quando si apre. Se ricopi gli " +
                                "stessi file non vengono doppiati.",
                            fontSize = 13.sp,
                        )
                        OutlinedButton(onClick = { openApp(Apps.SAMSUNG_HEALTH) }) { Text("Apri Samsung Health") }
                    }
                }

                HorizontalDivider(color = Line)
                TextButton(onClick = { showZeppHelp = !showZeppHelp }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (showZeppHelp) "Non hai ancora i file? â–²" else "Non hai ancora i file? â–¼")
                }
                if (showZeppHelp) Text(
                    "Chiedili a Zepp: nell'app Zepp, Profilo â†’ Impostazioni â†’ Account â†’ Esporta dati. Zepp mostra " +
                        "una password (annotala) e manda il link al file .zip per email, a volte dopo ore o giorni: " +
                        "controlla anche lo spam. Scarica lo zip su questo telefono senza estrarlo e sceglilo con " +
                        "Â«Scegli fileÂ».\n\nLo zip di Zepp ha il riepilogo di ogni allenamento (sport, orario, durata, " +
                        "distanza, calorie), senza percorso GPS nÃ© battito; i file .fit, .gpx e .tcx li hanno. Samsung " +
                        "Health decide quali dati prendere da Health Connect e puÃ² cambiare da una versione all'altra.",
                    fontSize = 13.sp, color = Muted,
                )
            }
        }
    }

    /** Una casella per scegliere cosa copiare. */
    @Composable
    private fun Choice(key: String, label: String, working: Boolean) {
        Row(
            Modifier.fillMaxWidth().toggleable(value = chosen[key] == true, enabled = !working, onValueChange = { chosen[key] = it }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = chosen[key] == true, onCheckedChange = null, enabled = !working)
            Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 14.sp)
        }
    }

    @Composable
    private fun Step(n: String, title: String, done: Boolean, status: String, content: @Composable ColumnScope.() -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (done) "âœ“" else n,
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
