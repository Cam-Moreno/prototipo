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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.UUID

class MainActivity : Activity() {
    private lateinit var resultText: TextView
    private lateinit var testButton: Button
    private val requestCode = 41
    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var testInProgress = false
    private var finished = false
    private var notificationEnabled = false
    private var notificationCount = 0
    private var startupNotificationCount = 0
    private var buttonNotificationCount = 0
    private var buttonTestPhase = false
    private var pendingSapWriter: BluetoothGattCharacteristic? = null
    private val logLines = mutableListOf<String>()

    private val sapNotifyUuid = UUID.fromString("797ae4e9-2e58-4fe8-b48d-b5c79599fb9b")
    private val sapWriteUuid = UUID.fromString("63e30bad-4206-4596-839f-e47cbf7a4b5d")
    private val cccdUuid = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(32, 40, 32, 32)
        }
        val heading = TextView(this).apply {
            text = "Diagnóstico Galaxy Fit3"
            textSize = 24f
        }
        val explanation = TextView(this).apply {
            text = "PRUEBA DE CONEXIÓN EXCLUSIVA. Antes de pulsar el botón, desconecta temporalmente la Galaxy Fit3 desde Samsung Wearable y cierra Samsung Wearable. La aplicación no puede cerrar la conexión GATT que pertenece a otra aplicación. Después pulsa Iniciar conexión exclusiva. Se conectará directamente al dispositivo emparejado, sin reutilizar la lista de conexiones GATT activas. Enviará HELLO_MOVIL y escuchará el botón físico durante 30 segundos. No enviará órdenes para iniciar vibraciones."
            textSize = 18f
            setPadding(0, 24, 0, 24)
        }
        val checkButton = Button(this).apply {
            text = "Comprobar conexiones"
            setOnClickListener { checkPermissionAndRead() }
        }
        testButton = Button(this).apply {
            text = "Iniciar conexión exclusiva"
            setOnClickListener { checkPermissionAndTest() }
        }
        resultText = TextView(this).apply {
            textSize = 18f
            text = "Primero desconecta temporalmente la Fit3 de Samsung Wearable. Después inicia la conexión exclusiva."
            setPadding(0, 24, 0, 0)
            contentDescription = text
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        layout.addView(heading)
        layout.addView(explanation)
        layout.addView(checkButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layout.addView(testButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layout.addView(resultText)
        setContentView(layout)
    }

    private fun hasBluetoothPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun checkPermissionAndRead() {
        if (!hasBluetoothPermission()) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), requestCode)
            return
        }
        readConnections()
    }

    private fun checkPermissionAndTest() {
        if (testInProgress) {
            showResult("La exploración ya está en curso. Espera a que termine.")
            return
        }
        if (!hasBluetoothPermission()) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), requestCode + 1)
            return
        }
        exploreGatt()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (requestCode == this.requestCode) readConnections()
            if (requestCode == this.requestCode + 1) exploreGatt()
        } else if (requestCode == this.requestCode || requestCode == this.requestCode + 1) {
            showResult("Permiso Bluetooth no concedido. No se realizó la consulta ni la exploración.")
        }
    }

    @Suppress("MissingPermission")
    private fun readConnections() {
        try {
            val manager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
            val adapter = manager.adapter
            if (adapter == null || !adapter.isEnabled) {
                showResult("Bluetooth está apagado. Enciéndelo y vuelve a comprobar.")
                return
            }
            val devices = manager.getConnectedDevices(BluetoothProfile.GATT)
            if (devices.isEmpty()) {
                showResult("Android no muestra dispositivos conectados al perfil GATT en este momento.")
                return
            }
            val lines = devices.mapIndexed { index, device ->
                val name = try { device.name ?: "Nombre no disponible" } catch (_: SecurityException) { "Nombre no disponible" }
                "${index + 1}. $name"
            }
            showResult("Dispositivos conectados que Android informa en GATT:\n" + lines.joinToString("\n"))
        } catch (_: SecurityException) {
            showResult("Android no concedió acceso a la información Bluetooth.")
        } catch (e: Exception) {
            showResult("No se pudo consultar Bluetooth: ${e.javaClass.simpleName}.")
        }
    }

    @Suppress("MissingPermission")
    private fun exploreGatt() {
        val manager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = manager.adapter
        if (adapter == null || !adapter.isEnabled) {
            showResult("Bluetooth está apagado. No se inició la exploración.")
            return
        }
        // No reutilizar getConnectedDevices(GATT): esa lista representa conexiones
        // existentes de otras aplicaciones (por ejemplo Samsung Wearable).
        // Tomar el dispositivo emparejado y abrir nuestra propia conexión directa.
        val device = try {
            adapter.bondedDevices.firstOrNull {
                (try { it.name } catch (_: SecurityException) { null })?.contains("Galaxy Fit3", ignoreCase = true) == true
            }
        } catch (_: Exception) {
            null
        }
        if (device == null) {
            showResult("No encuentro una Galaxy Fit3 emparejada con este teléfono. Comprueba el emparejamiento Bluetooth y vuelve a intentarlo.")
            return
        }

        testInProgress = true
        finished = false
        notificationEnabled = false
        notificationCount = 0
        startupNotificationCount = 0
        buttonNotificationCount = 0
        buttonTestPhase = false
        pendingSapWriter = null
        logLines.clear()
        testButton.isEnabled = false
        showResult("Abriendo conexión GATT directa con el dispositivo emparejado. La aplicación no reutiliza la conexión de Samsung Wearable. Si Samsung Wearable sigue conectado, desconéctalo y vuelve a intentarlo.")
        try {
            gatt = device.connectGatt(this, false, object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                    if (finished) return
                    if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                        appendLog("Conexión GATT directa desde el dispositivo emparejado: establecida.")
                        val started = try { g.discoverServices() } catch (_: SecurityException) { false }
                        if (!started) closeWithResult("La conexión se abrió, pero Android no pudo iniciar el descubrimiento de servicios.")
                        else showLog("Conexión establecida. Descubriendo servicios GATT…")
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        val detail = if (logLines.isEmpty()) "La conexión se cerró antes de obtener resultados." else "La conexión se cerró."
                        finishGatt(g, detail + "\nComprueba si Samsung Wearable continúa conectado y sincronizando.")
                    }
                }

                override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                    if (finished) return
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        closeWithResult("Android no pudo descubrir los servicios. Código: $status.")
                        return
                    }

                    var notifyCharacteristic: BluetoothGattCharacteristic? = null
                    var writeCharacteristic: BluetoothGattCharacteristic? = null
                    val services = g.services
                    appendLog("Servicios encontrados: ${services.size}.")
                    for (service in services) {
                        appendLog("Servicio: ${service.uuid}")
                        for (characteristic in service.characteristics) {
                            val properties = characteristic.properties
                            val labels = mutableListOf<String>()
                            if (properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) labels.add("lectura")
                            if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) labels.add("escritura")
                            if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) labels.add("escritura sin respuesta")
                            if (properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) labels.add("notificaciones")
                            if (properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) labels.add("indicaciones")
                            appendLog("  Característica: ${characteristic.uuid}. Propiedades: ${if (labels.isEmpty()) "sin propiedades reconocidas" else labels.joinToString(", ")}.")
                            if (characteristic.uuid == sapNotifyUuid) notifyCharacteristic = characteristic
                            if (characteristic.uuid == sapWriteUuid) writeCharacteristic = characteristic
                        }
                    }
                    appendLog("Característica SAP de escritura conocida: ${if (writeCharacteristic != null) "encontrada" else "no encontrada"}.")
                    val target = notifyCharacteristic
                    val writer = writeCharacteristic
                    if (target == null || writer == null) {
                        closeWithResult("Exploración terminada. No se encontraron las dos características SAP necesarias. No se envió ningún comando.")
                    } else {
                        appendLog("Características SAP de notificación y escritura: encontradas.")
                        subscribeToNotifications(g, target, writer)
                    }
                }

                override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                    if (finished || descriptor.uuid != cccdUuid) return
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        notificationEnabled = true
                        appendLog("Suscripción a notificaciones SAP: activada correctamente.")
                        val writer = pendingSapWriter
                        if (writer == null) closeWithResult("No se conservó la característica SAP de escritura.") else sendHelloMovil(g, writer)
                    } else {
                        closeWithResult("Se encontró SAP, pero Android no pudo activar las notificaciones. Código: $status.")
                    }
                }

                override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                    if (finished) return
                    val bytes = characteristic.value
                    recordNotification(characteristic.uuid, bytes)
                }

                override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                    if (finished) return
                    recordNotification(characteristic.uuid, value)
                }
            }, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) {
                finishTest()
                showResult("Android no pudo iniciar la conexión GATT.")
                return
            }
            handler.postDelayed(timeoutRunnable, 75000)
        } catch (e: SecurityException) {
            finishTest()
            showResult("Android denegó el permiso para iniciar la conexión Bluetooth.")
        } catch (e: Exception) {
            finishTest()
            showResult("Falló la exploración GATT: ${e.javaClass.simpleName}.")
        }
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private fun sendHelloMovil(connection: BluetoothGatt, writer: BluetoothGattCharacteristic) {
        // Saludo SAP idéntico al que inicia la sesión en el script Python.
        // Se transmite como bytes sin encapsular en mensaje() y sin respuesta.
        val helloHex = "68 15 04 01 00 FF 03 53 41 50 5F 42 44 33 46 30 33 32 36 39 41 41 45 45 42 44 35 39 42 30 41 39 36 34 41 38 32 43 38 34 33 34 46 01 01 F4 00 00 03 D4 53 4D 2D 41 33 37 36 42 00 00 00 00 00 00 00 00 73 61 6D 73 75 6E 67 00 00 00 00 00 00 00 00 73 61 6D 73 75 6E 67 00 00 00 00 00 00 00 00 FF FF FF FF FF FF 02"
        val hello = helloHex.split(" ").map { it.toInt(16).toByte() }.toByteArray()
        writer.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val accepted = if (Build.VERSION.SDK_INT >= 33) {
            connection.writeCharacteristic(writer, hello, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
        } else {
            writer.value = hello
            connection.writeCharacteristic(writer)
        }
        if (!accepted) {
            closeWithResult("Las notificaciones se activaron, pero Android rechazó el envío de HELLO_MOVIL. No se inició la escucha.")
            return
        }
        appendLog("Saludo SAP HELLO_MOVIL enviado (" + hello.size + " bytes, escritura sin respuesta).")
        showResult("Saludo SAP enviado. Esperando 300 milisegundos para enviar la orden de parada SAP, igual que el script Python. No se iniciarán vibraciones.")
        handler.postDelayed({
            if (finished) return@postDelayed
            // El script Python envía parar(cliente) 300 ms después del saludo.
            // Primer contador de una sesión nueva: 0x40.
            // mensaje(bytes([01, 40, 1F, 1F, 0F])) =
            // 00 05 03 C0 01 40 1F 1F 0F F2 51 (CRC-16/ARC, big-endian).
            val stopCommand = byteArrayOf(
                0x00, 0x05, 0x03, 0xC0.toByte(), 0x01, 0x40,
                0x1F, 0x1F, 0x0F, 0xF2.toByte(), 0x51
            )
            val stopAccepted = if (Build.VERSION.SDK_INT >= 33) {
                connection.writeCharacteristic(
                    writer,
                    stopCommand,
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                ) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    writer.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    writer.value = stopCommand
                    connection.writeCharacteristic(writer)
                }
            }
            if (!stopAccepted) {
                closeWithResult("Android aceptó HELLO_MOVIL, pero rechazó la orden SAP de parada que el script Python envía después. No se enviaron órdenes para iniciar vibraciones.")
                return@postDelayed
            }
            appendLog("Orden SAP de parada enviada 300 ms después de HELLO_MOVIL: " +
                stopCommand.joinToString(" ") { "%02X".format(it) })
            appendLog("Inicio de fase de observación inicial: 3 segundos. Todavía no pulses el botón.")
            showResult("Secuencia SAP enviada. Espera: estoy separando las respuestas iniciales del dispositivo. En unos segundos te avisaré cuándo pulsar el botón físico.")
            handler.postDelayed({
                if (finished) return@postDelayed
                buttonTestPhase = true
                appendLog("INICIO DE FASE DE PRUEBA DEL BOTÓN FÍSICO.")
                showResult("Ahora pulsa UNA SOLA VEZ el botón físico de la Galaxy Fit3. Tienes 30 segundos. TalkBack anunciará las notificaciones recibidas. No se iniciarán vibraciones.")
                handler.postDelayed({
                    if (!finished) {
                        val summary = "Prueba terminada. Notificaciones totales: $notificationCount. " +
                            "Durante el inicio SAP: $startupNotificationCount. " +
                            "Durante la fase del botón: $buttonNotificationCount."
                        closeWithResult(summary + "\nNo se enviaron patrones ni órdenes para iniciar vibraciones.")
                    }
                }, 30000)
            }, 3000)
        }, 300)
    }

    @Suppress("MissingPermission")
    private fun subscribeToNotifications(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic, writer: BluetoothGattCharacteristic) {
        pendingSapWriter = writer
        val props = characteristic.properties
        val enableValue = when {
            props and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            props and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            else -> {
                closeWithResult("La característica SAP existe, pero no anuncia soporte para notificaciones ni indicaciones.")
                return
            }
        }
        val descriptor = characteristic.getDescriptor(cccdUuid)
        if (descriptor == null) {
            closeWithResult("La característica SAP existe, pero no contiene el descriptor estándar para activar notificaciones.")
            return
        }
        val localEnabled = connection.setCharacteristicNotification(characteristic, true)
        if (!localEnabled) {
            closeWithResult("Android no pudo activar localmente la recepción de notificaciones.")
            return
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val writeStatus = connection.writeDescriptor(descriptor, enableValue)
            if (writeStatus != BluetoothStatusCodes.SUCCESS) {
                closeWithResult("Android rechazó la configuración de notificaciones. Código: $writeStatus.")
            } else {
                appendLog("Solicitud de suscripción enviada al dispositivo.")
            }
        } else {
            @Suppress("DEPRECATION")
            run {
                descriptor.value = enableValue
                if (!connection.writeDescriptor(descriptor)) {
                    closeWithResult("Android no pudo enviar la configuración de notificaciones.")
                } else {
                    appendLog("Solicitud de suscripción enviada al dispositivo.")
                }
            }
        }
    }

    private val timeoutRunnable = Runnable {
        if (!finished) closeWithResult("Se agotó el tiempo de espera. La exploración se cerrará sin enviar comandos.")
    }

    private fun recordNotification(uuid: UUID, value: ByteArray?) {
        notificationCount++
        val phase = if (buttonTestPhase) {
            buttonNotificationCount++
            "FASE BOTÓN"
        } else {
            startupNotificationCount++
            "INICIO SAP"
        }
        val time = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
            .format(java.util.Date())
        val hex = value?.joinToString(" ") { "%02X".format(it) } ?: "sin datos"
        appendLog("[$time] [$phase] Notificación SAP en $uuid: $hex")
        showLog("Notificación SAP recibida a las $time. Fase: $phase. Total: $notificationCount.")
    }

    private fun appendLog(line: String) {
        logLines.add(line)
    }

    private fun showLog(intro: String) {
        showResult(intro + "\n\n" + logLines.joinToString("\n"))
    }

    private fun closeWithResult(message: String) {
        val current = gatt
        if (current != null) finishGatt(current, message) else {
            finishTest()
            showResult(message)
        }
    }

    @Suppress("MissingPermission")
    private fun finishGatt(current: BluetoothGatt, message: String) {
        if (finished) return
        finished = true
        handler.removeCallbacks(timeoutRunnable)
        try {
            val notifyChar = current.services.flatMap { it.characteristics }.firstOrNull { it.uuid == sapNotifyUuid }
            if (notifyChar != null) current.setCharacteristicNotification(notifyChar, false)
        } catch (_: Exception) {}
        try { current.disconnect() } catch (_: Exception) {}
        try { current.close() } catch (_: Exception) {}
        if (gatt === current) gatt = null
        finishTest()
        showLog(message)
    }

    private fun finishTest() {
        handler.removeCallbacks(timeoutRunnable)
        testInProgress = false
        testButton.isEnabled = true
    }

    private fun showResult(message: String) {
        runOnUiThread {
            resultText.text = message
            resultText.contentDescription = message
            resultText.announceForAccessibility(message)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeoutRunnable)
        gatt?.let {
            try { it.disconnect() } catch (_: Exception) {}
            try { it.close() } catch (_: Exception) {}
        }
        gatt = null
        super.onDestroy()
    }
}
