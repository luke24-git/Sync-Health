package it.pontesalute

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Mostrata da Health Connect quando l'utente chiede perché servono i permessi. */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Text(
                    "Ponte Salute copia i tuoi dati di salute e sport tra le app che scegli tu. Legge da Health Connect " +
                        "i dati delle app che usi come sorgente e scrive in Health Connect quelli che arrivano da Strava o " +
                        "da file, così Samsung Health e le altre app collegate li vedono. Tratta solo i dati che scegli: " +
                        "allenamenti (sport, durata, distanza, calorie, dislivello, battito, percorso GPS), passi, " +
                        "frequenza cardiaca, sonno, peso, grasso corporeo, pressione, ossigeno nel sangue e glicemia. " +
                        "I dati restano sul telefono e vengono inviati solo alle destinazioni che hai scelto (per esempio Strava).",
                    modifier = Modifier.padding(24.dp),
                )
            }
        }
    }
}
