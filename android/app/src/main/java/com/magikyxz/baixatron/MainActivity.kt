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
import java.io.File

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
        tvStatus.text = "Preparando o motor (sÃ³ na primeira vez)â€¦"

        iniciarMotor()
        tratarIntent(intent)
    }

    private fun colar() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val texto = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (!texto.isNullOrBlank()) {
            etUrl.setText(texto.trim())
            tvStatus.text = "Link colado. Toque em Baixar."
        } else {
            Toast.makeText(this, "Nada na Ã¡rea de transferÃªncia", Toast.LENGTH_SHORT).show()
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

    private fun iniciarMotor() {
        Thread {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                try {
                    FFmpeg.getInstance().init(applicationContext)
                } catch (_: Throwable) {
                    // sem ffmpeg: ainda dÃ¡ para baixar arquivo Ãºnico
                }
                val versao = versaoYtdlp()
                runOnUiThread {
                    motorPronto = true
                    btnBaixar.isEnabled = true
                    status("Pronto (yt-dlp $versao). Cole um link e toque em Baixar.")
                    log("motor: yt-dlp $versao")
                }
                // o yt-dlp que vem no APK envelhece; atualiza sozinho em segundo plano
                atualizarMotor(manual = false)
            } catch (e: Throwable) {
                runOnUiThread {
                    status("Falha ao iniciar o motor: ${e.message}")
                    log("âœ– ${e.message}")
                }
            }
        }.start()
    }

    private fun versaoYtdlp(): String = try {
        YoutubeDL.getInstance().versionName(applicationContext) ?: "embutido"
    } catch (e: Throwable) {
        "embutido"
    }

    /** Baixa a versÃ£o mais nova do yt-dlp (o app vem com uma cÃ³pia embutida, que envelhece). */
    private fun atualizarMotor(manual: Boolean) {
        if (rodando) {
            if (manual) Toast.makeText(this, "Termine o download atual primeiro", Toast.LENGTH_SHORT).show()
            return
        }
        Thread {
            try {
                if (manual) runOnUiThread { status("Atualizando o motor (yt-dlp)â€¦") }
                val antes = versaoYtdlp()
                YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
                val depois = versaoYtdlp()
                runOnUiThread {
                    if (depois != antes) {
                        status("Motor atualizado: yt-dlp $antes â†’ $depois")
                        log("motor atualizado: $antes â†’ $depois")
                    } else if (manual) {
                        status("Motor jÃ¡ estÃ¡ na Ãºltima versÃ£o (yt-dlp $depois).")
                    }
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    log("âš  nÃ£o consegui atualizar o yt-dlp: ${e.message}")
                    if (manual) status("Falha ao atualizar (sem internet?). Continuo com a versÃ£o embutida.")
                }
            }
        }.start()
    }

    private fun copiarLog() {
        val conteudo = "Baixatron ${BuildConfig.VERSION_NAME} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "yt-dlp ${versaoYtdlp()}\n---\n" + tvLog.text.toString()
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("log", conteudo))
        Toast.makeText(this, "Log copiado â€” cole no chat/issue", Toast.LENGTH_SHORT).show()
    }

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
            try {
                val req = YoutubeDLRequest(url)
                opcoesDeFormato(req)
                req.addOption("-o", File(pasta, "%(title).80B.%(ext)s").absolutePath)
                req.addOption("--no-mtime")
                req.addOption("--no-playlist")

                YoutubeDL.getInstance().execute(req, null) { progresso, _, linha ->
                    runOnUiThread {
                        if (progresso >= 0f) {
                            pb.progress = progresso.toInt()
                            status("Baixandoâ€¦ ${progresso.toInt()}%")
                        } else if (linha.isNotBlank()) {
                            log(linha.trim())
                        }
                    }
                }

                val novos = pasta.listFiles()?.filter { it.isFile && it.name !in antes } ?: emptyList()
                val uris = novos.mapNotNull { publicarNaGaleria(it) }
                runOnUiThread {
                    if (novos.isEmpty()) {
                        status("Nada foi salvo.")
                    } else {
                        status("ConcluÃ­do âœ”  (${novos.size} arquivo)")
                        novos.forEach { log("âœ” ${it.name}") }
                    }
                    if (uris.isNotEmpty()) oferecerAbrir(uris.last())
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    status("Erro: ${e.message}")
                    log("âœ– ${e.message}")
                    log("â†’ tente â€œAtualizar motorâ€ e baixar de novo. Se persistir, use â€œCopiar logâ€.")
                }
            } finally {
                runOnUiThread {
                    rodando = false
                    btnBaixar.isEnabled = motorPronto
                    pb.visibility = View.GONE
                }
            }
        }.start()
    }

    /** Copia o arquivo para a galeria (Movies/Baixatron ou Music/Baixatron) e devolve o Uri pÃºblico. */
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
            log("âš  nÃ£o consegui publicar na galeria: ${e.message}")
            null
        }
    }

    private fun oferecerAbrir(uri: Uri) {
        val dlg = AlertDialog.Builder(this, R.style.Theme_Baixatron_Dialog)
            .setTitle("Download concluÃ­do")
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

        // o tema escuro do app deixa o texto branco; no diÃ¡logo claro isso some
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

    private fun status(t: String) {
        tvStatus.text = t
    }

    private fun log(t: String) {
        if (t.isBlank()) return
        tvLog.append(t + "\n")
    }
}
