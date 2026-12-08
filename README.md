# Sync-Health

App Android gratuita che fa una sola cosa: portare in **Samsung Health** gli allenamenti di
**Zepp per iPhone**. Non servono account né abbonamenti.

## Come funziona

Zepp sull'iPhone scrive gli allenamenti in **Salute** di Apple. Salute può esportare tutti i dati
in un file .zip. Sync-Health, sul telefono Android, legge quel file e scrive gli allenamenti in
**Health Connect**, da cui Samsung Health li prende.

Per ogni allenamento vengono copiati tipo di sport, orari, durata, distanza, calorie, dislivello,
battito e percorso GPS, se Salute li ha. Gli allenamenti già presenti non vengono doppiati, quindi
si può ripetere l'importazione con un'esportazione più recente.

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
4. **Sull'iPhone, Zepp → Salute**: in Zepp apri **Profilo → Aggiungi account** (o **Collega
   account di terze parti**) **→ Salute di Apple** e consenti la scrittura degli allenamenti. In
   Salute, **Sfoglia → Attività → Allenamenti → Mostra tutti i dati** mostra cosa c'è.
5. **Sull'iPhone, esporta da Salute**: tocca la tua foto in alto a destra → **Esporta tutti i dati
   sanitari** → **Esporta**. Manda il file .zip al telefono Android (Google Drive, email a te
   stesso, WhatsApp…) e scaricalo. Non serve estrarlo.
6. **Copia in Samsung Health**: in Sync-Health premi **Scegli il file esportato**. L'app mostra
   quanti allenamenti ha trovato e da quali app; scegli quali copiare e premi **Copia in Samsung
   Health**. Poi apri Samsung Health: prende gli allenamenti da Health Connect quando si apre.

Con un archivio grande la lettura può richiedere qualche minuto: lascia l'app aperta.

## Limiti

- Sync-Health copia gli allenamenti che sono in Salute. Se Zepp non ha scritto in Salute quelli più
  vecchi, non sono nel file.
- Samsung Health decide quali dati prendere da Health Connect e può cambiare da una versione
  all'altra ([FAQ Samsung](https://developer.samsung.com/health/health-connect-faq.html)).
- Gli allenamenti nuovi non arrivano da soli: ripeti l'esportazione da Salute e l'importazione.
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
