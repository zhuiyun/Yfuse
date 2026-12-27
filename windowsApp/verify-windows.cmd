@echo off
setlocal
cd /d "%~dp0"
if not defined JAVA_HOME goto missing
if not exist "%JAVA_HOME%\bin\javac.exe" goto missing
if not defined PYTHON set "PYTHON=python"
"%PYTHON%" -B -c "import sys; assert sys.version_info.major == 3" || goto missing
where cl.exe >nul 2>&1 || goto missing
if /i not "%VSCMD_ARG_TGT_ARCH%"=="x64" goto missing
if not defined GRADLE_USER_HOME set "GRADLE_USER_HOME=%USERPROFILE%\.gradle"
set "GRADLE="
rem Run the existing distribution directly. A wrapper can download before --offline takes effect.
for /d %%D in ("%GRADLE_USER_HOME%\wrapper\dists\gradle-9.9.4-bin\*") do (
    if exist "%%~fD\gradle-9.9.4\bin\gradle.bat" set "GRADLE=%%~fD\gradle-9.9.4\bin\gradle.bat"
)
if not defined GRADLE goto missing
set "YFUSE_WINDOWS_SMOKE=1"
call "%GRADLE%" --offline --no-daemon -Porg.gradle.java.installations.auto-download=false -PwindowsYCore=true jvmTest
if errorlevel 1 exit /b 1
call "%GRADLE%" --offline --no-daemon -Porg.gradle.java.installations.auto-download=false -PwindowsYCore=true run
exit /b %errorlevel%
:missing
echo Missing local prerequisites. See windowsApp\README.md. No installation attempted.
exit /b 2
