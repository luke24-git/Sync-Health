# Sync-Health

App Android gratuita che fa una sola cosa: portare i dati di **Zepp** in **Samsung Health**,
passando da **Health Connect** (Connessione Salute di Google). Non servono account né abbonamenti.

## Come funziona

Zepp scrive i suoi dati in Health Connect e Samsung Health li legge da lì: il passaggio lo fa
Health Connect, da solo e in automatico. Sync-Health guida i collegamenti e controlla che i dati
di Zepp arrivino in Health Connect e che Samsung Health sia collegato. Legge soltanto: non scrive
dati e non li manda da nessuna parte.

## Installazione

Dal telefono apri l'[ultima release](https://github.com/luke24-git/Sync-Health/releases/latest),
scarica **Sync-Health.apk** e aprilo; Android ti chiede di consentire l'installazione da quella
fonte. Serve Android 9 o successivo. Fino ad Android 13 serve anche l'app Health Connect dal Play
Store (l'app te la propone); da Android 14 è già nel sistema.

## I passi

L'app mostra quattro passi, con un segno ✓ quando sono a posto:

1. **Health Connect**: presente sul telefono, oppure da installare.
2. **Permesso di controllo**: premi **Consenti** e consenti la lettura. Serve solo per verificare.
3. **Zepp → Health Connect**: in Zepp apri **Profilo → Collega account di terze parti → Health
   Connect**, attiva il collegamento e consenti tutti i dati. Sincronizza l'orologio in Zepp e
   torna in Sync-Health: compaiono i dati di Zepp trovati (passi, sonno, battito…).
4. **Health Connect → Samsung Health**: in Samsung Health apri **Impostazioni → Health Connect** e
   consenti a Samsung Health di leggere tutti i dati. Samsung chiede anche la sincronizzazione con
   Samsung Cloud attiva.

Quando i quattro passi sono a posto l'app mostra «Tutto collegato». Se in Samsung Health non vedi
subito i dati, aprilo: li prende da Health Connect quando si apre.

## Limiti

- Samsung Health decide quali dati prendere da Health Connect e può cambiare da una versione
  all'altra ([FAQ Samsung](https://developer.samsung.com/health/health-connect-faq.html)).
- I dati di prima del collegamento possono non arrivare, e i percorsi GPS degli allenamenti di
  solito non passano.
- Il passo 4 risulta a posto quando Samsung Health ha scritto qualcosa in Health Connect: è il
  modo con cui Sync-Health capisce che è collegato.

## Compilare l'app

Apri la cartella con Android Studio e premi ▶ Run. Da terminale, nella cartella del progetto:

```powershell
.\gradlew assembleDebug
```

Serve il JDK 17 o successivo (Android Studio lo include) e l'Android SDK. L'APK compilato è in
`app\build\outputs\apk\debug\app-debug.apk`.
