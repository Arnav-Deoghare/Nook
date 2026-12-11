@echo off
setlocal EnableExtensions EnableDelayedExpansion
cd /d "%~dp0"
title Nook dev

rem Nook developer menu: connect your phone over Wi-Fi without typing addresses,
rem install on the phone and emulator together, watch logs, and build signed releases.

set "PKG=com.arnav.nook"
set "AVD=nookA"
set "EMU=emulator-5554"
if not defined ANDROID_HOME if defined ANDROID_SDK_ROOT set "ANDROID_HOME=%ANDROID_SDK_ROOT%"
if not defined ANDROID_HOME set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
set "PATH=%ANDROID_HOME%\platform-tools;%PATH%"
set "EMULATOR=%ANDROID_HOME%\emulator\emulator.exe"
set "DEBUG_APK=app\build\outputs\apk\debug\app-debug.apk"
set "RELEASE_APK=app\build\outputs\apk\release\app-release.apk"
set "KEYDIR=%USERPROFILE%\.nook-keys"
set "KEYSTORE=%KEYDIR%\nook-release.jks"
set "SIGNPROPS=%KEYDIR%\signing.properties"
set "DEVFILE=%~dp0.last-device.txt"
rem This adb backend finds phones with Wireless debugging on by itself (no IP:port typing).
set "ADB_MDNS_OPENSCREEN=1"

where adb >nul 2>nul
if errorlevel 1 (
    echo adb not found in %ANDROID_HOME%\platform-tools. Install Android SDK Platform-Tools.
    pause
    exit /b 1
)
adb start-server >nul 2>nul

:menu
cls
echo ============================ Nook dev ============================
echo.
call :showdevices
echo.
echo   1  Build and install on every connected device (phone + emulator)
echo   2  Connect phone over Wi-Fi (finds it by itself)
echo   3  Pair a new phone (first time only)
echo   4  Start the emulator
echo   5  Live logs (Nook only)
echo   6  Release build: next alpha   (1.0.0 -^> 1.0.1-alpha.1 -^> 1.0.1-alpha.2)
echo   7  Release build: stable       (1.0.1-alpha.N -^> 1.0.1)
echo   8  Create the release signing key (once)
echo   0  Exit
echo.
set "CHOICE="
set /p "CHOICE=Choose: "
echo.
if "%CHOICE%"=="1" call :install & goto :back
if "%CHOICE%"=="2" call :connectphone & goto :back
if "%CHOICE%"=="3" call :pair & goto :back
if "%CHOICE%"=="4" call :emulator & goto :back
if "%CHOICE%"=="5" call :logs & goto :back
if "%CHOICE%"=="6" set "NOOK_MODE=alpha" & call :release & goto :back
if "%CHOICE%"=="7" set "NOOK_MODE=stable" & call :release & goto :back
if "%CHOICE%"=="8" call :createkey & goto :back
if "%CHOICE%"=="0" exit /b 0
goto :menu

:back
echo.
pause
goto :menu


rem ------------------------------------------------------------------ devices

:showdevices
call :countdevices
echo Connected:
for /f "skip=1 tokens=1,2" %%a in ('adb devices') do if "%%b"=="device" (
    set "S=%%a"
    if "!S:~0,9!"=="emulator-" (echo    emulator  %%a) else (echo    phone     %%a)
)
if "!PHONES!!EMUS!"=="00" echo    nothing yet
exit /b 0

:countdevices
set "PHONES=0"
set "EMUS=0"
for /f "skip=1 tokens=1,2" %%a in ('adb devices') do if "%%b"=="device" (
    set "S=%%a"
    if "!S:~0,9!"=="emulator-" (set /a EMUS+=1) else (set /a PHONES+=1)
)
exit /b 0


rem ------------------------------------------------------------------ phone

