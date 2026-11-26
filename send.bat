@echo off
rem Использование: send.bat АДРЕС_ЧАСОВ [файл.txt]
rem Нужен uv: winget install astral-sh.uv
set FILE=%2
if "%FILE%"=="" set FILE=text.txt
uv run --with "git+https://github.com/cmf-tech-community/cmf-watch-sdk@cccaf794a372f98ec223ffa6f25db0960cb1c1c6" python send_text.py %FILE% --address %1
pause
