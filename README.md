<p align="center"><img src="grafica/icona.svg" width="120" alt="Icona di Sync-Train: un manubrio con le frecce del sync"></p>

# Sync-Train

**Importa in Samsung Health gli allenamenti fatti con gli orologi Zepp/Amazfit, anche quelli di anni fa.**

Metti sul telefono Android i file dei tuoi allenamenti (.fit, .gpx o .tcx): Sync-Train li passa a
Samsung Health, con durata, distanza, battito e percorso GPS. È gratis e non servono account né
abbonamenti. La guida qui sotto spiega passo passo come avere quei file dal tuo account Zepp, anche
se l'app Zepp la usi sull'iPhone.

- [Guida completa da zero: dall'orologio Zepp a Samsung Health](#guida-completa-da-zero-dallorologio-zepp-a-samsung-health)
- [Come funziona l'app](#come-funziona-lapp)
- [Come si usa l'app](#come-si-usa-lapp)
- [Samsung Health vede solo l'ultimo mese? Il trucco della data](#samsung-health-vede-solo-lultimo-mese-il-trucco-della-data)
- [Limiti](#limiti) · [Togliere quello che è stato copiato](#togliere-quello-che-è-stato-copiato) · [Compilare l'app](#compilare-lapp)

## Guida completa da zero: dall'orologio Zepp a Samsung Health

Questa guida porta **tutta la cronologia** degli allenamenti del tuo orologio Zepp/Amazfit, con
battito e percorso GPS, dentro Samsung Health. Il percorso è:

```
orologio → app Zepp → (internet) → ZeppBridge sul PC → file .fit
        → telefono Android → Sync-Train → Health Connect → Samsung Health
```

### Cosa serve

- Un **PC Windows 10/11** (i comandi della guida sono per **PowerShell**: menu Start → scrivi
  `PowerShell` → apri **Windows PowerShell**).
- Un **telefono Android** con **Samsung Health**, e un **cavo USB** per collegarlo al PC.
- Il tuo **account Zepp** con **email (o numero di telefono) e password**. Se in Zepp entri con
  Google, Apple, Facebook o Xiaomi, prima imposta una password: nell'app Zepp →
  **Profilo → Impostazioni → Account**.

### 1. Scarica e apri ZeppBridge

[ZeppBridge](https://github.com/lingcang728/ZeppBridge) è un programma open source per PC che
scarica dai server di Zepp tutti i dati del tuo account in un database sul PC. Non è un prodotto
ufficiale di Zepp.

1. Apri le [release di ZeppBridge](https://github.com/lingcang728/ZeppBridge/releases/latest) e
   scarica **`ZeppBridge-<versione>-Windows-Portable.zip`** (non la versione "Legacy"). Il browser
   lo salva nella cartella **Download**.
2. Lo zip non contiene una cartella, solo i programmi: va estratto in una cartella nuova sul
   Desktop. In PowerShell (cambia `3.4.0` con la tua versione):

   ```powershell
   Expand-Archive "$HOME\Downloads\ZeppBridge-3.4.0-Windows-Portable.zip" "$HOME\Desktop\ZeppBridge-3.4.0-Windows-Portable"
   ```

   Ottieni sul Desktop la cartella `ZeppBridge-3.4.0-Windows-Portable` con dentro `ZeppBridge.exe`.
   Con **Estrai tutto…** di Windows funziona lo stesso, ma come destinazione scrivi il percorso
   completo di quella cartella: se scegli solo il Desktop, i file finiscono sparsi sul Desktop.
3. Apri **`ZeppBridge.exe`**. ZeppBridge non è firmato: se Windows mostra "Windows ha protetto il
   PC", premi **Ulteriori informazioni → Esegui comunque**.

### 2. Accedi al tuo account Zepp in ZeppBridge

In ZeppBridge apri **Impostazioni → Account e dispositivi**. Servono entrambi gli accessi:

1. **Ufficiale**: avvia l'accesso con l'account Zepp. Si apre il browser sulla pagina di Zepp:
   accedi come fai di solito e approva. Quando il browser mostra "Autorizzazione completata",
   torna in ZeppBridge: deve risultare **Ufficiale connesso**.
2. **Dati avanzati**: premi **Connetti Dati avanzati** e accedi con **email (o telefono) e
   password** di Zepp. Deve risultare **Dati avanzati connesso**, con il tuo orologio riconosciuto.
   Sono i dati avanzati a scaricare **tutti i tipi di allenamento** e la **cronologia vecchia**:
   senza, arrivano solo le corse e le camminate più recenti.

Aspetta che la prima sincronizzazione finisca (ZeppBridge mostra l'avanzamento, per esempio 8/8).
Le etichette sono quelle della versione 3.4.0 in italiano e possono cambiare un po' tra le
versioni; la guida di ZeppBridge è in
[docs/guides/connection.md](https://github.com/lingcang728/ZeppBridge/blob/main/docs/guides/connection.md).

### 3. Scarica tutta la cronologia

Di serie ZeppBridge recupera solo i mesi più recenti.

1. **Impostazioni → Archiviazione e memoria**: nel riquadro **Recupera cronologia precedente**
   premi **Dettagli**.
2. In **Recupera a partire da** scegli **Tutta la cronologia disponibile (fino a 10 anni)** (non
   "1 anno"), poi premi **Avvia il recupero**.
3. Lascia ZeppBridge aperto finché ha finito: sotto compare «Tutti i blocchi mensili nel registro
   sono stati elaborati». Nella prova, con 10 anni da controllare, ci sono voluti circa 20 minuti.
4. Controlla gli allenamenti: **Panoramica** → nel riquadro **Registrazioni recenti** premi
   **Allenamenti**. La lista si carica a pezzi: premi più volte il tasto **Fine** (End) finché in
   fondo compare «… caricati su …» con due numeri uguali. L'ultimo della lista è il **primo**
   allenamento: controlla che sia quello che ricordi.
5. Chiudi la finestra di ZeppBridge (resta acceso vicino all'orologio di Windows: allo script non
   dà fastidio).

### 4. Installa Node.js e scarica questa repo

Lo script che crea i file `.fit` è in questa repo e gira con [Node.js](https://nodejs.org/)
(versione 24 o successiva). In PowerShell:

```powershell
winget install OpenJS.NodeJS.LTS
winget install Git.Git
```

Chiudi e riapri PowerShell, poi controlla e scarica la repo sul Desktop:

```powershell
node --version
cd "$HOME\Desktop"
git clone https://github.com/luke24-git/Sync-Train.git
```

`node --version` deve dire `v24` o più. Senza Git: dalla pagina della repo premi **Code →
Download ZIP** ed estrai lo zip sul Desktop (la cartella si chiamerà `Sync-Train-main`: usa quel
nome nei comandi sotto).

### 5. Crea i file .fit degli allenamenti

Lo script legge (senza modificarlo) il database di ZeppBridge, `data\zepp.db`, e scrive in una
cartella:

- un file **`.fit`** per ogni allenamento, con battito, percorso GPS, cadenza e dislivello se
  l'orologio li ha registrati;
- **`riepilogo_allenamenti.csv`**: una riga per allenamento, da aprire con Excel (serve solo a te,
  Sync-Train non lo usa).

In PowerShell (cambia `3.4.0` con la tua versione di ZeppBridge):

```powershell
cd "$HOME\Desktop\Sync-Train"
node strumenti\zeppbridge\esporta-da-zeppbridge.mjs "$HOME\Desktop\ZeppBridge-3.4.0-Windows-Portable\data" "$HOME\Desktop\Allenamenti Zepp"
```

Alla fine lo script scrive quanti allenamenti ha esportato e la **data del primo allenamento**:
annotala, serve al [punto 9](#9-fai-leggere-a-samsung-health-anche-gli-allenamenti-vecchi).

- Per esportare solo fino a un certo giorno (compreso) aggiungi in fondo `--fino AAAA-MM-GG`, per
  esempio `--fino 2025-12-31`.
- Se lo script non trova il database: con la versione portable è nella cartella `data` accanto a
  `ZeppBridge.exe`; se ZeppBridge non può scrivere lì usa `%APPDATA%\zeppbridge\ZeppBridge\data`
  (in quel caso scrivi `"$env:APPDATA\zeppbridge\ZeppBridge\data"` al posto del primo percorso).
- ZeppBridge ha anche una sua esportazione FIT dalla lista degli allenamenti. Questa guida è stata
  provata con lo script.

### 6. Copia la cartella sul telefono

1. Collega il telefono al PC con il cavo e sbloccalo. Apri le notifiche, tocca quella dell'USB e
   scegli **Trasferimento file**. Se la notifica non c'è (nella prova, con il telefono in "solo
   ricarica", non compariva): Impostazioni → **Opzioni sviluppatore** → **Configurazione USB
   predefinita** → **Trasferimento di file/Android Auto**. Le Opzioni sviluppatore si attivano
   toccando 7 volte **Numero build** (vedi il [trucco dal PC](#dal-pc-con-il-cavo-usb), punto 1).
2. Sul PC apri **Esplora file → Questo PC → [il tuo telefono] → Spazio di archiviazione interno →
   Download**. Se il telefono si apre vuoto, non è in Trasferimento file.
3. Trascina lì la cartella **`Allenamenti Zepp`** dal Desktop.

Va messa **dentro** Download (non sciolta in Download): Android non lascia scegliere la cartella
Download intera.

### 7. Installa Sync-Train sul telefono

Dal telefono apri l'[ultima release di Sync-Train](https://github.com/luke24-git/Sync-Train/releases/latest),
scarica **Sync-Train.apk** e aprilo. Android chiede di consentire l'installazione da quella fonte:
consenti e installa.

Se Android dice **App non installata**, il file si è scaricato male (succede se lo scarichi
mentre la release viene aggiornata). Cancellalo da Download con l'app **File**, aspetta qualche
minuto e scaricalo di nuovo. Se hai già Sync-Train non disinstallarla: la nuova versione si
installa sopra.

### 8. Copia gli allenamenti con Sync-Train

Apri Sync-Train e segui i tre riquadri (dettagli in [Come si usa l'app](#come-si-usa-lapp)):

1. **Consenti l'accesso** → **Consenti** → attiva **Consenti tutto** → **Consenti**.
2. **Collega Samsung Health** → **Apri l'impostazione** → nella pagina di Samsung Health attiva
   **Consenti tutto**, poi torna indietro.
3. **Copia i file** → **Cartella** (si apre la memoria del telefono, con il suo nome in alto) →
   apri **Download → Allenamenti Zepp** → **Usa questa cartella** → **Consenti**. L'app mostra quanti allenamenti ha trovato: premi **Copia in Samsung
   Health** e aspetta il messaggio verde ("Copiati … allenamenti in Health Connect").

### 9. Fai leggere a Samsung Health anche gli allenamenti vecchi

Health Connect lascia leggere a Samsung Health solo i dati dell'ultimo mese circa: senza questo
punto in Samsung Health compaiono solo gli allenamenti recenti. Segui
[il trucco della data](#samsung-health-vede-solo-lultimo-mese-il-trucco-della-data) usando la
**data del primo allenamento** che ha scritto lo script al punto 5. Alla fine ricopia con
Sync-Train come al punto 8.

### 10. Controlla in Samsung Health

Apri Samsung Health → tocca il riquadro **Esercizio** ("Allenamenti settimana") → scheda **Mesi**.
Per cambiare anno tocca l'anno in alto, gira la rotella dell'anno e premi **Fatto**. Il numero di
**Sessioni** di ogni anno deve essere uguale al numero di file `.fit` di quell'anno. Per contarli
sul PC:

```powershell
Get-ChildItem "$HOME\Desktop\Allenamenti Zepp\*.fit" | Group-Object { $_.Name.Substring(0,4) } | Select-Object Name, Count
```

Samsung Health legge da Health Connect quando lo apri: se mancano allenamenti, lascialo aperto
qualche minuto e riprova.

### 11. Alla fine

- Per scollegare ZeppBridge dal tuo account Zepp: **Impostazioni → Account e dispositivi →
  Disconnetti → Esci**. Nella 3.4.0 questo toglie solo i **Dati avanzati**: l'accesso **Ufficiale**
  resta connesso e non ha un pulsante. Per toglierlo chiudi del tutto ZeppBridge, elimina le sue
  credenziali di Windows (le voci `official:…com.zeppbridge.app` in **Gestione credenziali →
  Credenziali di Windows**) e cancella il file `official.json`. In PowerShell:

  ```powershell
  Stop-Process -Name ZeppBridge
  cmdkey /list | Select-String "target=(\S*zeppbridge\.app)" | ForEach-Object { cmdkey /delete:$($_.Matches[0].Groups[1].Value) }
  Remove-Item "$HOME\Desktop\ZeppBridge-3.4.0-Windows-Portable\data\official.json"
  ```

  I dati già scaricati restano sul PC finché non cancelli la cartella di ZeppBridge.
- Se hai attivato il debug USB per il trucco della data, spegnilo: **Impostazioni → Opzioni
  sviluppatore → Debug USB**. Se al punto 6 hai cambiato la **Configurazione USB predefinita**,
  puoi rimetterla su **Solo ricarica smartphone**.
- **Non disinstallare Sync-Train**: tienila sul telefono anche dopo aver finito. Gli allenamenti
  copiati sono suoi in Health Connect, e serve per copiare quelli nuovi senza ridare i permessi.
  Se l'hai disinstallata, gli allenamenti copiati restano in Health Connect:
  reinstallala (punto 7), aprila e ridai i permessi dal riquadro 1.
- La cartella `Allenamenti Zepp` sul telefono invece puoi cancellarla: Sync-Train legge i file solo
  mentre copia. Tieni la cartella sul PC come copia di sicurezza.
- Per gli allenamenti nuovi: in ZeppBridge aggiorna i dati, rifai i punti 5, 6 e 8. Quelli già
  copiati non vengono doppiati e il trucco della data non va rifatto.

## Come funziona l'app

Sync-Train legge i tuoi file di allenamento sul telefono Android e li scrive in **Health
Connect**, da cui Samsung Health li prende. Legge:

- **file di singoli allenamenti**: **.fit**, **.gpx**, **.tcx** (anche compressi **.gz**). Hanno
  tutto: sport, orari, durata, distanza, calorie e, se il file li contiene, **percorso GPS**,
  **battito** e dislivello;
- lo **zip con tutti i dati di Zepp** (protetto da password), che però ha solo il riepilogo di ogni
  allenamento, senza GPS né battito;
- l'esportazione di **Salute** di Apple.

Gli allenamenti già presenti non vengono doppiati: ricopiare gli stessi file li riscrive invece di
duplicarli.

Serve Android 9 o successivo. Fino ad Android 13 serve anche l'app Health Connect dal Play Store
(l'app te la propone); da Android 14 è già nel sistema.

## Come si usa l'app

L'app ha tre riquadri; il numero diventa una ✓ verde quando il riquadro è fatto.

1. **Consenti l'accesso**: premi **Consenti** e consenti tutto. Così Sync-Train può scrivere in
   Health Connect.
2. **Collega Samsung Health**: premi **Apri l'impostazione**. Si apre Health Connect sulla pagina
   di **Samsung Health** (in alto c'è il suo logo, non quello di Sync-Train): attiva **Consenti
   tutto**. Tra i dati che può leggere deve essere acceso almeno **Esercizio fisico**.
3. **Copia i file**: premi **Cartella** e scegli la cartella con i file (non la cartella Download
   intera: una sua sottocartella), oppure **File** per sceglierne alcuni o lo zip di Zepp. L'app
   mostra quanti allenamenti ha trovato; premi **Copia in Samsung Health**. Poi apri Samsung
   Health: prende gli allenamenti da Health Connect quando si apre, a volte dopo qualche minuto.

Non hai i file .fit? Oltre a [ZeppBridge](#guida-completa-da-zero-dallorologio-zepp-a-samsung-health)
c'è l'esportazione dell'app Zepp: **Profilo → Impostazioni → Account → Esporta dati**. Zepp mostra
una **password** (annotala) e manda per email il link a un file .zip, a volte dopo ore o giorni.
Quello zip però ha solo il riepilogo degli allenamenti.

## Samsung Health vede solo l'ultimo mese? Il trucco della data

Health Connect lascia leggere a un'app solo i dati **fino a 30 giorni prima** del momento in cui le
hai dato i permessi. Per quelli più vecchi l'app deve chiedere il permesso **"Accesso ai dati
passati"**, e Samsung Health (provato con la versione 7.1.4) non lo chiede. Lo vedi in fondo alla
pagina di Samsung Health in Health Connect:

> Samsung Health può leggere i dati aggiunti dopo il giorno …

con una data di circa un mese fa. Così Samsung Health prende solo gli allenamenti recenti, anche se
in Health Connect ci sono tutti.

Health Connect calcola quella data **dall'orologio del telefono nel momento in cui concedi i
permessi**. Quindi basta ridare i permessi a Samsung Health con la data del telefono spostata
indietro, alla **data del tuo primo allenamento** (lo script di ZeppBridge la scrive alla fine).
Health Connect toglie poi 30 giorni, quindi quel giorno è già coperto.

### Dal telefono

1. **Chiudi Samsung Health**: Impostazioni → **App → Samsung Health → Arresto forzato**, così non
   scrive nulla mentre la data è sbagliata.
2. Impostazioni → **Gestione generale → Data e ora**: spegni **Data e ora automatiche** e imposta
   come data quella del **primo allenamento**.
3. In Sync-Train premi **Apri l'impostazione** (o apri Health Connect → **Samsung Health**):
   **spegni "Consenti tutto"**; se chiede di eliminare anche i dati rispondi **no**. Poi
   **riaccendi "Consenti tutto"**.
4. Torna in **Data e ora** e riaccendi **Data e ora automatiche**.
5. In fondo alla pagina di Samsung Health in Health Connect ora c'è una data di un mese prima di
   quella che hai impostato, e resta anche con la data giusta. Prima del punto 3 quella riga mostra
   ancora la data vecchia anche se il telefono è già indietro: è normale, cambia solo quando spegni
   e riaccendi "Consenti tutto".
6. In Sync-Train scegli di nuovo la cartella e premi **Copia in Samsung Health**: gli allenamenti
   vengono riscritti, così Samsung Health li legge come nuovi. Poi apri Samsung Health.

Mentre la data è sbagliata alcune app (banca, notifiche) possono lamentarsi: tornano a posto appena
la data è di nuovo automatica.

### Dal PC, con il cavo USB

Se preferisci, data e Samsung Health si gestiscono dal PC; gli interruttori di Health Connect vanno
comunque toccati a mano sul telefono, perché Health Connect non accetta tocchi simulati.

1. Sul telefono attiva il **debug USB**: Impostazioni → **Info sul telefono → Informazioni sul
   software** → tocca **Numero build** 7 volte; poi Impostazioni → **Opzioni sviluppatore** →
   attiva **Debug USB**.
2. Sul PC installa gli strumenti Android e riapri PowerShell:

   ```powershell
   winget install Google.PlatformTools
   ```

3. Collega il telefono, tocca **Consenti** sulla richiesta di debug USB e controlla che si veda:

   ```powershell
   adb devices
   ```

4. Chiudi Samsung Health e porta la data al giorno del primo allenamento (sostituisci
   `AAAA-MM-GG`):

   ```powershell
   $data = "AAAA-MM-GG"
   adb shell am force-stop com.sec.android.app.shealth
   adb shell settings put global auto_time 0
   adb shell cmd alarm set-time ([DateTimeOffset]::new([datetime]"$data 12:00").ToUnixTimeMilliseconds())
   adb shell date
   ```

5. Sul telefono, in Health Connect → **Samsung Health** (da Sync-Train: **Apri l'impostazione**):
   spegni **Consenti tutto** (senza eliminare i dati) e riaccendilo. In fondo alla pagina la riga
   «Samsung Health può leggere i dati aggiunti dopo il giorno …» passa a un mese prima della data
   impostata (con `2024-01-12`: 13 dicembre 2023). Prima di spegnere e riaccendere mostra ancora la
   data vecchia: è normale.
6. Rimetti la data automatica:

   ```powershell
   adb shell settings put global auto_time 1
   adb shell date
   ```

7. Ricopia con Sync-Train (punto 6 sopra) e apri Samsung Health.

Provato da zero il 9 dicembre 2026 su un Galaxy A54 con Samsung Health 7.1.4: prima del trucco
Samsung Health mostrava solo le 9 sessioni dell'ultimo mese; dopo, in meno di 3 minuti, tutti i 199
allenamenti di tre anni (95 nel 2024, 56 nel 2025, 48 nel 2026), come i file.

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
