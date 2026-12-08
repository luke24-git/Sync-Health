# Ponte Salute

App Android gratuita che copia i dati di salute e sport da un'app all'altra, come Health Sync.
Scegli da dove leggere, dove scrivere e **quali dati sincronizzare**. Puoi copiare solo lo storico,
oppure anche i dati nuovi in automatico ogni ora.

**[Scarica l'APK](https://github.com/luke24-git/ponte-salute/releases/latest/download/PonteSalute.apk)**
dall'[ultima release](https://github.com/luke24-git/ponte-salute/releases/latest), oppure
[provala sul PC con l'emulatore](#provala-sul-pc-con-lemulatore), senza toccare il telefono.

## Quali dati

Per ogni sincronizzazione scegli cosa copiare (oppure **Tutto**):

- **Allenamenti**: sport, titolo, durata, distanza, calorie, dislivello, frequenza cardiaca e
  percorso GPS
- **Passi**
- **Frequenza cardiaca**
- **Sonno**, con le fasi
- **Peso**
- **Grasso corporeo**
- **Pressione sanguigna**
- **Ossigeno nel sangue**
- **Glicemia**

## Da dove e verso dove

| Sorgente | Dati | Come legge |
|---|---|---|
| Le app che scrivono in Health Connect: Samsung Health, Zepp, Fitbit, Google Fit e le altre presenti sul telefono | tutti quelli che l'app ha scritto | Health Connect |
| Strava | allenamenti | API di Strava, gratis con una tua app API |
| File | allenamenti GPX, TCX, FIT (anche .gz) e altri dati in CSV | una cartella del telefono, con le sottocartelle |

L'app elenca da sola le app che hanno scritto dati in Health Connect sul telefono, con i dati di
ciascuna.

| Destinazione | Dati | Come scrive |
|---|---|---|
| Samsung Health e Health Connect | tutti | in Health Connect, da cui leggono Samsung Health e le altre app collegate |
| Strava | allenamenti | caricamento con battito e percorso GPS |
| File | tutti | un TCX per allenamento, un CSV per tipo di dati e mese |

- **Zepp** compare tra le destinazioni ma non si può scegliere: Zepp non accetta dati da altre app.
- **Da un'app di Health Connect a Samsung Health** non serve copiare nulla: i dati sono già in Health
  Connect e Samsung Health li legge da lì. Basta collegare le due app a Health Connect (vedi sotto).
  Per lo stesso motivo non si può scegliere Strava → Strava né File → File.

### Perché passa da Health Connect

Samsung Health non permette alle app di terze parti di scriverci direttamente: l'SDK di scrittura è
riservato ai partner Samsung. Per le altre app Samsung indica Health Connect, il canale di Android
per i dati di salute: Samsung Health ci scambia allenamenti, passi, battito, sonno, peso, grasso
corporeo, pressione, ossigeno e glicemia, in entrambe le direzioni.

## Come si usa

1. Premi **+ Nuova sincronizzazione** e scegli:
   1. **Da dove leggere**: un'app, Strava o una cartella di file.
   2. **Dove scrivere**: una o più destinazioni.
   3. **Cosa sincronizzare**: i tipi di dati (pulsanti **Tutto** e **Niente** per fare prima).
   4. **Quali dati**: **Solo quelli passati (una volta)**, con le date **Dal** e **Al**, oppure
      **Anche i nuovi, in automatico ogni ora**.
2. Premi **Salva**, poi **Prova con 3**: l'app copia il più vecchio, il più recente e uno a metà.
   Controlla il risultato nell'app di destinazione; può servire qualche minuto.
3. Se va bene, premi **Sincronizza**. Puoi chiudere l'app: continua da sola e, se Strava blocca
   temporaneamente le richieste, riprende quando il limite si azzera.

Esempi:

- **Strava → Samsung Health**, solo allenamenti: lo storico di Strava in Samsung Health.
- **Samsung Health → Strava**, in automatico: i nuovi allenamenti caricati su Strava ogni ora.
- **Zepp → File**, passi, sonno e battito: una copia dei dati in CSV.
- **File → Samsung Health**: lo storico di un orologio o di un'app che non scrive in Health
  Connect, partendo dai file che esporta. Per esempio l'archivio dati di Strava (cartella
  `activities`) o le attività esportate da Garmin, Polar, Suunto, COROS e Huawei. Gli archivi .zip
  vanno estratti prima.

Pulsanti di una sincronizzazione:

- **Ferma**: interrompe. Rilanciandola, riparte da dove era rimasta.
- **Modifica**: cambia sorgente, destinazioni, dati o date.
- **Da capo**: dimentica cosa è già stato copiato e ricomincia, senza creare doppioni.
- **Elimina**: toglie la sincronizzazione. I dati già copiati restano dove sono.

### Niente doppioni

- **Health Connect**: prima di scrivere un allenamento controlla se ce n'è già uno alla stessa ora,
  di qualsiasi app, e in quel caso lo salta. Per gli altri dati salta i valori che un'altra app ha già
  scritto per lo stesso momento.
- **Strava**: salta l'allenamento se su Strava ce n'è già uno iniziato entro 2 minuti.
- **File**: un file con lo stesso nome viene riscritto, non duplicato.
- Rilanciare una sincronizzazione aggiorna quello che aveva già scritto.

## Configurazione

Tutto è gratuito: l'app, Health Connect, l'API di Strava e Android Studio, se vuoi ricompilarla.

### 1. Installa l'app

Dal telefono apri l'[ultima release](https://github.com/luke24-git/ponte-salute/releases/latest), scarica
**PonteSalute.apk** e aprilo; Android ti chiede di consentire l'installazione da quella fonte. In
alternativa, scaricalo sul PC, collega il telefono via USB con il debug USB attivo e lancia:

```powershell
adb install PonteSalute.apk
```

Serve Android 9 o successivo. Fino ad Android 13 serve anche l'app Health Connect dal Play Store; da
Android 14 è già nel sistema.

L'APK è firmato con una chiave di debug. Una versione [compilata da te](#compilare-lapp) ha una firma
diversa: Android non la installa sopra questa, quindi va disinstallata prima e le sincronizzazioni
impostate si perdono.

### 2. Health Connect

1. Nell'app, nella sezione **Health Connect**, premi **Concedi permessi** e consenti tutto. Se
   compaiono, consenti anche l'accesso allo storico e in background.
2. Collega a Health Connect le app che vuoi usare, dalle loro impostazioni:
   - **Samsung Health**: Impostazioni → Health Connect. Consenti lettura e scrittura dei dati che ti
     interessano. Samsung indica che deve essere attiva anche la sincronizzazione di Samsung Health
     con Samsung Cloud.
   - **Zepp**: Profilo → Collega account di terze parti → Health Connect.
   - **Altre app** (Fitbit, Google Fit, …): cerca «Health Connect» nelle loro impostazioni.
3. Torna nell'app: la sezione **Health Connect** mostra le app trovate e i loro dati.

### 3. Strava (solo se lo usi)

1. Vai su <https://www.strava.com/settings/api> e crea un'app API:
   - Application Name: quello che vuoi; Category: una qualsiasi; Website: `http://localhost`
   - **Authorization Callback Domain: `localhost`**
   - Se Strava te lo chiede, carica un'icona qualsiasi.
2. Copia **Client ID** e **Client Secret** nell'app e premi **Collega Strava**.
3. Nella pagina di autorizzazione di Strava lascia spuntate tutte le caselle:
   - l'accesso alle attività private, per leggerle tutte;
   - il caricamento delle attività, se usi Strava come destinazione.

L'app API resta tua: funziona con il tuo account e non serve chiedere approvazioni a Strava.

## Provala sul PC con l'emulatore

Nella cartella `emulatore` c'è uno script che prepara un telefono Android virtuale sul PC, con Ponte
Salute installata e dei file di esempio pronti da importare. Non serve un telefono e i tuoi dati veri
restano fuori.

Serve Windows 10 o 11 a 64 bit con processore Intel o AMD e la virtualizzazione attiva, almeno 8 GB
di RAM e circa 8 GB liberi sul disco.

1. Scarica la repository (**Code → Download ZIP**, poi estrai lo ZIP) oppure clonala con git.
2. Fai doppio clic su `emulatore\avvia-emulatore.bat`. Se Windows avvisa che il file viene da
   Internet, scegli **Esegui**.
3. Se sul PC manca l'Android SDK, lo script elenca cosa scaricare dai server di Google (circa 2,1 GB:
   platform-tools, l'emulatore e Android 15) e chiede conferma. Lo installa in
   `%LOCALAPPDATA%\Android\Sdk`, la stessa cartella di Android Studio; se l'SDK c'è già, usa quello.
4. Lo script crea il telefono virtuale **PonteSalute**, lo avvia, installa l'ultima release
   dell'app, copia i file di esempio in `Download/ponte-salute-esempi` e apre l'app.
5. Nell'app:
   1. Premi **Concedi permessi** e consenti tutto.
   2. Premi **+ Nuova sincronizzazione**, scegli **File** e la cartella
      `Download/ponte-salute-esempi` (**Usa questa cartella**, poi **Consenti**).
   3. In **Dove scrivere** scegli **Samsung Health e Health Connect**, in **Cosa sincronizzare**
      premi **Tutto**, poi **Salva** e **Sincronizza**.

Il registro della sincronizzazione mostra cosa è stato copiato. Nell'emulatore Samsung Health non
c'è: i dati arrivano in Health Connect, da cui Samsung Health li legge su un telefono vero.

La prima volta servono alcuni minuti; dopo, l'emulatore parte in meno di un minuto. Rilanciando lo
script riusa il telefono virtuale e aggiorna l'app all'ultima release. Per spegnere l'emulatore
chiudi la sua finestra.

Opzioni, da un terminale nella cartella `emulatore`:

| Comando | Cosa fa |
|---|---|
| `.\avvia-emulatore.bat -Azzera` | riparte da un telefono virtuale pulito, senza app né dati |
| `.\avvia-emulatore.bat -Verifica` | mostra cosa c'è e cosa andrebbe scaricato, senza scaricare né avviare niente |
| `.\avvia-emulatore.bat -Apk file.apk` | installa l'APK indicato al posto dell'ultima release |
| `.\avvia-emulatore.bat -Elimina` | spegne ed elimina il telefono virtuale; l'Android SDK resta |

- Se hai [compilato l'app](#compilare-lapp), lo script installa quella al posto della release.
- Con l'immagine di Android scaricata dallo script il telefono virtuale è in italiano. Se lo script
  usa un'immagine con Google Play già presente sul PC, resta in inglese: si cambia da Settings →
  System → Languages.
- Se la virtualizzazione non è attiva, lo script spiega come attivarla.

### File di esempio

La cartella `esempi` contiene dati inventati, di maggio 2025, per provare la sorgente **File**:

| File | Cosa contiene |
|---|---|
| `corsa.gpx` | una corsa con percorso GPS e battito |
| `bici.tcx` | un giro in bici con percorso GPS e battito |
| `camminata.fit` | una camminata in formato FIT, quello degli orologi Garmin e di altre marche |
| `corsa_doppione.tcx` | una corsa alla stessa ora di `corsa.gpx`: delle due ne viene scritta una sola |
| `file_rovinato.fit` | un file non valido: viene saltato e segnalato nel registro, il resto prosegue |
| `*_esempio.csv` | un file per ciascuno degli altri dati: passi, battito, sonno, peso, grasso corporeo, pressione, ossigeno e glicemia. Il peso usa `;` e la virgola decimale |

## Formato dei file CSV

Un file per tipo di dati, con l'intestazione in prima riga. Il tipo si capisce dall'inizio del nome
del file: `passi_`, `battito_`, `sonno_`, `peso_`, `grasso_corporeo_`, `pressione_`, `ossigeno_`,
`glicemia_` (vanno bene anche `steps_`, `heart_rate_`, `sleep_`, `weight_`, `body_fat_`,
`blood_pressure_`, `oxygen_`, `glucose_`).

| Tipo | Colonne |
|---|---|
| Passi | `inizio,fine,passi` |
| Frequenza cardiaca | `ora,bpm` |
| Sonno | `inizio,fine,fase` |
| Peso | `ora,kg` |
| Grasso corporeo | `ora,percentuale` |
| Pressione sanguigna | `ora,sistolica,diastolica` |
| Ossigeno nel sangue | `ora,percentuale` |
| Glicemia | `ora,mmol_l` |

- **Orari**: `2026-11-30T07:15:00+01:00`; in lettura vanno bene anche `2026-11-30 07:15` e
  `30/11/2026 07:15` (fuso del telefono).
- **Separatore**: si può usare `;` con la virgola decimale (`72,4`), come nei fogli di calcolo
  italiani.
- **Fasi del sonno**: `sessione` per la notte intera, poi `sveglio`, `leggero`, `profondo`, `rem`,
  `sonno`, `fuori_dal_letto`, `sveglio_a_letto`. Se mancano le righe `sessione`, le notti si
  ricavano dalle fasi.

I file CSV che l'app salva hanno questo stesso formato, quindi si possono anche reimportare.

## Limiti

- **Strava** limita le richieste di ogni app API: di base circa 100 letture ogni 15 minuti e 1.000
  al giorno, quindi circa 500 allenamenti letti al giorno. Caricare su Strava ne richiede di più.
  Quando arriva al limite, l'app si ferma e riprende da sola.
- **Percorsi GPS**: quando la sorgente è un'app di Health Connect, Health Connect di solito non
  permette di leggere i percorsi GPS scritti da altre app. Gli altri dati vengono copiati.
- **Quanto indietro legge Samsung Health**: Samsung non documenta fino a quanto indietro importa i
  dati vecchi da Health Connect. **Prova con 3** serve a verificarlo: il più vecchio compare?
- **App non collegabili direttamente**: Garmin, Huawei, Suunto e COROS danno accesso alle loro API
  solo a partner approvati, e lo stesso vale per la scrittura diretta in Samsung Health. Se la loro
  app scrive in Health Connect, la trovi tra le sorgenti. Altrimenti esporta i file delle attività e
  usa la sorgente **File**.
- **Uso personale**: Client ID e Client Secret di Strava restano sul telefono, nelle preferenze
  private dell'app.

## Togliere quello che è stato copiato

- **Health Connect / Samsung Health**: apri Health Connect, vai in Autorizzazioni app, scegli Ponte
  Salute ed elimina i dati dell'app. Su Android 14 e successivi Health Connect è nelle Impostazioni
  di sistema; cerca «Health Connect». Poi controlla che i dati siano spariti anche da Samsung Health;
  se sono rimasti, cancellali lì.
- **Strava**: le attività create hanno la descrizione «Sincronizzato da …»; cancellale da Strava.
- **File**: cancellali dalla cartella che hai scelto.

## Compilare l'app

Apri la cartella con Android Studio e premi ▶ Run. Da terminale, nella cartella del progetto:

```powershell
.\gradlew assembleDebug
```

Serve il JDK 17 o successivo (Android Studio lo include) e l'Android SDK: se Gradle non lo trova,
indica la sua cartella nella variabile d'ambiente `ANDROID_HOME`. L'APK compilato è in
`app\build\outputs\apk\debug\app-debug.apk`.

Nella repository:

- `app`: il codice dell'app, in Kotlin
- `esempi`: i file di esempio
- `emulatore`: lo script per provare l'app nell'emulatore sul PC
