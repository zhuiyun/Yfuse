@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0..\.." || exit /b 1
if /i not "%PROCESSOR_ARCHITECTURE%"=="AMD64" exit /b 2
set "VSWHERE=%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe"
if not exist "%VSWHERE%" goto missing
set "VSDIR="
pushd "%ProgramFiles(x86)%\Microsoft Visual Studio\Installer" || exit /b 2
for /f "delims=" %%D in ('.\vswhere.exe -latest -products * -version "[17.0,18.0)" -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath') do set "VSDIR=%%D"
popd
if not defined VSDIR goto missing
set "VSCMD_SKIP_SENDTELEMETRY=1"
call "%VSDIR%\Common7\Tools\VsDevCmd.bat" -no_logo -arch=x64 -host_arch=x64
if errorlevel 1 exit /b 2
if /i not "%VSCMD_ARG_TGT_ARCH%"=="x64" goto missing
echo MSVC %VCToolsVersion% Windows SDK %WindowsSDKVersion%
python -I -B windowsApp\ci\windows_ci.py
exit /b %errorlevel%
:missing
echo Preinstalled Visual Studio 2022 with C++ x64 tools and Windows SDK required.
exit /b 2
