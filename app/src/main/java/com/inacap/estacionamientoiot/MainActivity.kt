package com.inacap.estacionamientoiot

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.database.FirebaseDatabase
import com.inacap.estacionamientoiot.databinding.ActivityMainBinding
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val usersRef = FirebaseDatabase.getInstance().getReference("estacionamiento/usuarios")

        // Crea usuarios base cifrados en SHA-256 en Firebase si aún no existen
        usersRef.child("admin").get().addOnSuccessListener { snap ->
            if (!snap.exists()) {
                usersRef.child("admin").setValue(
                    mapOf("hash" to generarSha256("admin2026"), "rol" to "ADMIN")
                )
                usersRef.child("operador1").setValue(
                    mapOf("hash" to generarSha256("op2026"), "rol" to "OPERADOR")
                )
            }
        }

        binding.btnIngresar.setOnClickListener {
            val usuario = binding.etUsuario.text.toString().trim().lowercase()
            val clave = binding.etClave.text.toString().trim()

            if (usuario.isEmpty() || clave.isEmpty()) {
                Toast.makeText(this, "Complete usuario y clave", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            binding.btnIngresar.isEnabled = false
            val hashIngresado = generarSha256(clave)

            usersRef.child(usuario).get().addOnSuccessListener { snapshot ->
                binding.btnIngresar.isEnabled = true
                val hashGuardado = snapshot.child("hash").getValue(String::class.java)
                val rolGuardado = snapshot.child("rol").getValue(String::class.java) ?: "OPERADOR"

                if (hashGuardado != null && hashGuardado == hashIngresado) {
                    val hora = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                    FirebaseDatabase.getInstance().getReference("estacionamiento/auditoria")
                        .push().setValue("Acceso: $usuario ($rolGuardado) - $hora")

                    val intent = Intent(this, DashboardActivity::class.java)
                    intent.putExtra("USUARIO", usuario)
                    intent.putExtra("ROL", rolGuardado)
                    startActivity(intent)
                    finish()
                } else {
                    Toast.makeText(this, "Credenciales incorrectas", Toast.LENGTH_SHORT).show()
                }
            }.addOnFailureListener {
                binding.btnIngresar.isEnabled = true
                Toast.makeText(this, "Error de conexión con servidor", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun generarSha256(texto: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(texto.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}