:connectphone
call :countdevices
if !PHONES! gtr 0 (
    echo Phone already connected.
    exit /b 0
)
echo Looking for your phone on the Wi-Fi ...
echo Phone: Developer options ^> Wireless debugging must be ON, same Wi-Fi as this laptop.
set "FOUND="
for /l %%t in (1,1,6) do if not defined FOUND (
    for /f "tokens=1,2,3" %%a in ('adb mdns services 2^>nul ^| findstr _adb-tls-connect') do if not defined FOUND (
        adb connect %%c >nul 2>nul
        call :countdevices
        if !PHONES! gtr 0 set "FOUND=%%c"
    )
    if not defined FOUND timeout /t 2 /nobreak >nul
)
if not defined FOUND if exist "%DEVFILE%" (
    set "LAST="
    set /p LAST=<"%DEVFILE%"
    if defined LAST (
        echo Not found automatically. Trying the last address !LAST! ...
        adb connect !LAST! >nul 2>nul
        call :countdevices
        if !PHONES! gtr 0 set "FOUND=!LAST!"
    )
)
if defined FOUND (
    >"%DEVFILE%" echo !FOUND!
    echo Phone connected at !FOUND!.
    exit /b 0
)
echo.
echo Couldn't find the phone. Check:
echo   - Wireless debugging is ON and the phone is unlocked.
echo   - Phone and laptop are on the same Wi-Fi, not a guest network.
echo   - This laptop is paired with the phone: menu option 3, once.
if /i "%~1"=="quiet" exit /b 1
echo.
set "MANUAL="
set /p "MANUAL=Or type the IP:port shown under Wireless debugging (Enter to skip): "
if not defined MANUAL exit /b 1
adb connect !MANUAL!
call :countdevices
if !PHONES! gtr 0 (
    >"%DEVFILE%" echo !MANUAL!
    echo Phone connected.
    exit /b 0
)
echo Still not connected.
exit /b 1

:pair
echo On the phone: Developer options ^> Wireless debugging ^> "Pair device with pairing code".
echo Keep that dialog open.
echo.
echo Looking for the pairing dialog on the Wi-Fi ...
set "PADDR="
for /l %%t in (1,1,6) do if not defined PADDR (
    for /f "tokens=1,2,3" %%a in ('adb mdns services 2^>nul ^| findstr _adb-tls-pairing') do if not defined PADDR set "PADDR=%%c"
    if not defined PADDR timeout /t 2 /nobreak >nul
)
if defined PADDR (
    echo Found it at !PADDR!.
) else (
    set /p "PADDR=Not found. Type the IP:port shown in the pairing dialog: "
)
if not defined PADDR exit /b 1
set "PCODE="
set /p "PCODE=Type the 6-digit code from the dialog: "
adb pair !PADDR! !PCODE!
if errorlevel 1 (
    echo Pairing failed. Open the dialog again for a fresh code and retry.
    exit /b 1
)
echo Paired. Connecting ...
timeout /t 2 /nobreak >nul
call :connectphone
exit /b %errorlevel%


rem ------------------------------------------------------------------ emulator

:emulator
if not exist "%EMULATOR%" (
    echo Emulator not found at %EMULATOR%
    exit /b 1
)
adb devices | findstr /b "%EMU%" >nul
if errorlevel 1 (
    echo Starting emulator %AVD% ...
    start "Nook emulator %AVD%" "%EMULATOR%" -avd %AVD%
) else (
    echo Emulator already running.
)
echo Waiting for it to boot (can take a minute or two) ...
adb -s %EMU% wait-for-device
:emuboot
set "BOOTED="
for /f "delims=" %%b in ('adb -s %EMU% shell getprop sys.boot_completed 2^>nul') do set "BOOTED=%%b"
if not "!BOOTED!"=="1" (
    timeout /t 3 /nobreak >nul
    goto :emuboot
)
echo Emulator ready.
exit /b 0


rem ------------------------------------------------------------------ install

