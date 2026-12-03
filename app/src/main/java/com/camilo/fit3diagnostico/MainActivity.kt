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
            text = "Esta prueba abre una conexión GATT independiente, descubre los servicios y características, y busca la característica SAP de notificaciones. Si está disponible, intentará activar sus notificaciones. No enviará órdenes SAP ni comandos de vibración. La prueba podría afectar temporalmente la conexión de Samsung Wearable."
            textSize = 18f
            setPadding(0, 24, 0, 24)
        }
        val checkButton = Button(this).apply {
            text = "Comprobar conexiones"
            setOnClickListener { checkPermissionAndRead() }
        }
        testButton = Button(this).apply {
            text = "Explorar servicios GATT"
            setOnClickListener { checkPermissionAndTest() }
        }
        resultText = TextView(this).apply {
            textSize = 18f
            text = "Pulsa Explorar servicios GATT para iniciar la prueba."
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
        val device = try {
            manager.getConnectedDevices(BluetoothProfile.GATT).firstOrNull {
                (try { it.name } catch (_: SecurityException) { null })?.contains("Galaxy Fit3", ignoreCase = true) == true
            }
        } catch (_: Exception) {
            null
        }
        if (device == null) {
            showResult("No encuentro Galaxy Fit3 en la lista GATT actual. No se inició la exploración.")
            return
        }

        testInProgress = true
        finished = false
        notificationEnabled = false
        notificationCount = 0
        logLines.clear()
        testButton.isEnabled = false
        showResult("Abriendo conexión GATT independiente. Después se consultarán los servicios. No se enviarán comandos de vibración.")
        try {
            gatt = device.connectGatt(this, false, object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                    if (finished) return
                    if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                        appendLog("Conexión GATT independiente: establecida.")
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
                    var writeFound = false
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
                            if (characteristic.uuid == sapWriteUuid) writeFound = true
                        }
                    }
                    appendLog("Característica SAP de escritura conocida: ${if (writeFound) "encontrada" else "no encontrada"}.")
                    val target = notifyCharacteristic
                    if (target == null) {
                        closeWithResult("Exploración terminada. No apareció la característica SAP de notificaciones que conocemos. No se envió ningún comando.")
                    } else {
                        appendLog("Característica SAP de notificaciones: encontrada.")
                        subscribeToNotifications(g, target)
                    }
                }

                override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                    if (finished || descriptor.uuid != cccdUuid) return
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        notificationEnabled = true
                        appendLog("Suscripción a notificaciones SAP: activada correctamente.")
                        showResult("Suscripción activada. Escuchando durante 30 segundos. Pulsa una sola vez el botón físico de la Galaxy Fit3 ahora. No se enviarán comandos ni vibraciones desde el teléfono.")
                        handler.postDelayed({
                            if (!finished) {
                                val summary = if (notificationCount == 0) {
                                    "Ventana de escucha terminada. No se recibieron notificaciones SAP durante estos 30 segundos."
                                } else {
                                    "Ventana de escucha terminada. Notificaciones SAP recibidas: $notificationCount."
                                }
                                closeWithResult(summary + "\nNo se enviaron comandos ni órdenes de vibración.")
                            }
                        }, 30000)
                    } else {
                        closeWithResult("Se encontró SAP, pero Android no pudo activar las notificaciones. Código: $status.")
                    }
                }

                override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                    if (finished) return
                    val bytes = if (Build.VERSION.SDK_INT >= 33) characteristic.value else characteristic.value
                    val hex = bytes?.joinToString(" ") { "%02X".format(it) } ?: "sin datos"
                    notificationCount++
                    appendLog("Notificación SAP recibida en ${characteristic.uuid}: $hex")
                    showLog("Notificación SAP recibida. Total durante la prueba: $notificationCount. La escucha continúa.")
                }

                override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                    if (finished) return
                    val hex = value.joinToString(" ") { "%02X".format(it) }
                    notificationCount++
                    appendLog("Notificación SAP recibida en ${characteristic.uuid}: $hex")
                    showLog("Notificación SAP recibida. Total durante la prueba: $notificationCount. La escucha continúa.")
                }
            }, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) {
                finishTest()
                showResult("Android no pudo iniciar la conexión GATT.")
                return
            }
            handler.postDelayed(timeoutRunnable, 45000)
        } catch (e: SecurityException) {
            finishTest()
            showResult("Android denegó el permiso para iniciar la conexión Bluetooth.")
        } catch (e: Exception) {
            finishTest()
            showResult("Falló la exploración GATT: ${e.javaClass.simpleName}.")
        }
    }

    @Suppress("MissingPermission")
    private fun subscribeToNotifications(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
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
