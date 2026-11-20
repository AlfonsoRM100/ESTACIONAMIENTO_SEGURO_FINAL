package com.inacap.estacionamientoiot

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.firebase.database.*
import com.inacap.estacionamientoiot.databinding.ActivityDashboardBinding
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

class DashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDashboardBinding
    private lateinit var dbRef: DatabaseReference

    private var btAdapter: BluetoothAdapter? = null
    private var btSocket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private var autosActuales = 0
    private var aforoMaximo = 20
    private var emergenciaActiva = false

    private val permisoBtLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permisos ->
        if (permisos.values.all { it }) mostrarDispositivosEmparejados()
        else Toast.makeText(this, "Permiso Bluetooth denegado", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val usuario = intent.getStringExtra("USUARIO") ?: "Operador"
        val rol = intent.getStringExtra("ROL") ?: "OPERADOR"
        binding.tvRolActivo.text = "SESIÓN: $usuario ($rol) • ISO 27400"

        if (rol == "ADMIN") {
            binding.layoutAdmin.visibility = View.VISIBLE
        }

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        btAdapter = btManager.adapter
        dbRef = FirebaseDatabase.getInstance().getReference("estacionamiento")

        escucharFirebaseTiempoReal()

        binding.btnConectarBt.setOnClickListener { verificarPermisosYConectar() }

        // Tramas estructuradas ISO 27400
        binding.btnAbrir.setOnClickListener { ejecutarAperturaSegura() }
        binding.btnCerrar.setOnClickListener {
            emergenciaActiva = false
            enviarTramaSegura("[CMD_CLOSE_SEC]")
            dbRef.child("barrera").setValue("CERRADA")
        }

        binding.btnEmergencia.setOnClickListener {
            emergenciaActiva = !emergenciaActiva
            if (emergenciaActiva) {
                enviarTramaSegura("[CMD_LOCK_EMG]")
                dbRef.child("barrera").setValue("EMERGENCIA_ABIERTA")
                vibrarConfirmacion(300)
                Toast.makeText(this, "¡EMERGENCIA ACTIVADA! Barrera enclavada abierta.", Toast.LENGTH_LONG).show()
            } else {
                enviarTramaSegura("[CMD_CLOSE_SEC]")
                dbRef.child("barrera").setValue("CERRADA")
                Toast.makeText(this, "Modo emergencia desactivado.", Toast.LENGTH_SHORT).show()
            }
        }

        // Controles manuales + y -
        binding.btnSumarAuto.setOnClickListener {
            dbRef.child("cupos_ocupados").setValue(autosActuales + 1)
        }
        binding.btnRestarAuto.setOnClickListener {
            if (autosActuales > 0) dbRef.child("cupos_ocupados").setValue(autosActuales - 1)
        }

        // Control Admin 1: cambiar aforo máximo en tiempo real
        binding.btnGuardarAforo.setOnClickListener {
            val nuevoMax = binding.etAforoMax.text.toString().toIntOrNull()
            if (nuevoMax != null && nuevoMax > 0) {
                dbRef.child("aforo_maximo").setValue(nuevoMax)
                Toast.makeText(this, "Aforo máximo actualizado a $nuevoMax", Toast.LENGTH_SHORT).show()
            }
        }

        // Control Admin 2: crear nuevo operador con clave cifrada SHA-256
        binding.btnCrearUsuario.setOnClickListener {
            val nuevoUser = binding.etNuevoUsuario.text.toString().trim().lowercase()
            val nuevaPass = binding.etNuevaClave.text.toString().trim()
            if (nuevoUser.isNotEmpty() && nuevaPass.length >= 6) {
                val bytes = MessageDigest.getInstance("SHA-256").digest(nuevaPass.toByteArray())
                val hash = bytes.joinToString("") { "%02x".format(it) }
                FirebaseDatabase.getInstance().getReference("estacionamiento/usuarios/$nuevoUser")
                    .setValue(mapOf("hash" to hash, "rol" to "OPERADOR"))
                binding.etNuevoUsuario.text.clear()
                binding.etNuevaClave.text.clear()
                Toast.makeText(this, "Operador '$nuevoUser' creado con hash SHA-256", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Ingrese usuario y clave (mín. 6 caracteres)", Toast.LENGTH_SHORT).show()
            }
        }

        // Control Admin 3: revocar / eliminar operador (Ciclo de vida ISO 27400)
        binding.btnEliminarUsuario.setOnClickListener {
            val userEliminar = binding.etNuevoUsuario.text.toString().trim().lowercase()
            when {
                userEliminar.isEmpty() -> {
                    Toast.makeText(this, "Escriba el ID del operador a eliminar", Toast.LENGTH_SHORT).show()
                }
                userEliminar == "admin" -> {
                    Toast.makeText(this, "Protección ISO 27400: No se puede eliminar al Administrador principal", Toast.LENGTH_SHORT).show()
                }
                else -> {
                    FirebaseDatabase.getInstance().getReference("estacionamiento/usuarios/$userEliminar")
                        .removeValue()
                    binding.etNuevoUsuario.text.clear()
                    binding.etNuevaClave.text.clear()
                    Toast.makeText(this, "Acceso revocado: Operador '$userEliminar' eliminado", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // Control Admin 4: auditar último acceso en tiempo real
        FirebaseDatabase.getInstance().getReference("estacionamiento/auditoria")
            .limitToLast(1)
            .addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val ultimo = snapshot.children.firstOrNull()?.getValue(String::class.java)
                    if (ultimo != null) binding.tvUltimoLog.text = "Auditoría: $ultimo"
                }
                override fun onCancelled(error: DatabaseError) {}
            })
    }

    private fun ejecutarAperturaSegura() {
        enviarTramaSegura("[CMD_OPEN_SEC]")
        dbRef.child("barrera").setValue("ABIERTA")
        vibrarConfirmacion(120)
    }

    // Accesibilidad: Botón físico de Subir Volumen abre la barrera con vibración
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            ejecutarAperturaSegura()
            Toast.makeText(this, "Apertura rápida por botón físico", Toast.LENGTH_SHORT).show()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun escucharFirebaseTiempoReal() {
        dbRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                autosActuales = snapshot.child("cupos_ocupados").getValue(Int::class.java) ?: 0
                aforoMaximo = snapshot.child("aforo_maximo").getValue(Int::class.java) ?: 20
                val estadoBarrera = snapshot.child("barrera").getValue(String::class.java) ?: "CERRADA"

                binding.tvAforo.text = "Autos: $autosActuales / $aforoMaximo"
                binding.tvEstadoBarrera.text = "Barrera Nube: $estadoBarrera"

                if (autosActuales >= aforoMaximo) {
                    binding.tvAforo.setTextColor(Color.parseColor("#F87171"))
                    binding.tvAlertaSobrecupo.text = "¡ALERTA: ESTACIONAMIENTO LLENO!"
                    binding.tvAlertaSobrecupo.setTextColor(Color.parseColor("#F87171"))
                } else {
                    binding.tvAforo.setTextColor(Color.parseColor("#4ADE80"))
                    binding.tvAlertaSobrecupo.text = "ESTADO: ${aforoMaximo - autosActuales} CUPOS LIBRES"
                    binding.tvAlertaSobrecupo.setTextColor(Color.parseColor("#38BDF8"))
                }

                // Sincroniza emergencia si el Administrador la activó desde otro celular
                if (estadoBarrera == "EMERGENCIA_ABIERTA" && !emergenciaActiva) {
                    emergenciaActiva = true
                    enviarTramaSegura("[CMD_LOCK_EMG]")
                }
            }

            override fun onCancelled(error: DatabaseError) {}
        })
    }

    private fun verificarPermisosYConectar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val permisos = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
            if (permisos.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
                mostrarDispositivosEmparejados()
            } else {
                permisoBtLauncher.launch(permisos)
            }
        } else {
            mostrarDispositivosEmparejados()
        }
    }

    @SuppressLint("MissingPermission")
    private fun mostrarDispositivosEmparejados() {
        val vinculados: Set<BluetoothDevice>? = btAdapter?.bondedDevices
        if (vinculados.isNullOrEmpty()) {
            Toast.makeText(this, "Vincula primero tu ESP32 en Ajustes Bluetooth", Toast.LENGTH_LONG).show()
            return
        }
        val lista = vinculados.toList()
        val nombres = lista.map { "${it.name} (${it.address})" }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Seleccionar Nodo ESP32")
            .setItems(nombres) { _, index -> conectarBluetooth(lista[index]) }
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun conectarBluetooth(device: BluetoothDevice) {
        Thread {
            try {
                btSocket?.close()
                btSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                btSocket?.connect()
                outputStream = btSocket?.outputStream
                runOnUiThread {
                    binding.tvEstadoBt.text = "● Bluetooth ESP32: Conectado a ${device.name}"
                    binding.tvEstadoBt.setTextColor(Color.parseColor("#4ADE80"))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    binding.tvEstadoBt.text = "● Error al conectar con ESP32"
                    binding.tvEstadoBt.setTextColor(Color.parseColor("#F87171"))
                }
            }
        }.start()
    }

    private fun enviarTramaSegura(trama: String) {
        try {
            outputStream?.write("$trama\n".toByteArray())
            outputStream?.flush()
        } catch (_: Exception) {}
    }

    private fun vibrarConfirmacion(ms: Long) {
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(ms)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try { btSocket?.close() } catch (_: Exception) {}
    }
}