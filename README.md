# Sync-Health

App Android gratuita che porta in **Samsung Health** gli allenamenti di **Zepp** (orologi
Amazfit) o di altri orologi, anche se Zepp lo usi sull'iPhone. Non servono account, abbonamenti né
l'app Salute. Copia anche i passi in Health Connect, ma Samsung Health non li mostra: vedi
[I passi giornalieri non compaiono in Samsung Health](#i-passi-giornalieri-non-compaiono-in-samsung-health).

- [Guida completa da zero: dall'orologio Zepp a Samsung Health](#guida-completa-da-zero-dallorologio-zepp-a-samsung-health)
- [Come funziona l'app](#come-funziona-lapp)
- [I passi dell'app](#i-passi-dellapp)
- [Samsung Health vede solo l'ultimo mese? Il trucco della data](#samsung-health-vede-solo-lultimo-mese-il-trucco-della-data)
- [I passi giornalieri non compaiono in Samsung Health](#i-passi-giornalieri-non-compaiono-in-samsung-health)
- [Limiti](#limiti) · [Togliere quello che è stato copiato](#togliere-quello-che-è-stato-copiato) · [Compilare l'app](#compilare-lapp)

## Guida completa da zero: dall'orologio Zepp a Samsung Health

Questa guida porta **tutta la cronologia** degli allenamenti del tuo orologio Zepp/Amazfit (con
battito e percorso GPS) dentro Samsung Health. I passi giornalieri arrivano in Health Connect, ma
Samsung Health non li legge ([perché](#i-passi-giornalieri-non-compaiono-in-samsung-health)). Il
percorso è:

```
orologio → app Zepp → (internet) → ZeppBridge sul PC → file .fit e .csv
        → telefono Android → Sync-Health → Health Connect → Samsung Health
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
   scarica **`ZeppBridge-<versione>-Windows-Portable.zip`** (non la versione "Legacy").
2. Tasto destro sul file scaricato → **Estrai tutto…** → scegli il **Desktop**. Ottieni una
   cartella come `ZeppBridge-3.4.0-Windows-Portable` con dentro `ZeppBridge.exe`.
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

Di serie ZeppBridge recupera solo l'ultimo anno.

1. **Impostazioni → Archiviazione e memoria → Recupera cronologia precedente**.
2. Apri i dettagli del recupero e come periodo scegli **Tutta la cronologia disponibile** (non
   "1 anno"), poi avvia il recupero.
3. Lascia ZeppBridge aperto finché ha finito: con anni di dati può volerci parecchio.
4. Apri **Allenamenti**, scorri in fondo alla lista e controlla che ci sia anche il **primo**
   allenamento che ricordi. Poi **chiudi ZeppBridge**.

### 4. Installa Node.js e scarica questa repo

Lo script che crea i file `.fit` e `.csv` è in questa repo e gira con
[Node.js](https://nodejs.org/) (versione 24 o successiva). In PowerShell:

```powershell
winget install OpenJS.NodeJS.LTS
winget install Git.Git
```

Chiudi e riapri PowerShell, poi controlla e scarica la repo sul Desktop:

```powershell
node --version
cd "$HOME\Desktop"
git clone https://github.com/luke24-git/Sync-Health.git
```

`node --version` deve dire `v24` o più. Senza Git: dalla pagina della repo premi **Code →
Download ZIP** ed estrai lo zip sul Desktop (la cartella si chiamerà `Sync-Health-main`: usa quel
nome nei comandi sotto).

### 5. Crea i file .fit e il file dei passi

Lo script legge (senza modificarlo) il database di ZeppBridge, `data\zepp.db`, e scrive in una
cartella:

- un file **`.fit`** per ogni allenamento, con battito, percorso GPS, cadenza e dislivello se
  l'orologio li ha registrati;
- **`passi_giornalieri.csv`**: una riga per giorno (`data;passi;distanza_km;calorie_attive_kcal;obiettivo_passi`).
  Sync-Health lo copia in Health Connect, ma Samsung Health non lo mostra
  ([perché](#i-passi-giornalieri-non-compaiono-in-samsung-health)); resta comunque utile come
  archivio e per le altre app collegate a Health Connect;
- **`riepilogo_allenamenti.csv`**: una riga per allenamento, da aprire con Excel.

In PowerShell (cambia `3.4.0` con la tua versione di ZeppBridge):

```powershell
cd "$HOME\Desktop\Sync-Health"
node strumenti\zeppbridge\esporta-da-zeppbridge.mjs "$HOME\Desktop\ZeppBridge-3.4.0-Windows-Portable\data" "$HOME\Desktop\Allenamenti Zepp"
```

Alla fine lo script scrive quanti allenamenti e giorni di passi ha esportato e la **data più
vecchia dei tuoi dati**: annotala, serve al [passo 9](#9-fai-leggere-a-samsung-health-anche-i-dati-vecchi).

- Per esportare solo fino a un certo giorno (compreso) aggiungi in fondo `--fino AAAA-MM-GG`, per
  esempio `--fino 2025-12-31`.
- Se lo script non trova il database: con la versione portable è nella cartella `data` accanto a
  `ZeppBridge.exe`; se ZeppBridge non può scrivere lì usa `%APPDATA%\zeppbridge\ZeppBridge\data`
  (in quel caso scrivi `"$env:APPDATA\zeppbridge\ZeppBridge\data"` al posto del primo percorso).
- ZeppBridge ha anche una sua esportazione FIT dalla lista degli allenamenti, ma non crea il file
  dei passi giornalieri. Questa guida è stata provata con lo script.

### 6. Copia la cartella sul telefono

1. Collega il telefono al PC con il cavo. Sul telefono tocca la notifica USB e scegli
   **Trasferimento file**.
2. Sul PC apri **Esplora file → Questo PC → [il tuo telefono] → Memoria interna → Download**.
3. Trascina lì la cartella **`Allenamenti Zepp`** dal Desktop.

Va messa **dentro** Download (non sciolta in Download): Android non lascia scegliere la cartella
Download intera.

### 7. Installa Sync-Health sul telefono

Dal telefono apri l'[ultima release di Sync-Health](https://github.com/luke24-git/Sync-Health/releases/latest),
scarica **Sync-Health.apk** e aprilo. Android chiede di consentire l'installazione da quella fonte:
consenti e installa.

### 8. Copia tutto in Health Connect con Sync-Health

Apri Sync-Health e segui i tre riquadri (dettagli in [I passi dell'app](#i-passi-dellapp)):

1. **Consenti l'accesso** → **Consenti** → attiva **Consenti tutto** → **Consenti**.
2. **Collega Samsung Health** → **Apri l'impostazione** → nella pagina di Samsung Health attiva
   **Consenti tutto**, poi torna indietro.
3. **Copia i file** → **Cartella** → apri **Download → Allenamenti Zepp** → **Usa questa
   cartella** → **Consenti**. L'app mostra gli allenamenti e i giorni di passi trovati: premi
   **Copia in Samsung Health** e aspetta il messaggio verde ("Copiati … allenamenti…"). Il
   messaggio rosso sui passi è normale: i passi sono in Health Connect ma Samsung Health non li
   legge.

### 9. Fai leggere a Samsung Health anche i dati vecchi

Health Connect lascia leggere a Samsung Health solo i dati dell'ultimo mese circa: senza questo
passo in Samsung Health compaiono solo gli allenamenti recenti. Segui
[il trucco della data](#samsung-health-vede-solo-lultimo-mese-il-trucco-della-data) usando la
**data più vecchia** che ha scritto lo script al passo 5 (è la data del primo allenamento, o del
primo giorno di passi se è più vecchio). Alla fine ricopia con Sync-Health come al passo 8.

### 10. Controlla in Samsung Health

Apri Samsung Health → **Esercizio** → scheda **Mesi** → tocca l'anno in alto per cambiarlo. Il
numero di **Sessioni** di ogni anno deve essere uguale al numero di file `.fit` di quell'anno. Per
contarli sul PC:

```powershell
Get-ChildItem "$HOME\Desktop\Allenamenti Zepp\*.fit" | Group-Object { $_.Name.Substring(0,4) } | Select-Object Name, Count
```

Samsung Health legge da Health Connect quando lo apri: se mancano allenamenti, lascialo aperto
qualche minuto e riprova.

### 11. Alla fine

- Per scollegare ZeppBridge dal tuo account Zepp: in **Impostazioni → Account e dispositivi**
  disconnetti i **Dati avanzati**. Se per l'accesso **Ufficiale** non trovi un pulsante per
  scollegarlo (nella 3.4.0 non c'era), chiudi ZeppBridge (anche dall'icona vicino all'orologio di
  Windows), apri **Gestione credenziali → Credenziali di Windows**, elimina le voci di ZeppBridge e
  cancella il file `official.json` nella cartella `data` di ZeppBridge. I dati già scaricati restano
  sul PC finché non cancelli la cartella di ZeppBridge.
- Se hai attivato il debug USB per il trucco della data, spegnilo: **Impostazioni → Opzioni
  sviluppatore → Debug USB**.
- Per gli allenamenti nuovi: in ZeppBridge aggiorna i dati, rifai i passi 5, 6 e 8. Quelli già
  copiati non vengono doppiati.

## Come funziona l'app

Sync-Health legge i tuoi file sul telefono Android e scrive allenamenti e passi in **Health
Connect**. Da lì Samsung Health prende gli allenamenti (non i passi: vedi
[sotto](#i-passi-giornalieri-non-compaiono-in-samsung-health)). Legge:

- **file di singoli allenamenti**: **.fit**, **.gpx**, **.tcx** (anche compressi **.gz**). Hanno
  tutto: sport, orari, durata, distanza, calorie e, se il file li contiene, **percorso GPS**,
  **battito** e dislivello;
- **passi in .csv**, anche con una riga per giorno (per esempio `data;passi`). Il tipo di dati si
  riconosce dal nome del file: `passi_….csv` o `steps_….csv` (e allo stesso modo `peso_…`,
  `distanza_…`…);
- lo **zip con tutti i dati di Zepp** (protetto da password), che però ha solo il riepilogo di ogni
  allenamento, senza GPS né battito;
- l'esportazione di **Salute** di Apple.

Gli allenamenti già presenti non vengono doppiati: ricopiare gli stessi file li riscrive invece di
duplicarli. Per i passi si saltano i giorni che un'altra app (per esempio il telefono) ha già
scritto, così Samsung Health non li somma due volte.

Serve Android 9 o successivo. Fino ad Android 13 serve anche l'app Health Connect dal Play Store
(l'app te la propone); da Android 14 è già nel sistema.

## I passi dell'app

L'app ha tre riquadri; il numero diventa una ✓ verde quando il passo è fatto.

1. **Consenti l'accesso**: premi **Consenti** e consenti tutto. Così Sync-Health può scrivere in
   Health Connect.
2. **Collega Samsung Health**: premi **Apri l'impostazione**. Si apre Health Connect sulla pagina
   di **Samsung Health** (in alto c'è il suo logo, non quello di Sync-Health): attiva **Consenti
   tutto**. Tra i dati che può leggere deve essere acceso almeno **Esercizio fisico** (i **Passi**
   non ci sono: Samsung Health non chiede di leggerli).
3. **Copia i file**: premi **Cartella** e scegli la cartella con i file (non la cartella Download
   intera: una sua sottocartella), oppure **File** per sceglierne alcuni o lo zip di Zepp. L'app
   mostra cosa ha trovato; premi **Copia in Samsung Health**. Poi apri Samsung Health: prende i dati
   da Health Connect quando si apre, a volte dopo qualche minuto.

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
indietro, alla **data più vecchia dei tuoi dati** (quella del primo allenamento, o del primo giorno
di passi se è più vecchio; lo script di ZeppBridge la scrive alla fine). Health Connect toglie poi
30 giorni, quindi quella data è già coperta.

### Dal telefono

1. **Chiudi Samsung Health**: Impostazioni → **App → Samsung Health → Arresto forzato**, così non
   scrive nulla mentre la data è sbagliata.
2. Impostazioni → **Gestione generale → Data e ora**: spegni **Data e ora automatiche** e imposta
   come data quella **più vecchia dei tuoi dati**.
3. In Sync-Health premi **Apri l'impostazione** (o apri Health Connect → **Samsung Health**):
   **spegni "Consenti tutto"**; se chiede di eliminare anche i dati rispondi **no**. Poi
   **riaccendi "Consenti tutto"**.
4. Torna in **Data e ora** e riaccendi **Data e ora automatiche**.
5. In fondo alla pagina di Samsung Health in Health Connect ora c'è una data di un mese prima di
   quella che hai impostato, e resta anche con la data giusta.
6. In Sync-Health scegli di nuovo la cartella e premi **Copia in Samsung Health**: gli allenamenti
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

4. Chiudi Samsung Health e porta la data al giorno più vecchio dei tuoi dati (sostituisci
   `AAAA-MM-GG`):

   ```powershell
   $data = "AAAA-MM-GG"
   adb shell am force-stop com.sec.android.app.shealth
   adb shell settings put global auto_time 0
   adb shell cmd alarm set-time ([DateTimeOffset]::new([datetime]"$data 12:00").ToUnixTimeMilliseconds())
   adb shell date
   ```

5. Sul telefono, in Health Connect → **Samsung Health**: spegni **Consenti tutto** (senza
   eliminare i dati) e riaccendilo.
6. Rimetti la data automatica:

   ```powershell
   adb shell settings put global auto_time 1
   adb shell date
   ```

7. Ricopia con Sync-Health (passo 6 sopra) e apri Samsung Health.

Provato a dicembre 2026 su un Galaxy A54 con Samsung Health 7.1.4: prima Samsung Health mostrava
solo gli allenamenti dell'ultimo mese; dopo il trucco ha mostrato tutti i 199 allenamenti di tre
anni, con lo stesso numero di sessioni per anno dei file.

## I passi giornalieri non compaiono in Samsung Health

Nella schermata **Passi** di Samsung Health i giorni copiati con Sync-Health restano a 0 ("Nessun
dato sui passi registrato"), anche quel giorno se c'è un allenamento. I passi però sono stati
copiati: in Health Connect → **Dati e accesso → Passi** ogni giorno ha il suo totale scritto da
Sync-Health. Il problema è di Samsung Health, e il trucco della data non lo risolve:

- Samsung Health (provato con la 7.1.4) **non chiede il permesso di leggere i passi** da Health
  Connect. Lo vedi in Health Connect → **Dati e accesso → Passi → Accesso**: Samsung Health è solo
  tra le app che possono **scrivere** i passi, non tra quelle che li possono **leggere**. Dal PC, con
  il debug USB, lo conferma questo comando, che non elenca `READ_STEPS`:

  ```powershell
  adb shell dumpsys package com.sec.android.app.shealth | Select-String "health.READ_"
  ```

- Samsung Health conta solo i passi del telefono e degli orologi Galaxy, e non lascia ad altre app
  scriverli direttamente: nemmeno il suo SDK per sviluppatori permette di scrivere i passi.
- Trasformare i passi in allenamenti (file `.fit` di camminata) non serve: gli allenamenti presi da
  Health Connect aggiungono **tempo di attività** e **calorie** alla giornata, ma **0 passi**.
  Provato: il giorno di una corsa importata Samsung Health mostra "0 passi, Tempo di attività 28
  minuti, 417 Calorie da attività". In più si avrebbe un finto allenamento per ogni giorno.
- Nelle impostazioni di Samsung Health non c'è un'altra fonte di passi: **Applicazioni e servizi
  connessi → Servizi** offre solo Strava (esercizio) e Technogym (account), **App** è vuoto e
  **Connessione Salute** usa i permessi di Health Connect, che per i passi sono solo in scrittura.

Quindi in Samsung Health arrivano gli **allenamenti** (con durata, distanza, calorie, battito e
percorso), ma non i passi giornalieri dell'orologio Zepp. I passi restano in Health Connect, dove li
leggono le altre app collegate, e nel file `passi_giornalieri.csv`. Se una versione futura di
Samsung Health chiederà di leggere i passi, basterà attivarli nella sua pagina di Health Connect e
ricopiare il file: Sync-Health smette di mostrare l'avviso rosso appena Samsung Health chiede quel
permesso.

## Limiti

- Samsung Health decide quali dati prendere da Health Connect e può cambiare da una versione
  all'altra ([FAQ Samsung](https://developer.samsung.com/health/health-connect-faq.html)).
- Gli allenamenti nuovi non arrivano da soli: ricopia i file nuovi (o tutta la cartella, i già
  copiati non vengono doppiati).
- Il riquadro 2 risulta a posto quando Samsung Health ha scritto qualcosa in Health Connect: è il
  modo con cui Sync-Health capisce che è collegato.
- Lo script di esportazione legge il database di ZeppBridge: se una versione futura di ZeppBridge
  lo cambia, va aggiornato lo script.
- Il formato dello zip di Zepp non è documentato: Sync-Health riconosce le colonne dalle
  intestazioni. Se Zepp lo cambia, va aggiornata l'app.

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
