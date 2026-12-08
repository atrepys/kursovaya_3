@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0"
set "JAVA_EXE="
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
if defined JAVA_EXE goto check_files
for %%J in (java.exe) do set "JAVA_EXE=%%~$PATH:J"
if not defined JAVA_EXE goto no_java

:check_files
if not exist "%~dp0ElibraryAnalyzer.jar" goto missing_files
if not exist "%~dp0javafx\win\" goto missing_files
"%JAVA_EXE%" --module-path "%~dp0javafx\win" --add-modules javafx.controls,javafx.web -jar "%~dp0ElibraryAnalyzer.jar" %*
set "APP_EXIT_CODE=%ERRORLEVEL%"
if "%APP_EXIT_CODE%"=="0" exit /b 0
echo.
echo Failed to start. A 64-bit Java 17 or newer is required.
echo Java executable: "%JAVA_EXE%"
pause
exit /b %APP_EXIT_CODE%

:no_java
echo Java was not found. Install 64-bit Java 17 or newer.
echo Java must be on PATH or in JAVA_HOME.
pause
exit /b 1

:missing_files
echo Application files are missing. Extract the entire ZIP into one folder.
pause
exit /b 1
