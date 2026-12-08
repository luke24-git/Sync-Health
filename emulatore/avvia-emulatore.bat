@echo off
rem Doppio clic: avvia l'emulatore Android con Ponte Salute e i file di esempio.
rem Da riga di comando accetta le opzioni dello script: -Azzera, -Elimina, -Verifica, -Apk file.apk
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0avvia-emulatore.ps1" %*
echo.
pause
