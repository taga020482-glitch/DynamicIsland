package island.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                @Suppress("DEPRECATION")
                val maxMode = windowManager.defaultDisplay?.supportedModes?.maxByOrNull { it.refreshRate }
                if (maxMode != null) {
                    window.attributes = window.attributes.apply { preferredDisplayModeId = maxMode.modeId }
                }
            } catch (e: Exception) {}
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            setBackgroundColor(0xFF0A0A0E.toInt())
        }

        val title = TextView(this).apply {
            text = "DYNAMIC ISLAND // 144Hz"
            textSize = 20f
            setTextColor(0xFF00F0FF.toInt())
            setPadding(0, 0, 0, 32)
        }

        val btnStart = Button(this).apply {
            text = "Включить Динамический остров"
            textSize = 15f
            setOnClickListener { checkAndStart() }
        }

        val btnStop = Button(this).apply {
            text = "Отключить остров"
            textSize = 14f
            setOnClickListener { stopService(Intent(this@MainActivity, IslandService::class.java)) }
        }

        val rowPos = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val btnUp = Button(this).apply {
            text = "Выше ▲"
            setOnClickListener { IslandService.instance?.moveY(-3) }
        }
        val btnDown = Button(this).apply {
            text = "Ниже ▼"
            setOnClickListener { IslandService.instance?.moveY(3) }
        }
        rowPos.addView(btnUp)
        rowPos.addView(btnDown)

        val btnTheme = Button(this).apply {
            text = "Сменить неоновую рамку"
            textSize = 13f
            setOnClickListener { IslandService.instance?.nextTheme() }
        }

        layout.addView(title)
        layout.addView(btnStart)
        layout.addView(btnStop)
        layout.addView(rowPos)
        layout.addView(btnTheme)
        setContentView(layout)
    }

    private fun checkAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разреши показ поверх других окон!", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val i = Intent(this, IslandService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
        moveTaskToBack(true)
    }
}
class IslandService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var web: WebView
    private lateinit var params: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())
    private var torchOn = false
    private var lastChargingState = false

    companion object {
        var instance: IslandService? = null
    }

    fun moveY(dy: Int) {
        if (::wm.isInitialized && ::web.isInitialized) {
            params.y = (params.y + dy).coerceIn(0, 140)
            wm.updateViewLayout(web, params)
        }
    }

    fun nextTheme() {
        if (::web.isInitialized) web.evaluateJavascript("window.nextTheme && window.nextTheme()", null)
    }

    inner class IslandBridge {
        @JavascriptInterface
        fun toggleTorch() {
            handler.post {
                try {
                    val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    val camId = cm.cameraIdList.firstOrNull() ?: return@post
                    torchOn = !torchOn
                    cm.setTorchMode(camId, torchOn)
                    web.evaluateJavascript("window.setTorchState && window.setTorchState($torchOn)", null)
                } catch (e: Exception) {}
            }
        }

        @JavascriptInterface
        fun mediaKey(code: Int) {
            handler.post {
                try {
                    val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                } catch (e: Exception) {}
            }
        }

        @JavascriptInterface
        fun setExpanded(expanded: Boolean) {
            handler.post {
                if (!::wm.isInitialized || !::web.isInitialized) return@post
                val dm = resources.displayMetrics
                params.width = if (expanded) (dm.widthPixels * 0.92).toInt() else (dm.widthPixels * 0.56).toInt()
                params.height = if (expanded) 230 else 96
                wm.updateViewLayout(web, params)
            }
        }
    }

    private val statusTask = object : Runnable {
        override fun run() {
            if (!::web.isInitialized) return
            try {
                val batIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100
                val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                val currentUa = abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
                val voltMv = batIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4000) ?: 4000
                val watts = ((currentUa / 1_000_000.0) * (voltMv / 1000.0)).coerceIn(1.0, 120.0)

                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val isMusic = am.isMusicActive

                if (isCharging && !lastChargingState) {
                    web.evaluateJavascript("window.triggerCharge && window.triggerCharge($level, ${String.format(java.util.Locale.US, "%.1f", watts)})", null)
                }
                lastChargingState = isCharging

                web.evaluateJavascript("window.updateState && window.updateState($level, $isCharging, $isMusic)", null)
            } catch (e: Exception) {}
            handler.postDelayed(this, 600)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP_ISLAND") {
            stopSelf()
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val chId = "island_ch"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(chId, "Dynamic Island", NotificationManager.IMPORTANCE_LOW)
            )
        }

        val stopIntent = Intent(this, IslandService::class.java).apply { action = "STOP_ISLAND" }
        val stopPending = PendingIntent.getService(this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE)

        startForeground(
            5,
            NotificationCompat.Builder(this, chId)
                .setContentTitle("Dynamic Island активен")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "ВЫКЛ", stopPending)
                .build()
        )

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val dm = resources.displayMetrics
        params = WindowManager.LayoutParams(
            (dm.widthPixels * 0.56).toInt(),
            96,
            flag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 14
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    @Suppress("DEPRECATION")
                    val maxMode = wm.defaultDisplay?.supportedModes?.maxByOrNull { it.refreshRate }
                    if (maxMode != null) preferredDisplayModeId = maxMode.modeId
                } catch (e: Exception) {}
            }
        }

        web = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.javaScriptEnabled = true
            addJavascriptInterface(IslandBridge(), "AndroidIsland")
            webViewClient = WebViewClient()
            loadUrl("file:///android_asset/index.html")
        }

        wm.addView(web, params)
        handler.post(statusTask)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        handler.removeCallbacks(statusTask)
        if (::web.isInitialized) { wm.removeView(web); web.destroy() }
    }
}
