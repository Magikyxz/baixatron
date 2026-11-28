@echo off
chcp 65001 >nul
title Criando o Baixatron (um unico .exe)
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
%PY% -m pip install -U customtkinter pillow imageio-ffmpeg pystray curl_cffi pyinstaller
if errorlevel 1 (
  echo Falha ao instalar. Verifique sua internet.
  pause
  exit /b 1
)

echo.
echo === Criando o Baixatron.exe (pode levar alguns minutos) ===
%PY% -m PyInstaller --noconfirm --clean Baixatron.spec
if errorlevel 1 (
  echo Falha ao criar o app.
  pause
  exit /b 1
)

echo.
echo === Pronto! ===
echo O app esta em: %~dp0dist\Baixatron.exe
echo E so esse arquivo: baixou, abriu. Nao precisa de pasta nem de Python.
echo Dica: botao direito ^> Enviar para ^> Area de trabalho (atalho).
explorer "%~dp0dist"
pause
