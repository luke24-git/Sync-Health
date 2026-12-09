# Sync-Health

App Android gratuita che fa una sola cosa: portare in **Samsung Health** gli allenamenti e i passi
di **Zepp** (o di altri orologi), anche se Zepp lo usi sull'iPhone. Non servono account,
abbonamenti né l'app Salute.

## Come funziona

Sync-Health legge i tuoi file sul telefono Android e scrive allenamenti e passi in **Health
Connect**, da cui Samsung Health li prende. Legge:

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

## Installazione

Dal telefono Android apri l'[ultima release](https://github.com/luke24-git/Sync-Health/releases/latest),
scarica **Sync-Health.apk** e aprilo; Android ti chiede di consentire l'installazione da quella
fonte. Serve Android 9 o successivo. Fino ad Android 13 serve anche l'app Health Connect dal Play
Store (l'app te la propone); da Android 14 è già nel sistema.

## I passi

L'app ha tre riquadri; il numero diventa una ✓ verde quando il passo è fatto.

1. **Consenti l'accesso**: premi **Consenti** e consenti tutto. Così Sync-Health può scrivere in
   Health Connect.
2. **Collega Samsung Health**: premi **Apri l'impostazione**. Si apre Health Connect sulla pagina
   di **Samsung Health** (in alto c'è il suo logo, non quello di Sync-Health): attiva **Consenti
   tutto**. Tra i dati che può leggere devono essere accesi almeno **Esercizio fisico** e **Passi**.
   Se Samsung Health deve leggere dati più vecchi di un mese, leggi
   [il trucco della data](#samsung-health-vede-solo-lultimo-mese-il-trucco-della-data).
3. **Copia i file**: premi **Cartella** e scegli la cartella con i file (Android non lascia
   scegliere la cartella Download intera: usa una sua sottocartella), oppure **File** per sceglierne
   alcuni o lo zip di Zepp. L'app mostra cosa ha trovato; premi **Copia in Samsung Health**. Poi
   apri Samsung Health: prende i dati da Health Connect quando si apre, a volte dopo qualche minuto.

Non hai ancora i file? Nell'app Zepp: **Profilo → Impostazioni → Account → Esporta dati**. Zepp
mostra una **password** (annotala) e manda il link al file .zip per email, a volte dopo ore o
giorni: controlla anche lo spam.

## Samsung Health vede solo l'ultimo mese? Il trucco della data

Health Connect lascia leggere a un'app solo i dati **fino a 30 giorni prima** del momento in cui le
hai dato i permessi. Per quelli più vecchi l'app deve chiedere il permesso **"Accesso ai dati
passati"**, e Samsung Health (provato con la versione 7.1.4) non lo chiede. Si vede in fondo alla
pagina di Samsung Health in Health Connect:

> Samsung Health può leggere i dati aggiunti dopo il giorno 9 novembre 2026

Così Samsung Health prende solo gli allenamenti dell'ultimo mese, anche se in Health Connect ci
sono tutti.

Health Connect calcola quella data **dall'orologio del telefono nel momento in cui concedi i
permessi**. Quindi basta ridare i permessi a Samsung Health con la data del telefono spostata
indietro:

1. **Chiudi Samsung Health** (Impostazioni → App → Samsung Health → **Arresto forzato**), così non
   scrive nulla mentre la data è sbagliata.
2. Impostazioni → **Gestione generale → Data e ora**: spegni **Data e ora automatiche** e imposta
   una data **un mese prima del tuo allenamento più vecchio** (per allenamenti dal 12 gennaio 2024,
   per esempio il 5 gennaio 2024 va bene: la finestra parte dal 6 dicembre 2023).
3. In Sync-Health premi **Apri l'impostazione** (o apri Health Connect → Samsung Health): **spegni
   "Consenti tutto"**, e se chiede di eliminare anche i dati rispondi **no**; poi **riaccendilo**.
4. Torna in **Data e ora** e riaccendi **Data e ora automatiche**.
5. In fondo alla pagina di Samsung Health in Health Connect ora c'è la data vecchia ("…dopo il
   giorno 6 dicembre 2023"): resta anche con la data giusta.
6. In Sync-Health scegli di nuovo la cartella e premi **Copia in Samsung Health**: gli allenamenti
   vengono riscritti, così Samsung Health li legge come nuovi. Poi apri Samsung Health.

Provato a dicembre 2026 su un Galaxy A54 con Samsung Health 7.1.4: dopo il trucco Samsung Health ha
mostrato tutti i 199 allenamenti dal 2024 al 2026 (95, 56 e 48 per anno, come i file).

La data si può cambiare anche dal PC con il debug USB (i permessi in Health Connect vanno comunque
toccati a mano sul telefono, perché Health Connect non accetta tocchi simulati):

```powershell
adb shell am force-stop com.sec.android.app.shealth
adb shell settings put global auto_time 0
adb shell cmd alarm set-time 1704456000000   # 5 gennaio 2024, 12:00 UTC
# ora, sul telefono: spegni e riaccendi "Consenti tutto" per Samsung Health in Health Connect
adb shell settings put global auto_time 1
```

Con la data sbagliata, per un minuto alcune app (banca, notifiche) possono lamentarsi: tornano a
posto appena la data è di nuovo automatica.

## Limiti

- Samsung Health decide quali dati prendere da Health Connect e può cambiare da una versione
  all'altra ([FAQ Samsung](https://developer.samsung.com/health/health-connect-faq.html)).
- Gli allenamenti nuovi non arrivano da soli: ricopia i file nuovi (o tutta la cartella, i già
  copiati non vengono doppiati).
- Il passo 2 risulta a posto quando Samsung Health ha scritto qualcosa in Health Connect: è il modo
  con cui Sync-Health capisce che è collegato.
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
