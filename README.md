# Baixatron

Interface gráfica simples (e um pouco retrô) para baixar vídeo e áudio de vários sites, usando
[yt-dlp](https://github.com/yt-dlp/yt-dlp) por baixo.

Feita em Python + CustomTkinter, sem instalador: roda direto pelo `python` ou como `.exe` único.

![tela do Baixatron](banner.png)

## Baixar

**[Última versão (Releases)](https://github.com/Magikyxz/baixatron/releases/latest)** — os dois
arquivos ficam sempre na mesma release:

| Seu sistema | Arquivo | Tamanho |
|---|---|---|
| **Windows** 10/11 64-bit | `Baixatron-<versão>-win64.zip` (extraia e abra `Baixatron.exe`) | ~74 MB |
| **Android** 7.0+ | `Baixatron-<versão>-android.apk` (abra o APK no celular) | ~98 MB |

Não existe release separada de "Windows" e "Android": é o mesmo app, mesmo nome e mesmo número
de versão, com um arquivo para cada sistema.

## Recursos

- **Vídeo + áudio**, **só vídeo**, **só áudio** ou **separados** (um arquivo de vídeo e um de áudio)
- Qualidade até 4K, com formato de vídeo (MP4/H.264, MKV, WEBM) e de áudio (MP3, M4A, WAV)
- **Trecho**: baixa só um pedaço (ex.: `0:30` até `1:45`)
- Prévia com título, duração, autor e miniatura antes de baixar
- Login por **cookies do navegador** (Firefox, Chrome, Edge, Brave, Opera) ou `cookies.txt`
- **Perfil TLS de navegador** (`curl_cffi`) — necessário em sites que bloqueiam scripts (Reddit, Instagram, X)
- Planos B automáticos: TikTok (`tikwm`) e X/Twitter (`fxtwitter`) quando o yt-dlp falha
- **Fila de downloads**: com um download rodando, cole outro link e clique em **Baixar** (o botão vira "Adicionar à fila")
- **Playlist**: se o link tiver playlist, o app pergunta se quer a **playlist inteira** ou **só este vídeo**
- **Vídeo repetido**: se você tentar baixar um vídeo que já baixou antes, o app identifica (pelo ID) e pergunta **"Baixar novamente?"**
- Salvar miniatura, abrir a pasta ao terminar, cancelar download
- **Pasta de destino** em "Salvar em" (ou "Procurar"): a escolha fica salva sozinha, e o log mostra `Salvando em: …`
- Ícone na **bandeja** e modo `--tray` (iniciar escondido com o Windows)
- Música de fundo opcional (Windows)

## Instalação (usuário final)

**Windows:** baixe o `.zip`, extraia e abra `Baixatron.exe` — não precisa de Python nem de ffmpeg.

**Android:** baixe o `.apk`, abra no celular e permita "instalar de fontes desconhecidas".

O app salva em `Downloads` por padrão e guarda suas preferências em `~/.baixador_youtube.json`.
Para abrir junto com o Windows, crie um atalho na pasta *Inicialização* com o argumento `--tray`
(abre direto na bandeja).

## Requisitos

- Python 3.10+ (testado no 3.14)
- Windows (a música de fundo e a bandeja usam APIs do Windows; o download em si é multiplataforma)
- `ffmpeg` no PATH **ou** o pacote `imageio-ffmpeg` (o app resolve sozinho)

## Como rodar

```bash
pip install -r requirements.txt
python baixador_youtube.py
```

## Como gerar o .exe

```bat
criar_app.bat
```

Gera **`dist\Baixatron.exe`** — um arquivo único de ~90 MB que já traz Python, yt-dlp, ffmpeg,
o banner e a música. É só baixar e abrir: não precisa instalar nada.

O equivalente manual:

```bash
pyinstaller Baixatron.spec
```

> **Música:** o build embute `music.mp3` (ou `musica.*`) se o arquivo estiver na pasta.
> Para gerar uma versão **sem** música (recomendado ao publicar uma release, já que a faixa é de
> terceiros), rode `set BAIXATRON_SEM_MUSICA=1` antes de `criar_app.bat`.

## Android

Também tem versão Android: um **APK único (97 MB)** com yt-dlp e ffmpeg embutidos —
sem Termux, sem root, sem Python.

**Instalar:** baixe o `Baixatron-1.0.0.apk`, abra no celular e permita "instalar de fontes
desconhecidas". O app aparece como **Baixatron**.

O que funciona:

- **Visual no estilo do .exe**: banner, painéis com borda, 4 modos (vídeo+áudio, só vídeo, só áudio, separados), botão Baixar logo abaixo de Colar; Sair/Cancelar na base
- **Vídeo + áudio** (MP4), **só vídeo**, **só áudio** (MP3) ou **separados**, com qualidade ajustável e cancelamento
- Salva em `Movies/Baixatron` / `Music/Baixatron` — aparece na galeria
- **Recebe link compartilhado**: em qualquer app, Compartilhar → Baixatron
- **Abra o app depois de copiar um link**: ele preenche o campo sozinho
- **Fila de downloads**: com um download rodando, cole outro link e toque em **Baixar** de novo — ele entra na fila e começa sozinho; a fila aparece no app com **Limpar fila**
- **Playlist**: se o link tiver playlist, o app pergunta se quer **só este vídeo** ou a **playlist inteira**
- **Vídeo repetido**: se o vídeo já foi baixado antes, o app identifica e pergunta **"Baixar novamente?"**
- **Bolha flutuante** (botão "Bolha" no app): depois de copiar, toque na bolinha e ele baixa o link. **Arraste** a bolinha para onde quiser — a posição fica salva
- **Atalho "Baixar link copiado"** (segurar o ícone) e **tile "Baixatron"** nas Configurações Rápidas
- **Atualiza o yt-dlp sozinho** ao abrir (o motor embutido envelhece) e tem botão **Copiar log**
- **TikTok**: usa o yt-dlp atualizado e, se preciso, um plano B sem marca d'água
- Progresso na tela e log do yt-dlp

Limitações da versão Android: não usa cookies de navegador (Reddit e Instagram podem exigir
login e falhar) e sem MKV/WEBM.

**Compilar:**

```bash
cd android
keytool -genkeypair -keystore baixatron-release.jks -alias baixatron \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass baixatron -keypass baixatron -dname "CN=Baixatron"
gradle assembleRelease
# APK em app/build/outputs/apk/release/app-release.apk
```

Requisitos: JDK 17+ e Android SDK (platform 34, build-tools 34.0.0).

## Configuração

As preferências ficam em `~/.baixador_youtube.json` (pasta de destino, qualidade, formato, navegador
de cookies, música). Apague o arquivo para voltar ao padrão.

## Sites suportados

Tudo o que o [yt-dlp suporta](https://github.com/yt-dlp/yt-dlp/blob/master/supportedsites.md)
(~1800 sites). Na prática, os mais usados:

| Site | Observação |
|---|---|
| YouTube | melhor sem cookies; se falhar, o app tenta de novo sem eles |
| Reddit | **exige** cookies de um navegador logado + `curl_cffi` |
| Instagram, X/Twitter, TikTok, Facebook | normalmente exigem login (cookies) |
| TikTok | tem plano B sem marca d'água (`tikwm`) |
| X/Twitter | tem plano B para posts públicos (`fxtwitter`) |
| Vimeo, Dailymotion, Streamable, Imgur, Bluesky, Twitch, Pinterest… | direto pelo yt-dlp |

## Problemas comuns

| Mensagem | O que fazer |
|---|---|
| `Account authentication is required` | escolha o navegador onde você está logado, em *Login (cookies do navegador)* |
| `Your IP address is unable to access the Reddit API` | confirme que `curl_cffi` está instalado e escolha o Firefox |
| `Requested format is not available` | o site não tem o formato pedido — tente qualidade "Melhor" |
| `No video formats found` (YouTube) | cookies do navegador atrapalham; o app já repete sem cookies |
| `Sign in to confirm you're not a bot` | use cookies de um navegador logado |

O yt-dlp muda toda semana: se um site parar de funcionar, atualize com
`pip install -U "yt-dlp[default]"` (ou rode `criar_app.bat`, que atualiza e reconstrói).

## Diagnóstico rápido

O executável aceita um modo de teste sem abrir a janela:

```bash
Baixatron.exe --teste "https://exemplo.com/video" C:\pasta\de\teste
```

O relatório sai em `%TEMP%\baixatron_teste.txt`.

## Ideias para o futuro

- [ ] Legendas
- [ ] `pyproject.toml` + testes automatizados das funções puras
- [ ] Build automático no GitHub Actions a cada tag

## Aviso

Ferramenta para uso pessoal. Baixe apenas conteúdo que você tenha direito de baixar e respeite
os termos de uso de cada site e os direitos autorais. Os autores não se responsabilizam pelo uso.

## Licença

MIT — veja [LICENSE](LICENSE). O download é feito pelo yt-dlp (Unlicense), e o app usa
CustomTkinter, Pillow, imageio-ffmpeg e pystray.
