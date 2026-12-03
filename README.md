# Diagnóstico Galaxy Fit3 (Android)

Primera fase del proyecto: consulta de solo lectura al perfil GATT que Android informa como conectado.

## Seguridad de esta prueba
- No llama a connectGatt.
- No descubre servicios.
- No se suscribe a notificaciones.
- No escribe características ni envía el saludo SAP.
- No envía vibraciones ni modifica Samsung Health.

La consulta usa BluetoothManager.getConnectedDevices(BluetoothProfile.GATT). El resultado no entrega a esta aplicación el objeto BluetoothGatt ni la sesión propiedad de Samsung Health.

La pantalla muestra los dispositivos que Android reporta conectados a GATT en ese momento. Si aparece Galaxy Fit3, confirma que Android ve una conexión GATT activa. No prueba que otra app pueda compartir la sesión SAP ni garantiza que una segunda conexión no interfiera.
