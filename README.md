# Sync-Health

App Android gratuita che copia i dati di salute e sport da un'app all'altra, come Health Sync.
Scegli da dove leggere, dove scrivere e **quali dati sincronizzare**. Puoi copiare solo lo storico,
oppure anche i dati nuovi in automatico ogni 15 minuti.

**[Scarica l'APK](https://github.com/luke24-git/Sync-Health/releases/latest/download/Sync-Health.apk)**
dall'[ultima release](https://github.com/luke24-git/Sync-Health/releases/latest), oppure
[provala sul PC con l'emulatore](#provala-sul-pc-con-lemulatore), senza toccare il telefono.

## Quali dati

Per ogni sincronizzazione scegli cosa copiare (oppure **Tutto**):

- **Allenamenti**: sport, titolo, durata, distanza, calorie, dislivello, frequenza cardiaca e
  percorso GPS. Puoi copiare solo alcuni sport (corsa, bici, nuoto, palestra…) e solo quelli più
  lunghi di una durata o di una distanza minima.
- **Attività**: passi, distanza, calorie attive, piani saliti
- **Parametri vitali**: frequenza cardiaca, battito a riposo, variabilità cardiaca (HRV), VO2 max,
  frequenza respiratoria, temperatura corporea, pressione sanguigna, ossigeno nel sangue, glicemia
- **Sonno**, con le fasi
- **Corpo**: peso, grasso corporeo, massa magra, massa ossea, acqua corporea, metabolismo basale,
  altezza
- **Alimentazione**: pasti con calorie, proteine, grassi e carboidrati; acqua bevuta

## Da dove e verso dove

| Sorgente | Dati | Come legge |
|---|---|---|
| Le app che scrivono in Health Connect: Samsung Health, Zepp, Fitbit, Google Fit e le altre presenti sul telefono | tutti quelli che l'app ha scritto | Health Connect |
| Strava (app) | allenamenti con GPS: durata, distanza, calorie | Health Connect, dove li scrive l'app Strava; basta l'account gratuito |
| Intervals.icu | allenamenti; passi, battito a riposo, HRV, VO2 max, respirazione, pressione, ossigeno, glicemia, peso, grasso corporeo (un valore al giorno) | API di Intervals.icu, con la tua chiave API |
| Oura | allenamenti (con il battito), passi, frequenza cardiaca, sonno con le fasi, HRV, battito a riposo, ossigeno, VO2 max | API di Oura, con una tua app sviluppatore |
| Polar Flow | allenamenti degli ultimi 30 giorni, con il file FIT | API Polar AccessLink, con una tua app sviluppatore |
| Withings | peso, grasso corporeo, massa magra, massa ossea, acqua corporea, pressione, battito, ossigeno, temperatura, altezza, VO2 max | API di Withings, con una tua app sviluppatore |
| File | allenamenti GPX, TCX, FIT (anche .gz) e altri dati in CSV | una cartella del telefono, con le sottocartelle |

L'app elenca da sola le app che hanno scritto dati in Health Connect sul telefono, con i dati di
ciascuna.

| Destinazione | Dati | Come scrive |
|---|---|---|
| Samsung Health e Health Connect | tutti | in Health Connect, da cui leggono Samsung Health e le altre app collegate |
| Intervals.icu | gli stessi della sorgente Intervals.icu | allenamenti come file FIT, gli altri dati come valori del giorno |
| File (cartella o Google Drive) | tutti | per ogni allenamento un file TCX, GPX, FIT o KML (scegli tu, anche più di uno); un CSV per tipo di dati e mese |

- **Zepp** compare tra le destinazioni ma non si può scegliere: Zepp non accetta dati da altre app.
- **Oura, Polar e Withings** sono solo sorgenti: le loro API permettono di leggere i dati ma non
  di scriverne.
- **Da un'app di Health Connect a Samsung Health** (per esempio Strava (app) → Samsung Health) si
  può scegliere: i dati dell'app sono già in Health Connect e Samsung Health li legge da lì, quindi
  Sync-Health aggiunge solo quelli che mancano, senza doppioni. Collega entrambe le app a Health
  Connect (vedi sotto).
- **File → File** serve a convertire gli allenamenti in un altro formato, in una cartella diversa.
- Non si può scegliere Intervals.icu → Intervals.icu: è lo stesso account.
- **Strava** non è una destinazione automatica: l'app Strava non legge da Health Connect e il
  caricamento automatico richiede le chiavi API, che Strava dà solo agli abbonati. Con l'account
  gratuito si sincronizza verso **File** in formato FIT e si caricano i file dal sito di Strava
  (pulsante **Carica file su Strava** nella pagina di Strava dell'app).

### Perché passa da Health Connect

Samsung Health non permette alle app di terze parti di scriverci direttamente: l'SDK di scrittura è
riservato ai partner Samsung. Per le altre app Samsung indica Health Connect, il canale di Android
per i dati di salute: Samsung Health ci scambia allenamenti, passi, battito, sonno, peso, grasso
corporeo, pressione, ossigeno e glicemia, in entrambe le direzioni.

## Come si usa

Al primo avvio una **configurazione guidata** in tre passi chiede:
1. **Da dove leggere**: un'app, Strava, Intervals.icu, Oura, Polar, Withings o una cartella di
   file.
2. **Dove scrivere**: una o più destinazioni. Per **File** (una cartella del telefono, oppure
   Google Drive se il selettore di Android lo propone) scegli anche i formati degli allenamenti:
   TCX, GPX, FIT, KML.
3. **Cosa sincronizzare**: i tipi di dati compatibili sono già spuntati. Per ogni tipo puoi
   scegliere una **sorgente diversa** (per esempio passi da Samsung Health e HRV da Oura). Con gli
   allenamenti, in **Quali allenamenti** puoi scegliere gli sport e una durata o una distanza
   minima.

Premi **Fine**: la sincronizzazione parte subito e poi continua da sola ogni 15 minuti (il minimo
che Android consente), anche con l'app chiusa. Parte dal giorno prima della configurazione; per i
dati più vecchi usa **Dati storici**.

La schermata principale elenca le sincronizzazioni con l'ora dell'ultima; **+** ne aggiunge
un'altra. Dal menu **⋮** in alto si aprono:

- **App collegate**: Health Connect, Strava, Intervals.icu, Oura, Polar, Withings, ognuna con il
  suo stato e la sua pagina.
- **Dati storici**: scegli da quale giorno recuperare i dati vecchi; arrivano 7 giorni a ogni giro,
  andando indietro nel tempo, con una barra di avanzamento.
- **Batteria**: toglie la limitazione del risparmio energetico e spiega cosa fare su Samsung,
  Xiaomi, Huawei, Pixel e altri.
- **Centro assistenza**: risposte ai problemi più comuni e il link per segnalarne altri.
- **Registro** e **Informazioni**.

Esempi:

- **Strava → Samsung Health**, solo allenamenti: gli allenamenti registrati con Strava in Samsung Health.
- **Zepp → File**, passi, sonno e battito: una copia dei dati in CSV.
- **Samsung Health → Intervals.icu**, allenamenti, peso e HRV: allenamenti e valori del giorno per
  l'analisi dell'allenamento.
- **Strava → File** in formato FIT, solo corsa e bici: una copia dei propri allenamenti da
  importare in Garmin Connect o in altre app.
- **File → Samsung Health**: lo storico di un orologio o di un'app che non scrive in Health
  Connect, partendo dai file che esporta. Per esempio l'archivio dati di Strava (cartella
  `activities`) o le attività esportate da Garmin, Polar, Suunto, COROS e Huawei. Gli archivi .zip
  vanno estratti prima.

Menu **⋮** di una sincronizzazione:

- **Modifica sincronizzazione**: cambia sorgenti, destinazioni o dati.
- **Risincronizza un giorno**: ricopia tutti i dati di un giorno scelto, per esempio se era
  incompleto. Non crea doppioni.
- **Dati storici**: recupera i dati prima della configurazione.
- **Elimina**: toglie la sincronizzazione. I dati già copiati restano dove sono.

### Niente doppioni

- **Health Connect**: prima di scrivere un allenamento controlla se ce n'è già uno alla stessa ora,
  di qualsiasi app, e in quel caso lo salta. Per gli altri dati salta i valori che un'altra app ha già
  scritto per lo stesso momento.
- **Intervals.icu**: riconosce da sé gli allenamenti già presenti; i valori del giorno vengono
  aggiornati, non duplicati.
- **File**: un file con lo stesso nome viene riscritto, non duplicato.
- Rilanciare una sincronizzazione aggiorna quello che aveva già scritto.

## Configurazione

Tutto è gratuito: l'app, Health Connect e Android Studio, se vuoi ricompilarla.

### 1. Installa l'app

Dal telefono apri l'[ultima release](https://github.com/luke24-git/Sync-Health/releases/latest), scarica
**Sync-Health.apk** e aprilo; Android ti chiede di consentire l'installazione da quella fonte. In
alternativa, scaricalo sul PC, collega il telefono via USB con il debug USB attivo e lancia:

```powershell
adb install Sync-Health.apk
```

Serve Android 9 o successivo. Fino ad Android 13 serve anche l'app Health Connect dal Play Store; da
Android 14 è già nel sistema.

L'APK è firmato con una chiave di debug. Una versione [compilata da te](#compilare-lapp) ha una firma
diversa: Android non la installa sopra questa, quindi va disinstallata prima e le sincronizzazioni
impostate si perdono.

### 2. Health Connect

1. Nell'app apri **⋮** → **App collegate** → **Health Connect** e premi **Concedi permessi** e consenti tutto. Se
   compaiono, consenti anche l'accesso allo storico e in background.
2. Collega a Health Connect le app che vuoi usare, dalle loro impostazioni:
   - **Samsung Health**: Impostazioni → Health Connect. Consenti lettura e scrittura dei dati che ti
     interessano. Samsung indica che deve essere attiva anche la sincronizzazione di Samsung Health
     con Samsung Cloud.
   - **Zepp**: Profilo → Collega account di terze parti → Health Connect.
   - **Altre app** (Fitbit, Google Fit, …): cerca «Health Connect» nelle loro impostazioni.
3. Torna nell'app: la sezione **Health Connect** mostra le app trovate e i loro dati.

### 3. Strava (solo se lo usi)

Basta l'account Strava gratuito: non servono chiavi API né abbonamenti.

1. Nell'app **Strava** apri **Tu** → ingranaggio → **Gestisci app e dispositivi** →
   **Health Connect** e consenti a Strava di scrivere i dati. Da quel momento Strava scrive in
   Health Connect gli allenamenti con GPS (durata, distanza, calorie).
2. In Sync-Health crea una sincronizzazione con **Strava (app)** come sorgente. In **App collegate**
   Strava risulta "Collegato tramite Health Connect".

Vale anche per le app **Oura**, **Polar Flow** e **Withings**, che scrivono in Health Connect i
loro dati.

Limiti: si leggono solo i dati che l'app Strava scrive in Health Connect (niente percorso né
battito, e solo dal collegamento in poi).

**Portare allenamenti su Strava.** L'app Strava non legge da Health Connect e il caricamento
automatico richiede le chiavi API, che Strava dà solo agli abbonati. Con l'account gratuito:
crea una sincronizzazione verso **File** in formato **FIT**, poi in **App collegate** → **Strava**
premi **Carica file su Strava**: si apre la pagina di caricamento di Strava nel browser, dove
scegli i file.

### 4. Intervals.icu (solo se lo usi)

1. Premi **Apri la pagina di Intervals.icu nel browser**, accedi, apri **Developer Settings** e
   genera una chiave API.
2. Copiala e torna in Sync-Health: l'app la incolla da sola. Premi **Collega Intervals.icu**:
   l'app controlla subito che la chiave funzioni.

La chiave resta sul telefono, nelle preferenze private dell'app.

### 5. Oura, Polar, Withings (solo se li usi)

Per leggere dall'account (e non dalla loro app) crei gratis una tua app sviluppatore sul sito del servizio e l'account resta tuo:

| Servizio | Dove si crea l'app sviluppatore | Note |
|---|---|---|
| Oura | <https://cloud.ouraring.com/oauth/applications> | |
| Polar | <https://admin.polaraccesslink.com> | serve l'account Polar Flow |
| Withings | <https://developer.withings.com/dashboard> | scegli un'app per il "Public API" |

Anche qui tutto avviene nel browser predefinito del telefono.

1. Nella sezione del servizio tocca **Copia** accanto all'indirizzo di ritorno, poi **Apri la
   pagina di Oura nel browser** (o Polar, Withings) e accedi con il tuo account.
2. Se non hai ancora un'app sviluppatore, creala lì. Come indirizzo di ritorno (redirect URI o
   callback URL) incolla esattamente `https://luke24-git.github.io/Sync-Health/oauth/`.
