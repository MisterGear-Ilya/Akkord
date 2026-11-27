@echo off
cd /d "%~dp0"
if not exist .venv python -m venv .venv
call .venv\Scripts\activate
python -m pip install --upgrade pip
pip install flask soundfile numpy torch transformers sentencepiece
python server.py
pause
