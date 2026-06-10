@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo Nadoo: http://localhost:8080
echo Откройте: http://localhost:8080/Страница%%20семейный%%20кабинет%%20(Ребенок)/code.html
python -m http.server 8080 2>nul || py -m http.server 8080
pause
