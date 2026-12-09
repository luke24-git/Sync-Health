package it.pontesalute

import android.content.Intent
import android.net.Uri
import android.os.Build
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
import androidx.compose.foundation.shape.CircleShape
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

/** Un file CSV letto: passi, battito, peso… ([type] dal nome del file). */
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

    /** Il file è l'esportazione di Salute di Apple invece che quella di Zepp. */
    private var apple by mutableStateOf(false)
    private var needPassword by mutableStateOf(false)
    private var password by mutableStateOf("")
    /** Copiare anche gli allenamenti che un'altra app ha già scritto alla stessa ora. */
    private var copyAnyway by mutableStateOf(false)
    private var skippedOther by mutableStateOf(false)
    private var found by mutableStateOf<List<AppleHealth.Found>?>(null)
    /** Dati dai file CSV scelti insieme agli allenamenti. */
    private var csvFiles by mutableStateOf<List<CsvFile>>(emptyList())
    /** File CSV che non si sa a che dati corrispondono (per esempio un riepilogo). */
    private var ignored by mutableStateOf<List<String>>(emptyList())
    private var showZeppHelp by mutableStateOf(false)
    /** Fonte degli allenamenti oppure "csv:<nome file>" → da copiare. */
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

    /**
     * Vero se Samsung Health chiede il permesso di leggere i passi da Health Connect.
     * La versione 7.1.4 non lo chiede: i passi copiati restano in Health Connect ma Samsung Health non li mostra.
     */
    private fun samsungReadsSteps(): Boolean = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(Apps.SAMSUNG_HEALTH, android.content.pm.PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().contains("android.permission.health.READ_STEPS")
    } catch (e: Exception) {
        false
    }

    private fun openApp(pkg: String) {
        try {
            startActivity(packageManager.getLaunchIntentForPackage(pkg) ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
        } catch (e: Exception) {
            Toast.makeText(this, "App non trovata", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Apre Health Connect proprio sulla pagina dei permessi di Samsung Health, dove si attiva
     * "Consenti tutto". Se il telefono non la offre, apre le impostazioni di Health Connect.
     */
    private fun openSamsungPermissions() {
        val pkg = Apps.SAMSUNG_HEALTH
        val tries = buildList {
            if (Build.VERSION.SDK_INT >= 34) add(Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS").putExtra(Intent.EXTRA_PACKAGE_NAME, pkg))
            add(Intent("androidx.health.ACTION_MANAGE_HEALTH_PERMISSIONS").setPackage("com.google.android.apps.healthdata").putExtra(Intent.EXTRA_PACKAGE_NAME, pkg))
            add(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
        }
        for (i in tries) {
            if (runCatching { startActivity(i) }.isSuccess) return
        }
        openApp(pkg)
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

    /** Uno zip (esportazione di Zepp o di Salute) oppure uno o più file di allenamento e CSV. */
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
            showBusy("Ricerca dei file nella cartella…")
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
     * contengono passi o altri dati, riconosciuti dal nome (passi_….csv, peso_….csv…).
     */
    private fun readFiles(files: List<Pair<Uri, String>>) {
        reset()
        apple = false
        lifecycleScope.launch {
            showBusy("Lettura dei file…")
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

    private fun show(list: List<AppleHealth.Found>, files: List<String>, csv: List<CsvFile> = emptyList()) {
        chosen.clear()
        list.map { it.source }.distinct().forEach { chosen[it] = true }
        csv.forEach { chosen["csv:${it.name}"] = true }
        found = list
        csvFiles = csv
        copyAnyway = false
        skippedOther = false
        if (list.isEmpty() && csv.isEmpty()) error = if (apple || files.isEmpty()) "Nei file scelti non ci sono allenamenti né dati." else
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
                // Dati dei CSV: si saltano i periodi che un'altra app ha già scritto (per esempio i passi
                // contati dal telefono), così Samsung Health non li somma due volte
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
                                if (other > 0) " (gli altri c'erano già o non erano validi, per esempio i giorni a zero)." else "."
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
                            if (replaced == 1) "1 allenamento c'era già con meno dati ed è stato sostituito con quello completo."
                            else "$replaced allenamenti c'erano già con meno dati e sono stati sostituiti con quelli completi."
                    )
                    if (skipped > 0) append(
                        (if (skipped == 1) " 1 era già presente" else " $skipped erano già presenti") +
                            " (da ${skippedFrom.joinToString(", ")})" +
                            (if (skipped == 1) " ed è stato saltato." else " e sono stati saltati.")
                    )
                    if (failed > 0) append(if (failed == 1) " 1 non è stato scritto ($lastError)." else " $failed non sono stati scritti ($lastError).")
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
                Text("Sync-Health", fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                Text("Porta i tuoi allenamenti in Samsung Health.", fontSize = 15.sp, color = Muted)
                Spacer(Modifier.height(4.dp))

                // 1. Sync-Health può scrivere in Health Connect
                val ready = hcOk && permissionsOk
                Step("1", "Consenti l'accesso", ready, if (ready) null else when {
                    hcStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
                        "Serve l'app Health Connect di Google: è lì che Samsung Health prende i dati."
                    !hcOk -> "Questo telefono non supporta Health Connect."
                    else -> "Permetti a Sync-Health di salvare i dati in Health Connect."
                }) {
                    if (hcStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
                        Button(onClick = ::installHealthConnect) { Text("Installa Health Connect") }
                    } else if (hcOk && !permissionsOk) Button(onClick = { permissionLauncher.launch(neededPermissions()) }) {
                        Text("Consenti")
                    }
                }

                // 2. Samsung Health legge da Health Connect
                Step("2", "Collega Samsung Health", samsung, if (samsung) null else
                    "Premi il pulsante: si apre Health Connect sulla pagina di Samsung Health (in alto c'è il suo " +
                        "logo, non quello di Sync-Health). Attiva «Consenti tutto»: tra i dati che può leggere " +
                        "deve essere acceso almeno Esercizio fisico.") {
                    if (!samsung) Button(onClick = ::openSamsungPermissions, enabled = hcOk) { Text("Apri l'impostazione") }
                }

                // 3. File da copiare
                Step("3", "Copia i file", result != null && error == null,
                    if (list == null && csvFiles.isEmpty()) "Allenamenti .fit .gpx .tcx, passi .csv o lo zip di Zepp." else null) {
                    val working = busy != null
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { folderLauncher.launch(null) }, enabled = !working && hcOk) { Text("Cartella") }
                        OutlinedButton(onClick = { fileLauncher.launch(arrayOf("*/*")) }, enabled = !working && hcOk) { Text("File") }
                    }
                    if (list == null && csvFiles.isEmpty()) Text(
                        "La cartella Download intera non si può scegliere: usa una sua sottocartella.",
                        fontSize = 12.sp, color = Muted,
                    )
                    result?.let { Text(it, fontSize = 14.sp, color = if (error == null) Ok else Muted) }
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
                            Choice(src, "$src · $n " + if (n == 1) "allenamento" else "allenamenti", working)
                        }
                        csv.forEach { f ->
                            val from = f.samples.first().start.atZone(ZoneId.systemDefault()).format(DAY)
                            val to = f.samples.last().start.atZone(ZoneId.systemDefault()).format(DAY)
                            Choice("csv:${f.name}", "${f.type.label} · ${f.samples.size} ${f.unit}, dal $from al $to", working)
                        }
                        Button(
                            onClick = ::copy, enabled = !working && permissionsOk && chosen.values.any { it },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Copia in Samsung Health") }
                        if (!permissionsOk) Text("Prima completa il passo 1.", fontSize = 13.sp, color = Bad)
                    }
                    if (ignored.isNotEmpty()) Text(
                        "Non usati, perché dal nome non si capisce che dati contengono: " + ignored.take(3).joinToString(", ") +
                            ". Per i passi il nome deve iniziare con passi_ o steps_.",
                        fontSize = 12.sp, color = Muted,
                    )
                    busy?.let {
                        Text(it, fontSize = 13.sp)
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    error?.let { Text(it, fontSize = 13.sp, color = Bad) }
                    if (result != null) {
                        Text(
                            "I dati sono in Health Connect: Samsung Health li prende quando lo apri, a volte dopo " +
                                "qualche ora. Ricopiare gli stessi file non crea doppioni.",
                            fontSize = 13.sp, color = Muted,
                        )
                        if (csv.any { it.type == DataType.STEPS } && !samsungReadsSteps()) Text(
                            "I passi sono in Health Connect, ma questa versione di Samsung Health non legge i passi " +
                                "delle altre app: lì vedrai solo quelli contati dal telefono o da un orologio Galaxy. " +
                                "Li possono leggere le altre app collegate a Health Connect.",
                            fontSize = 13.sp, color = Bad,
                        )
                        OutlinedButton(onClick = { openApp(Apps.SAMSUNG_HEALTH) }) { Text("Apri Samsung Health") }
                    }
                }

                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { showZeppHelp = !showZeppHelp }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (showZeppHelp) "Nascondi" else "Non hai ancora i file?")
                }
                if (showZeppHelp) Text(
                    "Nell'app Zepp: Profilo, Impostazioni, Account, Esporta dati. Annota la password che ti mostra: " +
                        "Zepp ti manda per email il link a un file .zip (anche dopo ore, guarda nello spam). " +
                        "Scaricalo su questo telefono, senza estrarlo, e sceglilo con «File».\n\n" +
                        "Lo zip ha solo il riepilogo degli allenamenti; i file .fit, .gpx e .tcx hanno anche percorso GPS e battito.",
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
    private fun Step(n: String, title: String, done: Boolean, hint: String?, content: @Composable ColumnScope.() -> Unit) {
        Surface(shape = MaterialTheme.shapes.large, color = Color(0xFFF5F6F8), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Cerchio con il numero, verde con la spunta quando il passo è fatto
                    Surface(
                        shape = CircleShape, color = if (done) Ok else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(if (done) "✓" else n, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                    Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                }
                hint?.let { Text(it, fontSize = 14.sp, color = Muted) }
                content()
            }
        }
    }
}
