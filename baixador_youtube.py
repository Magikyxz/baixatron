"""
Baixador — vídeo + áudio juntos ou separados (customtkinter + yt-dlp)
Dependências: pip install -U yt-dlp customtkinter pillow imageio-ffmpeg
Uso: python baixador_youtube.py   (ou use o criar_app.bat para gerar o .exe)
"""
import ctypes, io, json, os, socket, re, shutil, subprocess, sys, tempfile, threading, urllib.parse, urllib.request

if sys.stdout is None: sys.stdout = open(os.devnull, "w")
if sys.stderr is None: sys.stderr = open(os.devnull, "w")

import customtkinter as ctk
import yt_dlp
from tkinter import filedialog, messagebox
from PIL import Image, ImageDraw, ImageOps

try:
    import pystray
except Exception:
    pystray = None


# ---- cores (estilo instalador clássico) ----
BG, PAINEL, BORDA, LINHA = "#000000", "#050505", "#2e2e2e", "#c8c8c8"
LARANJA, LARANJA_H, TEXT, MUTED = "#f28c28", "#d97a1c", "#ffffff", "#9a9a9a"

HOME = os.path.expanduser("~")
CONFIG = os.path.join(HOME, ".baixador_youtube.json")
HIST = os.path.join(HOME, ".baixador_youtube_baixados.json")
MODOS = ["Vídeo + Áudio", "Só vídeo", "Só áudio", "Separados"]
QUALIDADES = {"Melhor": None, "4K (2160p)": 2160, "1440p": 1440, "1080p": 1080,
              "720p": 720, "480p": 480, "360p": 360}
FMT_VIDEO = ["MP4 · H.264 (editores)", "MKV · melhor qualidade", "WEBM · VP9/AV1"]
FMT_AUDIO = ["MP3", "M4A (AAC)", "WAV", "Original (rápido)"]
NAVEGADORES = ["nenhum", "firefox", "chrome", "edge", "brave", "opera"]
# erros em que os cookies do navegador atrapalham (o site passa a oferecer menos formatos)
COOKIE_ATRAPALHA = ("Requested format is not available", "No video formats found", "No formats found")


PORTA = 48217
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"


def instancia_unica(mostrar):
    """True se esta é a única instância; se já há uma aberta (na bandeja), pede para ela aparecer."""
    srv = socket.socket()
    try:
        srv.bind(("127.0.0.1", PORTA)); srv.listen(1)
    except OSError:
        try:
            c = socket.create_connection(("127.0.0.1", PORTA), timeout=1)
            c.sendall(b"show")
            resp = c.recv(8); c.close()
            return resp != b"BT3000"
        except OSError:
            return True

    def ouvir():
        while True:
            try:
                con, _ = srv.accept()
                con.recv(8); con.sendall(b"BT3000"); con.close()
                mostrar()
            except OSError:
                break
    threading.Thread(target=ouvir, daemon=True).start()
    return True


class Cancelado(Exception):
    pass


class Mudo:
    def debug(self, m): pass
    def info(self, m): pass
    def warning(self, m): pass
    def error(self, m): pass


def achar_ffmpeg():
    """(pasta, ok). pasta=None -> yt-dlp usa o ffmpeg do PATH."""
    if shutil.which("ffmpeg"):
        return None, True
    try:
        import imageio_ffmpeg
        origem = imageio_ffmpeg.get_ffmpeg_exe()
        pasta = os.path.join(HOME, ".baixador_youtube_bin")
        os.makedirs(pasta, exist_ok=True)
        destino = os.path.join(pasta, "ffmpeg.exe" if os.name == "nt" else "ffmpeg")
        if not os.path.exists(destino) or os.path.getsize(destino) != os.path.getsize(origem):
            shutil.copy2(origem, destino)
        return pasta, True
    except Exception:
        return None, False


def achar_impersonar():
    """Perfil de TLS do navegador (requer curl_cffi). None se não houver suporte."""
    try:
        from yt_dlp.networking.impersonate import ImpersonateTarget
    except Exception:
        return None
    for nome in ("chrome", "safari", "edge"):
        alvo = ImpersonateTarget(nome)
        try:
            yt_dlp.YoutubeDL({"impersonate": alvo, "quiet": True, "cachedir": False, "logger": Mudo()})
            return alvo
        except Exception:
            continue
    return None


def achar_banner():
    """banner.png ao lado do app (se você trocar o arquivo, ele vale) ou o embutido."""
    pastas = [os.path.dirname(os.path.abspath(sys.argv[0])), getattr(sys, "_MEIPASS", ""),
              os.path.dirname(os.path.abspath(__file__)), os.getcwd()]
    for p in pastas:
        f = os.path.join(p, "banner.png") if p else ""
        if f and os.path.exists(f):
            return f
    return None


# música de fundo pelo próprio Windows (MCI): sem instalar nada
WINMM = getattr(ctypes, "windll", None) and ctypes.windll.winmm


def mci(cmd):
    return WINMM.mciSendStringW(cmd, None, 0, None) if WINMM else -1


def mci_status(alias):
    if not WINMM: return ""
    buf = ctypes.create_unicode_buffer(64)
    WINMM.mciSendStringW(f"status {alias} mode", buf, 63, None)
    return buf.value


def achar_arquivo(nomes):
    pastas = [os.path.dirname(os.path.abspath(sys.argv[0])), getattr(sys, "_MEIPASS", ""),
              os.path.dirname(os.path.abspath(__file__)), os.getcwd()]
    for p in pastas:
        for n in nomes:
            f = os.path.join(p, n) if p else ""
            if f and os.path.exists(f):
                return f
    return None


def tempo(txt):
    """Converte “1:30” / “01:02:03” em segundos. Devolve None se estiver vazio."""
    txt = txt.strip()
    if not txt:
        return None
    partes = txt.split(":")
    if len(partes) > 3:
        raise ValueError(f"Tempo inválido: “{txt}” (use 1:30 ou 01:02:03)")
    try:
        nums = [float(p) for p in partes]
    except ValueError:
        raise ValueError(f"Tempo inválido: “{txt}” (use 1:30 ou 01:02:03)")
    if any(n < 0 for n in nums):
        raise ValueError(f"Tempo inválido: “{txt}” (o tempo não pode ser negativo)")
    total = 0.0
    for n in nums:
        total = total * 60 + n
    return total


# parâmetros usados só para rastrear compartilhamento (podem sair do link)
RASTREADORES = {"igsh", "igshid", "mibextid", "si", "s", "t", "ref", "ref_src", "ref_url",
                "fbclid", "gclid", "yclid", "twclid", "is_from_webapp", "web_id", "share_id",
                "feature", "_r", "_t", "share", "utm_medium", "utm_campaign"}
SEM_QUERY = ("tiktok.com", "reddit.com", "redd.it")          # o link funciona sem nada depois do “?”
COM_RASTREIO = ("instagram.com", "instagr.am", "threads.net", "facebook.com", "fb.watch",
                "twitter.com", "x.com", "t.co", "pinterest.", "bsky.app", "linkedin.com", "tumblr.com")


