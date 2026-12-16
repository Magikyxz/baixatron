package com.magikyxz.baixatron

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * Bolha flutuante: depois de copiar um link, toca na bolha -> o app abre, le o clipboard
 * (agora em primeiro plano) e baixa. O Android 10+ nao deixa ler o clipboard em segundo plano.
 */
class BaixatronBubbleService : Service() {

    private var janela: WindowManager? = null
    private var bolha: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        criarCanal()
        startForeground(ID_NOTIF, notificacao())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        mostrarBolha()
    }

    private fun criarCanal() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                "baixatron_bolha",
                "Bolha flutuante",
                NotificationManager.IMPORTANCE_LOW
            )
            ch.description = "Notificação da bolha de download"
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun notificacao(): Notification {
        val abrir = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val colar = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).apply {
                action = MainActivity.ACAO_COLAR
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, "baixatron_bolha")
        else
            @Suppress("DEPRECATION") Notification.Builder(this)

        b.setContentTitle("Baixatron")
            .setContentText("Toque na bolinha para baixar o link copiado")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(abrir)
            .addAction(0, "Baixar link copiado", colar)
            .setOngoing(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            b.setColor(0xFFF28C28.toInt())
        }
        return b.build()
    }

    private fun mostrarBolha() {
        janela = getSystemService(WINDOW_SERVICE) as WindowManager
        val dps = resources.displayMetrics.density
        val tam = (52 * dps).toInt()
        val tv = TextView(this).apply {
            text = "⬇"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(0xFF000000.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFF28C28.toInt())
            }
            setOnClickListener { abrirColar() }
        }
        val tipo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val lp = WindowManager.LayoutParams(
            tam, tam, tipo,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = (8 * dps).toInt()
        }
        try {
            janela?.addView(tv, lp)
            bolha = tv
        } catch (e: Throwable) {
            stopSelf()
        }
    }

    private fun abrirColar() {
        val i = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACAO_COLAR
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(i)
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            bolha?.let { janela?.removeView(it) }
        } catch (_: Throwable) {
        }
        bolha = null
    }

    companion object {
        const val ID_NOTIF = 48217
    }
}