3. Copia **Client ID**, torna in Sync-Health (viene incollato da solo), poi fai lo stesso con il
   **Client Secret**.
4. Premi **Accedi con Oura** (o Polar, Withings): l'autorizzazione si apre nel browser. Dopo il
   consenso la pagina di ritorno riapre Sync-Health, che completa il collegamento.

La pagina di ritorno è nella cartella `docs/oauth` di questa repository, pubblicata con GitHub
Pages. Non salva niente: passa all'app il codice che il servizio ha appena dato, che da solo non
basta per accedere ai dati (serve anche il Client Secret, che resta sul telefono). Va aperta sul
telefono dove è installata l'app.

L'incolla automatico prende dagli appunti solo un testo che sembra una chiave (una sola parola
con almeno una cifra) e solo dopo che hai aperto la pagina del servizio dall'app; Android mostra
l'avviso "Sync-Health ha incollato dagli appunti".

## Provala sul PC con l'emulatore

Nella cartella `emulatore` c'è uno script che prepara un telefono Android virtuale sul PC, con
Sync-Health installata e dei file di esempio pronti da importare. Non serve un telefono e i tuoi dati veri
restano fuori.

Serve Windows 10 o 11 a 64 bit con processore Intel o AMD e la virtualizzazione attiva, almeno 8 GB
di RAM e circa 8 GB liberi sul disco.