def limpar_url(u):
    """Tira parâmetros de rastreio do link sem quebrar o endereço."""
    partes = urllib.parse.urlsplit(u)
    if not partes.query:
        return u
    host = partes.netloc.lower()
    if any(x in host for x in SEM_QUERY):
        return urllib.parse.urlunsplit((partes.scheme, partes.netloc, partes.path, "", partes.fragment))
    remover = any(x in host for x in COM_RASTREIO)
    pares = [(k, v) for k, v in urllib.parse.parse_qsl(partes.query, keep_blank_values=True)
             if not k.lower().startswith("utm_") and k.lower() not in ("fbclid", "gclid", "yclid")
             and not (remover and k.lower() in RASTREADORES)]
    return urllib.parse.urlunsplit((partes.scheme, partes.netloc, partes.path,
                                    urllib.parse.urlencode(pares), partes.fragment))


def limpa(m):
    return re.sub(r"\x1b\[[0-9;]*m", "", str(m)).replace("ERROR: ", "")


def pasta_segura(p):
    """Pasta de destino: nunca deixa cair no Temp (ex.: config de teste/antiga)."""
    p = (p or "").strip() or os.path.join(HOME, "Downloads")
    try:
        abs_p = os.path.abspath(p)
        tmp = os.path.abspath(tempfile.gettempdir())
        if os.path.normcase(abs_p).startswith(os.path.normcase(tmp) + os.sep):
            return os.path.join(HOME, "Downloads")
    except Exception:
        pass
    return p


def proteger_escala():
    """CustomTkinter 6.0.0 esconde a janela com alpha=0.15 enquanto recalcula o DPI e só
    restaura depois — se o recálculo falhar, ela fica presa em 15%. Aqui o valor é sempre
    restaurado."""
    try:
        from customtkinter.windows.widgets.scaling.scaling_tracker import ScalingTracker
    except Exception:
        return False
    if getattr(ScalingTracker, "_bt_protegido", False):
        return True
    original = ScalingTracker.check_dpi_scaling

    def seguro():
        try:
            return original()
        finally:
            for janela in list(getattr(ScalingTracker, "window_widgets_dict", {})):
                try:
                    janela.attributes("-alpha", 1.0)
                except Exception:
                    pass

    try:
        ScalingTracker.check_dpi_scaling = staticmethod(seguro)
        ScalingTracker._bt_protegido = True
    except Exception:
        return False
    return True


