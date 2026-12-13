@echo off
REM One-time setup of the UrbanClay AI worker on a Windows PC.
REM Needs: Python 3.11+ (python.org, tick "Add to PATH") and Ollama (ollama.com).
cd /d "%~dp0"
echo Creating Python environment...
python -m venv .venv || goto :error
call .venv\Scripts\activate.bat
python -m pip install --upgrade pip
pip install -r requirements.txt || goto :error
echo Downloading the Llama AI model (about 5 GB, one time)...
ollama pull llama3.1:8b || goto :error
if not exist .env copy .env.example .env
echo.
echo Setup done. Now open ".env" in Notepad and paste your Supabase URL and secret key (sb_secret_...).
echo Then double-click start_worker.bat
pause
exit /b 0
:error
echo Setup failed. See the message above.
pause
exit /b 1
