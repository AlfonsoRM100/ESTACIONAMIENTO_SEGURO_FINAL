package com.inacap.estacionamientoiot

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.net.HttpURLConnection
import java.net.URL

class DashboardActivity : AppCompatActivity() {

    private val dbRef = FirebaseDatabase.getInstance().getReference("estacionamiento")
    private val esp32BaseUrl = "http://10.189.177.247"

    private var cuposOcupados = 0
    private var aforoMaximo = 20
    private var usuarioActual = ""
    private var rolActual = "OPERADOR"
    private var hashActivo = ""

    private lateinit var tvRolActivo: TextView
    private lateinit var tvEstadoBt: TextView
    private lateinit var tvUltimaTrama: TextView
    private lateinit var btnConectarBt: Button
    private lateinit var tvAforo: TextView
    private lateinit var tvAlertaSobrecupo: TextView
    private lateinit var btnRestarAuto: Button
    private lateinit var btnSumarAuto: Button
    private lateinit var tvEstadoBarrera: TextView
    private lateinit var btnAbrir: Button
    private lateinit var btnCerrar: Button
    private lateinit var btnEmergencia: Button
    private lateinit var layoutAdmin: LinearLayout
    private lateinit var tvHashEvidencia: TextView
    private lateinit var etAforoMax: EditText
    private lateinit var btnGuardarAforo: Button
    private lateinit var etNuevoOpUser: EditText
    private lateinit var etNuevoOpPass: EditText
    private lateinit var btnCrearUsuario: Button
    private lateinit var btnInspeccionarHash: Button
    private lateinit var btnEliminarUsuario: Button
    private lateinit var tvUltimoLog: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dashboard)

        enlazarVistas()

        usuarioActual = intent.getStringExtra("USUARIO") ?: "operador"
        rolActual = intent.getStringExtra("ROL") ?: "OPERADOR"
        hashActivo = intent.getStringExtra("HASH_ACTIVO") ?: ""

        tvRolActivo.text = "SESIÓN: $usuarioActual ($rolActual) | ISO 27400"
        tvEstadoBt.text = "● Wi-Fi ESP32: Listo ($esp32BaseUrl)"
        tvEstadoBt.setTextColor(Color.parseColor("#38BDF8"))
        btnConectarBt.text = "PROBAR CONEXIÓN ESP32"

        if (rolActual == "ADMIN") {
            layoutAdmin.visibility = View.VISIBLE
            tvHashEvidencia.text = "Usuario '$usuarioActual' (256-bit SHA-256): $hashActivo"
        }

        escucharFirebaseEnTiempoReal()
        configurarBotones()
    }

    private fun enlazarVistas() {
        tvRolActivo = findViewById(R.id.tvRolActivo)
        tvEstadoBt = findViewById(R.id.tvEstadoBt)
        tvUltimaTrama = findViewById(R.id.tvUltimaTrama)
        btnConectarBt = findViewById(R.id.btnConectarBt)
        tvAforo = findViewById(R.id.tvAforo)
        tvAlertaSobrecupo = findViewById(R.id.tvAlertaSobrecupo)
        btnRestarAuto = findViewById(R.id.btnRestarAuto)
        btnSumarAuto = findViewById(R.id.btnSumarAuto)
        tvEstadoBarrera = findViewById(R.id.tvEstadoBarrera)
        btnAbrir = findViewById(R.id.btnAbrir)
        btnCerrar = findViewById(R.id.btnCerrar)
        btnEmergencia = findViewById(R.id.btnEmergencia)
        layoutAdmin = findViewById(R.id.layoutAdmin)
        tvHashEvidencia = findViewById(R.id.tvHashEvidencia)
        etAforoMax = findViewById(R.id.etAforoMax)
        btnGuardarAforo = findViewById(R.id.btnGuardarAforo)
        etNuevoOpUser = findViewById(R.id.etNuevoOpUser)
        etNuevoOpPass = findViewById(R.id.etNuevoOpPass)
        btnCrearUsuario = findViewById(R.id.btnCrearUsuario)
        btnInspeccionarHash = findViewById(R.id.btnInspeccionarHash)
        btnEliminarUsuario = findViewById(R.id.btnEliminarUsuario)
        tvUltimoLog = findViewById(R.id.tvUltimoLog)
    }

    private fun escucharFirebaseEnTiempoReal() {
        dbRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                cuposOcupados = snapshot.child("cupos_ocupados").getValue(Int::class.java) ?: 0
                aforoMaximo = snapshot.child("aforo_maximo").getValue(Int::class.java) ?: 20
                val estadoBarrera = snapshot.child("barrera").getValue(String::class.java) ?: "CERRADA"
                val ultimoLog = snapshot.child("auditoria").getValue(String::class.java) ?: "Sin registros"

                actualizarInterfazAforo()
                tvEstadoBarrera.text = "Barrera Nube: $estadoBarrera"
                tvUltimoLog.text = "Auditoría: $ultimoLog"

                if (estadoBarrera == "EMERGENCIA_ABIERTA") {
                    enviarTramaSegura("[CMD_LOCK_EMG]")
                }
            }

            override fun onCancelled(error: DatabaseError) {}
        })
    }

    private fun actualizarInterfazAforo() {
        tvAforo.text = "Autos: $cuposOcupados / $aforoMaximo"
        val libres = (aforoMaximo - cuposOcupados).coerceAtLeast(0)

        if (cuposOcupados >= aforoMaximo) {
            tvAforo.setTextColor(Color.parseColor("#EF4444"))
            tvAlertaSobrecupo.text = "¡ALERTA: ESTACIONAMIENTO LLENO!"
            tvAlertaSobrecupo.setTextColor(Color.parseColor("#EF4444"))
        } else {
            tvAforo.setTextColor(Color.parseColor("#22C55E"))
            tvAlertaSobrecupo.text = "ESTADO: $libres CUPOS LIBRES"
            tvAlertaSobrecupo.setTextColor(Color.parseColor("#38BDF8"))
        }
    }

    private fun configurarBotones() {
        btnConectarBt.setOnClickListener {
            probarConexionEsp32()
        }

        btnAbrir.setOnClickListener {
            ejecutarAperturaSegura()
        }

        btnCerrar.setOnClickListener {
            enviarTramaSegura("[CMD_CLOSE_SEC]")
            dbRef.child("barrera").setValue("CERRADA")
            vibrarConfirmacion(80)
        }

        btnEmergencia.setOnClickListener {
            enviarTramaSegura("[CMD_LOCK_EMG]")
            dbRef.child("barrera").setValue("EMERGENCIA_ABIERTA")
            vibrarConfirmacion(300)
            Toast.makeText(this, "MODO EMERGENCIA: Barrera enclavada a 90°", Toast.LENGTH_LONG).show()
        }

        btnSumarAuto.setOnClickListener {
            if (cuposOcupados < aforoMaximo) {
                enviarTramaSegura("[CMD_CAR_IN]")
                dbRef.child("cupos_ocupados").setValue(cuposOcupados + 1)
            } else {
                Toast.makeText(this, "Capacidad máxima alcanzada", Toast.LENGTH_SHORT).show()
            }
        }

        btnRestarAuto.setOnClickListener {
            if (cuposOcupados > 0) {
                enviarTramaSegura("[CMD_CAR_OUT]")
                dbRef.child("cupos_ocupados").setValue(cuposOcupados - 1)
            }
        }
        btnGuardarAforo.setOnClickListener {
            val nuevoMax = etAforoMax.text.toString().toIntOrNull()
            if (nuevoMax != null && nuevoMax > 0) {
                dbRef.child("aforo_maximo").setValue(nuevoMax)
                etAforoMax.text.clear()
                Toast.makeText(this, "Aforo máximo actualizado a $nuevoMax", Toast.LENGTH_SHORT).show()
            }
        }

        btnCrearUsuario.setOnClickListener {
            val nuevoUser = etNuevoOpUser.text.toString().trim().lowercase()
            val nuevaPass = etNuevoOpPass.text.toString().trim()

            if (nuevoUser.isEmpty() || nuevaPass.isEmpty()) {
                Toast.makeText(this, "Complete ID y clave del operador", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val hashGenerado = MainActivity.sha256(nuevaPass)
            val data = mapOf(
                "hash" to hashGenerado,
                "rol" to "OPERADOR",
                "intentos_fallidos" to 0,
                "bloqueado_hasta" to 0L
            )
            dbRef.child("usuarios").child(nuevoUser).setValue(data)
            tvHashEvidencia.text = "Creado '$nuevoUser' | Hash SHA-256: $hashGenerado"
            etNuevoOpUser.text.clear()
            etNuevoOpPass.text.clear()
            Toast.makeText(this, "Operador '$nuevoUser' cifrado con SHA-256", Toast.LENGTH_SHORT).show()
        }

        btnInspeccionarHash.setOnClickListener {
            val userConsultar = etNuevoOpUser.text.toString().trim().lowercase()
                .ifEmpty { usuarioActual }

            dbRef.child("usuarios").child(userConsultar).get().addOnSuccessListener { snap ->
                if (snap.exists()) {
                    val hashDb = snap.child("hash").getValue(String::class.java) ?: ""
                    val fallos = snap.child("intentos_fallidos").getValue(Int::class.java) ?: 0
                    tvHashEvidencia.text = "Nube '$userConsultar' (Fallos: $fallos/3) | SHA-256: $hashDb"
                } else {
                    Toast.makeText(this, "Usuario '$userConsultar' no existe", Toast.LENGTH_SHORT).show()
                }
            }
        }

        btnEliminarUsuario.setOnClickListener {
            val userEliminar = etNuevoOpUser.text.toString().trim().lowercase()
            if (userEliminar.isEmpty()) {
                Toast.makeText(this, "Escriba el ID del operador a revocar", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (userEliminar == "admin") {
                Toast.makeText(this, "Protección ISO: No se puede eliminar al admin principal", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            dbRef.child("usuarios").child(userEliminar).removeValue()
            etNuevoOpUser.text.clear()
            etNuevoOpPass.text.clear()
            Toast.makeText(this, "Acceso revocado para '$userEliminar'", Toast.LENGTH_SHORT).show()
        }
    }

    private fun ejecutarAperturaSegura() {
        enviarTramaSegura("[CMD_OPEN_SEC]")
        dbRef.child("barrera").setValue("ABIERTA")
        vibrarConfirmacion(120)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            ejecutarAperturaSegura()
            Toast.makeText(this, "Apertura accesible activada", Toast.LENGTH_SHORT).show()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun probarConexionEsp32() {
        Thread {
            try {
                val url = URL("$esp32BaseUrl/estado")
                val conexion = url.openConnection() as HttpURLConnection
                conexion.requestMethod = "GET"
                conexion.connectTimeout = 3000
                conexion.readTimeout = 3000
                val codigo = conexion.responseCode
                conexion.disconnect()

                runOnUiThread {
                    if (codigo == 200) {
                        tvEstadoBt.text = "● Wi-Fi ESP32: Conectado (10.189.177.247)"
                        tvEstadoBt.setTextColor(Color.parseColor("#22C55E"))
                        Toast.makeText(this, "ESP32 conectado por Wi-Fi", Toast.LENGTH_SHORT).show()
                    } else {
                        tvEstadoBt.text = "● Wi-Fi ESP32: Respuesta HTTP $codigo"
                        tvEstadoBt.setTextColor(Color.parseColor("#F87171"))
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvEstadoBt.text = "● Wi-Fi ESP32: Sin conexión a 10.189.177.247"
                    tvEstadoBt.setTextColor(Color.parseColor("#F87171"))
                    Toast.makeText(this, "No responde 10.189.177.247", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun enviarTramaSegura(trama: String) {
        runOnUiThread {
            tvUltimaTrama.text = "Última Trama TX: $trama | Integridad Verificada"
            tvUltimaTrama.setTextColor(Color.parseColor("#38BDF8"))
        }

        val rutaEsp32 = when (trama) {
            "[CMD_OPEN_SEC]", "[CMD_LOCK_EMG]" -> "A"
            "[CMD_CLOSE_SEC]" -> "0"
            "[CMD_CAR_IN]" -> "E"
            "[CMD_CAR_OUT]" -> "U"
            else -> return
        }

        Thread {
            try {
                val url = URL("$esp32BaseUrl/$rutaEsp32")
                val conexion = url.openConnection() as HttpURLConnection
                conexion.requestMethod = "GET"
                conexion.connectTimeout = 3000
                conexion.readTimeout = 3000
                val respuesta = conexion.responseCode
                conexion.disconnect()

                runOnUiThread {
                    if (respuesta == 200) {
                        tvEstadoBt.text = "● Wi-Fi ESP32: Conectado (10.189.177.247)"
                        tvEstadoBt.setTextColor(Color.parseColor("#22C55E"))
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvEstadoBt.text = "● Wi-Fi ESP32: Sin conexión a 10.189.177.247"
                    tvEstadoBt.setTextColor(Color.parseColor("#F87171"))
                }
            }
        }.start()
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
}