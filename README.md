<p align="center"><img src="grafica/icona.svg" width="120" alt="Icona di Sync-Train: un manubrio con le frecce del sync"></p>

# Sync-Train

**Porta in Samsung Health i tuoi allenamenti, anche quelli di anni fa: dagli orologi Zepp/Amazfit o da qualsiasi file .fit.**

Sync-Train è un'app Android che copia in Samsung Health i file degli allenamenti, con durata,
distanza, battito e percorso GPS. È gratis e non servono account né abbonamenti. Puoi usarla in due
modi:

- **Spostare gli allenamenti da Zepp a Samsung Health.** La guida qui sotto scarica dal tuo account
  Zepp tutta la cronologia, la trasforma in file .fit e la porta in Samsung Health: segui tutti i
  passi, dal primo.
- **Caricare in Samsung Health file .fit che hai già**, anche se non vengono da Zepp (vanno bene
  anche .gpx e .tcx). Mettili in una cartella sul PC e parti dal
  [passo 5](#5-copia-la-cartella-sul-telefono), usando la tua cartella al posto di
  `Allenamenti Zepp`. Al passo 7 ti serve la data del tuo allenamento più vecchio.

## Il percorso in breve

```
Zepp (orologio, app, server) → ZeppBridge sul PC → script → file .fit
  → telefono Android → Sync-Train → Health Connect → Samsung Health
```

| Passo | Dove | Cosa fai |
|---|---|---|
| [1](#1-prepara-il-pc) | PC, PowerShell | Installi Node.js, scarichi ZeppBridge e lo script di esportazione |
| [2](#2-accedi-a-zepp-in-zeppbridge) | ZeppBridge | Accedi al tuo account Zepp |
| [3](#3-scarica-tutta-la-cronologia) | ZeppBridge | Scarichi tutti gli allenamenti, anche i più vecchi (circa 20 minuti) |
| [4](#4-crea-i-file-fit) | PC, PowerShell | Trasformi gli allenamenti in file .fit |
| [5](#5-copia-la-cartella-sul-telefono) | PC → telefono | Copi i file sul telefono con il cavo USB |
| [6](#6-installa-sync-train-e-collega-samsung-health) | Telefono | Installi Sync-Train e gli dai i permessi |
| [7](#7-il-trucco-della-data-per-gli-allenamenti-vecchi) | Telefono, oppure PC con il cavo | Sblocchi gli allenamenti più vecchi di un mese, che Samsung Health altrimenti non legge |
| [8](#8-copia-gli-allenamenti) | Telefono | Copi gli allenamenti in Samsung Health con Sync-Train |
| [9](#9-controlla-in-samsung-health) | Samsung Health | Controlli che ci siano tutti |

Tutti i comandi della guida sono raccolti, in ordine, nel [riepilogo dei comandi](#riepilogo-dei-comandi).
Altro: [allenamenti nuovi e pulizia](#dopo-allenamenti-nuovi-e-pulizia) ·
[come funziona l'app](#come-funziona-lapp) · [limiti](#limiti) ·
[togliere quello che è stato copiato](#togliere-quello-che-è-stato-copiato) ·
[compilare l'app](#compilare-lapp).

## Cosa serve

- Un **PC Windows 10/11**. I comandi vanno in **PowerShell**: menu Start → scrivi `PowerShell` →
  apri **Windows PowerShell**, poi copia e incolla un blocco di comandi alla volta.
- Un **telefono Android 9 o successivo** con **Samsung Health**, e un **cavo USB** per collegarlo
  al PC.
- Solo se parti da Zepp: il tuo **account Zepp** con **email (o numero di telefono) e password**.
  Se in Zepp entri con Google, Apple, Facebook o Xiaomi, prima imposta una password: nell'app Zepp
  → **Profilo → Impostazioni → Account**.

## Guida passo passo

### 1. Prepara il PC

Servono due programmi:

- [ZeppBridge](https://github.com/lingcang728/ZeppBridge), un programma open source (non ufficiale
  di Zepp) che scarica dai server di Zepp tutti i dati del tuo account in un database sul PC;
- [Node.js](https://nodejs.org/) 24 o successivo, per lo script di questa repo che trasforma quel
  database in file .fit.

Installa Node.js:

```powershell
winget install OpenJS.NodeJS.LTS
```

**Chiudi e riapri PowerShell**, così trova Node.js. Poi incolla questo blocco: controlla la versione
di Node.js (deve dire `v24` o più), scarica l'ultima versione di ZeppBridge, la estrae nella
cartella `ZeppBridge` sul Desktop, ci mette accanto lo script e apre ZeppBridge.

```powershell
node --version
$zip = (Invoke-RestMethod https://api.github.com/repos/lingcang728/ZeppBridge/releases/latest).assets | Where-Object name -like 'ZeppBridge-*-Windows-Portable.zip'
curl.exe -L -o "$HOME\Downloads\$($zip.name)" $zip.browser_download_url
Expand-Archive "$HOME\Downloads\$($zip.name)" "$HOME\Desktop\ZeppBridge"
curl.exe -L -o "$HOME\Desktop\ZeppBridge\esporta-da-zeppbridge.mjs" https://raw.githubusercontent.com/luke24-git/Sync-Train/main/strumenti/zeppbridge/esporta-da-zeppbridge.mjs
Start-Process "$HOME\Desktop\ZeppBridge\ZeppBridge.exe"
```

ZeppBridge non è firmato: se Windows mostra "Windows ha protetto il PC", premi **Ulteriori
informazioni → Esegui comunque**. Le volte successive lo apri con un doppio clic su
`ZeppBridge.exe` nella cartella `ZeppBridge` del Desktop.

Preferisci il browser? Dalle [release di ZeppBridge](https://github.com/lingcang728/ZeppBridge/releases/latest)
scarica `ZeppBridge-<versione>-Windows-Portable.zip` (non la `-Legacy`) ed estrailo in una cartella
nuova `ZeppBridge` sul Desktop. Lo zip non contiene una cartella: con **Estrai tutto…** scrivi come
destinazione il percorso completo di `ZeppBridge`, altrimenti i file finiscono sparsi sul Desktop.
Nella stessa cartella salva lo [script](strumenti/zeppbridge/esporta-da-zeppbridge.mjs) (pulsante
**Download raw file**).

### 2. Accedi a Zepp in ZeppBridge

In ZeppBridge apri **Impostazioni → Account e dispositivi** e fai entrambi gli accessi:

1. **Ufficiale**: avvia l'accesso con l'account Zepp. Il browser apre la pagina di Zepp: accedi come
   al solito e approva. Quando il browser mostra "Autorizzazione completata", torna in ZeppBridge:
   deve risultare **Ufficiale connesso**.
2. **Dati avanzati**: premi **Connetti Dati avanzati** e accedi con **email (o telefono) e
   password** di Zepp. Deve risultare **Dati avanzati connesso**, con il tuo orologio riconosciuto.
   Sono i dati avanzati a portare tutti i tipi di allenamento e la cronologia vecchia: senza,
   arrivano solo le corse e le camminate più recenti.

Aspetta che finisca la prima sincronizzazione (ZeppBridge mostra l'avanzamento, per esempio 8/8).
Le etichette sono quelle di ZeppBridge 3.4.0 in italiano e possono cambiare un po' tra le versioni;
la guida di ZeppBridge è in
[docs/guides/connection.md](https://github.com/lingcang728/ZeppBridge/blob/main/docs/guides/connection.md).

### 3. Scarica tutta la cronologia

Di serie ZeppBridge recupera solo i mesi più recenti.

1. **Impostazioni → Archiviazione e memoria** → nel riquadro **Recupera cronologia precedente**
   premi **Dettagli**.
2. In **Recupera a partire da** scegli **Tutta la cronologia disponibile (fino a 10 anni)** (non
   "1 anno") e premi **Avvia il recupero**.
3. Lascia ZeppBridge aperto finché compare «Tutti i blocchi mensili nel registro sono stati
   elaborati». Nella prova, con 10 anni da controllare, ci sono voluti circa 20 minuti.
4. Controlla: **Panoramica** → riquadro **Registrazioni recenti** → **Allenamenti**. La lista si
   carica a pezzi: premi più volte il tasto **Fine** (End) finché in fondo compare «… caricati su …»
   con due numeri uguali. L'ultimo della lista è il tuo **primo** allenamento: controlla che sia
   quello che ricordi.
5. Chiudi la finestra di ZeppBridge (resta acceso vicino all'orologio di Windows: allo script non
   dà fastidio).

### 4. Crea i file .fit

Lo script legge il database di ZeppBridge senza modificarlo e crea la cartella `Allenamenti Zepp`
sul Desktop:

```powershell
node "$HOME\Desktop\ZeppBridge\esporta-da-zeppbridge.mjs" "$HOME\Desktop\ZeppBridge\data" "$HOME\Desktop\Allenamenti Zepp"
```

Nella cartella trovi un file **.fit** per ogni allenamento, con battito, percorso GPS, cadenza e
dislivello se l'orologio li ha registrati, e `riepilogo_allenamenti.csv`, una riga per allenamento
da aprire con Excel (serve solo a te).

Lo script finisce scrivendo la **data del primo allenamento**, per esempio
`Data del primo allenamento: 2024-01-12`: **annotala**, serve al [passo 7](#7-il-trucco-della-data-per-gli-allenamenti-vecchi).

- Per esportare solo fino a un certo giorno (compreso) aggiungi in fondo al comando
  `--fino AAAA-MM-GG`, per esempio `--fino 2025-12-31`.
- Se lo script dice `Non trovo ...\zepp.db`: quando non può scrivere accanto a `ZeppBridge.exe`,
  ZeppBridge tiene i dati in `%APPDATA%\zeppbridge\ZeppBridge\data`. Nel comando, al posto del
  secondo percorso scrivi `"$env:APPDATA\zeppbridge\ZeppBridge\data"`.

### 5. Copia la cartella sul telefono

1. Collega il telefono al PC con il cavo e sbloccalo. Apri le notifiche, tocca quella dell'USB e
   scegli **Trasferimento file**.
2. Sul PC apri **Esplora file → Questo PC → [il tuo telefono] → Spazio di archiviazione interno →
   Download**.
3. Trascina lì la cartella **`Allenamenti Zepp`** dal Desktop. Deve stare **dentro** Download come
   cartella, non con i file sciolti: Android non lascia scegliere la cartella Download intera.

Se il telefono si apre vuoto o la notifica dell'USB non c'è (succede con il telefono in "solo
ricarica"): Impostazioni → **Opzioni sviluppatore → Configurazione USB predefinita → Trasferimento
di file/Android Auto**. Le Opzioni sviluppatore compaiono toccando 7 volte **Numero build** in
Impostazioni → **Info sul telefono → Informazioni sul software**.

### 6. Installa Sync-Train e collega Samsung Health

Dal telefono apri l'[ultima release di Sync-Train](https://github.com/luke24-git/Sync-Train/releases/latest),
scarica **Sync-Train.apk** e aprilo. Android chiede di consentire l'installazione da quella fonte:
consenti e installa.

Se Android dice **App non installata**, il file si è scaricato male (succede se lo scarichi mentre
la release viene aggiornata): cancellalo da Download con l'app **File**, aspetta qualche minuto e
riscaricalo. Se hai già Sync-Train non disinstallarla: la nuova versione si installa sopra.

Apri Sync-Train e completa i primi due riquadri; il numero di ognuno diventa una ✓ verde.

1. **Consenti l'accesso** → **Consenti** → attiva **Consenti tutto** → **Consenti**. Così
   Sync-Train può scrivere in Health Connect.
2. **Collega Samsung Health** → **Apri l'impostazione**. Si apre Health Connect sulla pagina di
   **Samsung Health** (in alto c'è il suo logo, non quello di Sync-Train): attiva **Consenti tutto**
   (deve essere acceso almeno **Esercizio fisico**) e torna indietro.

**Non copiare ancora gli allenamenti.** Samsung Health permette di aggiungere solo gli allenamenti
fino a un mese circa prima del giorno in cui gli hai dato i permessi: se copi adesso, vede solo
quelli recenti. Prima fai il trucco della data (passo 7), poi copi (passo 8).

### 7. Il trucco della data per gli allenamenti vecchi

**Perché serve.** Health Connect lascia leggere a Samsung Health solo i dati fino a **30 giorni
prima** del momento in cui gli hai dato i permessi. Lo vedi in fondo alla pagina di Samsung Health
in Health Connect:

> Samsung Health può leggere i dati aggiunti dopo il giorno …

Per i dati più vecchi un'app deve chiedere il permesso **"Accesso ai dati passati"**, e Samsung
Health (provato con la versione 7.1.4) non lo chiede. Però Health Connect calcola quella data
dall'**orologio del telefono** nel momento in cui concedi i permessi.

**Cosa fai.** Porti indietro la data del telefono al giorno del **primo allenamento** (quello del
passo 4), spegni e riaccendi i permessi di Samsung Health e rimetti la data giusta. Health Connect
toglie altri 30 giorni, quindi anche il primo allenamento è coperto.

**Come: scegli uno dei due modi.** Il risultato è lo stesso; se non sai quale scegliere, usa il
modo A.

- **[Modo A: dal telefono](#modo-a-dal-telefono).** Cambi la data a mano nelle impostazioni del
  telefono. Non serve il PC.
- **[Modo B: dal PC, con il cavo USB](#modo-b-dal-pc-con-il-cavo-usb).** La data la cambiano i
  comandi in PowerShell; serve attivare il debug USB sul telefono. L'interruttore dei permessi lo
  tocchi comunque sul telefono, perché Health Connect non accetta tocchi dal PC.

#### Modo A: dal telefono

1. **Chiudi Samsung Health**, così non scrive nulla mentre la data è sbagliata: Impostazioni →
   **App → Samsung Health → Arresto forzato**.
2. Impostazioni → **Gestione generale → Data e ora**: spegni **Data e ora automatiche** e imposta
   come data quella del primo allenamento.
3. In Sync-Train, riquadro 2, premi **Apri l'impostazione**: **spegni "Consenti tutto"** (se chiede
   di eliminare anche i dati rispondi **no**), poi **riaccendilo**.
4. Torna in **Data e ora** e riaccendi **Data e ora automatiche**.
5. Controlla in fondo alla pagina di Samsung Health in Health Connect: ora la data è un mese prima
   di quella che hai impostato (con `2024-01-12`: 13 dicembre 2023) e resta anche con la data
   giusta. Se c'è ancora quella vecchia, al punto 3 non hai spento e riacceso "Consenti tutto"
   mentre la data era indietro.

#### Modo B: dal PC, con il cavo USB

1. Sul telefono attiva il **debug USB**: Impostazioni → **Info sul telefono → Informazioni sul
   software** → tocca 7 volte **Numero build**; poi Impostazioni → **Opzioni sviluppatore** →
   attiva **Debug USB**.
2. Sul PC installa gli strumenti Android, poi **chiudi e riapri PowerShell**:

   ```powershell
   winget install Google.PlatformTools
   ```

3. Collega il telefono, tocca **Consenti** sulla richiesta di debug USB e controlla che il telefono
   compaia nella lista come `device`:

   ```powershell
   adb devices
   ```

4. Chiudi Samsung Health e porta indietro la data (al posto di `AAAA-MM-GG` scrivi la data del
   primo allenamento); l'ultimo comando deve mostrare quella data:

   ```powershell
   $data = "AAAA-MM-GG"
   adb shell am force-stop com.sec.android.app.shealth
   adb shell settings put global auto_time 0
   adb shell cmd alarm set-time ([DateTimeOffset]::new([datetime]"$data 12:00").ToUnixTimeMilliseconds())
   adb shell date
   ```

5. Sul telefono, in Sync-Train, riquadro 2, premi **Apri l'impostazione**: **spegni "Consenti
   tutto"** (se chiede di eliminare anche i dati rispondi **no**), poi **riaccendilo**.
6. Sul PC rimetti la data automatica; l'ultimo comando deve mostrare la data di oggi:

   ```powershell
   adb shell settings put global auto_time 1
   adb shell date
   ```

7. Sul telefono controlla in fondo alla pagina di Samsung Health in Health Connect: ora la data è
   un mese prima di quella che hai impostato (con `2024-01-12`: 13 dicembre 2023). Se c'è ancora
   quella vecchia, al punto 5 non hai spento e riacceso "Consenti tutto".

In tutti e due i modi, mentre la data è sbagliata alcune app (banca, notifiche) possono lamentarsi:
tornano a posto appena la data è di nuovo automatica.

Provato il 9 dicembre 2026 su un Galaxy A54 con Samsung Health 7.1.4: senza il trucco Samsung
Health mostrava solo le 9 sessioni dell'ultimo mese; con il trucco, tutti i 199 allenamenti di tre
anni (95 nel 2024, 56 nel 2025, 48 nel 2026), come i file.

### 8. Copia gli allenamenti

In Sync-Train, riquadro 3 **Copia i file** → **Cartella** (si apre la memoria del telefono, con il
suo nome in alto) → **Download → Allenamenti Zepp** → **Usa questa cartella** → **Consenti**. L'app
mostra quanti allenamenti ha trovato: premi **Copia in Samsung Health** e aspetta il messaggio
verde ("Copiati … allenamenti in Health Connect").

### 9. Controlla in Samsung Health

Apri Samsung Health → tocca il riquadro **Esercizio** ("Allenamenti settimana") → scheda **Mesi**.
Per cambiare anno tocca l'anno in alto, gira la rotella e premi **Fatto**. Le **Sessioni** di ogni
anno devono essere tante quante i file .fit di quell'anno. Per contarli sul PC:

```powershell
Get-ChildItem "$HOME\Desktop\Allenamenti Zepp\*.fit" | Group-Object { $_.Name.Substring(0,4) } | Select-Object Name, Count
```

Samsung Health legge da Health Connect quando lo apri: se mancano allenamenti, lascialo aperto
qualche minuto e riprova.

## Riepilogo dei comandi

Tutti i comandi PowerShell della guida, nell'ordine in cui servono. Non incollarli tutti insieme:
esegui un pezzo alla volta e fermati dove una riga `# →` dice di fare qualcos'altro.

```powershell
# 1. Prepara il PC
winget install OpenJS.NodeJS.LTS
# → chiudi e riapri PowerShell
node --version
$zip = (Invoke-RestMethod https://api.github.com/repos/lingcang728/ZeppBridge/releases/latest).assets | Where-Object name -like 'ZeppBridge-*-Windows-Portable.zip'
curl.exe -L -o "$HOME\Downloads\$($zip.name)" $zip.browser_download_url
Expand-Archive "$HOME\Downloads\$($zip.name)" "$HOME\Desktop\ZeppBridge"
curl.exe -L -o "$HOME\Desktop\ZeppBridge\esporta-da-zeppbridge.mjs" https://raw.githubusercontent.com/luke24-git/Sync-Train/main/strumenti/zeppbridge/esporta-da-zeppbridge.mjs
Start-Process "$HOME\Desktop\ZeppBridge\ZeppBridge.exe"
# → passi 2 e 3 in ZeppBridge: accedi, scarica tutta la cronologia, chiudi la finestra

# 4. Crea i file .fit (annota la data del primo allenamento che scrive alla fine)
node "$HOME\Desktop\ZeppBridge\esporta-da-zeppbridge.mjs" "$HOME\Desktop\ZeppBridge\data" "$HOME\Desktop\Allenamenti Zepp"
# → passi 5 e 6: copia la cartella sul telefono, installa Sync-Train e dagli i permessi (non copiare ancora)

# 7. Trucco della data, solo con il modo B (dal PC). Con il modo A (dal telefono) salta questo blocco
# → sul telefono attiva il debug USB
winget install Google.PlatformTools
# → chiudi e riapri PowerShell, collega il telefono e tocca Consenti sulla richiesta di debug USB
adb devices
$data = "AAAA-MM-GG"   # la data del primo allenamento
adb shell am force-stop com.sec.android.app.shealth
adb shell settings put global auto_time 0
adb shell cmd alarm set-time ([DateTimeOffset]::new([datetime]"$data 12:00").ToUnixTimeMilliseconds())
adb shell date
# → sul telefono: spegni e riaccendi "Consenti tutto" nella pagina di Samsung Health in Health Connect
adb shell settings put global auto_time 1
adb shell date

# → passo 8, con tutti e due i modi: in Sync-Train copia gli allenamenti

# 9. Conta i file .fit per anno, da confrontare con Samsung Health
Get-ChildItem "$HOME\Desktop\Allenamenti Zepp\*.fit" | Group-Object { $_.Name.Substring(0,4) } | Select-Object Name, Count

# Alla fine, se vuoi: scollega ZeppBridge dall'account Zepp
# → prima in ZeppBridge: Impostazioni → Account e dispositivi → Disconnetti → Esci
Stop-Process -Name ZeppBridge
cmdkey /list | Select-String "target=(\S*zeppbridge\.app)" | ForEach-Object { cmdkey /delete:$($_.Matches[0].Groups[1].Value) }
Remove-Item "$HOME\Desktop\ZeppBridge\data\official.json"
```

## Dopo: allenamenti nuovi e pulizia

**Allenamenti nuovi.** Apri ZeppBridge e aggiorna i dati, poi rifai i passi
[4](#4-crea-i-file-fit), [5](#5-copia-la-cartella-sul-telefono) e
[8](#8-copia-gli-allenamenti). Quelli già copiati non vengono doppiati e il trucco della data non
va rifatto.

**Sul telefono.**

- **Non disinstallare Sync-Train**: gli allenamenti copiati in Health Connect risultano suoi, e
  serve per copiare quelli nuovi senza ridare i permessi. Se l'hai disinstallata, gli allenamenti
  restano in Health Connect: reinstallala (passo 6) e ridai i permessi dal riquadro 1.
- La cartella `Allenamenti Zepp` sul telefono puoi cancellarla: Sync-Train legge i file solo mentre
  copia. Tieni quella sul PC come copia di sicurezza.
- Se hai attivato il debug USB, spegnilo: Impostazioni → **Opzioni sviluppatore → Debug USB**. Se
  al passo 5 hai cambiato la **Configurazione USB predefinita**, puoi rimetterla su **Solo ricarica
  smartphone**.

**Scollegare ZeppBridge dal tuo account Zepp.** In ZeppBridge: **Impostazioni → Account e
dispositivi → Disconnetti → Esci**. Nella 3.4.0 questo toglie solo i **Dati avanzati**: l'accesso
**Ufficiale** non ha un pulsante. Per toglierlo chiudi ZeppBridge, elimina le sue credenziali di
Windows (le voci `official:…com.zeppbridge.app` in **Gestione credenziali → Credenziali di
Windows**) e il file `official.json`:

```powershell
Stop-Process -Name ZeppBridge
cmdkey /list | Select-String "target=(\S*zeppbridge\.app)" | ForEach-Object { cmdkey /delete:$($_.Matches[0].Groups[1].Value) }
Remove-Item "$HOME\Desktop\ZeppBridge\data\official.json"
```

I dati già scaricati restano nella cartella `ZeppBridge` finché non la cancelli.

## Come funziona l'app

Sync-Train legge i file di allenamento sul telefono Android e li scrive in **Health Connect**, da cui
Samsung Health li prende. Legge:

- **file di singoli allenamenti**: **.fit**, **.gpx**, **.tcx** (anche compressi **.gz**), da
  qualsiasi provenienza, con sport, orari, durata, distanza, calorie e, se il file li contiene,
  **percorso GPS**, **battito** e dislivello;
- lo **zip con tutti i dati di Zepp** (protetto da password), che però ha solo il riepilogo di ogni
  allenamento, senza GPS né battito.

Nel riquadro 3, **Cartella** legge tutti i file di una cartella (una sottocartella, non Download
intera); **File** legge solo quelli che scegli, o lo zip di Zepp. Lo zip si chiede dall'app Zepp:
**Profilo → Impostazioni → Account → Esporta dati**. Zepp mostra una **password** (annotala) e manda
per email il link al file, a volte dopo ore o giorni.

Gli allenamenti già presenti non vengono doppiati: ricopiare gli stessi file li riscrive invece di
duplicarli.

Serve Android 9 o successivo. Fino ad Android 13 serve anche l'app Health Connect dal Play Store
(l'app te la propone); da Android 14 è già nel sistema.

## Limiti

- Samsung Health decide quali dati prendere da Health Connect e può cambiare da una versione
  all'altra ([FAQ Samsung](https://developer.samsung.com/health/health-connect-faq.html)).
- Gli allenamenti nuovi non arrivano da soli: ricopia i file nuovi (o tutta la cartella, i già
  copiati non vengono doppiati).
- Il riquadro 2: da Android 14 risulta a posto appena Samsung Health può leggere gli allenamenti;
  fino ad Android 13 solo quando Samsung Health ha scritto qualcosa in Health Connect.
- Lo script di esportazione legge il database di ZeppBridge: se una versione futura di ZeppBridge
  lo cambia, va aggiornato lo script.
- Il formato dello zip di Zepp non è documentato: Sync-Train riconosce le colonne dalle
  intestazioni. Se Zepp lo cambia, va aggiornata l'app.

## Togliere quello che è stato copiato

Apri Health Connect → tocca **Sync-Train** tra le app (o in **Visualizza altre app per la
salute**) → **Visualizza i dati dell'app** → icona del cestino in alto (**Entra a eliminazione**) →
**Seleziona tutto** → di nuovo il cestino → **Elimina**. Nella stessa finestra puoi spuntare anche
«rimuovi tutte le autorizzazioni». Poi controlla Samsung Health: nella prova ha tolto da solo gli
allenamenti; se sono rimasti lì, cancellali da Samsung Health.

## Compilare l'app

Apri la cartella con Android Studio e premi ▶ Run. Da terminale, nella cartella del progetto:

```powershell
.\gradlew assembleDebug
```

Serve il JDK 17 o successivo (Android Studio lo include) e l'Android SDK. L'APK compilato è in
`app\build\outputs\apk\debug\app-debug.apk`.
