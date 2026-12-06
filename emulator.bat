@echo off
setlocal EnableExtensions
cd /d "%~dp0"
title Nook emulator

rem Starts the "nookA" emulator (if it isn't running), waits for it to boot,
rem builds the latest code, installs it on the emulator and opens the app.

set "PKG=com.arnav.nook"
set "AVD=nookA"
set "EMU=emulator-5554"
if not defined ANDROID_HOME set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
set "ADB=%ANDROID_HOME%\platform-tools\adb.exe"
set "EMULATOR=%ANDROID_HOME%\emulator\emulator.exe"
set "APK=app\build\outputs\apk\debug\app-debug.apk"

if not exist "%EMULATOR%" (
    echo Emulator not found at %EMULATOR%
    goto :fail
)

"%ADB%" start-server >nul 2>nul
"%ADB%" devices | findstr /b "%EMU%" >nul
if errorlevel 1 (
    echo Starting emulator %AVD% ...
    start "Nook emulator %AVD%" "%EMULATOR%" -avd %AVD%
) else (
    echo Emulator already running.
)

echo Waiting for it to boot (can take a minute or two) ...
"%ADB%" -s %EMU% wait-for-device
:boot
set "BOOTED="
for /f "delims=" %%b in ('"%ADB%" -s %EMU% shell getprop sys.boot_completed 2^>nul') do set "BOOTED=%%b"
if not "%BOOTED%"=="1" (
    timeout /t 3 /nobreak >nul
    goto :boot
)
echo Booted.

echo Building the latest code ...
call gradlew.bat assembleDebug
if errorlevel 1 goto :fail

echo Installing Nook on the emulator ...
"%ADB%" -s %EMU% install -r "%APK%"
if errorlevel 1 goto :fail
"%ADB%" -s %EMU% shell am start -n %PKG%/.MainActivity >nul

echo.
echo Done. Nook is open on the emulator. This window closes in 10 seconds.
timeout /t 10 >nul
exit /b 0

:fail
echo.
echo Something went wrong, see above.
pause
exit /b 1
