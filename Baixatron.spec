# -*- mode: python ; coding: utf-8 -*-
"""Gera um unico .exe (Baixatron.exe): sem pasta, sem Python, sem ffmpeg instalado."""
import os
from PyInstaller.utils.hooks import collect_all

# banner + musica de fundo vao embutidos (o app toca a musica ao abrir).
# Para gerar uma versao SEM musica (ex.: publicar no GitHub), defina BAIXATRON_SEM_MUSICA=1 antes do build.
datas = [('banner.png', '.')] if os.path.exists('banner.png') else []
if os.environ.get('BAIXATRON_SEM_MUSICA') != '1':
    for _arq in ('musica.mp3', 'musica.wav', 'musica.m4a', 'music.mp3', 'music.wav'):
        if os.path.exists(_arq):
            datas.append((_arq, '.'))
            break

binaries = []
hiddenimports = ['pystray._win32']
for _pacote in ('yt_dlp', 'customtkinter', 'imageio_ffmpeg', 'curl_cffi'):
    _d, _b, _h = collect_all(_pacote)
    datas += _d
    binaries += _b
    hiddenimports += _h

a = Analysis(
    ['baixador_youtube.py'],
    pathex=[],
    binaries=binaries,
    datas=datas,
    hiddenimports=hiddenimports,
    hookspath=[],
    hooksconfig={},
    runtime_hooks=[],
    excludes=[],
    noarchive=False,
    optimize=0,
)
pyz = PYZ(a.pure)

_opcoes = dict(
    name='Baixatron',
    debug=False,
    bootloader_ignore_signals=False,
    strip=False,
    upx=False,
    runtime_tmpdir=None,
    console=False,
    disable_windowed_traceback=False,
    argv_emulation=False,
    target_arch=None,
    codesign_identity=None,
    entitlements_file=None,
)
if os.path.exists('baixatron.ico'):
    _opcoes['icon'] = 'baixatron.ico'

exe = EXE(pyz, a.scripts, a.binaries, a.datas, [], **_opcoes)
