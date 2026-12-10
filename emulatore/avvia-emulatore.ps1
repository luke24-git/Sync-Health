<#
.SYNOPSIS
Avvia un emulatore Android con Sync-Train installata e i file di esempio pronti da importare.

.DESCRIPTION
Se sul PC c'è già l'Android SDK (per esempio con Android Studio) lo usa; altrimenti al primo
avvio scarica quello che manca: platform-tools, l'emulatore e un'immagine di Android 15.
Poi crea il telefono virtuale "Sync-Train", lo avvia, installa l'app e copia i file di
esempio nella cartella Download/sync-train-esempi del telefono virtuale.
L'emulatore si apre in una finestra normale di Windows (barra del titolo, riduci a icona e X per
spegnerlo), con metà dei processori del PC (fino a 6) e la scheda video dedicata.
Le volte successive riusa tutto e parte molto più in fretta.

.PARAMETER Apk
APK da installare. Se non lo indichi usa quello compilato in app\build\outputs\apk\debug,
se c'è, altrimenti scarica l'ultima release da GitHub.

.PARAMETER Azzera
Riparte da un telefono virtuale pulito: cancella app e dati dell'emulatore.

.PARAMETER Elimina
Elimina il telefono virtuale creato da questo script ed esce.

.PARAMETER Verifica
Mostra cosa c'è già e cosa andrebbe scaricato, senza scaricare né avviare niente.

.PARAMETER Sdk
Cartella dell'Android SDK da usare. Di solito non serve: lo script la trova da solo.

.EXAMPLE
.\avvia-emulatore.ps1

.EXAMPLE
.\avvia-emulatore.ps1 -Azzera
#>
[CmdletBinding()]
param(
    [string]$Apk,
    [switch]$Azzera,
    [switch]$Elimina,
    [switch]$Verifica,
    [string]$Sdk
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Repo = 'luke24-git/Sync-Train'
$NomeAvd = 'Sync-Train'
$Porta = 5580
$Seriale = "emulator-$Porta"
$Pacchetto = 'it.synctrain'
$CartellaEsempi = '/sdcard/Download/sync-train-esempi'
$Radice = Split-Path -Parent $PSScriptRoot
$RepositoryAndroid = 'https://dl.google.com/android/repository'
$ImmagineDaScaricare = 'system-images;android-35;google_apis;x86_64'
# Health Connect fa parte di Android da Android 14 (API 34)
$ApiMinima = 34
# Processori del telefono virtuale: metà di quelli del PC, da 2 a 6
$CoreEmulatore = [Math]::Max(2, [Math]::Min(6, [int]([Environment]::ProcessorCount / 2)))

function Write-Passo([string]$Testo) { Write-Host "`n== $Testo" -ForegroundColor Cyan }
function Write-Nota([string]$Testo) { Write-Host "   $Testo" }
function Write-Avviso([string]$Testo) { Write-Host "   ATTENZIONE: $Testo" -ForegroundColor Yellow }
function Stop-Script([string]$Testo) {
    Write-Host "`nERRORE: $Testo" -ForegroundColor Red
    exit 1
}

# Esegue un programma esterno e ne restituisce l'output come testo. Quello che il programma
# scrive su stderr non deve fermare lo script (adb, per esempio, ci scrive messaggi normali).
function Invoke-Programma([string]$Programma, [string[]]$Argomenti) {
    $vecchia = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $righe = & $Programma @Argomenti 2>&1 | ForEach-Object { "$_" }
    } finally {
        $ErrorActionPreference = $vecchia
    }
    return (@($righe) -join "`n")
}

function Invoke-Adb { Invoke-Programma $script:AdbExe (@('-s', $Seriale) + $args) }

function Test-EmulatoreAcceso {
    if (-not (Test-Path $script:AdbExe)) { return $false }
    return (Invoke-Adb get-state).Trim() -eq 'device'
}

# Processi dell'emulatore avviato da questo script (riconosciuti dalla porta)
function Get-ProcessiEmulatore {
    Get-CimInstance Win32_Process -Filter "Name LIKE 'qemu-system-%' OR Name = 'emulator.exe'" |
        Where-Object { $_.CommandLine -match "-port\s+$Porta(\s|$)" }
}