1. Scarica la repository (**Code → Download ZIP**, poi estrai lo ZIP) oppure clonala con git.
2. Fai doppio clic su `emulatore\avvia-emulatore.bat`. Se Windows avvisa che il file viene da
   Internet, scegli **Esegui**.
3. Se sul PC manca l'Android SDK, lo script elenca cosa scaricare dai server di Google (circa 2,1 GB:
   platform-tools, l'emulatore e Android 15) e chiede conferma. Lo installa in
   `%LOCALAPPDATA%\Android\Sdk`, la stessa cartella di Android Studio; se l'SDK c'è già, usa quello.
4. Lo script crea il telefono virtuale **Sync-Health**, lo avvia, installa l'ultima release
   dell'app, copia i file di esempio in `Download/sync-health-esempi` e apre l'app.
5. Nell'app:
   1. Nella configurazione guidata scegli **File** e la cartella `Download/sync-health-esempi`
      (**Usa questa cartella**, poi **Consenti**), premi **Avanti**.
   2. In **Dove scrivere** scegli **Samsung Health e Health Connect**, **Avanti**.
   3. Lascia i dati spuntati e premi **Fine**, poi consenti tutti i permessi di Health Connect.
   4. I file di esempio sono di maggio 2025: dal menu **⋮** apri **Dati storici**, tocca la
      sincronizzazione e scegli il 1° maggio 2025.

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
| `*_esempio.csv` | un file per diversi degli altri dati: passi, battito, sonno, peso, grasso corporeo, pressione, ossigeno, glicemia, HRV, temperatura, pasti e acqua bevuta. Peso e temperatura usano `;` e la virgola decimale |

