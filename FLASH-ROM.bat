@echo off
setlocal
cd /d "%~dp0tools"
where py >nul 2>nul && (set PY=py -3) || (set PY=python)
%PY% --version >nul 2>nul || (echo Python tiada. Pasang dari python.org dan tick "Add python.exe to PATH". & pause & exit /b 1)
%PY% lancelot_tool.py flash-rom
pause
