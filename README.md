# Sync-Health

App Android gratuita che fa una sola cosa: portare in **Samsung Health** gli allenamenti di
**Zepp**, anche se Zepp lo usi sull'iPhone. Non servono account, abbonamenti né l'app Salute.

## Come funziona

Zepp può mandarti **tutti i tuoi dati in un solo file .zip**, protetto da una password che ti
mostra. Sync-Health, sul telefono Android, apre quel file con la password e scrive tutti gli
allenamenti in **Health Connect**, da cui Samsung Health li prende.

Per ogni allenamento vengono copiati tipo di sport, orari, durata, distanza e calorie. Il file di
Zepp non contiene percorso GPS né battito degli allenamenti. Gli allenamenti già presenti non
vengono doppiati, quindi si può ripetere l'importazione con un'esportazione più recente.

Sync-Health legge anche l'esportazione di Salute di Apple, se preferisci quella strada: in quel
caso copia anche battito e percorso GPS.

## Installazione

Dal telefono Android apri l'[ultima release](https://github.com/luke24-git/Sync-Health/releases/latest),
scarica **Sync-Health.apk** e aprilo; Android ti chiede di consentire l'installazione da quella
fonte. Serve Android 9 o successivo. Fino ad Android 13 serve anche l'app Health Connect dal Play
Store (l'app te la propone); da Android 14 è già nel sistema.

## I passi

L'app mostra sei passi, con un segno ✓ quando sono a posto:

1. **Health Connect**: presente sul telefono, oppure da installare.
2. **Permessi**: premi **Consenti** e consenti tutto, anche l'accesso ai dati passati.
3. **Samsung Health collegato a Health Connect**: in Samsung Health apri **Impostazioni → Health
   Connect** e consenti la lettura dei dati, in particolare degli allenamenti. Samsung chiede anche
   la sincronizzazione con Samsung Cloud attiva.
4. **Sull'iPhone, chiedi i tuoi dati a Zepp**: in Zepp apri **Profilo → Impostazioni → Account →
   Esporta dati** (il nome può cambiare un po' tra le versioni). Zepp mostra una **password**:
   annotala. Il file viene preparato sui server di Zepp e il link arriva per email, a volte dopo
   qualche ora o qualche giorno: controlla anche lo spam. Non serve esportare gli allenamenti uno
   alla volta.
5. **Scarica il file su questo telefono**: apri l'email di Zepp sul telefono Android e scarica il
   file .zip. Non serve estrarlo.
6. **Copia in Samsung Health**: in Sync-Health premi **Scegli il file**, scegli lo zip di Zepp, scrivi la password
   e premi **Apri il file**. L'app mostra quanti allenamenti ha trovato; premi **Copia in Samsung
   Health**. Poi apri Samsung Health: prende gli allenamenti da Health Connect quando si apre.

Se l'app non trova allenamenti nel file, mostra l'elenco dei file che ha letto con le loro
intestazioni: fai uno screenshot e apri una segnalazione, così si può riconoscere il formato.

## Singoli allenamenti: .fit, .gpx, .tcx

Al passo 6 puoi scegliere anche uno o più file di singoli allenamenti invece dello zip: **.fit**,
**.gpx**, **.tcx** (anche compressi **.gz**). Nel selettore tieni premuto il primo file e tocca gli
altri per sceglierne più di uno. Questi file hanno tutto l'allenamento: oltre a sport, orari,
durata, distanza e calorie anche **percorso GPS**, **battito** e dislivello, se il file li contiene.

## Limiti

- Il formato del file di Zepp non è documentato: Sync-Health riconosce le colonne dalle
  intestazioni (tipo, inizio, durata, distanza, calorie). Se Zepp lo cambia, va aggiornata l'app.
- Samsung Health decide quali dati prendere da Health Connect e può cambiare da una versione
  all'altra ([FAQ Samsung](https://developer.samsung.com/health/health-connect-faq.html)).
- Gli allenamenti nuovi non arrivano da soli: chiedi di nuovo i dati a Zepp e ripeti
  l'importazione.
- Il passo 3 risulta a posto quando Samsung Health ha scritto qualcosa in Health Connect: è il
  modo con cui Sync-Health capisce che è collegato.

## Togliere quello che è stato copiato

Apri Health Connect → **Autorizzazioni app** → **Sync-Health** → **Visualizza dati app** ed
elimina i dati. Poi controlla Samsung Health; se sono rimasti lì, cancellali da Samsung Health.

## Compilare l'app

Apri la cartella con Android Studio e premi ▶ Run. Da terminale, nella cartella del progetto:

```powershell
.\gradlew assembleDebug
```

Serve il JDK 17 o successivo (Android Studio lo include) e l'Android SDK. L'APK compilato è in
`app\build\outputs\apk\debug\app-debug.apk`.