# Spegne l'emulatore; se non risponde entro 15 secondi lo chiude a forza
function Stop-Emulatore {
    if (Test-Path $script:AdbExe) {
        $kill = Start-Process -FilePath $script:AdbExe -ArgumentList @('-s', $Seriale, 'emu', 'kill') -WindowStyle Hidden -PassThru
        if (-not $kill.WaitForExit(15000)) { Stop-Process -Id $kill.Id -Force -ErrorAction SilentlyContinue }
    }
    for ($i = 0; $i -lt 30 -and (Get-ProcessiEmulatore); $i++) { Start-Sleep -Seconds 1 }
    Get-ProcessiEmulatore | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    Start-Sleep -Seconds 2
}

# Se l'emulatore è già acceso e sta ancora partendo, aspetta che sia pronto.
# Restituisce $true se è acceso e pronto, $false se è spento o bloccato (non risponde da un minuto).
function Wait-StatoStabile {
    if (-not (Test-Path $script:AdbExe)) { return $false }
    $inizio = Get-Date
    $nonRispondeDa = $null
    while (((Get-Date) - $inizio).TotalMinutes -lt 8) {
        $stato = (Invoke-Adb get-state).Trim()
        if ($stato -eq 'device') {
            $nonRispondeDa = $null
            if (Test-AndroidPronto) { return $true }
        } elseif ($stato -eq 'offline') {
            if (-not $nonRispondeDa) { $nonRispondeDa = Get-Date }
            elseif (((Get-Date) - $nonRispondeDa).TotalSeconds -gt 60) { return $false }
        } else {
            return $false
        }
        Start-Sleep -Seconds 3
    }
    return $false
}

function Find-Sdk {
    $candidati = @($Sdk, $env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA 'Android\Sdk')) |
        Where-Object { $_ }
    foreach ($c in $candidati) {
        if ((Test-Path (Join-Path $c 'emulator\emulator.exe')) -or (Test-Path (Join-Path $c 'platform-tools\adb.exe'))) {
            return $c
        }
    }
    if ($Sdk) { return $Sdk }
    return (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
}

function Get-CartellaAvd {
    if ($env:ANDROID_AVD_HOME) { return $env:ANDROID_AVD_HOME }
    if ($env:ANDROID_USER_HOME) { return (Join-Path $env:ANDROID_USER_HOME 'avd') }
    if ($env:ANDROID_SDK_HOME) { return (Join-Path $env:ANDROID_SDK_HOME '.android\avd') }
    return (Join-Path $env:USERPROFILE '.android\avd')
}

function Read-Proprieta([string]$File) {
    $mappa = @{}
    foreach ($riga in Get-Content -LiteralPath $File) {
        $i = $riga.IndexOf('=')
        if ($i -gt 0) { $mappa[$riga.Substring(0, $i).Trim()] = $riga.Substring($i + 1).Trim() }
    }
    return $mappa
}

