package com.inacap.estacionamientoiot

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.CountDownTimer
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.database.FirebaseDatabase
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val dbRef = FirebaseDatabase.getInstance().getReference("estacionamiento")
    private var timerBloqueo: CountDownTimer? = null

    private lateinit var etUsuario: EditText
    private lateinit var etClave: EditText
    private lateinit var tvAlertaSeguridad: TextView
    private lateinit var btnLogin: Button

    companion object {
        const val MAX_INTENTOS = 3
        const val TIEMPO_BLOQUEO_MS = 60_000L

        fun sha256(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etUsuario = findViewById(R.id.etUsuario)
        etClave = findViewById(R.id.etClave)
        tvAlertaSeguridad = findViewById(R.id.tvAlertaSeguridad)
        btnLogin = findViewById(R.id.btnLogin)

        inicializarUsuariosBase()

        btnLogin.setOnClickListener {
            val user = etUsuario.text.toString().trim().lowercase()
            val pass = etClave.text.toString().trim()

            if (user.isEmpty() || pass.isEmpty()) {
                Toast.makeText(this, "Ingrese ID de usuario y clave", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            validarCredencialesConBloqueo(user, pass)
        }
    }

    private fun inicializarUsuariosBase() {
        val usuariosRef = dbRef.child("usuarios")
        usuariosRef.get().addOnSuccessListener { snapshot ->
            if (!snapshot.exists()) {
                val adminData = mapOf(
                    "hash" to sha256("admin2026"),
                    "rol" to "ADMIN",
                    "intentos_fallidos" to 0,
                    "bloqueado_hasta" to 0L
                )
                val opData = mapOf(
                    "hash" to sha256("op2026"),
                    "rol" to "OPERADOR",
                    "intentos_fallidos" to 0,
                    "bloqueado_hasta" to 0L
                )
                usuariosRef.child("admin").setValue(adminData)
                usuariosRef.child("operador1").setValue(opData)
            }
        }
    }

    private fun validarCredencialesConBloqueo(user: String, pass: String) {
        btnLogin.isEnabled = false
        val userRef = dbRef.child("usuarios").child(user)

        userRef.get().addOnSuccessListener { snapshot ->
            if (!snapshot.exists()) {
                btnLogin.isEnabled = true
                tvAlertaSeguridad.text = "ALERTA ISO 27400: Usuario '$user' no existe"
                tvAlertaSeguridad.setTextColor(Color.parseColor("#EF4444"))
                registrarAuditoria("ALERTA: Intento con usuario inexistente '$user'")
                return@addOnSuccessListener
            }

            val ahora = System.currentTimeMillis()
            val bloqueadoHasta = snapshot.child("bloqueado_hasta").getValue(Long::class.java) ?: 0L

            if (ahora < bloqueadoHasta) {
                iniciarCuentaRegresivaBloqueo(user, bloqueadoHasta - ahora)
                return@addOnSuccessListener
            }

            val hashGuardado = snapshot.child("hash").getValue(String::class.java) ?: ""
            val rol = snapshot.child("rol").getValue(String::class.java) ?: "OPERADOR"
            var intentosActuales = snapshot.child("intentos_fallidos").getValue(Int::class.java) ?: 0

            if (bloqueadoHasta > 0L && ahora >= bloqueadoHasta) {
                intentosActuales = 0
                userRef.child("bloqueado_hasta").setValue(0L)
            }

            val hashIngresado = sha256(pass)

            if (hashIngresado == hashGuardado) {
                userRef.child("intentos_fallidos").setValue(0)
                userRef.child("bloqueado_hasta").setValue(0L)

                registrarAuditoria("Acceso OK: $user ($rol) | SHA-256 verificado")

                val intent = Intent(this, DashboardActivity::class.java).apply {
                    putExtra("USUARIO", user)
                    putExtra("ROL", rol)
                    putExtra("HASH_ACTIVO", hashGuardado)
                }
                startActivity(intent)
                finish()
            } else {
                val nuevosIntentos = intentosActuales + 1
                etClave.text.clear()

                if (nuevosIntentos >= MAX_INTENTOS) {
                    val finBloqueo = System.currentTimeMillis() + TIEMPO_BLOQUEO_MS
                    userRef.child("intentos_fallidos").setValue(nuevosIntentos)
                    userRef.child("bloqueado_hasta").setValue(finBloqueo)

                    registrarAuditoria("BLOQUEO ISO 27400: Cuenta '$user' bloqueada por 3 fallos")
                    iniciarCuentaRegresivaBloqueo(user, TIEMPO_BLOQUEO_MS)
                } else {
                    btnLogin.isEnabled = true
                    userRef.child("intentos_fallidos").setValue(nuevosIntentos)
                    val restantes = MAX_INTENTOS - nuevosIntentos

                    tvAlertaSeguridad.text =
                        "CLAVE INCORRECTA ($nuevosIntentos/$MAX_INTENTOS). Quedan $restantes intento(s)"
                    tvAlertaSeguridad.setTextColor(Color.parseColor("#F59E0B"))
                    registrarAuditoria("Fallo login ($nuevosIntentos/$MAX_INTENTOS) en cuenta '$user'")
                }
            }
        }.addOnFailureListener {
            btnLogin.isEnabled = true
            Toast.makeText(this, "Error de conexión con Firebase", Toast.LENGTH_SHORT).show()
        }
    }

    private fun iniciarCuentaRegresivaBloqueo(user: String, duracionMs: Long) {
        timerBloqueo?.cancel()
        btnLogin.isEnabled = false
        tvAlertaSeguridad.setTextColor(Color.parseColor("#EF4444"))

        timerBloqueo = object : CountDownTimer(duracionMs, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                val segs = millisUntilFinished / 1000
                tvAlertaSeguridad.text =
                    "CUENTA '$user' BLOQUEADA (3 fallos). Espere ${segs}s"
            }

            override fun onFinish() {
                btnLogin.isEnabled = true
                tvAlertaSeguridad.text = "Bloqueo finalizado. Puede intentar nuevamente."
                tvAlertaSeguridad.setTextColor(Color.parseColor("#38BDF8"))
            }
        }.start()
    }

    private fun registrarAuditoria(evento: String) {
        val hora = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        dbRef.child("auditoria").setValue("[$hora] $evento")
    }

    override fun onDestroy() {
        super.onDestroy()
        timerBloqueo?.cancel()
    }
}