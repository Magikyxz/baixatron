package com.magikyxz.baixatron

import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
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
    private lateinit var rbAudio: RadioButton
    private lateinit var btnBaixar: Button
    private lateinit var pb: ProgressBar
    private lateinit var tvStatus: TextView
    private lateinit var tvLog: TextView

    private var motorPronto = false
    private var motorAtualizado = false
    private var rodando = false
    private lateinit var pasta: File

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etUrl = findViewById(R.id.etUrl)
        spinner = findViewById(R.id.spinnerQualidade)
        rbVideo = findViewById(R.id.rbVideo)
        rbAudio = findViewById(R.id.rbAudio)
        btnBaixar = findViewById(R.id.btnBaixar)
        pb = findViewById(R.id.pbBaixar)
        tvStatus = findViewById(R.id.tvStatus)
        tvLog = findViewById(R.id.tvLog)
        tvLog.movementMethod = ScrollingMovementMethod()

        ArrayAdapter.createFromResource(this, R.array.qualidades, android.R.layout.simple_spinner_item).also { ad ->
            ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spinner.adapter = ad
        }

        pasta = File(getExternalFilesDir(null), "downloads").apply { mkdirs() }

        findViewById<Button>(R.id.btnColar).setOnClickListener { colar() }
        findViewById<Button>(R.id.btnAtualizar).setOnClickListener { atualizarMotor(manual = true) }
        findViewById<Button>(R.id.btnCopiarLog).setOnClickListener { copiarLog() }
        btnBaixar.setOnClickListener { baixar() }
        btnBaixar.isEnabled = false
        tvStatus.text = "Preparando o motor (só na primeira vez)…"

        iniciarMotor()
        tratarIntent(intent)
    }

    // ---------------- entrada ----------------

    private fun colar() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val texto = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (!texto.isNullOrBlank()) {
            etUrl.setText(texto.trim())
            tvStatus.text = "Link colado. Toque em Baixar."
        } else {
            Toast.makeText(this, "Nada na área de transferência", Toast.LENGTH_SHORT).show()
        }
    }

    private fun tratarIntent(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND && i.type == "text/plain") {
            val texto = i.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!texto.isNullOrBlank()) {
                etUrl.setText(texto)
                tvStatus.text = "Link recebido. Toque em Baixar."
            }
        }
    }

    // ---------------- motor ----------------

    private fun iniciarMotor() {
        Thread {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                try {
                    FFmpeg.getInstance().init(applicationContext)
                } catch (_: Throwable) {
                }
                val versao = versaoYtdlp()
                runOnUiThread {
                    motorPronto = true
                    btnBaixar.isEnabled = true
                    status("Pronto (yt-dlp $versao). Cole um link e toque em Baixar.")
                    log("motor: yt-dlp $versao")
                }
                atualizarMotor(manual = false)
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

    /** Baixa a versão mais nova do yt-dlp (a cópia embutida no APK envelhece em semanas). */
    private fun atualizarMotor(manual: Boolean) {
        if (rodando) {
            if (manual) Toast.makeText(this, "Termine o download atual primeiro", Toast.LENGTH_SHORT).show()
            return
        }
        Thread {
            val antes = versaoYtdlp()
            if (manual) runOnUiThread { status("Atualizando o motor (yt-dlp)…") }
            val ok = tentarAtualizar()
            val depois = versaoYtdlp()
            runOnUiThread {
                when {
                    ok && depois != antes -> {
                        status("Motor atualizado: $antes → $depois")
                        log("motor atualizado: $antes → $depois")
                    }
                    ok && manual -> status("Motor já está na última versão ($depois).")
                    !ok && manual -> status("Não consegui atualizar (sem internet?). Uso a versão embutida.")
                }
            }
        }.start()
    }

    private fun tentarAtualizar(): Boolean = try {
        YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
        motorAtualizado = true
        true
    } catch (e: Throwable) {
        log("⚠ falha ao atualizar o yt-dlp: ${e.message}")
        false
    }

    // ---------------- download ----------------

    private fun opcoesDeFormato(req: YoutubeDLRequest) {
        if (rbAudio.isChecked) {
            req.addOption("--extract-audio")
            req.addOption("--audio-format", "mp3")
            req.addOption("--audio-quality", "0")
            return
        }
        val altura = when (spinner.selectedItem?.toString()) {
            "1080p" -> "[height<=1080]"
            "720p" -> "[height<=720]"
            "480p" -> "[height<=480]"
            else -> ""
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
        if (!motorPronto || rodando) return

        rodando = true
        btnBaixar.isEnabled = false
        pb.visibility = View.VISIBLE
        pb.progress = 0
        tvLog.text = ""
        val antes = pasta.listFiles()?.map { it.name }?.toSet() ?: emptySet()

        Thread {
            var novos: List<File> = emptyList()
            try {
                if (!motorAtualizado) {
                    runOnUiThread { status("Atualizando o motor antes de baixar…") }
                    tentarAtualizar()
                }
                novos = baixarComYtdlp(url)
            } catch (e: Throwable) {
                log("✖ ${e.message}")
                novos = emptyList()
                if (ehTikTok(url)) {
                    runOnUiThread { status("TikTok: tentando o plano B…") }
                    try {
                        novos = listOf(baixarTikTok(url))
                    } catch (e2: Throwable) {
                        log("⚠ plano B do TikTok também falhou: ${e2.message}")
                    }
                }
                if (novos.isEmpty()) {
                    runOnUiThread {
                        status("Erro: ${e.message}")
                        log("→ toque em “Atualizar motor” e tente de novo. Se persistir, use “Copiar log”.")
                    }
                }
            } finally {
                if (novos.isNotEmpty()) {
                    val uris = novos.mapNotNull { publicarNaGaleria(it) }
                    runOnUiThread {
                        status("Concluído ✔  (${novos.size} arquivo)")
                        novos.forEach { log("✔ ${it.name}") }
                        if (uris.isNotEmpty()) oferecerAbrir(uris.last())
                    }
                }
                val restantes = pasta.listFiles()?.filter { it.isFile && it.name !in antes }?.size ?: 0
                runOnUiThread {
                    rodando = false
                    btnBaixar.isEnabled = motorPronto
                    pb.visibility = View.GONE
                    if (novos.isEmpty() && restantes == 0 && tvStatus.text.startsWith("Baixando")) {
                        status("Nada foi salvo.")
                    }
                }
            }
        }.start()
    }

    private fun baixarComYtdlp(url: String): List<File> {
        val antes = pasta.listFiles()?.map { it.name }?.toSet() ?: emptySet()
        val req = YoutubeDLRequest(url)
        opcoesDeFormato(req)
        req.addOption("-o", File(pasta, "%(title).80B.%(ext)s").absolutePath)
        req.addOption("--no-mtime")
        req.addOption("--no-playlist")

        YoutubeDL.getInstance().execute(req, null) { progresso, _, linha ->
            runOnUiThread {
                if (progresso >= 0f) {
                    pb.progress = progresso.toInt()
                    status("Baixando… ${progresso.toInt()}%")
                } else if (linha.isNotBlank()) {
                    log(linha.trim())
                }
            }
        }
        return pasta.listFiles()?.filter { it.isFile && it.name !in antes } ?: emptyList()
    }

    // ---------------- plano B: TikTok ----------------

    private fun ehTikTok(u: String): Boolean = u.contains("tiktok.com", true)

    /** O TikTok exige impressão digital de navegador (que o Android não tem): usa o tikwm.com. */
    private fun baixarTikTok(url: String): File {
        val api = "https://www.tikwm.com/api/?hd=1&url=" + URLEncoder.encode(url, "UTF-8")
        val json = JSONObject(abrir(api).bufferedReader().use { it.readText() })
        if (json.optInt("code", -1) != 0) {
            throw RuntimeException(json.optString("msg", "o serviço do TikTok recusou o link"))
        }
        val d = json.getJSONObject("data")
        val audio = rbAudio.isChecked
        val link = if (audio) {
            d.optString("music")
        } else {
            d.optString("hdplay").ifBlank { d.optString("play") }
        }
        if (link.isBlank()) throw RuntimeException("o serviço não devolveu o arquivo")
        val titulo = d.optString("title")
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), " ")
            .trim()
            .take(80)
            .ifBlank { d.optString("id", "tiktok") }
        val destino = File(pasta, titulo + if (audio) ".mp3" else ".mp4")
        baixarArquivo(link, destino)
        return destino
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
                    if (!rodando) throw RuntimeException("cancelado")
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