class App(ctk.CTk):
    def __init__(self, iniciar_oculto=False):
        proteger_escala()
        super().__init__()
        ctk.set_appearance_mode("dark")
        self.title("Baixatron")
        self.geometry("800x740")
        self.minsize(780, 720)
        self.configure(fg_color=BG)
        c = self._ler_cfg()
        self.pasta = ctk.StringVar(value=pasta_segura(c.get("pasta")))
        self.qual = ctk.StringVar(value=c.get("qual", "Melhor"))
        self.fv = ctk.StringVar(value=c.get("fv", FMT_VIDEO[0]))
        self.fa = ctk.StringVar(value=c.get("fa", FMT_AUDIO[0]))
        self.nav = ctk.StringVar(value=c.get("nav", "nenhum"))
        self.cookies = ctk.StringVar(value=c.get("cookies", ""))
        self.miniatura = ctk.BooleanVar(value=c.get("miniatura", False))
        self.abrir = ctk.BooleanVar(value=c.get("abrir", True))
        self.ocupado = self.cancelar = False
        self.fila = []
        self.tray, self.oculto, self._avisou = None, False, False
        self.thumb = self.banner = None
        self.modo_var = ctk.StringVar(value=MODOS[0])
        self.musica_on, self.vol, self.musica_ok = c.get("musica", True), c.get("vol", 0.3), False
        self.musica_arq = c.get("musica_arq", "")
        self.ff_dir, self.ff_ok = achar_ffmpeg()
        self.imp = achar_impersonar()
        self._ui()
        self._pasta_timer = None
        self.pasta.trace_add("write", self._pasta_mudou)
        self._modo(c.get("modo", MODOS[0]))
        self.protocol("WM_DELETE_WINDOW", self._fechar)
        self._tray_iniciar()
        self.after(1000, self._vigiar_opacidade)
        if iniciar_oculto:
            if self.tray: self.withdraw(); self.oculto = True
            else: self._log("⚠ Sem ícone na bandeja: abrindo a janela normalmente.")

    # ---------------- interface ----------------
    def _ui(self):
        FB = ctk.CTkFont(family="Tahoma", size=12, weight="bold")
        FN = ctk.CTkFont(family="Tahoma", size=12)
        painel = lambda p: ctk.CTkFrame(p, fg_color=PAINEL, border_width=1, border_color=BORDA, corner_radius=0)
        rot = lambda p, t: ctk.CTkLabel(p, text=t, font=FB, text_color=TEXT, anchor="w")
        campo = lambda p, **k: ctk.CTkEntry(p, fg_color="#000000", border_color=LINHA, border_width=1,
                                            corner_radius=0, height=28, font=FN, text_color=TEXT, **k)
        botao = lambda p, t, cmd, dest=False, **k: ctk.CTkButton(
            p, text=t, command=cmd, corner_radius=0, border_width=1, border_color=LINHA, text_color=TEXT, font=FN,
            fg_color="#3a3a3a" if dest else "#000000", hover_color="#4a4a4a" if dest else "#1d1d1d", **k)
        menu = lambda p, v, vals, **k: ctk.CTkOptionMenu(
            p, variable=v, values=vals, corner_radius=0, height=28, fg_color="#0a0a0a", button_color="#2a2a2a",
            button_hover_color="#3a3a3a", dropdown_fg_color="#0a0a0a", dropdown_hover_color="#2a2a2a",
            dropdown_text_color=TEXT, text_color=TEXT, font=FN, dropdown_font=FN, **k)
        check = lambda p, t, v: ctk.CTkCheckBox(
            p, text=t, variable=v, font=FN, text_color=TEXT, fg_color=LARANJA, hover_color=LARANJA_H,
            border_color=LINHA, checkmark_color="#000000", corner_radius=0, border_width=1,
            checkbox_width=16, checkbox_height=16)
        radio = lambda p, t: ctk.CTkRadioButton(
            p, text=t, variable=self.modo_var, value=t, command=lambda: self._modo(self.modo_var.get()),
            font=FN, text_color=TEXT, fg_color=LARANJA, hover_color=LARANJA_H, border_color=LINHA,
            radiobutton_width=16, radiobutton_height=16)

        self.grid_columnconfigure((0, 1), weight=1, uniform="c")
        self.grid_rowconfigure(1, weight=1)

        # banner
        arq = achar_banner()
        if arq:
            im = Image.open(arq).convert("RGB")
            w = 740
            self.banner = ctk.CTkImage(light_image=im, dark_image=im, size=(w, int(im.height * w / im.width)))
            ctk.CTkLabel(self, text="", image=self.banner, fg_color=BG).grid(row=0, column=0, columnspan=2, pady=(12, 6))
        else:
            ctk.CTkLabel(self, text="Baixatron", text_color="#5ab0ff",
                         font=ctk.CTkFont(size=34, weight="bold", slant="italic")).grid(row=0, column=0, columnspan=2, pady=(12, 6))

        L = ctk.CTkFrame(self, fg_color="transparent"); L.grid(row=1, column=0, sticky="nsew", padx=(14, 6))
        R = ctk.CTkFrame(self, fg_color="transparent"); R.grid(row=1, column=1, sticky="nsew", padx=(6, 14))
        pad = dict(fill="x", pady=(0, 8))

        # --- esquerda ---
        p = painel(L); p.pack(**pad)
        rot(p, "Link do vídeo").pack(fill="x", padx=10, pady=(8, 4))
        r = ctk.CTkFrame(p, fg_color="transparent"); r.pack(fill="x", padx=10, pady=(0, 10))
        self.e_url = campo(r, placeholder_text="https://…")
        self.e_url.pack(side="left", fill="x", expand=True)
        self.e_url.bind("<Return>", lambda _: self._buscar())
        botao(r, "Colar", self._colar, width=64, height=28).pack(side="left", padx=(8, 0))

        p = painel(L); p.pack(**pad)
        rot(p, "O que baixar").pack(fill="x", padx=10, pady=(8, 4))
        g = ctk.CTkFrame(p, fg_color="transparent"); g.pack(fill="x", padx=10, pady=(0, 8))
        g.grid_columnconfigure((0, 1), weight=1)
        for n, m in enumerate(MODOS):
            radio(g, m).grid(row=n // 2, column=n % 2, sticky="w", pady=3)

        p = painel(L); p.pack(**pad)
        g = ctk.CTkFrame(p, fg_color="transparent"); g.pack(fill="x", padx=10, pady=10)
        g.grid_columnconfigure((0, 1), weight=1, uniform="g")
        rot(g, "Qualidade").grid(row=0, column=0, sticky="w")
        rot(g, "Formato do áudio").grid(row=0, column=1, sticky="w", padx=(8, 0))
        self.m_q = menu(g, self.qual, list(QUALIDADES)); self.m_q.grid(row=1, column=0, sticky="ew", pady=(2, 8))
        self.m_a = menu(g, self.fa, FMT_AUDIO); self.m_a.grid(row=1, column=1, sticky="ew", padx=(8, 0), pady=(2, 8))
        rot(g, "Formato do vídeo").grid(row=2, column=0, sticky="w")
        self.m_v = menu(g, self.fv, FMT_VIDEO); self.m_v.grid(row=3, column=0, columnspan=2, sticky="ew", pady=(2, 0))
        c = ctk.CTkFrame(p, fg_color="transparent"); c.pack(fill="x", padx=10, pady=(0, 10))
        check(c, "Salvar miniatura", self.miniatura).pack(side="left")
        check(c, "Abrir pasta ao terminar", self.abrir).pack(side="left", padx=16)

        p = painel(L); p.pack(**pad)
        rot(p, "Trecho (opcional) — ex.: 0:30 até 1:45").pack(fill="x", padx=10, pady=(8, 4))
        t = ctk.CTkFrame(p, fg_color="transparent"); t.pack(fill="x", padx=10, pady=(0, 10))
        self.t0 = campo(t, placeholder_text="início", width=110); self.t0.pack(side="left")
        ctk.CTkLabel(t, text="até", text_color=MUTED, font=FN).pack(side="left", padx=8)
        self.t1 = campo(t, placeholder_text="fim", width=110); self.t1.pack(side="left")

        p = painel(L); p.pack(**pad)
        rot(p, "Salvar em").pack(fill="x", padx=10, pady=(8, 4))
        r = ctk.CTkFrame(p, fg_color="transparent"); r.pack(fill="x", padx=10, pady=(0, 10))
        self.e_pasta = campo(r, textvariable=self.pasta)
        self.e_pasta.pack(side="left", fill="x", expand=True)
        self.e_pasta.bind("<FocusOut>", lambda _e: self._salvar_cfg())
        self.e_pasta.bind("<Return>", lambda _e: self._salvar_cfg())
        botao(r, "Procurar", self._pasta, width=80, height=28).pack(side="left", padx=(8, 0))

        # --- direita ---
        p = painel(R); p.pack(**pad)
        self.img = ctk.CTkLabel(p, text="", width=160, height=90, fg_color="#000000", corner_radius=0)
        self.img.pack(side="left", padx=10, pady=10)
        info = ctk.CTkFrame(p, fg_color="transparent"); info.pack(side="left", fill="both", expand=True, padx=(0, 10))
        self.tit = ctk.CTkLabel(info, text="Cole um link para ver a prévia", font=FB, text_color=TEXT,
                                wraplength=170, justify="left", anchor="w")
        self.tit.pack(fill="x", pady=(12, 2))
        self.meta = ctk.CTkLabel(info, text="", text_color=MUTED, font=FN, anchor="w", justify="left")
        self.meta.pack(fill="x")

        p = painel(R); p.pack(**pad)
        rot(p, "Login (cookies do navegador)").pack(fill="x", padx=10, pady=(8, 4))
        a = ctk.CTkFrame(p, fg_color="transparent"); a.pack(fill="x", padx=10, pady=(0, 10))
        menu(a, self.nav, NAVEGADORES, width=110).pack(side="left")
        botao(a, "ou cookies.txt…", self._cookies, height=28).pack(side="left", padx=8)

        # fila de downloads (so aparece quando tem itens)
        self.p_fila = painel(R)
        fh = ctk.CTkFrame(self.p_fila, fg_color="transparent"); fh.pack(fill="x", padx=10, pady=(8, 0))
        rot(fh, "Fila").pack(side="left")
        self.lbl_fila = ctk.CTkLabel(fh, text="(0)", font=FN, text_color=MUTED)
        self.lbl_fila.pack(side="left", padx=(6, 0))
        botao(fh, "Limpar fila", self._limpar_fila, width=88, height=24).pack(side="right")
        self.txt_fila = ctk.CTkTextbox(self.p_fila, height=64, fg_color="#000000", border_width=1, border_color=LINHA,
                                       corner_radius=0, font=("Consolas", 11), text_color="#d0d0d0", state="disabled")
        self.txt_fila.pack(fill="x", padx=10, pady=(4, 8))

        self.p_status = painel(R); self.p_status.pack(fill="both", expand=True)
        p = self.p_status
        self.barra = ctk.CTkProgressBar(p, progress_color="#4aa3ff", fg_color="#000000", border_width=1,
                                        border_color=LINHA, corner_radius=0, height=14)
        self.barra.set(0); self.barra.pack(fill="x", padx=10, pady=(10, 4))
        self.status = ctk.CTkLabel(p, text="Pronto.", font=FN, text_color=MUTED, anchor="w")
        self.status.pack(fill="x", padx=10)
        mr = ctk.CTkFrame(p, fg_color="transparent"); mr.pack(fill="x", padx=10, pady=(4, 0))
        ctk.CTkLabel(mr, text="♪ Música", font=FN, text_color=MUTED).pack(side="left")
        botao(mr, "Trocar…", self._trocar_musica, width=64, height=22).pack(side="left", padx=(8, 0))
        botao(mr, "❚❚", self._pausar, width=30, height=22).pack(side="right")
        botao(mr, "▶", self._tocar, width=30, height=22).pack(side="right", padx=(0, 4))
        sl = ctk.CTkSlider(mr, from_=0, to=1, width=90, height=14, command=self._volume, button_color=LINHA,
                           button_hover_color="#ffffff", progress_color=LARANJA, fg_color="#2a2a2a")
        sl.set(self.vol); sl.pack(side="right", padx=(0, 8))
        self.log = ctk.CTkTextbox(p, fg_color="#000000", border_width=1, border_color=LINHA, corner_radius=0,
                                  font=("Consolas", 12), text_color="#d0d0d0", state="disabled")
        self.log.pack(fill="both", expand=True, padx=10, pady=(4, 10))

        # --- botões ---
        b = ctk.CTkFrame(self, fg_color="transparent")
        b.grid(row=2, column=0, columnspan=2, sticky="ew", padx=14, pady=(2, 14))
        b.grid_columnconfigure((0, 1, 2, 3), weight=1, uniform="b")
        botao(b, "Sair", self._sair, height=40).grid(row=0, column=0, sticky="ew", padx=(0, 6))
        self.b_cancel = botao(b, "Cancelar", self._cancelar, height=40, state="disabled")
        self.b_cancel.grid(row=0, column=1, sticky="ew", padx=6)
        self.btn = botao(b, "Baixar", self._iniciar, dest=True, height=40)
        self.btn.grid(row=0, column=2, columnspan=2, sticky="ew", padx=(6, 0))
        self._log("Aguardando link…")
        if self.imp is None:
            self._log("⚠ Sem perfil de TLS de navegador (falta curl_cffi): Reddit e Instagram podem falhar. "
                      "Rode o criar_app.bat para instalar.")
        self._musica_iniciar()

    # ---------------- utilidades ----------------
    def _ler_cfg(self):
        try:
            with open(CONFIG, encoding="utf-8") as f:
                return json.load(f)
        except Exception:
            return {}

    def _salvar_cfg(self):
        try:
            with open(CONFIG, "w", encoding="utf-8") as f:
                json.dump({"modo": self.modo, "pasta": self.pasta.get(), "qual": self.qual.get(),
                           "fv": self.fv.get(), "fa": self.fa.get(), "nav": self.nav.get(),
                           "cookies": self.cookies.get(), "musica": self.musica_on,
                           "vol": round(self.vol, 2), "musica_arq": self.musica_arq,
                           "miniatura": self.miniatura.get(), "abrir": self.abrir.get()}, f)
        except Exception:
            pass

    def _log(self, m):
        def f():
            self.log.configure(state="normal"); self.log.insert("end", m + "\n")
            self.log.see("end"); self.log.configure(state="disabled")
        self.after(0, f)

    def _status(self, txt, pct=None):
        if self.oculto and self.tray and (txt.startswith("Tudo pronto") or txt == "Erro."):
            try:
                self.tray.notify("Download concluído!" if txt != "Erro." else "O download falhou. Abra o app para ver o log.",
                                 "Baixatron")
            except Exception:
                pass
        def f():
            self.status.configure(text=txt)
            if pct is not None: self.barra.set(pct / 100)
        self.after(0, f)

    def _erro(self, e):
        m = limpa(e)
        painel = "“Login (cookies do navegador)”"
        self._log("✖ " + m)
        if "Sign in" in m or "not a bot" in m:
            self._log(f"→ Escolha, em {painel}, o navegador onde você está logado (feche-o antes) ou use um cookies.txt.")
        if ("login" in m.lower() or "rate-limit" in m.lower()) and "cookie database" not in m:
            self._log(f"→ Instagram, X e TikTok costumam exigir login: escolha o navegador em {painel}.")
        if "Unexpected response" in m or "yt-dlp -U" in m or "Unable to extract" in m:
            self._log("→ O site mudou e o yt-dlp está desatualizado: rode o criar_app.bat de novo (ele baixa a versão mais recente).")
        if "DPAPI" in m:
            self._log(f"→ Chrome/Edge/Brave criptografam os cookies e o yt-dlp não consegue ler. Use o firefox ou um cookies.txt em {painel}.")
        if "reddit" in m.lower() and any(k in m for k in ("authentication", "403", "429", "Blocked", "Too Many")):
            self._log(f"→ O Reddit exige login: em {painel}, escolha o firefox logado no reddit.com (com ele fechado).")
        if "unable to access the Reddit API" in m:
            self._log("→ O Reddit bloqueou o acesso sem identificação de navegador. Confirme que o curl_cffi está "
                      f"instalado (rode o criar_app.bat) e escolha o firefox em {painel}.")
        if "Requested format is not available" in m or "No video formats found" in m:
            self._log("→ Esse site não tem o formato pedido. Tente a qualidade “Melhor” ou outro formato de vídeo.")
        if "Unsupported URL" in m or "is not a valid URL" in m:
            self._log("→ O yt-dlp não reconhece esse link. Copie o endereço da página do vídeo (a que abre no navegador).")
        if "[generic]" in m and "403" in m:
            self._log("→ O yt-dlp não reconheceu o link e o site bloqueou. Se for do Reddit, abra o link no navegador, "
                      "copie o endereço final (…/comments/…) e cole aqui.")
        if "No video could be found" in m:
            self._log(f"→ Pode ser post de conteúdo sensível ou que exige login: em {painel}, use o firefox logado no X. "
                      "Se o vídeo está num tweet citado ou há vários, use o link do tweet original ou termine com /video/1.")
        if "cookie database" in m:
            self._log("→ Feche o navegador por completo, ou use firefox / cookies.txt.")

    def _modo(self, m):
        self.modo = m
        self.modo_var.set(m)
        v, a = m != "Só áudio", m in ("Só áudio", "Separados")
        for w, on in ((self.m_q, v), (self.m_v, v), (self.m_a, a)):
            w.configure(state="normal" if on else "disabled")

    def _pasta_mudou(self, *args):
        """O campo 'Salvar em' mudou: grava a config sozinho (sem precisar baixar antes)."""
        try:
            if self._pasta_timer:
                self.after_cancel(self._pasta_timer)
        except Exception:
            pass
        self._pasta_timer = self.after(700, self._salvar_cfg)

    def _pasta(self):
        p = None
        try:
            p = filedialog.askdirectory(initialdir=self.pasta.get())
        except Exception:
            try:
                p = filedialog.askdirectory()
            except Exception:
                p = None
        if p:
            self.pasta.set(p)
            self._salvar_cfg()
            self._log("Pasta de destino: " + p)

    def _cookies(self):
        p = filedialog.askopenfilename(title="cookies.txt", filetypes=[("cookies.txt", "*.txt"), ("Todos", "*.*")])
        if p:
            self.cookies.set(p); self._log("cookies.txt selecionado.")

    def _musica_iniciar(self):
        arq = self.musica_arq if self.musica_arq and os.path.exists(self.musica_arq) else \
            achar_arquivo(("musica.mp3", "musica.wav", "musica.m4a", "musica.wma", "music.mp3", "music.wav"))
        if not arq or not WINMM:
            return
        mci("close bgm")
        if mci(f'open "{arq}" type mpegvideo alias bgm') != 0 and mci(f'open "{arq}" alias bgm') != 0:
            self._log("⚠ Não consegui abrir essa música (use .mp3 ou .wav).")
            self.musica_ok = False
            return
        self.musica_ok = True
        self._aplicar_volume()
        if self.musica_on and mci("play bgm repeat") != 0:
            mci("play bgm")
        if not getattr(self, "_tick_ativo", False):
            self._tick_ativo = True
            self._tick()

    def _tick(self):  # recomeça a música se ela acabar
        if self.musica_ok and self.musica_on and mci_status("bgm") == "stopped":
            mci("play bgm from 0")
        self.after(500, self._tick)

    def _aplicar_volume(self):
        if self.musica_ok: mci(f"setaudio bgm volume to {int(self.vol * 1000)}")

    def _trocar_musica(self):
        f = filedialog.askopenfilename(title="Escolha a sua música",
                                       filetypes=[("Áudio", "*.mp3 *.wav *.m4a *.wma"), ("Todos", "*.*")])
        if f:
            self.musica_arq, self.musica_on = f, True
            self._musica_iniciar()
            self._salvar_cfg()

    def _volume(self, v):
        self.vol = float(v)
        self._aplicar_volume()

    def _tocar(self):
        if not self.musica_ok: return
        self.musica_on = True
        modo = mci_status("bgm")
        if modo == "paused": mci("resume bgm")
        elif modo != "playing" and mci("play bgm repeat") != 0: mci("play bgm")
        self._salvar_cfg()

    def _pausar(self):
        if self.musica_ok:
            mci("pause bgm"); self.musica_on = False; self._salvar_cfg()

    def _tray_iniciar(self):
        if pystray is None:
            return
        try:
            im = Image.new("RGB", (64, 64), (0, 0, 0))
            d = ImageDraw.Draw(im)
            d.rectangle((2, 2, 61, 61), outline=(200, 200, 200), width=3)
            d.polygon([(32, 50), (13, 28), (25, 28), (25, 11), (39, 11), (39, 28), (51, 28)], fill=(74, 163, 255))
            menu = pystray.Menu(
                pystray.MenuItem("Abrir", lambda *_: self.after(0, self._mostrar), default=True),
                pystray.MenuItem("Sair", lambda *_: self.after(0, self._sair)))
            self.tray = pystray.Icon("Baixatron", im, "Baixatron", menu)
            threading.Thread(target=self.tray.run, daemon=True).start()
        except Exception:
            self.tray = None

    def _fechar(self):  # botão X: vai para a bandeja (se houver) em vez de fechar
        if not self.tray:
            self._sair(); return
        self.withdraw(); self.oculto = True
        if not self._avisou:
            self._avisou = True
            try: self.tray.notify("Continuo rodando na bandeja. Clique no ícone para abrir.", "Baixatron")
            except Exception: pass

    def _mostrar(self):
        self.deiconify(); self.lift(); self.focus_force(); self.oculto = False
        try: self.attributes("-alpha", 1.0)
        except Exception: pass

    def _vigiar_opacidade(self):
        """Rede de segurança: o CustomTkinter 6.0.0 esconde a janela (alpha 0.15) ao recalcular
        o DPI e pode não restaurar. Aqui a opacidade volta a 100% sempre que preciso."""
        try:
            self.attributes("-alpha", 1.0)
        except Exception:
            pass
        self.after(1000, self._vigiar_opacidade)

    def _sair(self):
        try:
            if self.tray: self.tray.stop()
        except Exception:
            pass
        mci("close bgm")
        self.destroy()

    def _cancelar(self):
        self.cancelar = True

    def _abrir_pasta(self):
        try:
            if os.name == "nt": os.startfile(self.pasta.get())
            else: subprocess.Popen(["open" if sys.platform == "darwin" else "xdg-open", self.pasta.get()])
        except Exception:
            pass

    # ---------------- prévia ----------------
    def _spotify(self, u):
        if "spotify.com" in u.lower():
            self._log("⚠ Spotify não é suportado: o áudio é protegido por DRM. "
                      "Use links do YouTube, TikTok, X (Twitter) ou Instagram.")
            return True
        return False

    def _colar(self):
        try:
            txt = self.clipboard_get().strip()
        except Exception:
            return
        self.e_url.delete(0, "end"); self.e_url.insert(0, txt); self._buscar()

    def _buscar(self):
        u = limpar_url(self.e_url.get().strip())
        if u and self._spotify(u): return
        if u:
            self.tit.configure(text="Buscando…"); self.meta.configure(text="")
            threading.Thread(target=self._info, args=(u,), daemon=True).start()

    def _resolver(self, u):
        """Links curtos do Reddit (redd.it, /s/…, /video/…) viram o link completo (/comments/…)."""
        if not re.search(r"reddit\.com/(?:r/[^/]+/s/|s/|video/)|(?<![\w.])redd\.it/", u):
            return u
        alvo = None
        try:  # usa o mesmo perfil de navegador do download (o Reddit barra o urllib puro)
            from yt_dlp.networking import Request
            o = self._base()
            o.pop("logger", None)
            with yt_dlp.YoutubeDL(o) as y:
                alvo = y.urlopen(Request(u)).url
        except Exception:
            try:
                alvo = urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": UA}),
                                              timeout=15).geturl()
            except Exception:
                return u
        final = (alvo or "").split("?")[0]
        if final and final != u.split("?")[0] and ("/comments/" in final or "v.redd.it" in final):
            self._log("Link do Reddit resolvido: " + final)
            return final
        return u

    def _info(self, u):
        try:
            u = self._resolver(u)
            i = self._tentar(self._base(), u)
            d = int(i.get("duration") or 0)
            dur = f"{d // 3600}:{d % 3600 // 60:02d}:{d % 60:02d}" if d >= 3600 else f"{d // 60}:{d % 60:02d}"
            meta = f"{i.get('extractor_key') or ''} · {i.get('uploader') or ''}\n{dur}"
            foto = None
            if i.get("thumbnail"):
                req = urllib.request.Request(i["thumbnail"], headers={"User-Agent": "Mozilla/5.0"})
                foto = ImageOps.fit(Image.open(io.BytesIO(urllib.request.urlopen(req, timeout=10).read())).convert("RGB"), (160, 90))
            self.after(0, lambda: self._preview(i.get("title", ""), meta, foto))
        except Exception as e:
            self.after(0, lambda: self.tit.configure(text="Não consegui buscar a prévia"))
            self._erro(e)

    def _preview(self, titulo, meta, foto):
        self.tit.configure(text=titulo); self.meta.configure(text=meta)
        if foto:
            self.thumb = ctk.CTkImage(light_image=foto, dark_image=foto, size=(160, 90))
            self.img.configure(image=self.thumb)

    # ---------------- download ----------------
    def _base(self):
        o = {"noplaylist": True, "quiet": True, "no_warnings": True, "logger": Mudo(), "windowsfilenames": True}
        if self.cookies.get(): o["cookiefile"] = self.cookies.get()
        elif self.nav.get() != "nenhum": o["cookiesfrombrowser"] = (self.nav.get(),)
        if self.ff_dir: o["ffmpeg_location"] = self.ff_dir
        if self.imp is not None: o["impersonate"] = self.imp
        return o

    def _tem_cookies(self, o):
        return bool(o.get("cookiefile") or o.get("cookiesfrombrowser"))

    def _tentar(self, o, u, baixar=False):
        """Roda o yt-dlp e, se os cookies reduzirem os formatos (YouTube faz isso), repete sem login."""
        def rodar(op):
            with yt_dlp.YoutubeDL(op) as y:
                return y.download([u]) if baixar else y.extract_info(u, download=False)
        try:
            return rodar(o)
        except Exception as e:
            if not self._tem_cookies(o) or not any(k in str(e) for k in COOKIE_ATRAPALHA):
                raise
            self._log("→ O site devolveu poucos formatos por causa dos cookies; tentando sem login…")
            return rodar({k: v for k, v in o.items() if k not in ("cookiefile", "cookiesfrombrowser")})

    def _formatos(self):
        """(vídeo, áudio, contêiner, arquivo único, vídeo-ou-arquivo). Cada seletor já tem fallback."""
        alt = QUALIDADES[self.qual.get()]
        h = f"[height<={alt}]" if alt else ""
        f = self.fv.get()
        comb = f"b{h}/b"
        if f.startswith("MP4"):
            return f"bv[vcodec^=avc1]{h}/bv{h}", "ba[ext=m4a]/ba/b", "mp4", comb, f"bv*{h}/{comb}"
        if f.startswith("MKV"):
            return f"bv{h}", "ba/b", "mkv", comb, f"bv*{h}/{comb}"
        return f"bv[ext=webm]{h}/bv{h}", "ba[ext=webm]/ba/b", "webm", comb, f"bv*{h}/{comb}"

    def _tem_video_na_url(self, u):
        v = u.lower()
        return ("v=" in v) or ("youtu.be/" in v) or ("/watch" in v) or ("/shorts/" in v)

    def _info_link(self, u):
        """Info do link sem baixar (para saber se e playlist ou video unico)."""
        try:
            o = self._base()
            o.update({"noplaylist": False, "extract_flat": "in_playlist", "skip_download": True})
            with yt_dlp.YoutubeDL(o) as y:
                return y.extract_info(u, download=False)
        except Exception:
            return None

    def _info_video(self, u):
        """Info do video unico (id/titulo) para identificar o video."""
        try:
            o = self._base()
            o.update({"noplaylist": True, "skip_download": True})
            with yt_dlp.YoutubeDL(o) as y:
                return y.extract_info(u, download=False)
        except Exception:
            return None

    def _ler_hist(self):
        try:
            with open(HIST, encoding="utf-8") as f:
                d = json.load(f)
            return d if isinstance(d, dict) else {}
        except Exception:
            return {}

    def _ja_baixado(self, vid):
        return bool(vid) and vid in self._ler_hist()

    def _marcar_baixado(self, vid, titulo, u):
        if not vid:
            return
        try:
            d = self._ler_hist()
            d[vid] = {"titulo": titulo or "", "url": u}
            with open(HIST, "w", encoding="utf-8") as f:
                json.dump(d, f, ensure_ascii=False, indent=1)
        except Exception:
            pass

    def _perguntar_repetido(self, titulo):
        """Da thread de download: pergunta se quer baixar de novo um video ja baixado."""
        resp, ev = {}, threading.Event()
        def ask():
            try:
                self.deiconify(); self.lift(); self.focus_force(); self.oculto = False
                resp["v"] = messagebox.askyesno(
                    "Baixatron — Vídeo já baixado",
                    f"Este vídeo já foi baixado antes:\n\n{titulo}\n\nBaixar novamente?",
                    parent=self)
            except Exception:
                resp["v"] = False
            finally:
                ev.set()
        self.after(0, ask)
        ev.wait(600)
        return bool(resp.get("v"))

    def _perguntar_playlist(self, u, n):
        """Pergunta (com a janela na frente) se baixa so este video ou a playlist inteira.
        True = playlist inteira, False = so este video, None = cancelar."""
        resp, ev = {}, threading.Event()
        def ask():
            try:
                self.deiconify(); self.lift(); self.focus_force(); self.oculto = False
                if self._tem_video_na_url(u):
                    r = messagebox.askyesnocancel(
                        "Baixatron — Playlist",
                        f"Esse link tem uma playlist com {n} vídeos.\n\n"
                        "Sim = baixar a playlist inteira\nNão = baixar só este vídeo",
                        parent=self)
                else:
                    r = messagebox.askyesno(
                        "Baixatron — Playlist",
                        f"Esse link é uma playlist com {n} vídeos.\n\nBaixar a playlist inteira?",
                        parent=self)
                    if r is False:
                        r = None
                resp["v"] = r
            except Exception:
                resp["v"] = None
            finally:
                ev.set()
        self.after(0, ask)
        ev.wait(600)
        return resp.get("v")

    def _iniciar(self):
        u = limpar_url(self.e_url.get().strip())
        if not u:
            self._log("Cole o link primeiro."); return
        if self._spotify(u): return
        try:
            ini, fim = tempo(self.t0.get()), tempo(self.t1.get())
        except ValueError as e:
            self._log(str(e)); return
        if ini is not None and fim is not None and fim <= ini:
            self._log("O fim do trecho precisa ser depois do início."); return
        if self.ocupado:
            self.fila.append((u, ini, fim))
            self.e_url.delete(0, "end")
            self._atualizar_fila()
            self._log(f"Na fila ({len(self.fila)}): {u}")
            return
        os.makedirs(self.pasta.get(), exist_ok=True)
        self._salvar_cfg()
        self.e_url.delete(0, "end")
        self._iniciar_agora(u, ini, fim)

    def _iniciar_agora(self, u, ini, fim):
        os.makedirs(self.pasta.get(), exist_ok=True)
        self.ocupado, self.cancelar = True, False
        self._log("Salvando em: " + self.pasta.get())
        self.btn.configure(state="normal", text="Adicionar à fila")
        self.b_cancel.configure(state="normal")
        threading.Thread(target=self._baixar, args=(u, ini, fim), daemon=True).start()

    def _atualizar_fila(self):
        def f():
            if self.fila:
                linhas = "\n".join(f"{i + 1}. {u}" for i, (u, _, _) in enumerate(self.fila))
                self.txt_fila.configure(state="normal"); self.txt_fila.delete("1.0", "end")
                self.txt_fila.insert("end", linhas); self.txt_fila.configure(state="disabled")
                self.lbl_fila.configure(text=f"({len(self.fila)})")
                if not self.p_fila.winfo_manager():
                    self.p_fila.pack(fill="x", pady=(0, 8), before=self.p_status)
            else:
                self.p_fila.pack_forget()
        self.after(0, f)

    def _limpar_fila(self):
        self.fila.clear()
        self._atualizar_fila()
        self._log("Fila limpa.")

    def _baixar_url(self, link, destino):
        """Baixa um arquivo direto. Grava em .part e só renomeia no fim (cancelar não deixa lixo)."""
        parcial = destino + ".part"
        req = urllib.request.Request(link, headers={"User-Agent": "Mozilla/5.0"})
        try:
            with urllib.request.urlopen(req, timeout=30) as r, open(parcial, "wb") as f:
                tot, feito = int(r.headers.get("Content-Length") or 0), 0
                while True:
                    if self.cancelar: raise Cancelado()
                    b = r.read(65536)
                    if not b: break
                    f.write(b); feito += len(b)
                    if tot: self._status(f"Baixando: {feito * 100 // tot}%", feito * 100 / tot)
            os.replace(parcial, destino)
        except BaseException:
            try: os.remove(parcial)
            except OSError: pass
            raise

    def _tikwm(self, u):
        """Plano B do TikTok: serviço de terceiros (tikwm.com), vídeo sem marca d'água."""
        try:
            self._log("O TikTok bloqueou o yt-dlp. Tentando o plano B (tikwm.com)…")
            self._status("Plano B: buscando o vídeo…", 0)
            api = "https://www.tikwm.com/api/?hd=1&url=" + urllib.parse.quote(u, safe="")
            req = urllib.request.Request(api, headers={"User-Agent": "Mozilla/5.0"})
            j = json.load(urllib.request.urlopen(req, timeout=20))
            d = j.get("data") or {}
            if j.get("code") != 0 or not d:
                raise RuntimeError(j.get("msg") or "resposta inesperada do serviço")
            base = re.sub(r'[\\/:*?"<>|\r\n]+', " ", d.get("title") or "").strip()[:100] or str(d.get("id") or "tiktok")
            m, itens = self.modo, []
            if m != "Só áudio":
                itens.append((d.get("hdplay") or d.get("play"), base + (" [video]" if m == "Separados" else ""), ".mp4"))
            if m in ("Só áudio", "Separados"):
                itens.append((d.get("music"), base + (" [audio]" if m == "Separados" else ""), ".mp3"))
            for link, nome, ext in itens:
                if not link:
                    self._log("⚠ O serviço não devolveu este arquivo: " + ext); continue
                if link.startswith("/"): link = "https://www.tikwm.com" + link
                self._log("Baixando " + nome + ext + "…")
                self._baixar_url(link, os.path.join(self.pasta.get(), nome + ext))
                self._log("✔ Concluído")
            self._status("Tudo pronto! ✔", 100)
            self._log("Salvo em: " + self.pasta.get())
            if self.abrir.get(): self.after(0, self._abrir_pasta)
            return True
        except Cancelado:
            self._status("Cancelado.", 0); self._log("Cancelado.")
            return True
        except Exception as e:
            self._log("✖ Plano B também falhou: " + limpa(e))
            return False

    def _extrair_audio(self, arq):
        ff = (os.path.join(self.ff_dir, "ffmpeg.exe" if os.name == "nt" else "ffmpeg")
              if self.ff_dir else shutil.which("ffmpeg"))
        if not ff or not os.path.exists(ff):
            self._log("⚠ Sem ffmpeg: não deu para extrair o áudio."); return False
        base = os.path.splitext(arq)[0]
        saida, n = base + ".mp3", 1
        while os.path.exists(saida):  # não sobrescreve um MP3 que já exista
            n += 1; saida = f"{base} ({n}).mp3"
        r = subprocess.run([ff, "-y", "-i", arq, "-vn", "-codec:a", "libmp3lame", "-q:a", "2", saida],
                           capture_output=True, creationflags=0x08000000 if os.name == "nt" else 0)
        if r.returncode != 0:
            self._log("⚠ Não consegui extrair o áudio (o vídeo pode não ter som)."); return False
        self._log("✔ Áudio extraído: " + os.path.basename(saida))
        return True

    def _fx(self, u):
        """Plano B do X/Twitter: API pública do FxTwitter (posts públicos, sem login)."""
        try:
            mt = re.search(r"(?:twitter|x)\.com/([^/?#]+)/status/(\d+)", u)
            if not mt: return False
            self._log("O yt-dlp não achou o vídeo. Tentando o plano B (fxtwitter)…")
            self._status("Plano B: buscando o vídeo…", 0)
            req = urllib.request.Request(f"https://api.fxtwitter.com/{mt.group(1)}/status/{mt.group(2)}",
                                         headers={"User-Agent": "Mozilla/5.0"})
            d = json.load(urllib.request.urlopen(req, timeout=20)).get("tweet") or {}
            vids = (d.get("media") or {}).get("videos") or ((d.get("quote") or {}).get("media") or {}).get("videos") or []
            if not vids:
                raise RuntimeError("o serviço também não achou vídeo (post privado, apagado ou que exige login)")
            base = re.sub(r'[\\/:*?"<>|\r\n]+', " ", d.get("text") or "").strip()[:80] or mt.group(2)
            for n, v in enumerate(vids, 1):
                nome = base + (f" ({n})" if len(vids) > 1 else "")
                arq = os.path.join(self.pasta.get(), nome + ".mp4")
                self._log("Baixando " + nome + ".mp4…")
                self._baixar_url(v["url"], arq)
                if self.modo in ("Só áudio", "Separados"):
                    if self._extrair_audio(arq) and self.modo == "Só áudio":
                        os.remove(arq)
                self._log("✔ Concluído")
            self._status("Tudo pronto! ✔", 100)
            self._log("Salvo em: " + self.pasta.get())
            if self.abrir.get(): self.after(0, self._abrir_pasta)
            return True
        except Cancelado:
            self._status("Cancelado.", 0); self._log("Cancelado.")
            return True
        except Exception as e:
            self._log("✖ Plano B também falhou: " + limpa(e))
            return False

    def _hook(self, d):
        if self.cancelar: raise Cancelado()
        i = d.get("info_dict") or {}
        tipo = "vídeo" if i.get("acodec") == "none" else "áudio" if i.get("vcodec") == "none" else "arquivo"
        if d["status"] == "downloading":
            tot = d.get("total_bytes") or d.get("total_bytes_estimate") or 0
            p = d.get("downloaded_bytes", 0) / tot * 100 if tot else 0
            vel = f"{d['speed'] / 1e6:.1f} MB/s" if d.get("speed") else "…"
            eta = f"{int(d['eta'])}s" if d.get("eta") is not None else "…"
            self._status(f"Baixando {tipo}: {p:.0f}%  •  {vel}  •  faltam {eta}", p)
        elif d["status"] == "finished":
            self._status(f"Processando {tipo}…", 100)

    def _baixar(self, u, ini, fim):
        playlist = repetido = False
        vid = tit = ""
        try:
            u = self._resolver(u)
            self._status("Verificando o link…", 0)
            info = self._info_link(u)
            qtd = 0
            if info and info.get("_type") == "playlist":
                qtd = len(info.get("entries") or [])
            if qtd > 1:
                r = self._perguntar_playlist(u, qtd)
                if r is None:
                    self._status("Cancelado.", 0)
                    self._log("Playlist pulada.")
                    return
                playlist = bool(r)
                self._log(("Playlist inteira" if playlist else "Só este vídeo") + f" ({qtd} vídeos na playlist).")
            if not playlist:
                iv = info if (info and info.get("_type") != "playlist") else self._info_video(u)
                vid = str((iv or {}).get("id") or "")
                tit = str((iv or {}).get("title") or "")
                if vid and self._ja_baixado(vid):
                    if not self._perguntar_repetido(tit or vid):
                        self._status("Cancelado.", 0)
                        self._log("Esse vídeo já foi baixado antes; pulado.")
                        return
                    repetido = True
                    self._log("Baixando de novo (pedido seu)…")
            vf, af, cont, comb, vso = self._formatos()
            ok, m = self.ff_ok, self.modo
            tarefas = []
            if m == "Vídeo + Áudio":
                if ok:
                    tarefas.append(("", {"format": f"({vf})+({af})/{comb}", "merge_output_format": cont}))
                else:
                    self._log("⚠ ffmpeg indisponível: baixando arquivo único (qualidade limitada).")
                    tarefas.append(("", {"format": comb}))
            if m in ("Só vídeo", "Separados"):
                tarefas.append((" (sem áudio)" if m == "Só vídeo" else " [video]", {"format": vso}))
            if m in ("Só áudio", "Separados"):
                codec = {"MP3": "mp3", "M4A (AAC)": "m4a", "WAV": "wav"}.get(self.fa.get())
                if codec and not ok:
                    self._log("⚠ ffmpeg indisponível: áudio no formato original."); codec = None
                ex = {"format": af}
                if codec:
                    ex["postprocessors"] = [{"key": "FFmpegExtractAudio", "preferredcodec": codec, "preferredquality": "320"}]
                tarefas.append((" [audio]" if m == "Separados" else "", ex))
            cortar = ini is not None or fim is not None
            if cortar and not ok:
                self._log("⚠ Sem ffmpeg não dá para cortar trecho; baixando completo.")
            for n, (suf, ex) in enumerate(tarefas):
                o = self._base(); o.update(ex)
                if playlist:
                    o["noplaylist"] = False
                    molde = f"%(playlist_index)03d - %(title,id).100B{suf}.%(ext)s"
                else:
                    molde = f"%(title,id).100B{suf}.%(ext)s"
                if repetido:
                    o["overwrites"] = True
                o["outtmpl"] = os.path.join(self.pasta.get(), molde)
                o["progress_hooks"] = [self._hook]
                if cortar and ok:
                    o["download_ranges"] = yt_dlp.utils.download_range_func(None, [(ini or 0, fim if fim is not None else float("inf"))])
                    o["force_keyframes_at_cuts"] = True
                if self.miniatura.get() and n == 0:
                    o["writethumbnail"] = True
                    if ok:
                        o["postprocessors"] = o.get("postprocessors", []) + [
                            {"key": "FFmpegThumbnailsConvertor", "format": "jpg", "when": "before_dl"}]
                self._log("Baixando" + (suf and " " + suf.strip()) + "…")
                self._tentar(o, u, baixar=True)
                self._log("✔ Concluído" + (suf and " " + suf.strip()))
            self._marcar_baixado(vid, tit, u)
            self._status("Tudo pronto! ✔", 100)
            self._log("Salvo em: " + self.pasta.get())
            if self.abrir.get(): self.after(0, self._abrir_pasta)
        except Exception as e:
            if self.cancelar:
                self._status("Cancelado.", 0); self._log("Cancelado.")
            elif "tiktok.com" in u and self._tikwm(u):
                pass
            elif re.search(r"(?:twitter|x)\.com/[^/?#]+/status/\d+", u) and self._fx(u):
                pass
            else:
                self._status("Erro.", 0); self._erro(e)
        finally:
            def encerrar():
                self.ocupado = False
                self.b_cancel.configure(state="disabled")
                if self.fila:
                    u2, ini2, fim2 = self.fila.pop(0)
                    self._atualizar_fila()
                    self._log(f"Próximo da fila: {u2}")
                    self._iniciar_agora(u2, ini2, fim2)
                else:
                    self.btn.configure(state="normal", text="Baixar")
            self.after(0, encerrar)


