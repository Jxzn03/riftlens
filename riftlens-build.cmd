@echo off
rem Startet die App in einem eigenen Prozess.
rem "riftlens-build.cmd --rebuild" baut dist\league-tool-modern.jar neu.
rem "--no-launch" (an beliebiger Stelle) baut nur, ohne die App zu starten.
setlocal
cd /d "%~dp0"

set "JAR=dist\league-tool-modern.jar"
set "REBUILD="
set "NOLAUNCH="
:args
if "%~1"=="" goto argsdone
if /I "%~1"=="--rebuild" set "REBUILD=1"
if /I "%~1"=="--no-launch" set "NOLAUNCH=1"
shift
goto args
:argsdone

if defined REBUILD goto build
if exist "%JAR%" goto run

:build
echo Baue die moderne Oberflaeche ...
call "%~dp0mvnw.cmd" -q -Pmodern -Dmaven.test.skip=true package
if errorlevel 1 (
    echo Build fehlgeschlagen.
    exit /b 1
)
rem Das Klassen-Archiv passt nicht mehr zum neuen Jar und wird von Java nicht selbst erneuert (schreibgeschuetzt, daher /f).
if exist "%USERPROFILE%\.leaguetool\modern-ui\app.jsa" del /f /q "%USERPROFILE%\.leaguetool\modern-ui\app.jsa"

:run
if defined NOLAUNCH goto done

rem Startzeit: gemeinsames Klassen-Archiv wird beim Beenden angelegt, wenn es fehlt.
start "" javaw -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xms16m -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30 -XX:+AutoCreateSharedArchive "-XX:SharedArchiveFile=%USERPROFILE%\.leaguetool\modern-ui\app.jsa" -jar "%JAR%"

:done
endlocal