# Immagini di sistema x86_64 già installate con Android 14 o successivo
function Find-Immagini([string]$SdkDir) {
    $base = Join-Path $SdkDir 'system-images'
    if (-not (Test-Path $base)) { return @() }
    $trovate = @()
    foreach ($versione in Get-ChildItem -LiteralPath $base -Directory) {
        foreach ($tag in Get-ChildItem -LiteralPath $versione.FullName -Directory) {
            $dir = Join-Path $tag.FullName 'x86_64'
            $prop = Join-Path $dir 'source.properties'
            if (-not ((Test-Path $prop) -and (Test-Path (Join-Path $dir 'system.img')))) { continue }
            $p = Read-Proprieta $prop
            $api = 0.0
            if (-not [double]::TryParse(($p['AndroidVersion.ApiLevel'] -replace '[^0-9.]', ''),
                    [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$api)) { continue }
            if ($api -lt $ApiMinima) { continue }
            if ($tag.Name -notin @('google_apis', 'google_apis_playstore', 'default')) { continue }
            $nomeTag = $p['SystemImage.TagDisplay']
            if (-not $nomeTag) { $nomeTag = $tag.Name }
            $trovate += [pscustomobject]@{
                Api       = $api
                Versione  = $versione.Name
                Tag       = $tag.Name
                NomeTag   = $nomeTag
                Percorso  = "system-images\$($versione.Name)\$($tag.Name)\x86_64\"
                PlayStore = ($tag.Name -eq 'google_apis_playstore')
            }
        }
    }
    return $trovate
}

$script:Indici = @{}
function Get-Indice([string]$Url) {
    if (-not $script:Indici.ContainsKey($Url)) {
        try {
            $client = New-Object System.Net.WebClient
            $client.Encoding = [Text.Encoding]::UTF8
            $script:Indici[$Url] = [xml]$client.DownloadString($Url)
        } catch {
            Stop-Script "non riesco a leggere l'elenco dei pacchetti Android ($Url). Controlla la connessione."
        }
    }
    return $script:Indici[$Url]
}

# Cerca un pacchetto stabile per Windows x64 negli elenchi ufficiali di Google
function Find-Pacchetto([string]$Percorso) {
    if ($Percorso -like 'system-images;*') {
        $tag = $Percorso.Split(';')[2]
        $base = "$RepositoryAndroid/sys-img/$tag"
        $indice = Get-Indice "$base/sys-img2-3.xml"
    } else {
        $base = $RepositoryAndroid
        $indice = Get-Indice "$base/repository2-3.xml"
    }
    foreach ($p in @($indice.DocumentElement.remotePackage)) {
        if ($p.path -ne $Percorso -or $p.channelRef.ref -ne 'channel-0') { continue }
        foreach ($a in @($p.archives.archive)) {
            $os = $a.'host-os'
            $arch = $a.'host-arch'
            if (($os -and $os -ne 'windows') -or ($arch -and $arch -ne 'x64')) { continue }
            $sha1 = $a.complete.checksum
            if ($sha1 -is [Xml.XmlElement]) { $sha1 = $sha1.InnerText }
            return [pscustomobject]@{
                Percorso   = $Percorso
                Url        = "$base/$($a.complete.url)"
                Dimensione = [int64]$a.complete.size
                Sha1       = "$sha1"
            }
        }
    }
    Stop-Script "non trovo il pacchetto $Percorso negli elenchi di Google."
}

function Install-Pacchetto($Pacchetto, [string]$Destinazione) {
    $file = Join-Path $env:TEMP ([IO.Path]::GetFileName($Pacchetto.Url))
    Write-Nota ("Scarico {0} ({1:N0} MB)..." -f $Pacchetto.Percorso, ($Pacchetto.Dimensione / 1MB))
    & curl.exe -L --fail --retry 3 --progress-bar -o $file $Pacchetto.Url
    if ($LASTEXITCODE -ne 0) { Stop-Script "download non riuscito: $($Pacchetto.Url)" }
    if ($Pacchetto.Sha1 -and (Get-FileHash -Algorithm SHA1 -LiteralPath $file).Hash -ne $Pacchetto.Sha1) {
        Remove-Item -LiteralPath $file -Force
        Stop-Script "il file scaricato è rovinato ($($Pacchetto.Percorso)): rilancia lo script."
    }
    New-Item -ItemType Directory -Force -Path $Destinazione | Out-Null
    Write-Nota 'Estraggo...'
    & tar.exe -xf $file -C $Destinazione
    if ($LASTEXITCODE -ne 0) { Stop-Script "estrazione non riuscita: $file" }
    Remove-Item -LiteralPath $file -Force
}

function New-Avd($Immagine, [string]$CartellaAvd) {
    $dir = Join-Path $CartellaAvd "$NomeAvd.avd"
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $utf8 = New-Object System.Text.UTF8Encoding $false
    $target = 'android-' + $Immagine.Api.ToString([Globalization.CultureInfo]::InvariantCulture)
    $ini = @(
        'avd.ini.encoding=UTF-8',
        "path=$dir",
        "path.rel=avd\$NomeAvd.avd",
        "target=$target"
    )
    [IO.File]::WriteAllText((Join-Path $CartellaAvd "$NomeAvd.ini"), (($ini -join "`r`n") + "`r`n"), $utf8)
    $playStore = 'no'
    if ($Immagine.PlayStore) { $playStore = 'yes' }
    $config = @(
        'avd.ini.encoding=UTF-8',
        'avd.ini.displayname=Sync-Train',
        "AvdId=$NomeAvd",
        'abi.type=x86_64',
        'hw.cpu.arch=x86_64',
        "hw.cpu.ncore=$CoreEmulatore",
        "image.sysdir.1=$($Immagine.Percorso)",
        "tag.id=$($Immagine.Tag)",
        "tag.display=$($Immagine.NomeTag)",
        "target=$target",
        "PlayStore.enabled=$playStore",
        'hw.lcd.width=1080',
        'hw.lcd.height=2400',
        'hw.lcd.density=420',
        'hw.ramSize=3072',
        'vm.heapSize=256M',
        'hw.keyboard=yes',
        'hw.gpu.enabled=yes',
        # sempre la scheda video del PC (auto, se qualcosa va storto, ripiega sul disegno in software: lentissimo)
        'hw.gpu.mode=host',
        'hw.sdCard=no',
        'hw.audioInput=no',
        'hw.camera.back=none',
        'hw.camera.front=none',
        'disk.dataPartition.size=4G',
        'hw.initialOrientation=portrait',
        'showDeviceFrame=no'
    )
    [IO.File]::WriteAllText((Join-Path $dir 'config.ini'), (($config -join "`r`n") + "`r`n"), $utf8)
}

# Impostazioni di Windows per la finestra dell'emulatore (valgono dal suo prossimo avvio):
# - cornice normale di Windows, con barra del titolo e X per chiuderlo (di serie la finestra non ha cornice);
# - scheda video "prestazioni elevate": sui portatili con due schede lo schermo è collegato a quella integrata
#   e l'emulatore disegnerebbe su quella dedicata, copiando ogni fotogramma da una all'altra (scatti).
# Restituisce $true se ha cambiato qualcosa.
function Set-FinestraEmulatore([string]$SdkDir) {
    $cambiato = $false
    $chiave = 'HKCU:\Software\Android Open Source Project\Emulator\set'
    if (-not (Test-Path $chiave)) { New-Item -Path $chiave -Force | Out-Null }
    if ((Get-ItemProperty -Path $chiave -Name 'frameAlways' -ErrorAction SilentlyContinue).frameAlways -ne 'true') {
        Set-ItemProperty -Path $chiave -Name 'frameAlways' -Value 'true' -Type String
        $cambiato = $true
    }
    $chiaveGpu = 'HKCU:\Software\Microsoft\DirectX\UserGpuPreferences'
    if (-not (Test-Path $chiaveGpu)) { New-Item -Path $chiaveGpu -Force | Out-Null }
    $programmi = @(
        (Join-Path $SdkDir 'emulator\emulator.exe'),
        (Join-Path $SdkDir 'emulator\qemu\windows-x86_64\qemu-system-x86_64.exe')
    )
    foreach ($programma in $programmi) {
        if ((Get-ItemProperty -Path $chiaveGpu -Name $programma -ErrorAction SilentlyContinue).$programma -ne 'GpuPreference=2;') {
            Set-ItemProperty -Path $chiaveGpu -Name $programma -Value 'GpuPreference=2;' -Type String
            $cambiato = $true
        }
    }
    return $cambiato
}

# La cornice dell'emulatore ha la barra del titolo ma non i pulsanti: aggiunge quelli di Windows
# (riduci a icona e X, che spegne l'emulatore come la X della sua barra laterale). Va rifatto a ogni avvio.
function Add-PulsantiFinestra {
    if (-not ('FinestraEmulatore' -as [type])) {
        Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class FinestraEmulatore {
    [DllImport("user32.dll")] public static extern int GetWindowLong(IntPtr finestra, int indice);
    [DllImport("user32.dll")] public static extern int SetWindowLong(IntPtr finestra, int indice, int valore);
    [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr finestra, IntPtr dopo, int x, int y, int l, int a, uint opzioni);
}
'@
    }
    $GWL_STYLE = -16
    $WS_SYSMENU = 0x00080000
    $WS_MINIMIZEBOX = 0x00020000
    # SWP_NOSIZE | SWP_NOMOVE | SWP_NOZORDER | SWP_FRAMECHANGED: ridisegna solo la cornice
    $SWP_CORNICE = 0x0027
    for ($i = 0; $i -lt 20; $i++) {
        foreach ($p in @(Get-ProcessiEmulatore | Where-Object { $_.Name -like 'qemu-system-*' })) {
            $finestra = (Get-Process -Id $p.ProcessId -ErrorAction SilentlyContinue).MainWindowHandle
            if (-not $finestra -or $finestra -eq [IntPtr]::Zero) { continue }
            $stile = [FinestraEmulatore]::GetWindowLong($finestra, $GWL_STYLE)
            if (($stile -band $WS_SYSMENU) -eq 0) {
                [void][FinestraEmulatore]::SetWindowLong($finestra, $GWL_STYLE, ($stile -bor $WS_SYSMENU -bor $WS_MINIMIZEBOX))
                [void][FinestraEmulatore]::SetWindowPos($finestra, [IntPtr]::Zero, 0, 0, 0, 0, $SWP_CORNICE)
            }
            return
        }
        Start-Sleep -Milliseconds 500
    }
}

# Avvia l'emulatore staccato da questa finestra: chiudendola, l'emulatore resta acceso.
# Al primo avvio (o dopo -Azzera) imposta anche l'italiano come lingua del telefono virtuale.
function Start-Emulatore([bool]$Pulito, [bool]$Italiano, [string]$Registro) {
    # Avvio normale ogni volta: il ripristino rapido (snapshot) a volte si blocca e occupa
    # qualche GB; i dati del telefono virtuale restano comunque da un avvio all'altro
    $argomenti = "-avd $NomeAvd -port $Porta -no-boot-anim -no-snapshot"
    if ($Pulito) { $argomenti += ' -wipe-data' }
    if ($Italiano) { $argomenti += ' -change-locale it-IT' }
    # cmd scrive il registro; Start-Process (ShellExecute) non passa all'emulatore gli handle di
    # questa finestra, così l'emulatore non la tiene legata a sé
    $comando = "/c `"`"$script:EmulatorExe`" $argomenti > `"$Registro`" 2>&1`""
    Start-Process -FilePath 'cmd.exe' -ArgumentList $comando -WindowStyle Hidden
}

function Test-AndroidPronto {
    if (-not (Test-EmulatoreAcceso)) { return $false }
    if ((Invoke-Adb shell getprop sys.boot_completed).Trim() -ne '1') { return $false }
    return (Invoke-Adb shell pm path android) -match '^package:'
}

function Wait-Avvio([bool]$Italiano, [string]$Registro) {
    $inizio = Get-Date
    Write-Host -NoNewline '   '
    while (((Get-Date) - $inizio).TotalMinutes -lt 8) {
        if (Test-AndroidPronto) {
            if ($Italiano) {
                # Il cambio di lingua arriva dopo l'avvio e riavvia l'interfaccia di Android
                $attesa = Get-Date
                while (((Get-Date) - $attesa).TotalSeconds -lt 90 -and (Invoke-Adb shell getprop persist.sys.locale).Trim() -ne 'it-IT') {
                    Write-Host -NoNewline '.'
                    Start-Sleep -Seconds 3
                }
                Start-Sleep -Seconds 10
                while (-not (Test-AndroidPronto) -and ((Get-Date) - $inizio).TotalMinutes -lt 8) {
                    Write-Host -NoNewline '.'
                    Start-Sleep -Seconds 3
                }
            }
            Write-Host ' pronto.'
            return
        }
        if (((Get-Date) - $inizio).TotalSeconds -gt 20 -and -not (Get-ProcessiEmulatore)) {
            Write-Host ''
            $coda = ''
            if (Test-Path $Registro) { $coda = (Get-Content -LiteralPath $Registro -Tail 15) -join "`n" }
            Stop-Script "l'emulatore si è chiuso subito. Ultime righe del suo registro ($Registro):`n$coda"
        }
        Write-Host -NoNewline '.'
        Start-Sleep -Seconds 3
    }
    Write-Host ''
    Stop-Script "l'emulatore non ha finito di avviarsi in 8 minuti. Registro: $Registro"
}

function Get-Apk {
    if ($Apk) {
        if (-not (Test-Path -LiteralPath $Apk)) { Stop-Script "non trovo l'APK $Apk" }
        return (Resolve-Path -LiteralPath $Apk).Path
    }
    $compilato = Join-Path $Radice 'app\build\outputs\apk\debug\app-debug.apk'
    if (Test-Path $compilato) {
        Write-Nota 'Uso l''APK compilato in questa cartella (app\build\outputs\apk\debug).'
        return $compilato
    }
    $dest = Join-Path $PSScriptRoot 'Sync-Train.apk'
    $url = "https://github.com/$Repo/releases/latest/download/Sync-Train.apk"
    Write-Nota "Scarico l'ultima versione da $url"
    $argomenti = @('-L', '--fail', '--retry', '3', '--progress-bar', '-o', $dest)
    # Se c'è già, lo riscarica solo se su GitHub ce n'è uno più recente
    if (Test-Path $dest) { $argomenti += @('-z', $dest) }
    & curl.exe @argomenti $url
    if ($LASTEXITCODE -ne 0) {
        if (Test-Path $dest) {
            Write-Avviso 'non riesco a scaricare l''ultima versione: uso quella scaricata l''altra volta.'
            return $dest
        }
        Stop-Script "non riesco a scaricare l'APK da $url"
    }
    return $dest
}

# ---------------------------------------------------------------------------------------------

Write-Host 'Sync-Train - emulatore Android' -ForegroundColor Green

if ($env:PROCESSOR_ARCHITECTURE -ne 'AMD64') {
    Stop-Script 'questo script funziona su Windows a 64 bit con processore Intel o AMD.'
}

$SdkDir = Find-Sdk
$script:AdbExe = Join-Path $SdkDir 'platform-tools\adb.exe'
$script:EmulatorExe = Join-Path $SdkDir 'emulator\emulator.exe'
$CartellaAvd = Get-CartellaAvd
$DirAvd = Join-Path $CartellaAvd "$NomeAvd.avd"
$IniAvd = Join-Path $CartellaAvd "$NomeAvd.ini"
# Un registro nuovo a ogni avvio (un emulatore che si sta chiudendo può tenere occupato il vecchio);
# si tengono solo gli ultimi tre
$Registro = Join-Path $env:TEMP ('sync-train-emulatore-{0:yyyyMMdd-HHmmss}.log' -f (Get-Date))
Get-ChildItem -Path $env:TEMP -Filter 'sync-train-emulatore*.log' -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -Skip 3 |
    Remove-Item -Force -ErrorAction SilentlyContinue
Write-Passo "Android SDK: $SdkDir"

if ($Elimina) {
    if (Get-ProcessiEmulatore) {
        Write-Nota 'Spengo l''emulatore...'
        Stop-Emulatore
    }
    foreach ($percorso in @($DirAvd, $IniAvd)) {
        if (Test-Path -LiteralPath $percorso) { Remove-Item -LiteralPath $percorso -Recurse -Force }
    }
    Write-Host "`nTelefono virtuale $NomeAvd eliminato. L'Android SDK resta dov'è." -ForegroundColor Green
    exit 0
}

# Cosa c'è e cosa manca
$mancanti = @()
if (Test-Path $script:AdbExe) { Write-Nota 'platform-tools (adb): presente' }
else { $mancanti += Find-Pacchetto 'platform-tools' }
if (Test-Path $script:EmulatorExe) { Write-Nota 'Emulatore: presente' }
else { $mancanti += Find-Pacchetto 'emulator' }
$immagine = Find-Immagini $SdkDir | Sort-Object Api -Descending | Select-Object -First 1
if ($immagine) { Write-Nota "Immagine di sistema: $($immagine.Percorso) (Android API $($immagine.Api))" }
else { $mancanti += Find-Pacchetto $ImmagineDaScaricare }

if ($mancanti.Count -gt 0) {
    $totale = ($mancanti | Measure-Object -Property Dimensione -Sum).Sum
    Write-Passo ("Da scaricare (circa {0:N1} GB, solo la prima volta):" -f ($totale / 1GB))
    foreach ($m in $mancanti) { Write-Nota ("{0}  {1:N0} MB  {2}" -f $m.Percorso, ($m.Dimensione / 1MB), $m.Url) }
}

if ($Verifica) {
    if (Test-Path $script:EmulatorExe) {
        Write-Passo 'Accelerazione hardware'
        Write-Nota ((Invoke-Programma $script:EmulatorExe @('-accel-check')) -replace "`n", "`n   ")
    }
    Write-Passo 'Telefono virtuale'
    if (Test-Path $IniAvd) { Write-Nota "$NomeAvd esiste già ($DirAvd)" } else { Write-Nota "$NomeAvd verrà creato in $DirAvd" }
    exit 0
}

if ($mancanti.Count -gt 0) {
    $risposta = Read-Host "`nScarico e installo nell'Android SDK ($SdkDir)? [S/n]"
    if ($risposta -and $risposta.Trim().ToLower() -notin @('s', 'si', 'sì', 'y', 'yes')) { Stop-Script 'annullato.' }
    foreach ($m in $mancanti) {
        $destinazione = $SdkDir
        if ($m.Percorso -like 'system-images;*') {
            $parti = $m.Percorso.Split(';')
            $destinazione = Join-Path $SdkDir "system-images\$($parti[1])\$($parti[2])"
        }
        Install-Pacchetto $m $destinazione
    }
    $immagine = Find-Immagini $SdkDir | Sort-Object Api -Descending | Select-Object -First 1
    if (-not $immagine) { Stop-Script 'l''immagine di sistema non risulta installata.' }
}

Write-Passo 'Controllo l''accelerazione hardware'
$accel = Invoke-Programma $script:EmulatorExe @('-accel-check')
if ($accel -notmatch '(?m)^\s*0\s*$') {
    Write-Host $accel
    Stop-Script ("l'emulatore ha bisogno della virtualizzazione. Apri 'Attiva o disattiva funzionalità " +
        "di Windows', attiva 'Piattaforma hypervisor Windows' e riavvia il PC. Se non basta, attiva la " +
        "virtualizzazione (Intel VT-x o AMD-V/SVM) nelle impostazioni del BIOS.")
}
Write-Nota (($accel -split "`n" | Where-Object { $_ -match 'usable|utilizzabile|installed' }) -join ' ')

Write-Passo "Telefono virtuale $NomeAvd"
$ricrea = -not (Test-Path $IniAvd) -or -not (Test-Path (Join-Path $DirAvd 'config.ini'))
if (-not $ricrea) {
    $config = Read-Proprieta (Join-Path $DirAvd 'config.ini')
    # si rifà la configurazione se manca l'immagine o se è di una versione precedente di questo script
    # (processori, scheda video); i dati del telefono restano
    $ricrea = -not (Test-Path (Join-Path $SdkDir $config['image.sysdir.1'])) -or
        $config['hw.cpu.ncore'] -ne "$CoreEmulatore" -or $config['hw.gpu.mode'] -ne 'host'
}
if ($ricrea) {
    if (Get-ProcessiEmulatore) {
        Write-Nota 'Spengo l''emulatore per cambiargli la configurazione...'
        Stop-Emulatore
    }
    New-Avd $immagine $CartellaAvd
    Write-Nota "Creato in $DirAvd"
} else {
    Write-Nota 'Già pronto.'
}

if ($Azzera -and (Get-ProcessiEmulatore)) {
    Write-Nota 'Spengo l''emulatore per azzerarlo...'
    Stop-Emulatore
}

Write-Passo 'Finestra dell''emulatore'
if (Set-FinestraEmulatore $SdkDir) {
    Write-Nota 'Impostata: finestra normale di Windows (X per chiudere) e scheda video ad alte prestazioni.'
    if (Get-ProcessiEmulatore) {
        Write-Nota 'Riavvio l''emulatore perché le usi (solo questa volta)...'
        Stop-Emulatore
    }
} else {
    Write-Nota 'Finestra normale di Windows e scheda video ad alte prestazioni: già impostate.'
}

Write-Passo 'Avvio dell''emulatore'
if (Wait-StatoStabile) {
    Write-Nota 'È già acceso.'
} else {
    if (Get-ProcessiEmulatore) {
        Write-Nota 'L''emulatore era acceso ma non risponde: lo riavvio.'
        Stop-Emulatore
    }
    # L'emulatore deve usare questo SDK e questa cartella dei telefoni virtuali
    $env:ANDROID_HOME = $SdkDir
    $env:ANDROID_SDK_ROOT = $SdkDir
    $env:ANDROID_AVD_HOME = $CartellaAvd
    # L'italiano si può impostare solo sulle immagini senza Google Play (servono i permessi di root)
    $italiano = ($ricrea -or $Azzera.IsPresent) -and -not $immagine.PlayStore
    Start-Emulatore $Azzera.IsPresent $italiano $Registro
    Write-Nota 'La prima volta ci vogliono un paio di minuti; poi molto meno.'
    Wait-Avvio $italiano $Registro
}
Invoke-Adb shell input keyevent 82 | Out-Null
Add-PulsantiFinestra

Write-Passo 'Installo Sync-Train'
$percorsoApk = Get-Apk
$esito = Invoke-Adb install -r $percorsoApk
if ($esito -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') {
    Write-Avviso 'nell''emulatore c''era una versione firmata in modo diverso: la tolgo (i suoi dati si perdono).'
    Invoke-Adb uninstall $Pacchetto | Out-Null
    $esito = Invoke-Adb install $percorsoApk
}
if ($esito -notmatch 'Success') { Stop-Script "installazione non riuscita:`n$esito" }
Write-Nota 'Installata.'

Write-Passo "Copio i file di esempio in $CartellaEsempi"
Invoke-Adb shell mkdir -p $CartellaEsempi | Out-Null
$copiati = 0
foreach ($f in Get-ChildItem -LiteralPath (Join-Path $Radice 'esempi') -File) {
    $esito = Invoke-Adb push $f.FullName "$CartellaEsempi/$($f.Name)"
    if ($LASTEXITCODE -eq 0) { $copiati++ } else { Write-Avviso "non riesco a copiare $($f.Name): $esito" }
}
Write-Nota "$copiati file copiati."

Invoke-Adb shell am start -n "$Pacchetto/.MainActivity" | Out-Null

Write-Host ''
Write-Host 'Fatto! Sync-Train è aperta nell''emulatore. Per provarla con i file di esempio:' -ForegroundColor Green
Write-Host '  1. Premi "Concedi permessi" e consenti tutto (anche dati passati e in background).'
Write-Host '  2. Premi "+ Nuova sincronizzazione" e scegli File, poi Scegli: apri Download >'
Write-Host '     sync-train-esempi, premi "Usa questa cartella" (Use this folder) e consenti (Allow).'
Write-Host '  3. In "Dove scrivere" scegli "Samsung Health e Health Connect", in "Cosa sincronizzare"'
Write-Host '     premi Tutto, poi Salva e Sincronizza. Il registro mostra cosa è stato copiato.'
Write-Host ''
Write-Host 'Puoi chiudere questa finestra: l''emulatore resta acceso. Per spegnerlo premi la X della sua finestra.'
Write-Host 'Altre opzioni: -Azzera (telefono pulito), -Elimina (toglie il telefono virtuale).'