def auto_teste():
    """--teste [url] [pasta]: confere o motor sem abrir a janela. Grava um relatório e devolve 0/1."""
    u = next((a for a in sys.argv[1:] if a.startswith("http")), "")
    destino = next((a for a in sys.argv[1:] if os.path.isdir(a)), "")
    linhas, ok = [], True
    linhas.append(f"argv: {sys.argv!r}")
    linhas.append(f"url: {u!r} | destino: {destino!r}")
    alvo = achar_impersonar()
    linhas.append(f"impersonate: {alvo}")
    linhas.append(f"yt-dlp: {yt_dlp.version.__version__}")
    linhas.append(f"ffmpeg: {achar_ffmpeg()}")
    if alvo is None:
        ok = False
        linhas.append("SEM suporte a impersonate (curl_cffi ausente ou sem alvos) — Reddit não vai funcionar.")
    if u:
        o = {"quiet": True, "no_warnings": True, "noplaylist": True, "logger": Mudo()}
        if alvo is not None: o["impersonate"] = alvo
        o["cookiesfrombrowser"] = ("firefox",)
        if destino:
            pasta_ff, _ = achar_ffmpeg()
            if pasta_ff: o["ffmpeg_location"] = pasta_ff
            o.update({"format": "(bv[vcodec^=avc1][height<=360])+(ba[ext=m4a]/ba)/b",
                      "merge_output_format": "mp4",
                      "outtmpl": os.path.join(destino, "teste.%(ext)s")})
        def rodar():
            with yt_dlp.YoutubeDL(o) as y:
                return y.download([u]) if destino else y.extract_info(u, download=False)
        try:
            try:
                rodar()
            except Exception as e:
                if not any(k in str(e) for k in COOKIE_ATRAPALHA):
                    raise
                o.pop("cookiesfrombrowser", None)
                linhas.append("(repetido sem cookies: o site devolveu poucos formatos)")
                rodar()
            linhas.append("OK: " + u)
            if destino:
                arq = os.path.join(destino, "teste.mp4")
                linhas.append(f"arquivo: {os.path.getsize(arq):,} bytes" if os.path.exists(arq) else "arquivo: não encontrado")
        except Exception as e:
            ok = False
            linhas.append(f"FALHOU: {type(e).__name__}: {e}")
    texto = "\n".join(linhas) + "\n"
    try:
        with open(os.path.join(os.environ.get("TEMP", "."), "baixatron_teste.txt"), "w", encoding="utf-8") as f:
            f.write(texto)
    except Exception:
        pass
    return 0 if ok else 1


if __name__ == "__main__":
    if "--teste" in sys.argv:
        sys.exit(auto_teste())
    # --tray / --oculto: abre direto na bandeja (usado para iniciar com o Windows)
    oculto = "--tray" in sys.argv or "--oculto" in sys.argv
    ref = {}

    def mostrar():
        try: ref["app"].after(0, ref["app"]._mostrar)
        except Exception: pass

    if instancia_unica(mostrar):
        ref["app"] = App(iniciar_oculto=oculto)
        ref["app"].mainloop()
