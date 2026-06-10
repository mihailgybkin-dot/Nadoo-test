@echo off
setlocal
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-and-restart-docker.ps1" %*
set EXIT=%ERRORLEVEL%
if not "%EXIT%"=="0" exit /b %EXIT%
endlocal
exit /b 0