:install
call :connectphone quiet
echo.
call :countdevices
if "!PHONES!!EMUS!"=="00" (
    echo No phone or emulator connected. Use option 2 or 4 first.
    exit /b 1
)
echo Building the latest code ...
call gradlew.bat assembleDebug
if errorlevel 1 (
    echo Build failed, see above.
    exit /b 1
)
set "FAILED=0"
for /f "skip=1 tokens=1,2" %%a in ('adb devices') do if "%%b"=="device" (
    echo.
    echo Installing on %%a ...
    adb -s %%a install -r "%DEBUG_APK%"
    if errorlevel 1 (
        set "FAILED=1"
        echo Install failed on %%a. "UPDATE_INCOMPATIBLE" means Nook there is signed with a
        echo different key; only uninstalling fixes that, and it deletes Nook's chats on that device.
    ) else (
        adb -s %%a shell am start -n %PKG%/.MainActivity >nul
    )
)
echo.
if "!FAILED!"=="0" (echo Done. Nook is open on every connected device.) else (echo Done, with errors above.)
exit /b 0


rem ------------------------------------------------------------------ logs

:logs
call :countdevices
set "N=0"
for /f "skip=1 tokens=1,2" %%a in ('adb devices') do if "%%b"=="device" (
    set /a N+=1
    set "DEV!N!=%%a"
    echo   !N!  %%a
)
if "!N!"=="0" (
    echo No device connected.
    exit /b 1
)
set "PICK=1"
if !N! gtr 1 set /p "PICK=Which device? "
set "SEL=!DEV%PICK%!"
if not defined SEL (
    echo Not a device number.
    exit /b 1
)
set "PID="
for /f %%p in ('adb -s !SEL! shell pidof %PKG% 2^>nul') do set "PID=%%p"
if not defined PID (
    echo Starting Nook ...
    adb -s !SEL! shell am start -n %PKG%/.MainActivity >nul
    timeout /t 3 /nobreak >nul
    for /f %%p in ('adb -s !SEL! shell pidof %PKG% 2^>nul') do set "PID=%%p"
)
if not defined PID (
    echo Nook isn't running on !SEL!.
    exit /b 1
)
echo Nook logs from !SEL!. Press Ctrl+C to stop (answer N to come back to the menu).
echo If Nook restarts, pick this option again to follow the new process.
echo.
adb -s !SEL! logcat -v color --pid=!PID!
exit /b 0


rem ------------------------------------------------------------------ release

:release
if not exist "%SIGNPROPS%" (
    echo No release signing key yet. Run option 8 once first.
    exit /b 1
)
copy /y "app\build.gradle.kts" "%TEMP%\nook-build.gradle.kts.bak" >nul
set "NEWVER="
for /f "usebackq delims=" %%v in (`powershell -NoProfile -ExecutionPolicy Bypass -Command "$c=[IO.File]::ReadAllText('%~f0'); $i=$c.LastIndexOf(':__BUMP__'); iex $c.Substring($i+9)"`) do set "NEWVER=%%v"
if not defined NEWVER (
    echo Couldn't update the version in app\build.gradle.kts.
    copy /y "%TEMP%\nook-build.gradle.kts.bak" "app\build.gradle.kts" >nul
    exit /b 1
)
echo Building Nook !NEWVER! (signed release) ...
call gradlew.bat assembleRelease
if errorlevel 1 (
    echo Build failed, so the version change was undone.
    copy /y "%TEMP%\nook-build.gradle.kts.bak" "app\build.gradle.kts" >nul
    exit /b 1
)
if not exist "%RELEASE_APK%" (
    echo The release APK wasn't signed. Check %SIGNPROPS%.
    copy /y "%TEMP%\nook-build.gradle.kts.bak" "app\build.gradle.kts" >nul
    exit /b 1
)
if not exist dist mkdir dist
set "OUT=dist\nook-!NEWVER!.apk"
copy /y "%RELEASE_APK%" "!OUT!" >nul
certutil -hashfile "!OUT!" SHA256 | findstr /v ":" > "!OUT!.sha256.txt"
echo.
echo Built !OUT!
echo.
echo To publish it:
echo   1. Commit the version change in app\build.gradle.kts.
echo   2. On GitHub: Releases ^> Draft a new release ^> tag v!NEWVER!
echo   3. Attach !OUT! and write a line or two about what changed.
if /i "%NOOK_MODE%"=="alpha" echo   4. Tick "Set as a pre-release". Nook still offers alpha builds as updates.
echo.
echo Phones with a release build of Nook will offer it within a day, or right away from
echo Settings ^> About ^> Check for updates.
start "" explorer "dist"
exit /b 0


