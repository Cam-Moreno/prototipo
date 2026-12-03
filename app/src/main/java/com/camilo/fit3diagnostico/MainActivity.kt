package com.camilo.fit3diagnostico

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var resultText: TextView
    private lateinit var testButton: Button
    private val requestCode = 41
    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var testInProgress = false
    private var finished = false
    private var connectionWasEstablished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(32, 40, 32, 32)
        }
        val heading = TextView(this).apply { text = "Diagnóstico Galaxy Fit3"; textSize = 24f }
        val explanation = TextView(this).apply {
            text = "Esta versión puede intentar abrir una conexión GATT propia con la Fit3. No descubre servicios ni envía comandos SAP o de vibración. Si conecta, se desconecta inmediatamente. La prueba podría interrumpir brevemente Samsung Health."
            textSize = 18f
            setPadding(0, 24, 0, 24)
        }
        val checkButton = Button(this).apply {
            text = "Comprobar conexiones"
            setOnClickListener { checkPermissionAndRead() }
        }
        testButton = Button(this).apply {
            text = "Probar conexión GATT"
            setOnClickListener { checkPermissionAndTest() }
        }
        resultText = TextView(this).apply {
            textSize = 18f
            text = "Puedes comprobar conexiones o probar la conexión GATT."
            setPadding(0, 24, 0, 0)
            contentDescription = text
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        layout.addView(heading)
        layout.addView(explanation)
        layout.addView(checkButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layout.addView(testButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layout.addView(resultText)
        setContentView(layout)
    }

    private fun hasBluetoothPermission(): Boolean {
        return Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }

    private fun checkPermissionAndRead() {
        if (!hasBluetoothPermission()) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), requestCode)
            return
        }
        readConnections()
    }

    private fun checkPermissionAndTest() {
        if (testInProgress) {
            showResult("La prueba ya está en curso. Espera a que termine.")
            return
        }
        if (!hasBluetoothPermission()) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), requestCode + 1)
            return
        }
        testGattConnection()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (requestCode == this.requestCode) readConnections()
            if (requestCode == this.requestCode + 1) testGattConnection()
        } else if (requestCode == this.requestCode || requestCode == this.requestCode + 1) {
            showResult("Permiso Bluetooth no concedido. No se realizó la consulta ni la prueba.")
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
                (index + 1).toString() + ". " + name
            }
            showResult("Dispositivos conectados que Android informa en GATT:\n" + lines.joinToString("\n"))
        } catch (_: SecurityException) {
            showResult("Android no concedió acceso a la información Bluetooth.")
        } catch (e: Exception) {
            showResult("No se pudo consultar Bluetooth: " + e.javaClass.simpleName + ".")
        }
    }

    @Suppress("MissingPermission")
    private fun testGattConnection() {
        val manager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = manager.adapter
        if (adapter == null || !adapter.isEnabled) {
            showResult("Bluetooth está apagado. No se inició la prueba.")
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
            showResult("No encuentro Galaxy Fit3 en la lista GATT actual. No se inició la conexión.")
            return
        }

        testInProgress = true
        finished = false
        connectionWasEstablished = false
        testButton.isEnabled = false
        showResult("Intentando abrir una conexión GATT independiente con Galaxy Fit3. No se enviarán comandos.")
        try {
            gatt = device.connectGatt(this, false, object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                    runOnUiThread {
                        if (finished) return@runOnUiThread
                        if (finished) return@runOnUiThread
                        if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                            connectionWasEstablished = true
                            handler.removeCallbacks(timeoutRunnable)
                            showResult("Conexión GATT independiente establecida. Desconectando ahora, sin enviar comandos.")
                            try { g.disconnect() } catch (_: Exception) { finishGatt(g) }
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            val message = if (connectionWasEstablished) {
                                "La conexión GATT independiente se estableció y después se cerró correctamente."
                            } else {
                                "No se pudo establecer la conexión GATT. Código de estado Bluetooth: " + status + "."
                            }
                            finishGatt(g)
                            showResult(message + " Comprueba si Samsung Health continúa sincronizando.")
                        }
                    }
                }
            }, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) {
                finishTest()
                showResult("Android no pudo iniciar el intento de conexión GATT.")
                return
            }
            handler.postDelayed(timeoutRunnable, 12000)
        } catch (e: SecurityException) {
            finishTest()
            showResult("Android denegó el permiso para iniciar la conexión Bluetooth.")
        } catch (e: Exception) {
            finishTest()
            showResult("Falló el intento de conexión: " + e.javaClass.simpleName + ".")
        }
    }

    private val timeoutRunnable = Runnable {
        val current = gatt
        if (!finished && current != null) {
            showResult("La conexión no respondió en 12 segundos. Cerrando el intento. Esto no confirma que la Fit3 rechace dos clientes.")
            finishGatt(current)
        } else {
            finishTest()
        }
    }

    @Suppress("MissingPermission")
    private fun finishGatt(current: BluetoothGatt) {
        finished = true
        try { current.disconnect() } catch (_: Exception) {}
        try { current.close() } catch (_: Exception) {}
        if (gatt === current) gatt = null
        finishTest()
    }

    private fun finishTest() {
        handler.removeCallbacks(timeoutRunnable)
        testInProgress = false
        testButton.isEnabled = true
    }

    private fun showResult(message: String) {
        resultText.text = message
        resultText.contentDescription = message
        resultText.announceForAccessibility(message)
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