## Formato dei file CSV

Un file per tipo di dati, con l'intestazione in prima riga. Il tipo si capisce dall'inizio del nome
del file, indicato nella tabella (`passi_2025-05.csv`, `peso_bilancia.csv`…). Vanno bene anche i
nomi inglesi: `steps_`, `heart_rate_`, `resting_heart_rate_`, `heart_rate_variability_`,
`sleep_`, `weight_`, `body_fat_`, `nutrition_`, `hydration_` e così via.

| Tipo | Inizio del nome | Colonne |
|---|---|---|
| Passi | `passi_` | `inizio,fine,passi` |
| Distanza | `distanza_` | `inizio,fine,metri` |
| Calorie attive | `calorie_attive_` | `inizio,fine,kcal` |
| Piani saliti | `piani_` | `inizio,fine,piani` |
| Frequenza cardiaca | `battito_` | `ora,bpm` |
| Battito a riposo | `battito_a_riposo_` | `ora,bpm` |
| Variabilità cardiaca (HRV) | `hrv_` | `ora,ms` |
| VO2 max | `vo2max_` | `ora,ml_kg_min` |
| Frequenza respiratoria | `respirazione_` | `ora,respiri_min` |
| Temperatura corporea | `temperatura_` | `ora,gradi_c` |
| Pressione sanguigna | `pressione_` | `ora,sistolica,diastolica` |
| Ossigeno nel sangue | `ossigeno_` | `ora,percentuale` |
| Glicemia | `glicemia_` | `ora,mmol_l` |
| Sonno | `sonno_` | `inizio,fine,fase` |
| Peso | `peso_` | `ora,kg` |
| Grasso corporeo | `grasso_corporeo_` | `ora,percentuale` |
| Massa magra | `massa_magra_` | `ora,kg` |
| Massa ossea | `massa_ossea_` | `ora,kg` |
| Acqua corporea | `acqua_corporea_` | `ora,kg` |
| Metabolismo basale | `metabolismo_basale_` | `ora,kcal_giorno` |
| Altezza | `altezza_` | `ora,cm` |
| Pasti | `alimentazione_` | `inizio,fine,kcal,proteine_g,grassi_g,carboidrati_g,pasto,nome` |
| Acqua bevuta | `idratazione_` | `inizio,fine,litri` |

- **Orari**: `2026-11-30T07:15:00+01:00`; in lettura vanno bene anche `2026-11-30 07:15` e
  `30/11/2026 07:15` (fuso del telefono).
