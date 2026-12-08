package it.pontesalute

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Stato di una sincronizzazione mostrato a schermo. */
private data class JobUi(
    val job: SyncJob,
    val done: Map<AppRef, Int>,
    val skipped: Int,
    val remaining: Int,
    val nextRunAt: Long,
)

/** Istantanea dello stato salvato, ricalcolata a ogni aggiornamento dello schermo. */
private data class Ui(
    val connected: Boolean,
    val athlete: String?,
    val canUpload: Boolean,
    val jobs: List<JobUi>,
    val log: List<String>,
)

/** Una sorgente che si può scegliere. */
private data class SourceOption(val ref: AppRef, val name: String, val note: String)

class MainActivity : ComponentActivity() {

    private lateinit var prefs: Prefs
    private var tick by mutableIntStateOf(0)
    private var testingJob by mutableStateOf<String?>(null)
    private var connecting by mutableStateOf(false)
    private var hcStatus by mutableIntStateOf(HealthConnectClient.SDK_UNAVAILABLE)
    private var granted by mutableStateOf<Set<String>>(emptySet())
    /** App che hanno scritto dati in Health Connect, con i loro tipi di dati (null = non ancora cercate). */
    private var hcApps by mutableStateOf<Map<String, Set<DataType>>?>(null)
    private var folderCallback: ((Uri) -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
            granted = it
            refreshApps()
            tick++
        }

