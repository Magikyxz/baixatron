package com.magikyxz.baixatron

import android.Manifest
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class MainActivity : AppCompatActivity() {

    private lateinit var etUrl: EditText
    private lateinit var spinner: Spinner
    private lateinit var rbVideo: RadioButton
    private lateinit var rbSoVideo: RadioButton
    private lateinit var rbAudio: RadioButton
    private lateinit var rbSeparados: RadioButton
    private lateinit var btnBaixar: Button
    private lateinit var btnCancelar: Button
    private lateinit var pb: ProgressBar
    private lateinit var tvStatus: TextView
    private lateinit var tvLog: TextView
    private lateinit var btnBolha: Button

    private var motorPronto = false
    private var motorAtualizado = false
    private var atualizando = false
    private var rodando = false
    private var cancelarSolicitado = false
    private var processoAtual: String? = null
    private var autoBaixarDepois = false
    private var colarPendente = false
    private var bolhaPendente = false
    private var ultimoClip: String? = null
    private val fila = mutableListOf<String>()
    private lateinit var pasta: File

    companion object {
        const val ACAO_COLAR = "com.magikyxz.baixatron.COLAR"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etUrl = findViewById(R.id.etUrl)
        spinner = findViewById(R.id.spinnerQualidade)
        rbVideo = findViewById(R.id.rbVideo)
        rbSoVideo = findViewById(R.id.rbSoVideo)
        rbAudio = findViewById(R.id.rbAudio)
        rbSeparados = findViewById(R.id.rbSeparados)
        btnBaixar = findViewById(R.id.btnBaixar)
        btnCancelar = findViewById(R.id.btnCancelar)
        pb = findViewById(R.id.pbBaixar)
        tvStatus = findViewById(R.id.tvStatus)
        tvLog = findViewById(R.id.tvLog)
        tvLog.movementMethod = ScrollingMovementMethod()

        ArrayAdapter.createFromResource(this, R.array.qualidades, android.R.layout.simple_spinner_item).also { ad ->
            ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spinner.adapter = ad
        }

        pasta = File(getExternalFilesDir(null), "downloads").apply { mkdirs() }

        // os 4 radios ficam num GridLayout (2x2); o RadioGroup nao gerencia filhos aninhados
        val radios = listOf(rbVideo, rbSoVideo, rbAudio, rbSeparados)
        for (r in radios) {
            r.setOnCheckedChangeListener { _, marcado ->
                if (marcado) {
                    radios.filter { it !== r }.forEach { it.isChecked = false }
                    atualizarModo()
                }
            }
        }

        findViewById<Button>(R.id.btnColar).setOnClickListener { colar() }
        findViewById<Button>(R.id.btnAtualizar).setOnClickListener { atualizarMotor(manual = true) }
        findViewById<Button>(R.id.btnCopiarLog).setOnClickListener { copiarLog() }
        btnBolha = findViewById(R.id.btnBolha)
        btnBolha.setOnClickListener { alternarBolha() }
        btnBaixar.setOnClickListener { baixar() }
        btnCancelar.setOnClickListener { cancelar() }
        findViewById<Button>(R.id.btnLimparFila).setOnClickListener {
            fila.clear()
            atualizarFilaUI()
            status("Fila limpa.")
        }
        findViewById<Button>(R.id.btnSair).setOnClickListener { finish() }
        btnBaixar.isEnabled = false
        btnCancelar.isEnabled = false
        tvStatus.text = "Preparando o motor (só na primeira vez)…"
        atualizarModo()

        iniciarMotor()
        tratarIntent(intent)
        atualizarTextoBolha()
        if (bolhaAtivaPref() && Settings.canDrawOverlays(this)) iniciarBolha()
    }

    // ---------------- entrada ----------------

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        tratarIntent(intent)
    }

    /** O Android 10+ só libera o clipboard para o app com foco de janela — então é aqui que lemos. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        if (colarPendente) {
            colarPendente = false
            colarDaClipboard(baixar = true)
        } else if (!rodando && etUrl.text.isNullOrBlank()) {
            colarDaClipboard(baixar = false)
        }
    }

    private fun textoClipboard(): String? {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(this)
            ?.toString()
            ?.trim()
    }

    /** Extrai o primeiro http(s)://... de um texto (o "copiar link" às vezes vem com texto junto). */
    private fun extrairLink(texto: String): String? {
        val m = Regex("https?://\\S+").find(texto) ?: return null
        return m.value.trimEnd('.', ',', ')', ';', '"', '\'')
    }

    private fun colarDaClipboard(baixar: Boolean) {
        val t = textoClipboard()
        val link = t?.let { extrairLink(it) }
        if (link == null) {
            if (baixar) status("Nada para baixar na área de transferência.")
            return
        }
        ultimoClip = t
        etUrl.setText(link)
        if (baixar) {
            status("Link copiado: baixando…")
            autoBaixarDepois = true
            tentarBaixarPendente()
        } else {
            status("Link copiado detectado. Toque em Baixar.")
        }
    }

    private fun colar() {
        val texto = textoClipboard()
        if (!texto.isNullOrBlank()) {
            etUrl.setText(extrairLink(texto) ?: texto)
            tvStatus.text = "Link colado. Toque em Baixar."
        } else {
            Toast.makeText(this, "Nada na área de transferência", Toast.LENGTH_SHORT).show()
        }
    }

    private fun tratarIntent(i: Intent?) {
        if (i == null) return
        if (i.action == ACAO_COLAR) {
            // veio do tile (Configurações Rápidas) ou do atalho do ícone: cola e baixa
            colarPendente = true
            if (hasWindowFocus()) {
                colarPendente = false
                colarDaClipboard(baixar = true)
            }
            return
        }
        if (i.action == Intent.ACTION_SEND && i.type == "text/plain") {
            val texto = i.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!texto.isNullOrBlank()) {
                etUrl.setText(extrairLink(texto) ?: texto)
                tvStatus.text = "Link recebido. Toque em Baixar."
            }
        }
    }

    private fun tentarBaixarPendente() {
        if (autoBaixarDepois && motorPronto && !rodando) {
            autoBaixarDepois = false
            baixar()
        }
    }

    // ---------------- bolha flutuante ----------------

    private fun bolhaAtivaPref(): Boolean =
        getSharedPreferences("baixatron", Context.MODE_PRIVATE).getBoolean("bolha", false)

    private fun atualizarTextoBolha() {
        if (!::btnBolha.isInitialized) return
        val ligada = bolhaAtivaPref() && Settings.canDrawOverlays(this)
        if (ligada) {
            btnBolha.text = "⬇  BOLHA LIGADA — TOQUE PARA DESLIGAR"
            btnBolha.setBackgroundResource(R.drawable.botao_bolha_on)
            btnBolha.setTextColor(0xFF000000.toInt())
        } else {
            btnBolha.text = "⬇  ATIVAR BOLHA"
            btnBolha.setBackgroundResource(R.drawable.botao_bolha_off)
            btnBolha.setTextColor(0xFFF28C28.toInt())
        }
    }

    override fun onResume() {
        super.onResume()
        // voltou da tela "Sobre outros apps" com a permissão concedida: liga a bolha sozinho
        if (bolhaPendente && Settings.canDrawOverlays(this)) {
            bolhaPendente = false
            getSharedPreferences("baixatron", Context.MODE_PRIVATE).edit().putBoolean("bolha", true).apply()
            iniciarBolha()
            status("Bolha ligada: toque nela depois de copiar um link.")
        }
        atualizarTextoBolha()
    }

    private fun iniciarBolha() {
        val i = Intent(this, BaixatronBubbleService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
    }

    private fun alternarBolha() {
        if (!bolhaAtivaPref()) {
            if (!Settings.canDrawOverlays(this)) {
                bolhaPendente = true
                Toast.makeText(this, "Permita “Sobre outros apps” para o Baixatron", Toast.LENGTH_LONG).show()
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
                return
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            }
            getSharedPreferences("baixatron", Context.MODE_PRIVATE).edit().putBoolean("bolha", true).apply()
            iniciarBolha()
            atualizarTextoBolha()
            status("Bolha ligada: toque nela depois de copiar um link.")
        } else {
            getSharedPreferences("baixatron", Context.MODE_PRIVATE).edit().putBoolean("bolha", false).apply()
            stopService(Intent(this, BaixatronBubbleService::class.java))
            atualizarTextoBolha()
            status("Bolha desligada.")
        }
    }

    // ---------------- motor ----------------

    private fun ytdlpArquivo(): File =
        File(File(applicationContext.noBackupFilesDir, "youtubedl-android"), "yt-dlp/yt-dlp")

    /** A biblioteca considera o arquivo "presente" mesmo com 0 bytes; aqui exigimos um tamanho plausível. */
    private fun motorIntegro(): Boolean = try {
        val f = ytdlpArquivo()
        f.exists() && f.length() > 100_000L
    } catch (e: Throwable) {
        false
    }

    /** Restaura o yt-dlp embutido no APK (a atualização da biblioteca não valida o download). */
    private fun restaurarMotor(): Boolean = try {
        val base = File(applicationContext.noBackupFilesDir, "youtubedl-android")
        val dir = File(base, "yt-dlp")
        if (dir.exists()) dir.deleteRecursively()
        YoutubeDL.getInstance().init_ytdlp(applicationContext, dir)
        getSharedPreferences("youtubedl-android", Context.MODE_PRIVATE).edit()
            .remove("dlpVersion").remove("dlpVersionName").apply()
        motorIntegro()
    } catch (e: Throwable) {
        false
    }

    private fun garantirMotor(): Boolean = if (motorIntegro()) true else restaurarMotor()

    private fun iniciarMotor() {
        Thread {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                try {
                    FFmpeg.getInstance().init(applicationContext)
                } catch (_: Throwable) {
                }
                if (!garantirMotor()) {
                    runOnUiThread { log("⚠ motor do yt-dlp inválido e não consegui restaurar") }
                }
                val versao = versaoYtdlp()
                runOnUiThread {
                    motorPronto = true
                    btnBaixar.isEnabled = true
                    status("Pronto ($versao). Cole um link e toque em Baixar.")
                    log("motor: $versao")
                    tentarBaixarPendente()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    status("Falha ao iniciar o motor: ${e.message}")
                    log("✖ ${e.message}")
                }
            }
        }.start()
    }

    private fun versaoYtdlp(): String = try {
        YoutubeDL.getInstance().versionName(applicationContext) ?: "embutido"
    } catch (e: Throwable) {
        "embutido"
    }

    /** Atualiza o yt-dlp pelo botão (ou depois de uma falha de download). */
    private fun atualizarMotor(manual: Boolean) {
        if (rodando) {
            if (manual) Toast.makeText(this, "Termine o download atual primeiro", Toast.LENGTH_SHORT).show()
            return
        }
        if (manual) runOnUiThread { status("Atualizando o motor (yt-dlp)…") }
        Thread {
            val antes = versaoYtdlp()
            val ok = atualizarAgora()
            val depois = versaoYtdlp()
            runOnUiThread {
                when {
                    ok && depois != antes -> {
                        status("Motor atualizado: $antes → $depois")
                        log("motor atualizado: $antes → $depois")
                    }
                    ok && manual -> status("Motor já está na última versão ($depois).")
                    !ok && manual -> status("Não consegui atualizar (sem internet?). Uso a versão atual ($depois).")
                }
            }
        }.start()
    }

    /** Roda a atualização (chamar de thread) e valida que o binário não veio vazio. */
    private fun atualizarAgora(): Boolean {
        synchronized(this) {
            if (atualizando) return false
            atualizando = true
        }
        return try {
            YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
            val ok = motorIntegro()
            if (!ok) {
                log("⚠ atualização veio corrompida; restaurando o motor embutido")
                restaurarMotor()
            }
            ok
        } catch (e: Throwable) {
            log("⚠ falha ao atualizar o yt-dlp: ${e.message}")
            if (!motorIntegro()) restaurarMotor()
            false
        } finally {
            synchronized(this) {
                atualizando = false
                motorAtualizado = true
            }
        }
    }

    // ---------------- download ----------------

    private fun alturaAtual(): String = when (spinner.selectedItem?.toString()) {
        "1080p" -> "[height<=1080]"
        "720p" -> "[height<=720]"
        "480p" -> "[height<=480]"
        else -> ""
    }

    /** Como no .exe, a qualidade fica desabilitada quando é "só áudio". */
    private fun atualizarModo() {
        val soAudio = rbAudio.isChecked
        spinner.isEnabled = !soAudio
        spinner.alpha = if (soAudio) 0.4f else 1f
    }

    private fun opcoesDeFormato(req: YoutubeDLRequest) {
        val altura = alturaAtual()
        if (rbAudio.isChecked) {
            req.addOption("--extract-audio")
            req.addOption("--audio-format", "mp3")
            req.addOption("--audio-quality", "0")
            return
        }
        if (rbSoVideo.isChecked || rbSeparados.isChecked) {
            req.addOption("-f", "bv*$altura/b$altura/b")
            return
        }
        req.addOption("-f", "bv*$altura+ba/b$altura/b")
        req.addOption("--merge-output-format", "mp4")
    }

    private fun baixar() {
        val url = etUrl.text.toString().trim()
        if (url.isEmpty()) {
            status("Cole um link primeiro.")
            return
        }
        if (!motorPronto) return
        if (rodando) {
            enfileirar(url)
            return
        }
        etUrl.setText("")
        prepararEIniciar(url)
    }

    /** Adiciona um link no fim da fila (enquanto outro download esta rodando). */
    private fun enfileirar(url: String) {
        if (fila.contains(url)) {
            status("Esse link já está na fila.")
            return
        }
        if (fila.size >= 50) {
            status("A fila está cheia (50 links).")
            return
        }
        fila.add(url)
        atualizarFilaUI()
        etUrl.setText("")
        status("Na fila (${fila.size}). Cole outro link ou aguarde.")
    }

    /** Mostra/atualiza o painel da fila (so aparece quando tem itens). */
    private fun atualizarFilaUI() {
        val painel = findViewById<View>(R.id.painelFila)
        val tv = findViewById<TextView>(R.id.tvFila)
        val titulo = findViewById<TextView>(R.id.tvFilaTitulo)
        if (fila.isEmpty()) {
            painel.visibility = View.GONE
        } else {
            painel.visibility = View.VISIBLE
            titulo.text = "Fila (${fila.size})"
            tv.text = fila.withIndex().joinToString("\n") { (i, u) -> "${i + 1}. $u" }
        }
    }

    /** Info do link (playlist ou video) sem baixar; null se nao deu para obter. */
    private fun detectarInfo(url: String, forcarVideo: Boolean = false): JSONObject? {
        return try {
            val req = YoutubeDLRequest(url)
            req.addOption("--flat-playlist")
            req.addOption("--dump-single-json")
            req.addOption("--no-warnings")
            req.addOption("--skip-download")
            if (forcarVideo) req.addOption("--no-playlist")
            val id = "bt-" + System.nanoTime()
            processoAtual = id
            val resp = YoutubeDL.getInstance().execute(req, id) { _, _, _ -> }
            val out = resp.out.trim()
            val i = out.indexOf('{')
            if (i < 0) null else JSONObject(out.substring(i))
        } catch (e: Throwable) {
            null
        }
    }

    private fun itensDaPlaylist(j: JSONObject?): Int {
        if (j == null || j.optString("_type") != "playlist") return 0
        return j.optJSONArray("entries")?.length() ?: j.optInt("playlist_count", 0)
    }

    /** Antes de baixar: se for playlist, pergunta se e so aquele video ou a playlist inteira. */
    private fun prepararEIniciar(url: String) {
        rodando = true
        cancelarSolicitado = false
        processoAtual = null
        btnCancelar.isEnabled = true
        btnBaixar.text = "Adicionar à fila"
        pb.progress = 0
        tvLog.text = ""
        status("Verificando o link…")
        Thread {
            val info = detectarInfo(url)
            val n = itensDaPlaylist(info)
            runOnUiThread {
                if (cancelarSolicitado) {
                    ignorarAtual()
                } else if (n > 1) {
                    perguntarPlaylist(url, n)
                } else {
                    conferirRepetido(url, info)
                }
            }
        }.start()
    }

    /** Se o video ja foi baixado alguma vez, pergunta se quer baixar de novo; senao comeca. */
    private fun conferirRepetido(url: String, info: JSONObject?) {
        val vid = info?.optString("id").orEmpty()
        val tit = info?.optString("title").orEmpty()
        if (vid.isNotBlank() && jaBaixado(vid)) {
            val dlg = AlertDialog.Builder(this, R.style.Theme_Baixatron_Dialog)
                .setTitle("Vídeo já baixado")
                .setMessage("Este vídeo já foi baixado antes:\n\n${tit.ifBlank { vid }}\n\nBaixar novamente?")
                .setPositiveButton("Baixar novamente") { _, _ ->
                    iniciarDownload(url, playlistInteira = false, repetido = true, idVideo = vid, titulo = tit)
                }
                .setNegativeButton("Cancelar") { _, _ -> ignorarAtual() }
                .create()
            dlg.setOnShowListener {
                val escuro = android.graphics.Color.parseColor("#1A1A1A")
                intArrayOf(
                    android.content.DialogInterface.BUTTON_POSITIVE,
                    android.content.DialogInterface.BUTTON_NEGATIVE
                ).forEach { dlg.getButton(it)?.setTextColor(escuro) }
            }
            dlg.setOnCancelListener { ignorarAtual() }
            dlg.show()
        } else {
            iniciarDownload(url, playlistInteira = false, idVideo = vid, titulo = tit)
        }
    }

    /** "So este video" numa playlist: busca o info do video unico para identificar/checar repetido. */
    private fun soEsteVideo(url: String) {
        status("Verificando o vídeo…")
        Thread {
            val info = detectarInfo(url, forcarVideo = true)
            runOnUiThread {
                if (cancelarSolicitado) ignorarAtual() else conferirRepetido(url, info)
            }
        }.start()
    }

    private fun jaBaixado(id: String): Boolean =
        getSharedPreferences("baixatron", Context.MODE_PRIVATE)
            .getStringSet("baixados", emptySet())?.contains(id) == true

    private fun marcarBaixado(id: String) {
        if (id.isBlank()) return
        val prefs = getSharedPreferences("baixatron", Context.MODE_PRIVATE)
        val s = (prefs.getStringSet("baixados", emptySet()) ?: emptySet()).toMutableSet()
        s.add(id)
        while (s.size > 1000) s.remove(s.first())
        prefs.edit().putStringSet("baixados", s).apply()
    }

    private fun perguntarPlaylist(url: String, n: Int) {
        val temVideo = temVideoNaUrl(url)
        val b = AlertDialog.Builder(this, R.style.Theme_Baixatron_Dialog)
            .setTitle("Playlist detectada")
            .setMessage(
                if (temVideo)
                    "Esse link tem uma playlist com $n vídeos.\n\nBaixar só este vídeo ou a playlist inteira?"
                else
                    "Esse link é uma playlist com $n vídeos.\n\nBaixar a playlist inteira?"
            )
            .setPositiveButton(if (temVideo) "Playlist inteira" else "Baixar playlist") { _, _ ->
                iniciarDownload(url, playlistInteira = true)
            }
            .setNegativeButton("Cancelar") { _, _ -> ignorarAtual() }
        if (temVideo) {
            b.setNeutralButton("Só este vídeo") { _, _ -> soEsteVideo(url) }
        }
        val dlg = b.create()
        dlg.setOnShowListener {
            val escuro = android.graphics.Color.parseColor("#1A1A1A")
            intArrayOf(
                android.content.DialogInterface.BUTTON_POSITIVE,
                android.content.DialogInterface.BUTTON_NEUTRAL,
                android.content.DialogInterface.BUTTON_NEGATIVE
            ).forEach { dlg.getButton(it)?.setTextColor(escuro) }
        }
        dlg.setOnCancelListener { ignorarAtual() }
        dlg.show()
    }

    /** O link aponta para um video dentro da playlist (ex.: watch?v=...&list=...)? */
    private fun temVideoNaUrl(url: String): Boolean {
        val u = url.lowercase()
        return u.contains("v=") || u.contains("youtu.be/") || u.contains("/watch") || u.contains("/shorts/")
    }

    /** Usuario cancelou a escolha: passa para o proximo da fila. */
    private fun ignorarAtual() {
        rodando = false
        cancelarSolicitado = false
        processoAtual = null
        btnCancelar.isEnabled = false
        status("Cancelado.")
        if (fila.isNotEmpty()) {
            val prox = fila.removeAt(0)
            atualizarFilaUI()
            prepararEIniciar(prox)
        } else {
            btnBaixar.text = "Baixar"
        }
    }

    private fun iniciarDownload(url: String, playlistInteira: Boolean, repetido: Boolean = false,
                                idVideo: String = "", titulo: String = "") {
        btnCancelar.isEnabled = true
        btnBaixar.text = "Adicionar à fila"
        pb.progress = 0
        tvLog.text = ""
        Thread {
            var novos: List<File> = emptyList()
            var erro: Throwable? = null
            try {
                novos = baixarComYtdlp(url, playlistInteira, repetido)
            } catch (e: Throwable) {
                erro = e
                log("✖ ${e.message}")
                // falhou? tenta atualizar o motor uma vez e repetir o download
                if (!cancelarSolicitado && !motorAtualizado) {
                    runOnUiThread { status("Falhou. Atualizando o motor e tentando de novo…") }
                    val antesVersao = versaoYtdlp()
                    val ok = atualizarAgora()
                    if (ok && versaoYtdlp() != antesVersao) {
                        try {
                            novos = baixarComYtdlp(url, playlistInteira, repetido)
                            erro = null
                        } catch (e2: Throwable) {
                            erro = e2
                            log("✖ ${e2.message}")
                        }
                    }
                }
            }

            if (!cancelarSolicitado && novos.isEmpty() && ehTikTok(url)) {
                runOnUiThread { status("TikTok: tentando o plano B…") }
                try {
                    novos = baixarTikTok(url)
                    erro = null
                } catch (e2: Throwable) {
                    log("⚠ plano B do TikTok também falhou: ${e2.message}")
                }
            }

            try {
                if (cancelarSolicitado) {
                    runOnUiThread { status("Cancelado.") }
                } else if (novos.isNotEmpty()) {
                    if (idVideo.isNotBlank()) marcarBaixado(idVideo)
                    val uris = novos.mapNotNull { publicarNaGaleria(it) }
                    runOnUiThread {
                        status("Concluído ✔  (${novos.size} arquivo)")
                        novos.forEach { log("✔ ${it.name}") }
                        if (uris.isNotEmpty() && fila.isEmpty()) oferecerAbrir(uris.last())
                    }
                } else {
                    val motivo = erro?.message
                    runOnUiThread {
                        if (motivo != null) {
                            status("Erro: $motivo")
                            log("→ toque em “Atualizar motor” e tente de novo. Se persistir, use “Copiar log”.")
                        } else {
                            status("Nada foi salvo.")
                        }
                    }
                }
            } finally {
                runOnUiThread { finalizarDownload() }
            }
        }.start()
    }

    /** Terminou um item: pega o proximo da fila, se houver. */
    private fun finalizarDownload() {
        rodando = false
        cancelarSolicitado = false
        processoAtual = null
        btnCancelar.isEnabled = false
        if (fila.isNotEmpty()) {
            val prox = fila.removeAt(0)
            atualizarFilaUI()
            prepararEIniciar(prox)
        } else {
            btnBaixar.text = "Baixar"
        }
    }

    private fun cancelar() {
        if (!rodando) return
        cancelarSolicitado = true
        processoAtual?.let { pid ->
            try { YoutubeDL.getInstance().destroyProcessById(pid) } catch (_: Throwable) {}
        }
        status("Cancelando…")
    }

    private fun executarYtdlp(req: YoutubeDLRequest, modelo: String, playlistInteira: Boolean = false,
                              repetido: Boolean = false) {
        req.addOption("-o", File(pasta, modelo).absolutePath)
        req.addOption("--no-mtime")
        req.addOption(if (playlistInteira) "--yes-playlist" else "--no-playlist")
        if (repetido) req.addOption("--force-overwrites")
        val id = "bt-" + System.nanoTime()
        processoAtual = id
        YoutubeDL.getInstance().execute(req, id) { progresso, _, linha ->
            runOnUiThread {
                if (progresso >= 0f) {
                    pb.progress = progresso.toInt()
                    status("Baixando… ${progresso.toInt()}%")
                } else if (linha.isNotBlank()) {
                    log(linha.trim())
                }
            }
        }
    }

    private fun baixarComYtdlp(url: String, playlistInteira: Boolean = false, repetido: Boolean = false): List<File> {
        val antes = pasta.listFiles()?.map { it.name }?.toSet() ?: emptySet()
        val inicio = System.currentTimeMillis()
        val modelo = if (playlistInteira) "%(playlist_index)03d - %(title).80B" else "%(title).80B"
        if (rbSeparados.isChecked) {
            val altura = alturaAtual()
            val rv = YoutubeDLRequest(url)
            rv.addOption("-f", "bv*$altura/b$altura/b")
            executarYtdlp(rv, "$modelo [video].%(ext)s", playlistInteira, repetido)
            val ra = YoutubeDLRequest(url)
            ra.addOption("--extract-audio")
            ra.addOption("--audio-format", "mp3")
            ra.addOption("--audio-quality", "0")
            executarYtdlp(ra, "$modelo [audio].%(ext)s", playlistInteira, repetido)
        } else {
            val req = YoutubeDLRequest(url)
            opcoesDeFormato(req)
            executarYtdlp(req, "$modelo.%(ext)s", playlistInteira, repetido)
        }
        return pasta.listFiles()?.filter {
            it.isFile && (it.name !in antes || (repetido && it.lastModified() >= inicio - 2000))
        } ?: emptyList()
    }

    // ---------------- plano B: TikTok ----------------

    private fun ehTikTok(u: String): Boolean = u.contains("tiktok.com", true)

    /** O TikTok exige impressão digital de navegador (que o Android não tem): usa o tikwm.com. */
    private fun baixarTikTok(url: String): List<File> {
        val api = "https://www.tikwm.com/api/?hd=1&url=" + URLEncoder.encode(url, "UTF-8")
        val json = JSONObject(abrir(api).bufferedReader().use { it.readText() })
        if (json.optInt("code", -1) != 0) {
            throw RuntimeException(json.optString("msg", "o serviço do TikTok recusou o link"))
        }
        val d = json.getJSONObject("data")
        val titulo = d.optString("title")
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), " ")
            .trim()
            .take(80)
            .ifBlank { d.optString("id", "tiktok") }
        val videoLink = d.optString("hdplay").ifBlank { d.optString("play") }
        val musicLink = d.optString("music")
        val soAudio = rbAudio.isChecked
        val separados = rbSeparados.isChecked
        val arquivos = mutableListOf<File>()
        if (soAudio || separados) {
            if (musicLink.isBlank()) throw RuntimeException("o serviço não devolveu o áudio")
            val destino = File(pasta, titulo + (if (separados) " [audio]" else "") + ".mp3")
            baixarArquivo(musicLink, destino)
            arquivos.add(destino)
        }
        if (!soAudio) {
            if (videoLink.isBlank()) throw RuntimeException("o serviço não devolveu o vídeo")
            val destino = File(pasta, titulo + (if (separados) " [video]" else "") + ".mp4")
            baixarArquivo(videoLink, destino)
            arquivos.add(destino)
        }
        return arquivos
    }

    private fun abrir(link: String): java.io.InputStream {
        val c = URL(link).openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
        c.instanceFollowRedirects = true
        return c.inputStream
    }

    private fun baixarArquivo(link: String, destino: File) {
        val c = URL(link).openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 60000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
        c.instanceFollowRedirects = true
        val total = c.contentLengthLong
        c.inputStream.use { entrada ->
            destino.outputStream().use { saida ->
                val buf = ByteArray(64 * 1024)
                var lidos = 0L
                while (true) {
                    if (!rodando || cancelarSolicitado) throw RuntimeException("cancelado")
                    val n = entrada.read(buf)
                    if (n <= 0) break
                    saida.write(buf, 0, n)
                    lidos += n
                    if (total > 0) {
                        val pct = (lidos * 100 / total).toInt()
                        runOnUiThread {
                            pb.progress = pct
                            status("Baixando… $pct%")
                        }
                    }
                }
            }
        }
    }

    // ---------------- galeria ----------------

    /** Copia o arquivo para a galeria (Movies/Baixatron ou Music/Baixatron) e devolve o Uri público. */
    private fun publicarNaGaleria(f: File): Uri? {
        val ext = f.extension.lowercase()
        val audio = ext in listOf("mp3", "m4a", "wav", "opus", "ogg")
        val colecao = if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val mime = when (ext) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            else -> "video/mp4"
        }
        return try {
            val valores = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val base = if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$base/Baixatron")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = contentResolver.insert(colecao, valores) ?: return null
            contentResolver.openOutputStream(uri)?.use { saida ->
                f.inputStream().use { entrada -> entrada.copyTo(saida) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val fim = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(uri, fim, null, null)
            }
            uri
        } catch (e: Throwable) {
            log("⚠ não consegui publicar na galeria: ${e.message}")
            null
        }
    }

    private fun oferecerAbrir(uri: Uri) {
        val dlg = AlertDialog.Builder(this, R.style.Theme_Baixatron_Dialog)
            .setTitle("Download concluído")
            .setMessage("Salvo em Movies/Baixatron ou Music/Baixatron.")
            .setPositiveButton("Abrir") { _, _ ->
                try {
                    startActivity(
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, contentResolver.getType(uri) ?: "*/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    )
                } catch (e: Throwable) {
                    Toast.makeText(this, "Nenhum app instalado para abrir esse formato", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Compartilhar") { _, _ ->
                try {
                    startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = contentResolver.getType(uri) ?: "*/*"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            },
                            "Compartilhar"
                        )
                    )
                } catch (_: Throwable) {
                }
            }
            .setNegativeButton("Fechar", null)
            .create()

        dlg.setOnShowListener {
            val escuro = android.graphics.Color.parseColor("#1A1A1A")
            intArrayOf(
                android.content.DialogInterface.BUTTON_POSITIVE,
                android.content.DialogInterface.BUTTON_NEUTRAL,
                android.content.DialogInterface.BUTTON_NEGATIVE
            ).forEach { dlg.getButton(it)?.setTextColor(escuro) }
        }
        dlg.show()
    }

    // ---------------- utilidades ----------------

    private fun copiarLog() {
        val conteudo = "Baixatron ${BuildConfig.VERSION_NAME} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "yt-dlp ${versaoYtdlp()}\n---\n" + tvLog.text.toString()
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("log", conteudo))
        Toast.makeText(this, "Log copiado — cole no chat/issue", Toast.LENGTH_SHORT).show()
    }

    private fun status(t: String) {
        tvStatus.text = t
    }

    private fun log(t: String) {
        if (t.isBlank()) return
        tvLog.append(t + "\n")
    }
}
