@echo off
chcp 65001 >nul
title Criando o app Baixador
cd /d "%~dp0"

echo === Verificando o Python ===
where py >nul 2>nul && (set PY=py) || (where python >nul 2>nul && (set PY=python) || (
  echo Python nao encontrado. Instale em python.org e marque "Add Python to PATH".
  pause
  exit /b 1
))

echo.
echo === Instalando dependencias ===
%PY% -m pip install -U --pre "yt-dlp[default]"
%PY% -m pip install -U customtkinter pillow imageio-ffmpeg pystray pyinstaller curl_cffi
if errorlevel 1 (
  echo Falha ao instalar. Verifique sua internet.
  pause
  exit /b 1
)

echo.
echo === Criando o .exe (pode levar alguns minutos) ===
set DATA=
if exist banner.png set DATA=--add-data "banner.png;."
if exist musica.wav set DATA=%DATA% --add-data "musica.wav;."
if exist musica.mp3 set DATA=%DATA% --add-data "musica.mp3;."
if exist musica.m4a set DATA=%DATA% --add-data "musica.m4a;."
%PY% -m PyInstaller --noconsole --onefile --clean --name "BaixaTrecos3000" --collect-all yt_dlp --collect-all customtkinter --collect-all imageio_ffmpeg --collect-all curl_cffi --hidden-import pystray._win32 %DATA% baixador_youtube.py
if errorlevel 1 (
  echo Falha ao criar o app.
  pause
  exit /b 1
)

echo.
echo === Pronto! ===
if exist banner.png copy /y banner.png dist\banner.png >nul
for %%E in (wav mp3 m4a) do if exist musica.%%E copy /y musica.%%E dist\musica.%%E >nul
echo O app esta em: %~dp0dist\BaixaTrecos3000.exe
echo Para trocar o banner ou a musica, substitua banner.png / musica.wav ao lado do .exe.
echo Dica: botao direito ^> Enviar para ^> Area de trabalho (atalho).
explorer "%~dp0dist"
pause