- **Separatore**: si può usare `;` con la virgola decimale (`72,4`), come nei fogli di calcolo
  italiani.
- **Fasi del sonno**: `sessione` per la notte intera, poi `sveglio`, `leggero`, `profondo`, `rem`,
  `sonno`, `fuori_dal_letto`, `sveglio_a_letto`. Se mancano le righe `sessione`, le notti si
  ricavano dalle fasi.
- **Pasti**: `pasto` è `colazione`, `pranzo`, `cena` o `spuntino` (anche in inglese) e può
  restare vuoto, come `fine` e i valori che non conosci. Un nome con virgole va tra virgolette.

I file CSV che l'app salva hanno questo stesso formato, quindi si possono anche reimportare.

## Limiti

- **Percorsi GPS**: quando la sorgente è un'app di Health Connect, Health Connect di solito non
  permette di leggere i percorsi GPS scritti da altre app. Gli altri dati vengono copiati.
- **Quanto indietro legge Samsung Health**: Samsung non documenta fino a quanto indietro importa i
  dati vecchi da Health Connect: dopo **Dati storici** controlla che i giorni più vecchi compaiano.
- **App non collegabili direttamente**: Garmin, Huawei, Suunto e COROS danno accesso alle loro API
  solo a partner approvati, e lo stesso vale per la scrittura diretta in Samsung Health. Se la loro
  app scrive in Health Connect, la trovi tra le sorgenti. Altrimenti esporta i file delle attività e
  usa la sorgente **File**.
- **Intervals.icu** tiene un solo valore al giorno per peso, HRV, battito a riposo e gli altri
  dati. Verso Intervals.icu l'app manda il totale per i passi, il minimo per il battito a riposo,
  l'ultimo valore per peso, grasso corporeo, VO2 max e pressione, la media per gli altri. Da
  Intervals.icu legge le attività che hanno un file e, se scegli tutto lo storico, i valori
  giornalieri degli ultimi due anni.
- **Polar** rende disponibili tramite API solo gli allenamenti caricati su Flow negli ultimi 30
  giorni, e solo da quando hai collegato l'account. Conviene impostare la sincronizzazione in
  automatico. Per lo storico più vecchio esporta i file da Polar Flow e usa la sorgente **File**.
- **GPX e KML** contengono solo il percorso: per gli allenamenti senza GPS non vengono creati
  (TCX e FIT sì).
- **Uso personale**: Client ID e Client Secret dei servizi, i loro token e la chiave di
  Intervals.icu restano sul telefono, nelle preferenze private dell'app.

## Togliere quello che è stato copiato

- **Health Connect / Samsung Health**: apri Health Connect, vai in Autorizzazioni app, scegli
  Sync-Health ed elimina i dati dell'app. Su Android 14 e successivi Health Connect è nelle Impostazioni
  di sistema; cerca «Health Connect». Poi controlla che i dati siano spariti anche da Samsung Health;
  se sono rimasti, cancellali lì.
- **Strava** e **Intervals.icu**: le attività create hanno la descrizione «Sincronizzato da …»;
  cancellale dal sito.
- **File**: cancellali dalla cartella che hai scelto.

## Compilare l'app

Apri la cartella con Android Studio e premi ▶ Run. Da terminale, nella cartella del progetto:

```powershell
.\gradlew assembleDebug
```

Serve il JDK 17 o successivo (Android Studio lo include) e l'Android SDK: se Gradle non lo trova,
indica la sua cartella nella variabile d'ambiente `ANDROID_HOME`. L'APK compilato è in
`app\build\outputs\apk\debug\app-debug.apk`.

### Accesso con un tocco (chiavi incorporate)

Per far accedere gli utenti a Strava, Oura, Polar e Withings solo con il loro account, senza chiavi
da copiare, chi compila l'app crea una volta le app sviluppatore dei servizi e mette le chiavi in
`chiavi.properties` (copia di `chiavi.properties.esempio`, esclusa dalla repository). Per i
servizi con le chiavi, nell'app resta solo **Accedi con …**, che apre il login nel browser del
telefono; per gli altri resta l'inserimento delle proprie chiavi.

Attenzione: le chiavi finiscono dentro l'APK, quindi chi lo scarica può estrarle. Strava,
finché non approva l'app sviluppatore, accetta un solo atleta: chi l'ha creata.

Nella repository:

- `app`: il codice dell'app, in Kotlin
- `esempi`: i file di esempio
- `emulatore`: lo script per provare l'app nell'emulatore sul PC
- `docs/oauth`: la pagina di ritorno per i collegamenti con Oura, Polar e Withings
