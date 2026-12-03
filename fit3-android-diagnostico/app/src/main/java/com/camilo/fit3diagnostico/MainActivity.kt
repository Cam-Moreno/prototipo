package com.camilo.fit3diagnostico

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var resultText: TextView
    private val requestCode = 41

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
            text = "Esta prueba solo consulta qué dispositivos aparecen conectados al perfil GATT de Android. No inicia conexiones, no envía comandos, no activa vibraciones y no modifica Samsung Health."
            textSize = 18f
            setPadding(0, 24, 0, 24)
        }
        val checkButton = Button(this).apply {
            text = "Comprobar conexiones"
            setOnClickListener { checkPermissionAndRead() }
        }
        resultText = TextView(this).apply {
            textSize = 18f
            text = "Pulsa Comprobar conexiones para realizar la consulta."
            setPadding(0, 24, 0, 0)
            contentDescription = text
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        layout.addView(heading)
        layout.addView(explanation)
        layout.addView(checkButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layout.addView(resultText)
        setContentView(layout)
    }

    private fun checkPermissionAndRead() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), requestCode)
            return
        }
        readConnections()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == this.requestCode && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            readConnections()
        } else if (requestCode == this.requestCode) {
            showResult("Permiso Bluetooth no concedido. No se consultó ningún dispositivo.")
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
                showResult("Android no muestra dispositivos conectados al perfil GATT en este momento. Esto no demuestra que la pulsera no esté enlazada por otro perfil.")
                return
            }
            val lines = devices.mapIndexed { index, device ->
                val name = try { device.name ?: "Nombre no disponible" } catch (_: SecurityException) { "Nombre no disponible" }
                (index + 1).toString() + ". " + name
            }
            showResult("Dispositivos conectados que Android informa en GATT:\n" + lines.joinToString("\n") +
                "\n\nEsta lista no permite reutilizar la sesión Bluetooth de Samsung Health ni confirma que la Fit3 acepte dos clientes SAP.")
        } catch (e: SecurityException) {
            showResult("Android no concedió acceso a la información Bluetooth.")
        } catch (e: Exception) {
            showResult("No se pudo consultar Bluetooth: " + e.javaClass.simpleName + ".")
        }
    }

    private fun showResult(message: String) {
        resultText.text = message
        resultText.contentDescription = message
        resultText.announceForAccessibility(message)
    }
}