    private val folderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            folderCallback?.invoke(uri)
        }
        folderCallback = null
    }

    /** Chiavi in compilazione per servizio ("STRAVA", "OURA", …): id e secret. */
    private val draftId = mutableStateMapOf<String, String>()
    private val draftSecret = mutableStateMapOf<String, String>()
    /** Servizio di cui si è aperta la pagina sviluppatore: al ritorno si guardano gli appunti. */
    private var waitingKeys: String? = null
    private var lastClip: String? = null

    /** Apre un indirizzo nel browser predefinito del telefono (non in un'altra app che lo rivendica). */
    private fun openInBrowser(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        browserPackage()?.let { intent.setPackage(it) }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (e2: Exception) {
                Toast.makeText(this, "Nessun browser trovato", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Il browser predefinito: chi apre un indirizzo qualsiasi (che nessuna app rivendica). Se non è
     * stato scelto, il primo browser installato. Così le pagine dei servizi non finiscono nelle loro app.
     */
    private fun browserPackage(): String? {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE)
        @Suppress("DEPRECATION")
        val def = packageManager.resolveActivity(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
        if (def != null && def != "android") return def
        @Suppress("DEPRECATION")
        return packageManager.queryIntentActivities(probe, 0).firstOrNull()?.activityInfo?.packageName
    }

    /** Apre la pagina sviluppatore nel browser: Client ID e Secret copiati lì vengono incollati al ritorno. */
    private fun openDevPage(service: String, url: String) {
        waitingKeys = service
        lastClip = clipText()
        openInBrowser(Uri.parse(url))
    }

    private fun clipText(): String? = try {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
            ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
    } catch (e: Exception) {
        null
    }

    /** Al ritorno dal browser: se negli appunti c'è una chiave appena copiata, va nel primo campo vuoto. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val service = waitingKeys ?: return
        if (!hasFocus) return
        val clip = clipText() ?: return
        if (clip == lastClip) return
        lastClip = clip
        if (!Keys.looksLikeKey(clip)) return
        if (service == "INTERVALS") {
            draftId[service] = clip
            waitingKeys = null
            Toast.makeText(this, "Chiave API incollata dagli appunti", Toast.LENGTH_SHORT).show()
            return
        }
        val id = draftId[service].orEmpty()
        val secret = draftSecret[service].orEmpty()
        val what = when {
            clip == id || clip == secret -> return
            id.isBlank() -> { draftId[service] = clip; "Client ID" }
            secret.isBlank() -> { draftSecret[service] = clip; "Client Secret" }
            else -> return
        }
        Toast.makeText(this, "$what incollato dagli appunti", Toast.LENGTH_SHORT).show()
        if (draftId[service].orEmpty().isNotBlank() && draftSecret[service].orEmpty().isNotBlank()) waitingKeys = null
    }

    private fun pickFolder(onPicked: (Uri) -> Unit) {
        folderCallback = onPicked
        folderLauncher.launch(null)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        handleOAuthRedirect(intent)
        setContent { MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF1E6FD9),
                    background = Color.White,
                    surface = Color.White,
                    surfaceContainerHigh = Color.White,
                    surfaceContainerHighest = Color(0xFFF3F4F6),
                ),
            ) { Screen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOAuthRedirect(intent)
    }

    override fun onResume() {
        super.onResume()
        hcStatus = HcPermissions.sdkStatus(this)
        refreshApps()
    }

    /** Aggiorna i permessi e cerca le app che hanno scritto dati in Health Connect. */
    private fun refreshApps() {
        if (hcStatus != HealthConnectClient.SDK_AVAILABLE) return
        lifecycleScope.launch {
            val g = HcPermissions.granted(this@MainActivity)
            granted = g
            if (DataType.entries.none { HcPermissions.read(it) in g }) {
                hcApps = null
                return@launch
            }
            val found = try {
                HealthConnectReader(this@MainActivity, g).appsWithData()
            } catch (e: Exception) {
                emptyMap()
            }
            for (pkg in found.keys) appLabel(pkg)?.let { Apps.learned[pkg] = it }
            hcApps = found
        }
    }

    private fun appLabel(pkg: String): String? = try {
        @Suppress("DEPRECATION")
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        null
    }

    /** Ritorno dall'autorizzazione Strava: pontesalute://localhost?code=...&scope=... */
    private fun handleOAuthRedirect(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "pontesalute") return
        setIntent(Intent(this, MainActivity::class.java))
        if (uri.host == "oauth") return handleCloudRedirect(uri)
        val code = uri.getQueryParameter("code")
        if (code == null) {
            prefs.appendLog("Collegamento Strava annullato" + (uri.getQueryParameter("error")?.let { " ($it)" } ?: ""))
            tick++
            return
        }
        val scope = uri.getQueryParameter("scope").orEmpty()
        if ("activity:read_all" !in scope) prefs.appendLog(
            "Strava: senza l'accesso alle attività private quelle non verranno lette. Per includerle ricollega lasciando la casella spuntata."
        )
        if ("activity:write" !in scope) prefs.appendLog(
            "Strava: senza il permesso di caricare attività non potrai usare Strava come destinazione."
        )
        lifecycleScope.launch {
            connecting = true
            try {
                StravaApi(prefs).exchangeCode(code, scope)
                prefs.appendLog("Strava collegato: ${prefs.athleteName.orEmpty()}")
            } catch (e: Exception) {
                prefs.appendLog("Errore collegamento Strava: ${e.message}")
            }
            connecting = false
            tick++
        }
    }

    /** Ritorno da Oura, Polar o Withings attraverso la pagina di passaggio: pontesalute://oauth?code=...&state=... */
    private fun handleCloudRedirect(uri: Uri) {
        val state = uri.getQueryParameter("state")
        val cloud = Cloud.entries.firstOrNull { state?.startsWith(it.name.lowercase() + "-") == true }
        val auth = cloud?.let { CloudAuth(prefs, it) }
        if (auth == null || !auth.expects(state)) {
            prefs.appendLog("Ritorno da un collegamento non avviato da questa app: ignorato")
            tick++
            return
        }
        val code = uri.getQueryParameter("code")
        if (code == null) {
            prefs.appendLog("Collegamento ${cloud.label} annullato" + (uri.getQueryParameter("error")?.let { " ($it)" } ?: ""))
            tick++
            return
        }
        lifecycleScope.launch {
            connecting = true
            try {
                auth.exchangeCode(code)
                prefs.appendLog("${cloud.label} collegato")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                prefs.appendLog("Errore collegamento ${cloud.label}: ${e.message}")
            }
            connecting = false
            tick++
        }
    }

    private fun runTest(job: SyncJob) = lifecycleScope.launch {
        testingJob = job.id
        prefs.appendLog("[${job.title}] Prova: 3 elementi (il più vecchio, il più recente e uno a metà)…")
        val r = JobRunner.run(this@MainActivity, job, maxSynced = 3, maxChecks = 15, spread = true)
        if (r.error == null && r.waitSec == 0L) prefs.appendLog(
            "[${job.title}] " + if (r.synced == 0) "Prova: niente sincronizzato. Guarda le righe \"Saltato\" qui sotto."
            else "Prova finita: ${r.synced} sincronizzati. Controlla che ci siano nell'app di destinazione (può servire qualche minuto)."
        )
        testingJob = null
        tick++
    }

    private fun snapshot() = Ui(
        connected = prefs.isConnected,
        athlete = prefs.athleteName,
        canUpload = prefs.canUploadToStrava,
        jobs = prefs.jobs.map { job ->
            JobUi(
                job = job,
                done = job.destinations.associateWith { prefs.done(job.id, it).size },
                skipped = prefs.skipped(job.id).size,
                remaining = prefs.remaining(job.id),
                nextRunAt = prefs.nextRunAt(job.id),
            )
        },
        log = prefs.log,
    )

    /** Sorgenti tra cui scegliere, in ordine alfabetico: le app di Health Connect, Strava e i file. */
    private fun sourceOptions(): List<SourceOption> {
        val found = hcApps.orEmpty()
        val hc = (found.keys + Apps.SAMSUNG_HEALTH + Apps.ZEPP + Apps.VIA_HEALTH_CONNECT.keys).map { pkg ->
            val types = found[pkg]
            val free = Apps.VIA_HEALTH_CONNECT[pkg]?.let { " · senza chiavi né abbonamenti" } ?: ""
            val note = when {
                types != null -> "tramite Health Connect$free · " + types.sortedBy { it.ordinal }.joinToString(", ") { it.label.lowercase() }
                Apps.VIA_HEALTH_CONNECT[pkg] != null ->
                    "tramite Health Connect$free · ${Apps.VIA_HEALTH_CONNECT[pkg]}. Collegala a Health Connect dalle sue impostazioni"
                hcApps == null -> "tramite Health Connect"
                else -> "tramite Health Connect · nessun dato trovato: collegala a Health Connect dalle sue impostazioni"
            }
            SourceOption(AppRef(Kind.HEALTH_CONNECT, pkg), Apps.name(pkg), note)
        }
        val others = listOf(
            SourceOption(
                AppRef.STRAVA, "Strava (account)",
                "allenamenti dal tuo account, anche quelli vecchi; servono le chiavi API, che Strava dà solo con l'abbonamento",
            ),
            SourceOption(AppRef.INTERVALS, "Intervals.icu", "allenamenti e valori giornalieri (peso, HRV, battito a riposo…)"),
            SourceOption(AppRef(Kind.OURA), "Oura", "dall'account Oura: sonno, battito, HRV, passi, allenamenti…"),
            SourceOption(AppRef(Kind.POLAR), "Polar Flow", "allenamenti degli ultimi 30 giorni, dall'account Polar"),
            SourceOption(AppRef(Kind.WITHINGS), "Withings", "dall'account Withings: peso, composizione corporea, pressione…"),
            SourceOption(AppRef.FILES, "File", "GPX, TCX, FIT (anche .gz) e CSV da una cartella del telefono"),
        )
        return (hc + others).sortedBy { it.name.lowercase() }
    }

    @Composable
    private fun Screen() {
        LaunchedEffect(Unit) {
            while (true) {
                delay(2_000)
                tick++
            }
        }
        val ui = remember(tick) { snapshot() }
        val workFlow = remember { WorkManager.getInstance(applicationContext).getWorkInfosByTagFlow(JobWorker.TAG) }
        val work by workFlow.collectAsState(initial = emptyList())
        var editing by remember { mutableStateOf<SyncJob?>(null) }
        var deleting by remember { mutableStateOf<SyncJob?>(null) }

        var page by remember { mutableStateOf("home") }
        var menu by remember { mutableStateOf(false) }
        BackHandler(enabled = page != "home") { page = if (page in SERVICES) "apps" else "home" }

        val title = when (page) {
            "home" -> "Sync-Health"
            "apps" -> "App collegate"
            "log" -> "Registro"
            else -> serviceLabel(page)
        }
        Scaffold(
            containerColor = Color.White,
            topBar = {
                TopBar(
                    title = title,
                    onBack = if (page == "home") null else ({ page = if (page in SERVICES) "apps" else "home" }),
                    actions = {
                        if (page == "home") Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("App collegate") }, onClick = { menu = false; page = "apps" })
                                DropdownMenuItem(text = { Text("Registro") }, onClick = { menu = false; page = "log" })
                            }
                        }
                    },
                )
            },
            floatingActionButton = {
                if (page == "home") FloatingActionButton(
                    onClick = { editing = SyncJob(untilDay = LocalDate.now().toEpochDay()) },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White,
                ) { Icon(Icons.Default.Add, "Nuova sincronizzazione") }
            },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
                when (page) {
                    "home" -> {
                        if (ui.jobs.isEmpty()) Column(
                            Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 96.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Nessuna sincronizzazione", fontSize = 18.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Tocca + per scegliere da quale app leggere i dati e in quali scriverli.",
                                fontSize = 14.sp, color = Muted,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                        ui.jobs.forEach { j ->
                            val mine = work.filter { JobWorker.tagFor(j.job.id) in it.tags }
                            val running = mine.any { it.state == WorkInfo.State.RUNNING }
                            val scheduled = !running && mine.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
                            JobCard(j, running, scheduled, onEdit = { editing = j.job }, onDelete = { deleting = j.job })
                            HorizontalDivider(color = Line)
                        }
                        Spacer(Modifier.height(96.dp))
                    }
                    "apps" -> SERVICES.forEach { s ->
                        ListRow(serviceLabel(s), serviceStatus(s, ui), onClick = { page = s })
                        HorizontalDivider(color = Line)
                    }
                    "log" -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (ui.log.isEmpty()) Text("Ancora niente.", fontSize = 14.sp, color = Muted)
                        ui.log.forEach { Text(it, fontSize = 13.sp) }
                    }
                    "HEALTH_CONNECT" -> HealthConnectSection()
                    "STRAVA" -> StravaSection(ui)
                    "INTERVALS" -> IntervalsSection()
                    else -> CloudSection(Cloud.valueOf(page))
                }
            }
        }

        editing?.let { job ->
            JobEditor(
                initial = job,
                isNew = ui.jobs.none { it.job.id == job.id },
                onDismiss = { editing = null },
                onSave = { edited ->
                    val saved = edited.copy(types = edited.types.filter { it in Apps.types(edited.source!!) }.toSet())
                    val old = ui.jobs.firstOrNull { it.job.id == saved.id }?.job
                    // Se cambiano sorgente, dati o periodo, gli elementi saltati o vuoti vanno riesaminati
                    if (old != null && old.copy(destinations = saved.destinations) != saved) {
                        prefs.setSkipped(saved.id, emptySet())
                        prefs.setEmpty(saved.id, emptySet())
                    }
                    prefs.saveJob(saved)
                    prefs.setRemaining(saved.id, -1)
                    AutoSyncWorker.update(this@MainActivity)
                    editing = null
                    tick++
                },
            )
        }
        deleting?.let { job ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text("Eliminare la sincronizzazione?") },
                text = { Text("${job.title}\n\nI dati già sincronizzati restano dove sono.") },
                confirmButton = {
                    TextButton(onClick = {
                        JobWorker.stop(this@MainActivity, job.id)
                        prefs.deleteJob(job.id)
                        AutoSyncWorker.update(this@MainActivity)
                        deleting = null
                        tick++
                    }) { Text("Elimina") }
                },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Annulla") } },
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun TopBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit) {
        Column {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.Medium) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White),
            )
            HorizontalDivider(color = Line)
        }
    }

    private val SERVICES = listOf("HEALTH_CONNECT", "STRAVA", "INTERVALS") + Cloud.entries.map { it.name }

    private fun serviceLabel(s: String) = when (s) {
        "HEALTH_CONNECT" -> "Health Connect"
        "STRAVA" -> "Strava"
        "INTERVALS" -> "Intervals.icu"
        else -> Cloud.valueOf(s).label
    }

    private fun serviceStatus(s: String, ui: Ui): String = when (s) {
        "HEALTH_CONNECT" -> when (hcStatus) {
            HealthConnectClient.SDK_AVAILABLE -> {
                val all = HcPermissions.all(this)
                val ok = all.count { it in granted }
                if (ok == all.size) "Collegato" else "Permessi: $ok di ${all.size}"
            }
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "Da installare"
            else -> "Non disponibile su questo telefono"
        }
        "STRAVA" -> when {
            ui.connected -> "Collegato" + (ui.athlete?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            hcApps?.containsKey(Apps.STRAVA_APP) == true -> "Collegato tramite Health Connect"
            else -> "Non collegato"
        }
        "INTERVALS" -> if (prefs.intervalsKey != null) "Collegato" else "Non collegato"
        else -> {
            val app = mapOf("OURA" to Apps.OURA_APP, "POLAR" to Apps.POLAR_APP, "WITHINGS" to Apps.WITHINGS_APP)[s]
            when {
                CloudAuth(prefs, Cloud.valueOf(s)).connected -> "Collegato"
                hcApps?.containsKey(app) == true -> "Collegato tramite Health Connect"
                else -> "Non collegato"
            }
        }
    }

    @Composable
    private fun ListRow(title: String, subtitle: String?, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp)
                subtitle?.let {
                    Text(it, fontSize = 13.sp, color = if (it.startsWith("Collegato")) MaterialTheme.colorScheme.primary else Muted)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted)
        }
    }

    @Composable
    private fun HealthConnectSection() {
        Section("Health Connect") {
            when (hcStatus) {
                HealthConnectClient.SDK_AVAILABLE -> {
                    val all = HcPermissions.all(this@MainActivity)
                    val missing = all - granted
                    Text(
                        "Health Connect è il canale di Android tra le app di salute: Samsung Health, Zepp, Fitbit e " +
                            "molte altre ci scrivono e ci leggono. Questa app lo usa per leggere i dati delle altre app " +
                            "e per scrivere quelli che arrivano da Strava o dai file.",
                        fontSize = 13.sp,
                    )
                    Text(if (missing.isEmpty()) "Permessi: tutti concessi ✓" else "Permessi: ${all.size - missing.size} concessi su ${all.size}")
                    if (missing.isNotEmpty()) Button(onClick = { permissionLauncher.launch(all) }) { Text("Concedi permessi") }

                    Text("App che scrivono in Health Connect", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    val apps = hcApps
                    when {
                        apps == null -> Text("Concedi i permessi di lettura per vederle.", fontSize = 13.sp)
                        apps.isEmpty() -> Text("Nessuna app ha ancora scritto dati.", fontSize = 13.sp)
                        else -> apps.entries.sortedBy { Apps.name(it.key).lowercase() }.forEach { (pkg, types) ->
                            Text(
                                "• ${Apps.name(pkg)}: " + types.sortedBy { it.ordinal }.joinToString(", ") { it.label.lowercase() },
                                fontSize = 13.sp,
                            )
                        }
                    }
                    Text(
                        "Un'app manca? Collegala a Health Connect dalle sue impostazioni (in Samsung Health: " +
                            "Impostazioni → Health Connect; in Zepp: Profilo → Collega account di terze parti → " +
                            "Health Connect), poi torna qui.",
                        fontSize = 13.sp,
                    )
                    OutlinedButton(onClick = {
                        runCatching { startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
                    }) { Text("Apri Health Connect") }
                }
                HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> {
                    Text("Su questo telefono va installato o aggiornato Health Connect.")
                    Button(onClick = {
                        startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding"),
                            )
                        )
                    }) { Text("Apri Play Store") }
                }
                else -> Text("Questo telefono non supporta Health Connect: funzionano solo Strava e i file.")
            }
        }
    }

    @Composable
    private fun StravaSection(ui: Ui) {
        Section("Strava") {
            when {
                connecting -> Text("Collegamento in corso…")
                ui.connected -> {
                    Text("Collegato come ${ui.athlete?.takeIf { it.isNotBlank() } ?: "atleta Strava"}")
                    if (!ui.canUpload) Text(
                        "Puoi leggere da Strava ma non caricarci attività. Per usarlo come destinazione scollega e ricollega.",
                        fontSize = 13.sp,
                    )
                    OutlinedButton(onClick = { prefs.disconnect(); tick++ }) { Text("Scollega") }
                }
                BuiltInKeys.has("STRAVA") -> {
                    Text("Accedi con il tuo account Strava, nel browser del telefono.", fontSize = 13.sp)
                    Button(onClick = { openInBrowser(StravaApi(prefs).authorizeUri()) }) { Text("Accedi con Strava") }
                }
                else -> {
                    FreeWay(Apps.STRAVA_APP, "Strava")
                    var keys by remember { mutableStateOf(prefs.clientId.isNotBlank()) }
                    HorizontalDivider(color = Line)
                    TextButton(onClick = { keys = !keys }) {
                        Text(if (keys) "Nascondi l'accesso con le chiavi API" else "Accesso con le chiavi API (serve l'abbonamento Strava)")
                    }
                    if (keys) Text(
                        "Con le chiavi API Sync-Health legge dal tuo account anche gli allenamenti vecchi e può caricarne " +
                            "di nuovi su Strava. Dal 2026 Strava dà le chiavi solo agli abbonati. Accedi a Strava nel " +
                            "browser e apri la tua app API (Authorization Callback Domain: localhost). Copia Client ID " +
                            "e poi Client Secret: tornando qui, l'app li incolla da sola.",
                        fontSize = 13.sp,
                    )
                    if (keys) KeysForm("STRAVA", "Strava", "https://www.strava.com/settings/api", prefs.clientId, prefs.clientSecret) { id, secret ->
                        prefs.clientId = id
                        prefs.clientSecret = secret
                        openInBrowser(StravaApi(prefs).authorizeUri())
                    }
                }
            }
        }
    }

    @Composable
    private fun IntervalsSection() {
        Section("Intervals.icu") {
            val scope = rememberCoroutineScope()
            val key = draftId["INTERVALS"].orEmpty()
            var status by remember { mutableStateOf<String?>(null) }
            val saved = prefs.intervalsKey
            if (saved != null) {
                Text("Collegato come ${prefs.intervalsName ?: "atleta"}")
                OutlinedButton(onClick = { prefs.intervalsKey = null; prefs.intervalsName = null; tick++ }) { Text("Scollega") }
            } else {
                Text(
                    "Serve solo se usi Intervals.icu come sorgente o destinazione. Nel browser del telefono " +
                        "accedi a intervals.icu, apri Settings → Developer Settings, genera una chiave API e " +
                        "copiala: tornando qui, l'app la incolla da sola.",
                    fontSize = 13.sp,
                )
                Button(onClick = { openDevPage("INTERVALS", "https://intervals.icu/settings") }) {
                    Text("Apri la pagina di Intervals.icu nel browser")
                }
                OutlinedTextField(
                    key, { draftId["INTERVALS"] = it.trim(); status = null }, label = { Text("Chiave API") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                )
                status?.let { Text(it, fontSize = 13.sp) }
                Button(enabled = key.isNotBlank(), onClick = {
                    status = "Controllo la chiave…"
                    scope.launch {
                        status = try {
                            val name = IntervalsApi(key.trim()).check()
                            prefs.intervalsKey = key.trim()
                            prefs.intervalsName = name
                            prefs.appendLog("Intervals.icu collegato: $name")
                            tick++
                            null
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            "Non riuscito: ${e.message}"
                        }
                    }
                }) { Text("Collega Intervals.icu") }
            }
        }
    }

    @Composable
    private fun CloudSection(cloud: Cloud) {
        val auth = remember(tick) { CloudAuth(prefs, cloud) }
        Section(cloud.label) {
            if (auth.connected) {
                Text("Collegato ✓")
                OutlinedButton(onClick = { auth.disconnect(); tick++ }) { Text("Scollega") }
            } else if (BuiltInKeys.has(cloud.name)) {
                Text("Accedi con il tuo account ${cloud.label}, nel browser del telefono.", fontSize = 13.sp)
                Button(enabled = !connecting, onClick = { openInBrowser(auth.authorizeUri()) }) { Text("Accedi con ${cloud.label}") }
            } else {
                FreeWay(
                    when (cloud) {
                        Cloud.OURA -> Apps.OURA_APP
                        Cloud.POLAR -> Apps.POLAR_APP
                        Cloud.WITHINGS -> Apps.WITHINGS_APP
                    },
                    cloud.label,
                )
                var keys by remember { mutableStateOf(auth.clientId.isNotBlank()) }
                HorizontalDivider(color = Line)
                TextButton(onClick = { keys = !keys }) {
                    Text(if (keys) "Nascondi l'accesso con le chiavi" else "Accesso diretto all'account (con le chiavi sviluppatore)")
                }
                if (keys) CloudKeys(cloud, auth)
            }
        }
    }

    /**
     * La strada senza chiavi: l'app del servizio scrive in Health Connect e Sync-Health legge da lì.
     * Mostra se l'app è già collegata (ci sono suoi dati) e come collegarla.
     */
    @Composable
    private fun FreeWay(pkg: String, label: String) {
        val types = hcApps?.get(pkg)
        Text("Senza chiavi e senza abbonamenti", fontWeight = FontWeight.Medium, fontSize = 16.sp)
        if (types != null) {
            Text(
                "L'app ${Apps.name(pkg)} scrive già in Health Connect: " +
                    types.sortedBy { it.ordinal }.joinToString(", ") { it.label.lowercase() } +
                    ". Crea una sincronizzazione con «${Apps.name(pkg)}» come sorgente.",
                fontSize = 14.sp, color = MaterialTheme.colorScheme.primary,
            )
        } else {
            Text(
                "Installa l'app $label e collegala a Health Connect dalle sue impostazioni: scrive lì " +
                    "${Apps.VIA_HEALTH_CONNECT[pkg]}. Poi crea una sincronizzazione con «${Apps.name(pkg)}» come " +
                    "sorgente: Sync-Health legge da Health Connect, senza chiavi.",
                fontSize = 14.sp,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) OutlinedButton(onClick = { startActivity(launch) }) { Text("Apri l'app $label") }
            else OutlinedButton(onClick = {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))) }
            }) { Text("Installa $label") }
            OutlinedButton(onClick = {
                runCatching { startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
            }) { Text("Health Connect") }
        }
    }

    @Composable
    private fun CloudKeys(cloud: Cloud, auth: CloudAuth) {
        run {
            run {
                val clipboard = LocalClipboardManager.current
                Text(
                    "Serve solo se usi ${cloud.label} come sorgente. Tutto avviene nel browser del telefono: " +
                        "accedi a ${cloud.label} e apri la tua app sviluppatore (se non ce l'hai, creala gratis). " +
                        "Come indirizzo di ritorno (redirect / callback URI) scrivi:",
                    fontSize = 13.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Cloud.REDIRECT_URI, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { clipboard.setText(AnnotatedString(Cloud.REDIRECT_URI)) }) { Text("Copia") }
                }
                Text("Poi copia Client ID e Client Secret: tornando qui, l'app li incolla da sola.", fontSize = 13.sp)
                KeysForm(cloud.name, cloud.label, "https://" + cloud.devSite, auth.clientId, auth.clientSecret) { id, secret ->
                    auth.clientId = id
                    auth.clientSecret = secret
                    openInBrowser(auth.authorizeUri())
                }
            }
        }
    }

    /**
     * Chiavi di un servizio: apre la pagina sviluppatore nel browser, riceve dagli appunti Client ID e
     * Secret copiati lì (vedi onWindowFocusChanged), poi apre l'autorizzazione, sempre nel browser.
     */
    @Composable
    private fun KeysForm(
        service: String, label: String, devUrl: String, savedId: String, savedSecret: String,
        onConnect: (String, String) -> Unit,
    ) {
        LaunchedEffect(service) {
            if (draftId[service] == null) draftId[service] = savedId
            if (draftSecret[service] == null) draftSecret[service] = savedSecret
        }
        val id = draftId[service].orEmpty()
        val secret = draftSecret[service].orEmpty()
        Button(onClick = { openDevPage(service, devUrl) }) { Text("Apri la pagina di $label nel browser") }
        OutlinedTextField(
            id, { draftId[service] = it.trim() }, label = { Text("Client ID") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            secret, { draftSecret[service] = it.trim() }, label = { Text("Client Secret") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = id.isNotBlank() && secret.isNotBlank() && !connecting, onClick = {
                waitingKeys = null
                onConnect(id, secret)
            }) { Text("Accedi con $label") }
            if (id.isNotBlank() || secret.isNotBlank()) OutlinedButton(onClick = {
                draftId[service] = ""
                draftSecret[service] = ""
            }) { Text("Svuota") }
        }
    }

    @Composable
    private fun JobCard(j: JobUi, running: Boolean, scheduled: Boolean, onEdit: () -> Unit, onDelete: () -> Unit) {
        val job = j.job
        val testing = testingJob == job.id
        val idle = !running && !scheduled && testingJob == null
        val missing = JobRunner.requirement(this, prefs, job, granted)
        var open by remember { mutableStateOf(false) }
        Column(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(job.title, fontWeight = FontWeight.Medium, fontSize = 16.sp)
            val status = when {
                testing -> "Prova in corso…"
                running -> "Sincronizzazione in corso…"
                scheduled && j.nextRunAt > System.currentTimeMillis() ->
                    "In pausa: riprende da sola ${fmtWhen(j.nextRunAt)}, anche ad app chiusa."
                scheduled -> "In attesa (parte appena c'è internet)…"
                missing != null -> "Per partire: $missing"
                else -> j.done.entries.joinToString(" · ") { "${Apps.label(it.key)}: ${it.value}" } +
                    if (j.remaining > 0) " · da esaminare: ${j.remaining}" else ""
            }
            Text(
                status, fontSize = 13.sp,
                color = when {
                    missing != null && !running && !scheduled && !testing -> MaterialTheme.colorScheme.error
                    testing || running -> MaterialTheme.colorScheme.primary
                    else -> Muted
                },
            )
            if (testing || running) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            if (open) {
                Text(describe(job) + " · saltati: ${j.skipped}", fontSize = 13.sp, color = Muted, modifier = Modifier.padding(top = 4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedButton(enabled = idle && missing == null, onClick = { runTest(job) }) { Text("Prova con 3") }
                    Button(enabled = idle && missing == null, onClick = {
                        prefs.appendLog("[${job.title}] Avviata")
                        JobWorker.start(this@MainActivity, job.id)
                        tick++
                    }) { Text("Sincronizza") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (running || scheduled) TextButton(onClick = {
                        JobWorker.stop(this@MainActivity, job.id)
                        prefs.appendLog("[${job.title}] Fermata")
                        tick++
                    }) { Text("Ferma") }
                    TextButton(enabled = idle, onClick = onEdit) { Text("Modifica") }
                    TextButton(enabled = idle, onClick = {
                        prefs.clearJobState(job.id)
                        prefs.appendLog("[${job.title}] Ricomincia da capo (senza creare doppioni)")
                        tick++
                    }) { Text("Da capo") }
                    TextButton(enabled = idle, onClick = onDelete) { Text("Elimina") }
                }
            }
        }
    }

    private fun describe(job: SyncJob): String {
        val possible = job.source?.let { Apps.types(it) } ?: DataType.entries.toSet()
        val types = when {
            job.types.size > 1 && job.types.containsAll(possible) -> "tutti (${job.types.size} tipi)"
            job.types.size > 6 -> job.types.sortedBy { it.ordinal }.take(5).joinToString(", ") { it.label.lowercase() } +
                " e altri ${job.types.size - 5}"
            else -> job.types.sortedBy { it.ordinal }.joinToString(", ") { it.label.lowercase() }
        }
        val from = job.fromDay?.let { "dal ${fmtDay(it)}" } ?: "da tutto lo storico"
        val until = job.untilDay?.let { " al ${fmtDay(it)}" } ?: ""
        val auto = if (job.auto) " · i nuovi in automatico ogni 15 minuti" else ""
        val filter = if (DataType.WORKOUTS in job.types && job.filter.active) " · allenamenti: ${job.filter.describe()}" else ""
        return "Dati: $types$filter · $from$until$auto"
    }

    private fun folderName(uri: String?) =
        uri?.let { Uri.parse(it).lastPathSegment?.substringAfter(':')?.ifBlank { "cartella principale" } ?: "cartella" }

    @Composable
    private fun JobEditor(initial: SyncJob, isNew: Boolean, onDismiss: () -> Unit, onSave: (SyncJob) -> Unit) {
        var job by remember { mutableStateOf(initial) }
        var picking by remember { mutableStateOf<String?>(null) }
        val options = remember(hcApps) { sourceOptions() }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(if (isNew) "Nuova sincronizzazione" else "Modifica sincronizzazione") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Heading("1. Da dove leggere")
                    options.forEach { o ->
                        RadioRow(o.name, job.source == o.ref, o.note) {
                            job = job.copy(source = o.ref, sourceName = o.name).sanitized()
                        }
                    }
                    if (hcApps == null && hcStatus == HealthConnectClient.SDK_AVAILABLE) Text(
                        "Concedi i permessi di Health Connect per vedere tutte le app che ci scrivono.",
                        fontSize = 12.sp,
                    )
                    if (job.source?.kind == Kind.FILES) FolderRow("Cartella", job.importFolder) {
                        pickFolder { uri -> job = job.copy(importFolder = uri.toString()) }
                    }

                    Heading("2. Dove scrivere")
                    val destinations = listOf(
                        Triple(AppRef.HEALTH_CONNECT, "Samsung Health e Health Connect", "da lì leggono Samsung Health e le altre app collegate"),
                        Triple(AppRef.STRAVA, "Strava", "solo allenamenti, con battito e percorso GPS"),
                        Triple(AppRef.INTERVALS, "Intervals.icu", "allenamenti in FIT e valori giornalieri: peso, HRV, passi…"),
                        Triple(AppRef.FILES, "File", "TCX, GPX o FIT per gli allenamenti e CSV per gli altri dati, in una cartella"),
                    )
                    destinations.forEach { (ref, label, note) ->
                        val why = job.whyNot(ref)
                        CheckRow(label, ref in job.destinations, enabled = why == null, note = why ?: note) { on ->
                            job = job.copy(destinations = if (on) job.destinations + ref else job.destinations - ref)
                        }
                    }
                    CheckRow("Zepp", false, enabled = false, note = "Zepp non accetta dati da altre app") {}
                    if (AppRef.FILES in job.destinations) {
                        FolderRow("Salva in", job.exportFolder) {
                            pickFolder { uri -> job = job.copy(exportFolder = uri.toString()) }
                        }
                        if (DataType.WORKOUTS in job.types) {
                            Text("Allenamenti in formato:", fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
                            WorkoutFormat.entries.forEach { f ->
                                CheckRow(f.label, f in job.formats, note = f.note) { on ->
                                    val next = if (on) job.formats + f else job.formats - f
                                    if (next.isNotEmpty()) job = job.copy(formats = next)
                                }
                            }
                        }
                    }

                    Heading("3. Cosa sincronizzare")
                    val src = job.source
                    Row {
                        TextButton(onClick = { job = job.copy(types = DataType.entries.filter { src == null || it in Apps.types(src) }.toSet()) }) { Text("Tutto") }
                        TextButton(onClick = { job = job.copy(types = emptySet()) }) { Text("Niente") }
                    }
                    DataType.entries.forEach { t ->
                        if (t == DataType.entries.first { it.group == t.group }) Text(
                            t.group.label, fontWeight = FontWeight.Medium, fontSize = 13.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        val fromSource = src == null || t in Apps.types(src)
                        val toDest = job.destinations.isEmpty() || job.destinations.any { t in Apps.types(it) }
                        val note = when {
                            !fromSource -> if (src?.kind == Kind.STRAVA) "${job.sourceLabel} ha solo allenamenti"
                                else "${job.sourceLabel} non ha questo dato"
                            !toDest -> "nessuna delle destinazioni scelte lo accetta"
                            src?.kind == Kind.HEALTH_CONNECT && hcApps?.get(src.pkg)?.contains(t) == false -> "nessun dato trovato finora"
                            else -> null
                        }
                        CheckRow(t.label, t in job.types && fromSource && toDest, enabled = fromSource && toDest, note = note) { on ->
                            job = job.copy(types = if (on) job.types + t else job.types - t)
                        }
                    }

                    if (DataType.WORKOUTS in job.types) {
                        Heading("Quali allenamenti")
                        val f = job.filter
                        CheckRow("Tutti gli sport", f.families.isEmpty()) { on ->
                            if (on) job = job.copy(filter = f.copy(families = emptySet()))
                        }
                        SportFamily.entries.forEach { fam ->
                            CheckRow(fam.label, fam in f.families) { on ->
                                job = job.copy(filter = f.copy(families = if (on) f.families + fam else f.families - fam))
                            }
                        }
                        NumberField("Durata minima (minuti)", if (f.minMinutes > 0) f.minMinutes.toString() else "") { txt ->
                            job = job.copy(filter = job.filter.copy(minMinutes = txt.filter(Char::isDigit).take(4).toIntOrNull() ?: 0))
                        }
                        NumberField("Distanza minima (km)", if (f.minKm > 0) WorkoutFilter.fmtKm(f.minKm) else "", decimal = true) { txt ->
                            val km = txt.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..10_000.0 } ?: 0.0
                            job = job.copy(filter = job.filter.copy(minKm = km))
                        }
                    }

                    Heading("4. Quali dati")
                    RadioRow("Solo quelli passati (una volta)", !job.auto) {
                        job = job.copy(auto = false, untilDay = job.untilDay ?: LocalDate.now().toEpochDay())
                    }
                    RadioRow("Anche i nuovi, in automatico ogni 15 minuti", job.auto) {
                        job = job.copy(auto = true, untilDay = null, fromDay = job.fromDay ?: LocalDate.now().toEpochDay())
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Dal", Modifier.width(40.dp))
                        OutlinedButton(onClick = { picking = "from" }) { Text(job.fromDay?.let(::fmtDay) ?: "inizio dello storico") }
                        if (job.fromDay != null) TextButton(onClick = { job = job.copy(fromDay = null) }) { Text("Tutto") }
                    }
                    if (!job.auto) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Al", Modifier.width(40.dp))
                        OutlinedButton(onClick = { picking = "until" }) { Text(job.untilDay?.let(::fmtDay) ?: "oggi") }
                    }
                    job.problem()?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                }
            },
            confirmButton = { TextButton(enabled = job.problem() == null, onClick = { onSave(job) }) { Text("Salva") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
        )

        picking?.let { which ->
            DateDialog(
                initialDay = (if (which == "from") job.fromDay else job.untilDay) ?: LocalDate.now().toEpochDay(),
                onDismiss = { picking = null },
                onPicked = { day -> job = if (which == "from") job.copy(fromDay = day) else job.copy(untilDay = day) },
            )
        }
    }

    @Composable
    private fun FolderRow(label: String, folder: String?, onPick: () -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp)) {
            Text("$label: ${folderName(folder) ?: "nessuna"}", fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onPick) { Text(if (folder == null) "Scegli" else "Cambia") }
        }
    }

    /**
     * Campo numerico che tiene il testo scritto (così "1," non diventa subito "1") e passa ogni modifica a [onChange].
     */
    @Composable
    private fun NumberField(label: String, value: String, decimal: Boolean = false, onChange: (String) -> Unit) {
        var text by remember { mutableStateOf(value) }
        OutlinedTextField(
            text, { text = it; onChange(it) }, label = { Text(label) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
    }

    @Composable
    private fun Heading(text: String) {
        Text(text, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
    }

    @Composable
    private fun RadioRow(label: String, selected: Boolean, note: String? = null, onSelect: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().selectable(selected = selected, onClick = onSelect).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(label, fontSize = 14.sp)
                note?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }

    @Composable
    private fun CheckRow(
        label: String,
        checked: Boolean,
        enabled: Boolean = true,
        note: String? = null,
        onChange: (Boolean) -> Unit,
    ) {
        Row(
            Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, onValueChange = onChange).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(
                    label, fontSize = 14.sp,
                    color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                )
                note?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }

    @Composable
    private fun LogSection(log: List<String>) {
        Section("Registro") {
            if (log.isEmpty()) Text("Ancora niente.", fontSize = 13.sp)
            log.forEach { Text(it, fontSize = 12.sp) }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun DateDialog(initialDay: Long, onDismiss: () -> Unit, onPicked: (Long) -> Unit) {
        // DatePicker lavora in millisecondi UTC a mezzanotte
        val state = rememberDatePickerState(initialSelectedDateMillis = initialDay * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onPicked(Math.floorDiv(it, 86_400_000L)) }
                    onDismiss()
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
        ) { DatePicker(state = state) }
    }

    /** Contenuto di una pagina di servizio: il titolo è già nella barra in alto. */
    @Suppress("UNUSED_PARAMETER")
    @Composable
    private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            content()
        }
    }
}

/** Grigio dei testi secondari e delle linee di separazione. */
private val Muted = Color(0xFF6B7280)
private val Line = Color(0xFFE5E7EB)