rem ------------------------------------------------------------------ signing key

:createkey
if exist "%KEYSTORE%" (
    echo A release key already exists at %KEYSTORE%.
    echo Keep using it: every future update has to be signed with this same key.
    exit /b 0
)
set "KT="
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\keytool.exe" set "KT=%JAVA_HOME%\bin\keytool.exe"
if not defined KT for /f "delims=" %%k in ('where keytool 2^>nul') do if not defined KT set "KT=%%k"
if not defined KT (
    echo keytool not found. It comes with the JDK; make sure Java 17 is installed and on PATH.
    exit /b 1
)
echo This creates the key that signs every Nook release. Android only installs an update
echo signed with the same key, so if you lose the key or its password, phones can't update.
echo.
echo Choose a password: letters and digits only, at least 8 characters. Write it down.
call :readsecret "Password"
set "KP=!SECRET!"
call :readsecret "Same password again"
if not "!KP!"=="!SECRET!" (
    echo The two passwords don't match.
    exit /b 1
)
if "!KP:~7,1!"=="" (
    echo Too short: use at least 8 characters.
    exit /b 1
)
echo !KP!| findstr /r /x "[A-Za-z0-9]*" >nul
if errorlevel 1 (
    echo Use only letters and digits.
    exit /b 1
)
if not exist "%KEYDIR%" mkdir "%KEYDIR%"
"%KT%" -genkeypair -keystore "%KEYSTORE%" -storetype PKCS12 -alias nook -keyalg RSA -keysize 4096 -validity 36500 -storepass "!KP!" -keypass "!KP!" -dname "CN=Nook, O=Arnav"
if errorlevel 1 (
    echo keytool failed, see above.
    exit /b 1
)
set "KSFWD=%KEYSTORE:\=/%"
(
    echo # Nook release signing. Created by dev.bat. Never commit or share this file.
    echo storeFile=!KSFWD!
    echo storePassword=!KP!
    echo keyAlias=nook
    echo keyPassword=!KP!
) > "%SIGNPROPS%"
set "KP="
set "SECRET="
echo.
echo Done. The key is in %KEYDIR%
echo Back up that whole folder in two safe places (not in the git repo).
exit /b 0

:readsecret
set "SECRET="
for /f "usebackq delims=" %%p in (`powershell -NoProfile -Command "$s=Read-Host '%~1' -AsSecureString; [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($s))"`) do set "SECRET=%%p"
exit /b 0


rem The PowerShell below is run by the release option to bump the version; cmd never reaches it.
goto :eof
:__BUMP__
$f = 'app\build.gradle.kts'
$t = [IO.File]::ReadAllText($f)
$codeMatch = [regex]::Match($t, 'versionCode\s*=\s*(\d+)')
$nameMatch = [regex]::Match($t, 'versionName\s*=\s*"([^"]+)"')
if (-not $codeMatch.Success -or -not $nameMatch.Success) { exit 1 }
$code = [int]$codeMatch.Groups[1].Value
$name = $nameMatch.Groups[1].Value
$m = [regex]::Match($name, '^(\d+)\.(\d+)\.(\d+)(?:-alpha\.(\d+))?$')
if (-not $m.Success) { exit 1 }
$maj = [int]$m.Groups[1].Value
$min = [int]$m.Groups[2].Value
$pat = [int]$m.Groups[3].Value
$isAlpha = $m.Groups[4].Success
if ($env:NOOK_MODE -eq 'alpha') {
    if ($isAlpha) { $new = "$maj.$min.$pat-alpha.$([int]$m.Groups[4].Value + 1)" } else { $new = "$maj.$min.$($pat + 1)-alpha.1" }
} else {
    if ($isAlpha) { $new = "$maj.$min.$pat" } else { $new = "$maj.$min.$($pat + 1)" }
}
$t = [regex]::Replace($t, 'versionCode\s*=\s*\d+', "versionCode = $($code + 1)")
$t = [regex]::Replace($t, 'versionName\s*=\s*"[^"]+"', "versionName = `"$new`"")
[IO.File]::WriteAllText((Resolve-Path $f), $t)
Write-Output $new
