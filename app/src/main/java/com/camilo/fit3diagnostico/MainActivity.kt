package com.camilo.fit3diagnostico

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.UUID
import java.util.Calendar
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var statusText: TextView
    private lateinit var diagnosticText: TextView
    private lateinit var connectButton: Button
    private lateinit var hourButton: Button
    private lateinit var autoButton: Button
    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var writer: BluetoothGattCharacteristic? = null
    private var connected = false
    private var busy = false
    private var notificationsReady = false
    private var autoEnabled = false
    private var toggle = 0x40
    private var lastButtonAt = 0L
    private var lastAutoKey = ""
    private var autoCheckCount = 0L
    private var lastAutoCheck = "Todavía no se ha realizado ninguna comprobación."
    private var lastAutoEvent = "Sin eventos automáticos registrados."
    private val notificationLog = mutableListOf<String>()
    private val notifyUuid = UUID.fromString("797ae4e9-2e58-4fe8-b48d-b5c79599fb9b")
    private val writeUuid = UUID.fromString("63e30bad-4206-4596-839f-e47cbf7a4b5d")
    private val cccdUuid = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val buttonPacket = byteArrayOf(0x00,0x07,0xC2.toByte(),0x41,0x00,0x40,0x09,0x09,0x01,0x01,0x02,0xCC.toByte(),0x00)
    private val hello = hex("6815040100ff035341505f42443346303332363941414545424435394230413936344138324338343334460101f4000003d4534d2d4133373642000000000000000073616d73756e6700000000000000000073616d73756e67000000000000000000ffffffffffff02")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        autoEnabled = getSharedPreferences("fit3_preferences", MODE_PRIVATE).getBoolean("auto_enabled", false)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(32, 40, 32, 32)
        }
        val heading = TextView(this).apply {
            text = "Galaxy Fit3: hora por vibraciones"
            textSize = 23f
            contentDescription = text
        }
        val explanation = TextView(this).apply {
            text = "Desconecta temporalmente la pulsera de Samsung Wearable antes de conectar. La conexión directa de esta aplicación es exclusiva. Al conectar se iniciará un servicio persistente con una notificación para mantener la detección del botón en segundo plano, incluso con la pantalla apagada. Una pulsación del botón físico anuncia la hora; también puedes probarla desde aquí."
            textSize = 18f
            setPadding(0, 20, 0, 20)
        }
        connectButton = Button(this).apply {
            text = "Conectar con Galaxy Fit3"
            setOnClickListener { checkPermissionAndConnect() }
        }
        hourButton = Button(this).apply {
            text = "Probar anuncio de hora"
            isEnabled = false
            setOnClickListener { startHourAnnouncement() }
        }
        autoButton = Button(this).apply {
            text = "Activar anuncios cada 15 minutos"
            isEnabled = false
            setOnClickListener { toggleAutomaticAnnouncements() }
        }
        val disconnectButton = Button(this).apply {
            text = "Desconectar"
            setOnClickListener { disconnect("Conexión cerrada por solicitud.") }
        }
        statusText = TextView(this).apply {
            textSize = 18f
            text = "Estado: desconectado. Desconecta Samsung Wearable y pulsa Conectar."
            setPadding(0, 24, 0, 0)
            contentDescription = text
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        layout.addView(heading)
        layout.addView(explanation)
        layout.addView(connectButton, fullWidth())
        layout.addView(hourButton, fullWidth())
        layout.addView(autoButton, fullWidth())
        layout.addView(disconnectButton, fullWidth())
        layout.addView(statusText)
        diagnosticText = TextView(this).apply {
            textSize = 16f
            setPadding(0, 24, 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            text = "Diagnóstico de anuncios automáticos. Aún sin comprobaciones."
        }
        layout.addView(diagnosticText)
        setContentView(layout)
        refreshDiagnostic()
        handler.post(autoCheckRunnable)
    }

    private fun fullWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun checkPermissionAndConnect() {
        if (!hasPermission()) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 41)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
            return
        }
        connect()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            checkPermissionAndConnect()
        } else if (requestCode == 41) {
            announce("Permiso Bluetooth denegado.")
        } else if (requestCode == 42) {
            // Android permite iniciar el servicio conectado aunque se deniegue el permiso
            // de notificaciones; en ese caso el aviso puede quedar visible solo en el gestor del sistema.
            connect()
        }
    }

    @Suppress("MissingPermission")
    private fun connect() {
        if (connected || gatt != null) {
            announce("Ya existe una conexión o se está conectando.")
            return
        }
        try {
            val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
            if (adapter == null || !adapter.isEnabled) {
                announce("Bluetooth está apagado. Actívalo y vuelve a intentarlo.")
                return
            }
            val device = adapter.bondedDevices.firstOrNull {
                (try { it.name } catch (_: Exception) { null })?.contains("Galaxy Fit3", true) == true
            }
            if (device == null) {
                announce("No encuentro una Galaxy Fit3 emparejada. Comprueba el emparejamiento Bluetooth.")
                return
            }
            setStatus("Conectando directamente con Galaxy Fit3. Samsung Wearable debe permanecer desconectado.")
            connectButton.isEnabled = false
            startBackgroundService()
            gatt = device.connectGatt(this, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) {
                connectButton.isEnabled = true
                stopBackgroundService()
                announce("Android no pudo iniciar la conexión GATT.")
            }
        } catch (e: Exception) {
            connectButton.isEnabled = true
            stopBackgroundService()
            announce("Error al conectar: ${e.javaClass.simpleName}.")
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                runOnUiThread { setStatus("Conectado. Buscando el servicio SAP…") }
                try { g.discoverServices() } catch (_: Exception) { disconnect("No se pudieron descubrir los servicios.") }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                runOnUiThread {
                    connected = false
                    notificationsReady = false
                    writer = null
                    gatt = null
                    stopBackgroundService()
                    updateButtons()
                    setStatus("La conexión Bluetooth se cerró. Vuelve a conectar.")
                }
                try { g.close() } catch (_: Exception) {}
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                disconnect("No se pudieron descubrir los servicios GATT. Código $status.")
                return
            }
            val service = g.getService(UUID.fromString("00001a1a-0000-1000-8000-00805f9b34fb"))
            val notifyChar = service?.getCharacteristic(notifyUuid)
            val writeChar = service?.getCharacteristic(writeUuid)
            if (notifyChar == null || writeChar == null) {
                disconnect("No se encontraron las características SAP necesarias.")
                return
            }
            writer = writeChar
            val descriptor = notifyChar.getDescriptor(cccdUuid)
            if (descriptor == null || !g.setCharacteristicNotification(notifyChar, true)) {
                disconnect("No se pudo preparar la recepción de notificaciones SAP.")
                return
            }
            val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) {
                val result = g.writeDescriptor(descriptor, value)
                if (result != BluetoothStatusCodes.SUCCESS) disconnect("Android rechazó la suscripción SAP: $result.")
            } else {
                @Suppress("DEPRECATION")
                run {
                    descriptor.value = value
                    if (!g.writeDescriptor(descriptor)) disconnect("No se pudo activar la suscripción SAP.")
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid != cccdUuid) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                disconnect("Falló la suscripción a las notificaciones SAP: $status.")
                return
            }
            notificationsReady = true
            sendHelloAndInitialize(g)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            handleNotification(characteristic.uuid, characteristic.value ?: byteArrayOf())
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            handleNotification(characteristic.uuid, value)
        }
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private fun sendHelloAndInitialize(g: BluetoothGatt) {
        val ch = writer ?: return
        val accepted = writeNoResponse(g, ch, hello)
        if (!accepted) {
            disconnect("Android rechazó HELLO_MOVIL.")
            return
        }
        // Igual que el programa Python: esperar 300 ms y enviar parada inicial.
        handler.postDelayed({
            if (gatt !== g || !notificationsReady) return@postDelayed
            sendStop {
                handler.postDelayed({
                    if (gatt !== g) return@postDelayed
                    connected = true
                    updateButtons()
                    announce("Galaxy Fit3 conectada. Pulsa el botón físico para escuchar la hora.")
                }, 500)
            }
        }, 300)
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private fun writeNoResponse(g: BluetoothGatt, ch: BluetoothGattCharacteristic, data: ByteArray): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(ch, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
            } else {
                ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                ch.value = data
                g.writeCharacteristic(ch)
            }
        } catch (_: Exception) { false }
    }

    private fun handleNotification(uuid: UUID, data: ByteArray) {
        if (uuid != notifyUuid) return
        val packet = data.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
        synchronized(notificationLog) {
            notificationLog.add("${clockTime()} (${data.size} bytes): $packet")
            while (notificationLog.size > 5) notificationLog.removeAt(0)
        }
        refreshDiagnostic()
        if (!data.contentEquals(buttonPacket)) return
        if (!connected || busy) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastButtonAt < 250) return
        lastButtonAt = now
        runOnUiThread {
            statusText.text = "Botón físico detectado. Anunciando la hora."
            statusText.announceForAccessibility("Botón físico detectado. Anunciando la hora.")
        }
        startHourAnnouncement()
    }

    private fun nextToggle(): Int {
        val value = toggle
        toggle = if (toggle == 0x40) 0x50 else 0x40
        return value
    }

    private fun crc16Arc(data: ByteArray): Int {
        var crc = 0
        for (byte in data) {
            crc = crc xor (byte.toInt() and 0xFF)
            repeat(8) { crc = if ((crc and 1) != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
        }
        return crc and 0xFFFF
    }

    private fun makeCommand(start: Boolean): ByteArray {
        val body = byteArrayOf(0x01, nextToggle().toByte(), 0x1F, 0x1F, if (start) 0x0D else 0x0F)
        val crc = crc16Arc(body)
        return byteArrayOf(
            0x00, 0x05, 0x03, 0xC0.toByte(),
            *body,
            ((crc ushr 8) and 0xFF).toByte(), (crc and 0xFF).toByte()
        )
    }

    private fun sendStart(): Boolean {
        val g = gatt ?: return false
        val ch = writer ?: return false
        return writeNoResponse(g, ch, makeCommand(true))
    }

    private fun sendStop(onComplete: (() -> Unit)? = null) {
        val g = gatt
        val ch = writer
        if (g == null || ch == null) {
            onComplete?.invoke()
            return
        }
        val ok = writeNoResponse(g, ch, makeCommand(false))
        if (!ok) runOnUiThread { setStatus("Aviso: Android no aceptó el comando de parada.") }
        onComplete?.invoke()
    }

    private data class Pulse(val duration: Long, val pause: Long)

    private fun decimalPattern(value: Int): List<Pulse> {
        if (value == 0) return listOf(Pulse(60, 120))
        val pulses = mutableListOf<Pulse>()
        repeat(value / 10) { pulses.add(Pulse(500, 750)) }
        repeat(value % 10) { pulses.add(Pulse(100, 750)) }
        return pulses
    }

    private fun startHourAnnouncement() {
        if (!connected || !notificationsReady) {
            announce("Primero conecta la Galaxy Fit3.")
            return
        }
        if (busy) {
            announce("Ya hay un anuncio de hora en curso.")
            return
        }
        val calendar = Calendar.getInstance()
        val hour24 = calendar.get(Calendar.HOUR_OF_DAY)
        val hour12 = if (hour24 % 12 == 0) 12 else hour24 % 12
        val minute = calendar.get(Calendar.MINUTE)
        busy = true
        updateButtons()
        announce("Anunciando la hora. Hora.")
        runPattern(decimalPattern(hour12)) {
            handler.postDelayed({
                announce("Minutos.")
                runPattern(decimalPattern(minute)) {
                    handler.postDelayed({
                        busy = false
                        updateButtons()
                        lastAutoEvent = "El patrón de vibración terminó correctamente a las ${clockTime()}."
                        refreshDiagnostic()
                        setStatus("Hora anunciada. Puedes pulsar de nuevo el botón físico.")
                    }, 500)
                }
            }, 1250)
        }
    }

    private fun runPattern(pattern: List<Pulse>, done: () -> Unit) {
        if (pattern.isEmpty()) {
            done()
            return
        }
        fun pulseAt(index: Int) {
            if (index >= pattern.size) {
                done()
                return
            }
            if (gatt == null || !connected) {
                busy = false
                updateButtons()
                announce("Se perdió la conexión. Se canceló el patrón.")
                return
            }
            val pulse = pattern[index]
            if (!sendStart()) {
                lastAutoEvent = "Falló el envío del comando de inicio de vibración a las ${clockTime()}."
                refreshDiagnostic()
                sendStop()
                busy = false
                updateButtons()
                announce("No se pudo enviar el inicio de la vibración. Patrón cancelado.")
                return
            }
            handler.postDelayed({
                sendStop()
                handler.postDelayed({ pulseAt(index + 1) }, pulse.pause)
            }, pulse.duration)
        }
        pulseAt(0)
    }

    private fun toggleAutomaticAnnouncements() {
        if (!connected) return
        autoEnabled = !autoEnabled
        getSharedPreferences("fit3_preferences", MODE_PRIVATE).edit().putBoolean("auto_enabled", autoEnabled).apply()
        if (autoEnabled) {
            lastAutoKey = currentQuarterKey()
            lastAutoEvent = "Activación confirmada a las ${clockTime()}. Se espera el próximo cuarto de hora."
            announce("Anuncios automáticos cada quince minutos activados.")
        } else {
            lastAutoEvent = "Anuncios automáticos desactivados a las ${clockTime()}."
            announce("Anuncios automáticos desactivados.")
        }
        updateButtons()
    }

    private fun currentQuarterKey(): String {
        val c = Calendar.getInstance()
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}-${c.get(Calendar.HOUR_OF_DAY)}-${c.get(Calendar.MINUTE)}"
    }

    private fun clockTime(): String =
        java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(java.util.Date())

    private fun refreshDiagnostic() {
        if (!::diagnosticText.isInitialized) return
        val state = when {
            !autoEnabled -> "desactivado"
            !connected -> "activado, pero sin conexión GATT"
            busy -> "activado; hay una vibración en curso"
            else -> "activado y esperando el próximo cuarto de hora"
        }
        val message = "Diagnóstico de anuncios automáticos. Estado: $state. " +
            "Comprobaciones realizadas: $autoCheckCount. " +
            "Última comprobación: $lastAutoCheck. " +
            "Último evento: $lastAutoEvent. " +
            "Notificaciones SAP recibidas: ${synchronized(notificationLog) { notificationLog.size }}. " +
            "Últimos paquetes recibidos: ${synchronized(notificationLog) { notificationLog.joinToString("; ") }}"
        runOnUiThread { diagnosticText.text = message }
    }

    private val autoCheckRunnable = object : Runnable {
        override fun run() {
            autoCheckCount++
            val c = Calendar.getInstance()
            val minute = c.get(Calendar.MINUTE)
            lastAutoCheck = "a las ${clockTime()}; minuto actual: $minute."
            if (!autoEnabled) {
                // El temporizador sigue comprobando, pero la función está apagada.
            } else if (!connected || !notificationsReady) {
                lastAutoEvent = "No se intentó vibrar: la conexión GATT o las notificaciones SAP no están listas."
            } else if (busy) {
                lastAutoEvent = "Se omitió la comprobación porque ya había una vibración en curso."
            } else if (minute in listOf(0, 15, 30, 45)) {
                val key = currentQuarterKey()
                if (key != lastAutoKey) {
                    lastAutoKey = key
                    lastAutoEvent = "Cuarto de hora detectado a las ${clockTime()}; se inicia el anuncio."
                    refreshDiagnostic()
                    startHourAnnouncement()
                }
            }
            refreshDiagnostic()
            handler.postDelayed(this, 5000)
        }
    }

    private fun updateButtons() {
        runOnUiThread {
            connectButton.isEnabled = !connected && gatt == null
            hourButton.isEnabled = connected && !busy
            autoButton.isEnabled = connected
            autoButton.text = if (autoEnabled) "Desactivar anuncios cada 15 minutos" else "Activar anuncios cada 15 minutos"
        }
    }

    override fun onResume() {
        super.onResume()
        refreshDiagnostic()
    }

    private fun setStatus(message: String) {
        statusText.text = "Estado: $message"
        statusText.contentDescription = statusText.text
    }

    private fun announce(message: String) {
        runOnUiThread {
            setStatus(message)
            statusText.announceForAccessibility(message)
        }
    }

    @Suppress("MissingPermission")
    private fun disconnect(message: String) {
        autoEnabled = false
        getSharedPreferences("fit3_preferences", MODE_PRIVATE).edit().putBoolean("auto_enabled", false).apply()
        connected = false
        notificationsReady = false
        busy = false
        val current = gatt
        gatt = null
        writer = null
        if (current != null) {
            try {
                val ch = current.getService(UUID.fromString("00001a1a-0000-1000-8000-00805f9b34fb"))?.getCharacteristic(notifyUuid)
                if (ch != null) current.setCharacteristicNotification(ch, false)
                current.disconnect()
                current.close()
            } catch (_: Exception) {}
        }
        updateButtons()
        stopBackgroundService()
        announce(message)
    }

    private fun startBackgroundService() {
        val intent = android.content.Intent(this, BackgroundKeepAliveService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
    }

    private fun stopBackgroundService() {
        try { stopService(android.content.Intent(this, BackgroundKeepAliveService::class.java)) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        // No cancelar la comprobación automática: el servicio en primer plano mantiene vivo el proceso
        // y este Runnable debe seguir comprobando los cuartos de hora aunque la Activity no esté visible.
        // No cerrar GATT al ocultarse o destruirse la Activity: el servicio en primer plano mantiene el proceso.
        // La desconexión explícita del usuario sí cierra GATT y detiene el servicio.
        super.onDestroy()
    }

    private fun hex(value: String): ByteArray {
        val clean = value.replace(" ", "")
        return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
