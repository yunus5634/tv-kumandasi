```kotlin
package com.tvgamepad

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import java.util.concurrent.Executors
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

class MainActivity : Activity(), SensorEventListener {

    private lateinit var hidController: GamepadHidController
    private lateinit var gamepadView: GamepadView
    private var sensorManager: SensorManager? = null
    private var gravitySensor: Sensor? = null
    private var gyroEnabled = false

    companion object {
        private const val REQ_BT_PERMISSIONS = 1001

        // Android Generic.kl Standart HID Oyun Kumandası Tuş Bit Maskeleri
        const val BTN_A = 1 shl 0        // Key 304 (BUTTON_A / Seç)
        const val BTN_B = 1 shl 1        // Key 305 (BUTTON_B / Geri)
        const val BTN_X = 1 shl 3        // Key 307 (BUTTON_X)
        const val BTN_Y = 1 shl 4        // Key 308 (BUTTON_Y)
        const val BTN_L1 = 1 shl 6       // Key 310 (BUTTON_L1)
        const val BTN_R1 = 1 shl 7       // Key 311 (BUTTON_R1)
        const val BTN_L2 = 1 shl 8       // Key 312 (BUTTON_L2)
        const val BTN_R2 = 1 shl 9       // Key 313 (BUTTON_R2)
        const val BTN_SELECT = 1 shl 10  // Key 314 (BUTTON_SELECT)
        const val BTN_START = 1 shl 11   // Key 315 (BUTTON_START)
        const val BTN_HOME = 1 shl 12    // Key 316 (BUTTON_MODE / Home)
        const val BTN_L3 = 1 shl 13      // Key 317 (BUTTON_THUMBL)
        const val BTN_R3 = 1 shl 14      // Key 318 (BUTTON_THUMBR)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        hidController = GamepadHidController(this) { statusText, isConnected ->
            runOnUiThread {
                gamepadView.updateConnectionStatus(statusText, isConnected)
            }
        }

        gamepadView = GamepadView(
            context = this,
            onStateChanged = { buttons, lx, ly, rx, ry, dpad ->
                hidController.sendGamepadState(buttons, lx, ly, rx, ry, dpad)
            },
            onConnectionBarTapped = {
                showConnectionDialog()
            },
            onGyroToggled = {
                toggleGyroMode()
            }
        )

        setContentView(gamepadView)
        checkAndStartBluetooth()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }

    private fun checkAndStartBluetooth() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val needed = mutableListOf<String>()
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            }
            if (needed.isNotEmpty()) {
                requestPermissions(needed.toTypedArray(), REQ_BT_PERMISSIONS)
                return
            }
        }
        hidController.start()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BT_PERMISSIONS) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                hidController.start()
            } else {
                gamepadView.updateConnectionStatus("Bluetooth İzni Gerekli (Dokun)", false)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun showConnectionDialog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            checkAndStartBluetooth()
            return
        }

        val bondedDevices = hidController.getBondedDevices()
        val items = mutableListOf<String>()
        items.add("🔍 Yeni TV ile Eşleştir (Telefonu Görünür Yap)")
        bondedDevices.forEach { dev ->
            items.add("📺 Bağlan: ${dev.name ?: dev.address}")
        }

        AlertDialog.Builder(this)
            .setTitle("Android TV Bağlantısı")
            .setItems(items.toTypedArray()) { _, which ->
                if (which == 0) {
                    val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                        putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
                    }
                    startActivity(intent)
                    AlertDialog.Builder(this)
                        .setTitle("Eşleştirme Modu Açıldı")
                        .setMessage(
                            "Şimdi Android TV'nizde:\n\n" +
                                "1. Ayarlar > Kumandalar ve Aksesuarlar > Aksesuar Ekle menüsüne girin.\n" +
                                "2. Listede telefonunuzun adını seçip eşleştirin.\n\n" +
                                "Not: Daha önce normal Bluetooth ile eşleştirdiyseniz önce eski eşleşmeyi silin."
                        )
                        .setPositiveButton("Tamam", null)
                        .show()
                } else {
                    val selectedDevice = bondedDevices[which - 1]
                    hidController.connectToDevice(selectedDevice)
                }
            }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun toggleGyroMode() {
        gyroEnabled = !gyroEnabled
        gamepadView.setGyroVisualState(gyroEnabled)
        if (gyroEnabled) {
            gravitySensor?.let {
                sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        } else {
            sensorManager?.unregisterListener(this)
            gamepadView.updateGyroSteering(0)
        }
    }

    @Suppress("DEPRECATION")
    override fun onSensorChanged(event: SensorEvent?) {
        if (!gyroEnabled || event == null) return
        val rotation = windowManager.defaultDisplay.rotation
        val rawTilt = when (rotation) {
            Surface.ROTATION_270 -> -event.values[1]
            else -> event.values[1]
        }
        val normalized = ((rawTilt / 5.5f) * 127f).roundToInt().coerceIn(-127, 127)
        val steered = if (kotlin.math.abs(normalized) < 8) 0 else normalized
        gamepadView.updateGyroSteering(steered)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        sensorManager?.unregisterListener(this)
        hidController.stop()
        super.onDestroy()
    }
}

@SuppressLint("MissingPermission")
class GamepadHidController(
    private val context: Context,
    private val onStatusUpdate: (String, Boolean) -> Unit
) {
    private var hidDevice: BluetoothHidDevice? = null
    private var hostDevice: BluetoothDevice? = null
    private val bluetoothAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val currentReport = ByteArray(7).apply { this[6] = 8 }

    companion object {
        const val REPORT_ID = 1

        val GAMEPAD_DESCRIPTOR = byteArrayOf(
            0x05.toByte(), 0x01.toByte(), // Usage Page (Generic Desktop)
            0x09.toByte(), 0x05.toByte(), // Usage (Game Pad)
            0xA1.toByte(), 0x01.toByte(), // Collection (Application)
            0x85.toByte(), REPORT_ID.toByte(), // Report ID (1)

            // 16 Adet Tuş (2 Byte)
            0x05.toByte(), 0x09.toByte(),
            0x19.toByte(), 0x01.toByte(),
            0x29.toByte(), 0x10.toByte(),
            0x15.toByte(), 0x00.toByte(),
            0x25.toByte(), 0x01.toByte(),
            0x75.toByte(), 0x01.toByte(),
            0x95.toByte(), 0x10.toByte(),
            0x81.toByte(), 0x02.toByte(),

            // 4 Analog Eksen: X, Y, Z, Rz (4 Byte)
            0x05.toByte(), 0x01.toByte(),
            0x09.toByte(), 0x30.toByte(),
            0x09.toByte(), 0x31.toByte(),
            0x09.toByte(), 0x32.toByte(),
            0x09.toByte(), 0x35.toByte(),
            0x15.toByte(), 0x81.toByte(),
            0x25.toByte(), 0x7F.toByte(),
            0x75.toByte(), 0x08.toByte(),
            0x95.toByte(), 0x04.toByte(),
            0x81.toByte(), 0x02.toByte(),

            // D-Pad Hat Switch (4 bit + 4 bit dolgu = 1 Byte)
            0x09.toByte(), 0x39.toByte(),
            0x15.toByte(), 0x00.toByte(),
            0x25.toByte(), 0x07.toByte(),
            0x35.toByte(), 0x00.toByte(),
            0x46.toByte(), 0x3B.toByte(), 0x01.toByte(),
            0x65.toByte(), 0x14.toByte(),
            0x75.toByte(), 0x04.toByte(),
            0x95.toByte(), 0x01.toByte(),
            0x81.toByte(), 0x42.toByte(),
            0x75.toByte(), 0x04.toByte(),
            0x95.toByte(), 0x01.toByte(),
            0x81.toByte(), 0x01.toByte(),

            0xC0.toByte()
        )
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (registered) {
                onStatusUpdate("Hazır - TV Bağlantısı İçin Dokun", false)
                if (pluggedDevice != null) {
                    hidDevice?.connect(pluggedDevice)
                }
            } else {
                onStatusUpdate("HID Servisi Durdu", false)
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    hostDevice = device
                    val devName = device?.name ?: "Android TV"
                    onStatusUpdate("Bağlandı: $devName", true)
                }
                BluetoothProfile.STATE_CONNECTING -> {
                    onStatusUpdate("TV'ye Bağlanıyor...", false)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (hostDevice == device) hostDevice = null
                    onStatusUpdate("Bağlı Değil - Bağlanmak İçin Dokun", false)
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            if (device != null) {
                hidDevice?.replyReport(device, type, REPORT_ID.toByte(), currentReport)
            }
        }
    }

    fun start() {
        if (bluetoothAdapter == null) {
            onStatusUpdate("Bluetooth Desteklenmiyor", false)
            return
        }
        bluetoothAdapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                if (profile == BluetoothProfile.HID_DEVICE && proxy is BluetoothHidDevice) {
                    hidDevice = proxy
                    val sdp = BluetoothHidDeviceAppSdpSettings(
                        "TV Pro Gamepad",
                        "Android TV Oyun Kumandasi",
                        "TVGamepad",
                        BluetoothHidDevice.SUBCLASS1_NONE,
                        GAMEPAD_DESCRIPTOR
                    )
                    hidDevice?.registerApp(sdp, null, null, Executors.newCachedThreadPool(), hidCallback)
                }
            }

            override fun onServiceDisconnected(profile: Int) {
                if (profile == BluetoothProfile.HID_DEVICE) {
                    hidDevice = null
                    onStatusUpdate("Bluetooth Servisi Kesildi", false)
                }
            }
        }, BluetoothProfile.HID_DEVICE)
    }

    fun getBondedDevices(): List<BluetoothDevice> {
        return bluetoothAdapter?.bondedDevices?.toList() ?: emptyList()
    }

    fun connectToDevice(device: BluetoothDevice) {
        onStatusUpdate("${device.name ?: "TV"} Bağlanıyor...", false)
        hidDevice?.connect(device)
    }

    fun sendGamepadState(buttonsMask: Int, lx: Int, ly: Int, rx: Int, ry: Int, dpad: Int) {
        currentReport[0] = (buttonsMask and 0xFF).toByte()
        currentReport[1] = ((buttonsMask shr 8) and 0xFF).toByte()
        currentReport[2] = lx.coerceIn(-127, 127).toByte()
        currentReport[3] = ly.coerceIn(-127, 127).toByte()
        currentReport[4] = rx.coerceIn(-127, 127).toByte()
        currentReport[5] = ry.coerceIn(-127, 127).toByte()
        currentReport[6] = (dpad and 0x0F).toByte()

        val target = hostDevice ?: return
        hidDevice?.sendReport(target, REPORT_ID, currentReport)
    }

    fun stop() {
        try {
            hidDevice?.unregisterApp()
            bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hidDevice)
        } catch (_: Exception) {
        }
    }
}

class GamepadView(
    context: Context,
    private val onStateChanged: (Int, Int, Int, Int, Int, Int) -> Unit,
    private val onConnectionBarTapped: () -> Unit,
    private val onGyroToggled: () -> Unit
) : View(context) {

    @Suppress("DEPRECATION")
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    private var statusText = "Başlatılıyor..."
    private var isConnected = false
    private var isGyroOn = false
    private var gyroLx = 0

    private var buttonsMask = 0
    private var lx = 0
    private var ly = 0
    private var rx = 0
    private var ry = 0
    private var dpad = 8

    private var leftStickPointerId = -1
    private var rightStickPointerId = -1
    private var lastStickSendTime = 0L

    private data class RectBtn(val label: String, val bit: Int, val rect: RectF)
    private data class CircleBtn(val label: String, val bit: Int, var cx: Float, var cy: Float, var r: Float, val color: Int)

    private val rectButtons = mutableListOf<RectBtn>()
    private val circleButtons = mutableListOf<CircleBtn>()
    private val statusBarRect = RectF()
    private val gyroBtnRect = RectF()

    private var dpadCx = 0f
    private var dpadCy = 0f
    private var dpadR = 0f

    private var lStickCx = 0f
    private var lStickCy = 0f
    private var stickR = 0f

    private var rStickCx = 0f
    private var rStickCy = 0f

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B1120") }
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B") }
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8") }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#334155")
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    fun updateConnectionStatus(text: String, connected: Boolean) {
        statusText = text
        isConnected = connected
        invalidate()
    }

    fun setGyroVisualState(enabled: Boolean) {
        isGyroOn = enabled
        vibrateTick()
        invalidate()
    }

    fun updateGyroSteering(steeredLx: Int) {
        if (gyroLx != steeredLx) {
            gyroLx = steeredLx
            if (leftStickPointerId == -1) {
                dispatchState(forceSend = steeredLx == 0)
                invalidate()
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val wf = w.toFloat()
        val hf = h.toFloat()

        rectButtons.clear()
        circleButtons.clear()

        // Üst Omuz Tuşları (L2, L1, R1, R2)
        rectButtons.add(RectBtn("L2", MainActivity.BTN_L2, RectF(0.02f * wf, 0.03f * hf, 0.14f * wf, 0.17f * hf)))
        rectButtons.add(RectBtn("L1", MainActivity.BTN_L1, RectF(0.15f * wf, 0.03f * hf, 0.28f * wf, 0.17f * hf)))
        rectButtons.add(RectBtn("R1", MainActivity.BTN_R1, RectF(0.72f * wf, 0.03f * hf, 0.85f * wf, 0.17f * hf)))
        rectButtons.add(RectBtn("R2", MainActivity.BTN_R2, RectF(0.86f * wf, 0.03f * hf, 0.98f * wf, 0.17f * hf)))

        // Durum Çubuğu ve Jiroskop Direksiyon Düğmesi
        statusBarRect.set(0.31f * wf, 0.03f * hf, 0.69f * wf, 0.14f * hf)
        gyroBtnRect.set(0.38f * wf, 0.17f * hf, 0.62f * wf, 0.27f * hf)

        // Orta Kontrol Tuşları (SELECT, HOME, START, L3, R3)
        rectButtons.add(RectBtn("SELECT", MainActivity.BTN_SELECT, RectF(0.37f * wf, 0.34f * hf, 0.45f * wf, 0.44f * hf)))
        rectButtons.add(RectBtn("HOME", MainActivity.BTN_HOME, RectF(0.46f * wf, 0.34f * hf, 0.54f * wf, 0.44f * hf)))
        rectButtons.add(RectBtn("START", MainActivity.BTN_START, RectF(0.55f * wf, 0.34f * hf, 0.63f * wf, 0.44f * hf)))
        rectButtons.add(RectBtn("L3", MainActivity.BTN_L3, RectF(0.41f * wf, 0.49f * hf, 0.49f * wf, 0.59f * hf)))
        rectButtons.add(RectBtn("R3", MainActivity.BTN_R3, RectF(0.51f * wf, 0.49f * hf, 0.59f * wf, 0.59f * hf)))

        // Sol D-Pad ve Sağ A/B/X/Y Elmas Dizilimi
        dpadCx = 0.15f * wf
        dpadCy = 0.44f * hf
        dpadR = 0.175f * hf

        val abxyCx = 0.85f * wf
        val abxyCy = 0.44f * hf
        val spread = 0.14f * hf
        val btnR = 0.078f * hf

        circleButtons.add(CircleBtn("Y", MainActivity.BTN_Y, abxyCx, abxyCy - spread, btnR, Color.parseColor("#EAB308")))
        circleButtons.add(CircleBtn("A", MainActivity.BTN_A, abxyCx, abxyCy + spread, btnR, Color.parseColor("#22C55E")))
        circleButtons.add(CircleBtn("X", MainActivity.BTN_X, abxyCx - spread, abxyCy, btnR, Color.parseColor("#3B82F6")))
        circleButtons.add(CircleBtn("B", MainActivity.BTN_B, abxyCx + spread, abxyCy, btnR, Color.parseColor("#EF4444")))

        // Sol ve Sağ Analog Çubuklar
        stickR = 0.185f * hf
        lStickCx = 0.32f * wf
        lStickCy = 0.75f * hf
        rStickCx = 0.68f * wf
        rStickCy = 0.75f * hf
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Üst Bağlantı Durum Çubuğu
        panelPaint.color = if (isConnected) Color.parseColor("#14532D") else Color.parseColor("#3B1D2A")
        canvas.drawRoundRect(statusBarRect, 24f, 24f, panelPaint)
        borderPaint.color = if (isConnected) Color.parseColor("#22C55E") else Color.parseColor("#F43F5E")
        canvas.drawRoundRect(statusBarRect, 24f, 24f, borderPaint)

        textPaint.textSize = height * 0.032f
        textPaint.color = Color.WHITE
        val statusDot = if (isConnected) "🟢 " else "🔴 "
        canvas.drawText(
            statusDot + statusText,
            statusBarRect.centerX(),
            statusBarRect.centerY() + textPaint.textSize * 0.35f,
            textPaint
        )

        // Jiroskop Direksiyon Butonu
        panelPaint.color = if (isGyroOn) Color.parseColor("#0369A1") else Color.parseColor("#1E293B")
        borderPaint.color = if (isGyroOn) Color.parseColor("#38BDF8") else Color.parseColor("#334155")
        canvas.drawRoundRect(gyroBtnRect, 20f, 20f, panelPaint)
        canvas.drawRoundRect(gyroBtnRect, 20f, 20f, borderPaint)
        textPaint.textSize = height * 0.028f
        val gyroLabel = if (isGyroOn) "Direksiyon: AÇIK" else "Direksiyon: KAPALI"
        canvas.drawText(gyroLabel, gyroBtnRect.centerX(), gyroBtnRect.centerY() + textPaint.textSize * 0.35f, textPaint)

        // Dikdörtgen Tuşlar (Omuz ve Orta Tuşlar)
        panelPaint.color = Color.parseColor("#1E293B")
        borderPaint.color = Color.parseColor("#475569")
        for (btn in rectButtons) {
            val isDown = (buttonsMask and btn.bit) != 0
            canvas.drawRoundRect(btn.rect, 20f, 20f, if (isDown) pressedPaint else panelPaint)
            canvas.drawRoundRect(btn.rect, 20f, 20f, borderPaint)
            textPaint.textSize = height * 0.030f
            textPaint.color = if (isDown) Color.BLACK else Color.WHITE
            canvas.drawText(btn.label, btn.rect.centerX(), btn.rect.centerY() + textPaint.textSize * 0.35f, textPaint)
        }

        // D-Pad Çizimi
        drawDpad(canvas)

        // A, B, X, Y Tuşları
        for (cBtn in circleButtons) {
            val isDown = (buttonsMask and cBtn.bit) != 0
            panelPaint.color = if (isDown) cBtn.color else Color.parseColor("#1E293B")
            borderPaint.color = cBtn.color
            borderPaint.strokeWidth = 6f
            canvas.drawCircle(cBtn.cx, cBtn.cy, cBtn.r, panelPaint)
            canvas.drawCircle(cBtn.cx, cBtn.cy, cBtn.r, borderPaint)

            textPaint.textSize = cBtn.r * 0.85f
            textPaint.color = if (isDown) Color.BLACK else cBtn.color
            canvas.drawText(cBtn.label, cBtn.cx, cBtn.cy + textPaint.textSize * 0.35f, textPaint)
        }
        borderPaint.strokeWidth = 4f

        // Sol ve Sağ Analog Çubuklar
        val activeLx = if (leftStickPointerId != -1) lx else gyroLx
        drawAnalogStick(canvas, lStickCx, lStickCy, activeLx, ly, leftStickPointerId != -1 || isGyroOn)
        drawAnalogStick(canvas, rStickCx, rStickCy, rx, ry, rightStickPointerId != -1)
    }

    private fun drawDpad(canvas: Canvas) {
        panelPaint.color = Color.parseColor("#1E293B")
        borderPaint.color = Color.parseColor("#475569")
        canvas.drawCircle(dpadCx, dpadCy, dpadR, panelPaint)
        canvas.drawCircle(dpadCx, dpadCy, dpadR, borderPaint)

        val armW = dpadR * 0.34f
        val armL = dpadR * 0.86f

        val upPressed = dpad in listOf(0, 1, 7)
        val rightPressed = dpad in listOf(1, 2, 3)
        val downPressed = dpad in listOf(3, 4, 5)
        val leftPressed = dpad in listOf(5, 6, 7)

        val upRect = RectF(dpadCx - armW / 2, dpadCy - armL, dpadCx + armW / 2, dpadCy - armW / 2)
        val downRect = RectF(dpadCx - armW / 2, dpadCy + armW / 2, dpadCx + armW / 2, dpadCy + armL)
        val leftRect = RectF(dpadCx - armL, dpadCy - armW / 2, dpadCx - armW / 2, dpadCy + armW / 2)
        val rightRect = RectF(dpadCx + armW / 2, dpadCy - armW / 2, dpadCx + armL, dpadCy + armW / 2)

        panelPaint.color = Color.parseColor("#334155")
        canvas.drawRoundRect(upRect, 12f, 12f, if (upPressed) pressedPaint else panelPaint)
        canvas.drawRoundRect(downRect, 12f, 12f, if (downPressed) pressedPaint else panelPaint)
        canvas.drawRoundRect(leftRect, 12f, 12f, if (leftPressed) pressedPaint else panelPaint)
        canvas.drawRoundRect(rightRect, 12f, 12f, if (rightPressed) pressedPaint else panelPaint)
    }

    private fun drawAnalogStick(canvas: Canvas, cx: Float, cy: Float, ax: Int, ay: Int, active: Boolean) {
        panelPaint.color = Color.parseColor("#151F32")
        borderPaint.color = if (active) Color.parseColor("#38BDF8") else Color.parseColor("#334155")
        canvas.drawCircle(cx, cy, stickR, panelPaint)
        canvas.drawCircle(cx, cy, stickR, borderPaint)

        val maxOffset = stickR * 0.58f
        val knobX = cx + (ax / 127f) * maxOffset
        val knobY = cy + (ay / 127f) * maxOffset
        val knobR = stickR * 0.42f

        panelPaint.color = if (active) Color.parseColor("#38BDF8") else Color.parseColor("#475569")
        canvas.drawCircle(knobX, knobY, knobR, panelPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val actionIndex = event.actionIndex

        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val tx = event.getX(actionIndex)
            val ty = event.getY(actionIndex)
            val pid = event.getPointerId(actionIndex)

            if (statusBarRect.contains(tx, ty)) {
                vibrateTick()
                onConnectionBarTapped()
                return true
            }
            if (gyroBtnRect.contains(tx, ty)) {
                onGyroToggled()
                return true
            }
            if (leftStickPointerId == -1 && hypot(tx - lStickCx, ty - lStickCy) <= stickR * 1.1f) {
                leftStickPointerId = pid
                vibrateTick()
            } else if (rightStickPointerId == -1 && hypot(tx - rStickCx, ty - rStickCy) <= stickR * 1.1f) {
                rightStickPointerId = pid
                vibrateTick()
            }
        }

        var stickJustReleased = false

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            leftStickPointerId = -1
            rightStickPointerId = -1
            lx = 0
            ly = 0
            rx = 0
            ry = 0
            buttonsMask = 0
            dpad = 8
            dispatchState(forceSend = true)
            invalidate()
            return true
        }

        if (action == MotionEvent.ACTION_POINTER_UP) {
            val liftedId = event.getPointerId(actionIndex)
            if (liftedId == leftStickPointerId) {
                leftStickPointerId = -1
                lx = 0
                ly = 0
                stickJustReleased = true
            }
            if (liftedId == rightStickPointerId) {
                rightStickPointerId = -1
                rx = 0
                ry = 0
                stickJustReleased = true
            }
        }

        var newMask = 0
        var newDpad = 8

        for (i in 0 until event.pointerCount) {
            if (action == MotionEvent.ACTION_POINTER_UP && i == actionIndex) continue

            val pid = event.getPointerId(i)
            val px = event.getX(i)
            val py = event.getY(i)

            if (pid == leftStickPointerId) {
                val pair = computeStickValues(px - lStickCx, py - lStickCy, stickR * 0.75f)
                lx = pair.first
                ly = pair.second
                continue
            }

            if (pid == rightStickPointerId) {
                val pair = computeStickValues(px - rStickCx, py - rStickCy, stickR * 0.75f)
                rx = pair.first
                ry = pair.second
                continue
            }

            // D-Pad Kontrolü
            val dDist = hypot(px - dpadCx, py - dpadCy)
            if (dDist in (dpadR * 0.18f)..(dpadR * 1.15f)) {
                val deg = Math.toDegrees(atan2((py - dpadCy).toDouble(), (px - dpadCx).toDouble()))
                val shifted = (deg + 90.0 + 360.0) % 360.0
                newDpad = ((shifted + 22.5) / 45.0).toInt() % 8
            }

            // Dikdörtgen Tuşlar
            for (rBtn in rectButtons) {
                if (rBtn.rect.contains(px, py)) {
                    newMask = newMask or rBtn.bit
                }
            }

            // Yuvarlak A/B/X/Y Tuşlar
            for (cBtn in circleButtons) {
                if (hypot(px - cBtn.cx, py - cBtn.cy) <= cBtn.r * 1.25f) {
                    newMask = newMask or cBtn.bit
                }
            }
        }

        val newlyPressed = (newMask and buttonsMask.inv()) != 0 || (newDpad != 8 && dpad == 8)
        if (newlyPressed) vibrateTick()

        val digitalChanged = (newMask != buttonsMask) || (newDpad != dpad)
        buttonsMask = newMask
        dpad = newDpad

        dispatchState(forceSend = digitalChanged || stickJustReleased)
        invalidate()
        return true
    }

    private fun computeStickValues(dx: Float, dy: Float, maxDist: Float): Pair<Int, Int> {
        val dist = hypot(dx, dy)
        if (dist < maxDist * 0.08f) return Pair(0, 0)
        val clamped = dist.coerceAtMost(maxDist)
        val scale = (clamped / maxDist) * 127f
        val vx = ((dx / dist) * scale).roundToInt().coerceIn(-127, 127)
        val vy = ((dy / dist) * scale).roundToInt().coerceIn(-127, 127)
        return Pair(vx, vy)
    }

    private fun dispatchState(forceSend: Boolean) {
        val now = System.currentTimeMillis()
        if (!forceSend && now - lastStickSendTime < 12L) return
        lastStickSendTime = now
        val finalLx = if (leftStickPointerId != -1) lx else if (isGyroOn) gyroLx else 0
        onStateChanged(buttonsMask, finalLx, ly, rx, ry, dpad)
    }

    private fun vibrateTick() {
        try {
            vibrator?.vibrate(VibrationEffect.createOneShot(16, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {
        }
    }
}
```
