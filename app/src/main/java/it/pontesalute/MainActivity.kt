package it.pontesalute

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkManager
import kotlinx.coroutines.launch

private val Muted = Color(0xFF6B7280)
private val Line = Color(0xFFE5E7EB)
private val Ok = Color(0xFF15803D)

/**
 * Una sola cosa: Zepp → Health Connect → Samsung Health.
 *
 * Zepp scrive i suoi dati in Health Connect e Samsung Health li legge da lì: il passaggio lo fa
 * Health Connect. Questa schermata guida i collegamenti e controlla che i dati di Zepp ci siano.
 */
class MainActivity : ComponentActivity() {

    private var hcStatus by mutableIntStateOf(HealthConnectClient.SDK_UNAVAILABLE)
    private var canRead by mutableStateOf(false)
    /** App che hanno scritto in Health Connect, con i loro dati (null = non ancora controllato). */
    private var apps by mutableStateOf<Map<String, Set<DataType>>?>(null)
    private var checking by mutableStateOf(false)

    private val permissionLauncher =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { refresh() }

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

    /** Solo lettura dei dati: niente storico né accesso in background, per un controllo non servono. */
    private fun readPermissions(): Set<String> = HcPermissions.all(this)
        .filter { ".READ_" in it && "HEALTH_DATA_HISTORY" !in it && "HEALTH_DATA_IN_BACKGROUND" !in it }.toSet()

    private fun refresh() {
        hcStatus = HcPermissions.sdkStatus(this)
        if (hcStatus != HealthConnectClient.SDK_AVAILABLE) return
        lifecycleScope.launch {
            checking = true
            val g = HcPermissions.granted(this@MainActivity)
            canRead = DataType.entries.any { HcPermissions.read(it) in g }
            apps = if (!canRead) null else try {
                HealthConnectReader(this@MainActivity, g).appsWithData()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                emptyMap()
            }
            checking = false
        }
    }

    private fun openApp(pkg: String) {
        val launch = packageManager.getLaunchIntentForPackage(pkg)
        try {
            startActivity(launch ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
        } catch (e: Exception) {
            Toast.makeText(this, "App non trovata", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openHealthConnect() {
        runCatching { startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
    }

    private fun installHealthConnect() {
        runCatching {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding"),
                )
            )
        }
    }

    private fun typesText(types: Set<DataType>) = types.sortedBy { it.ordinal }.joinToString(", ") { it.label.lowercase() }

    @Composable
    private fun Screen() {
        val hcOk = hcStatus == HealthConnectClient.SDK_AVAILABLE
        val zepp = apps?.get(Apps.ZEPP)
        val samsung = apps?.get(Apps.SAMSUNG_HEALTH)
        val allOk = hcOk && canRead && zepp != null && samsung != null

        Scaffold(containerColor = Color.White) { pad ->
            Column(
                Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Zepp → Samsung Health", fontSize = 26.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Zepp scrive i tuoi dati in Health Connect (Connessione Salute di Google) e Samsung Health " +
                        "li legge da lì, in automatico. Collega le due app seguendo i passi: Sync-Health controlla " +
                        "che tutto funzioni. Non servono account né abbonamenti.",
                    fontSize = 14.sp, color = Muted,
                )
                if (allOk) Text(
                    "Tutto collegato ✓ I dati di Zepp arrivano in Samsung Health. Se non li vedi subito, apri " +
                        "Samsung Health: li prende quando si apre.",
                    color = Ok, fontWeight = FontWeight.Medium,
                )
                HorizontalDivider(color = Line)

                Step(
                    n = 1, title = "Health Connect", done = hcOk,
                    status = when (hcStatus) {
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
                    n = 2, title = "Permesso di controllo", done = canRead,
                    status = if (canRead) "Sync-Health può verificare i dati" else "Serve per controllare che i dati di Zepp arrivino",
                ) {
                    Text(
                        "Sync-Health legge soltanto, non scrive e non manda dati da nessuna parte.",
                        fontSize = 13.sp, color = Muted,
                    )
                    if (hcOk && !canRead) Button(onClick = { permissionLauncher.launch(readPermissions()) }) {
                        Text("Consenti")
                    }
                }

                Step(
                    n = 3, title = "Zepp → Health Connect", done = zepp != null,
                    status = when {
                        zepp != null -> "Collegato · " + typesText(zepp)
                        !canRead -> "Da controllare dopo il passo 2"
                        else -> "Nessun dato di Zepp in Health Connect"
                    },
                ) {
                    Text(
                        "In Zepp: Profilo → Collega account di terze parti → Health Connect. Attiva il collegamento " +
                            "e consenti tutti i dati. Poi sincronizza l'orologio in Zepp e torna qui.",
                        fontSize = 13.sp,
                    )
                    OutlinedButton(onClick = { openApp(Apps.ZEPP) }) { Text("Apri Zepp") }
                }

                Step(
                    n = 4, title = "Health Connect → Samsung Health", done = samsung != null,
                    status = when {
                        samsung != null -> "Samsung Health è collegato a Health Connect"
                        !canRead -> "Da controllare dopo il passo 2"
                        else -> "Samsung Health non risulta collegato"
                    },
                ) {
                    Text(
                        "In Samsung Health: menu (☰ o ⋮) → Impostazioni → Health Connect. Consenti a Samsung Health " +
                            "di leggere tutti i dati (allenamenti, passi, sonno, battito, peso…). Samsung chiede anche " +
                            "la sincronizzazione con Samsung Cloud attiva.",
                        fontSize = 13.sp,
                    )
                    OutlinedButton(onClick = { openApp(Apps.SAMSUNG_HEALTH) }) { Text("Apri Samsung Health") }
                }

                HorizontalDivider(color = Line)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = ::refresh, enabled = !checking) { Text(if (checking) "Controllo…" else "Controlla di nuovo") }
                    if (hcOk) TextButton(onClick = ::openHealthConnect) { Text("Apri Health Connect") }
                }
                Text(
                    "Da sapere: Samsung Health decide quali dati prendere da Health Connect e può cambiare da una " +
                        "versione all'altra; i dati vecchi, di prima del collegamento, possono non arrivare. I percorsi " +
                        "GPS degli allenamenti di solito non passano.",
                    fontSize = 12.sp, color = Muted,
                )
            }
        }
    }

    @Composable
    private fun Step(n: Int, title: String, done: Boolean, status: String, content: @Composable ColumnScope.() -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (done) "✓" else "$n",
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
