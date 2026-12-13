@echo off
REM Starts the UrbanClay AI worker. Keep this window open (or add it to Windows Startup).
cd /d "%~dp0"
call .venv\Scripts\activate.bat
:loop
python main.py
echo Worker stopped. Restarting in 10 seconds...
timeout /t 10 >nul
goto loop
