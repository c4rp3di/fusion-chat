package com.ejemplo.chat.ui

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.StatFs
import android.util.TypedValue
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ejemplo.chat.ia.Ajustes
import com.ejemplo.chat.ia.DebugLog
import com.ejemplo.chat.ia.MotorIA
import com.ejemplo.chat.ia.llama.LlamaCppModel
import com.ejemplo.chat.ia.llama.LlamaCppModelManager
import com.ejemplo.chat.ia.llama.LlamaCppNative
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.result.contract.ActivityResultContracts
import com.ejemplo.chat.ia.Conocimiento
import com.ejemplo.chat.ia.Perfiles
import org.json.JSONArray
import java.io.File
import java.util.Locale

class AjustesGitHubActivity : AjustesBase() {
    override val tituloPantalla = "GitHub"

    private fun seccionGitHub() {
        titulo("GitHub (solo lectura)")
        anadir(nota("Crea en GitHub un token «fine-grained» limitado a ese repositorio. Para leer y ver compilaciones: Contents y Actions en «Read-only». Para escribir: Contents, Pull requests y Actions en «Read and write». No des el permiso «Workflows»: así no podrá modificar tus workflows. El token se guarda cifrado y el modelo nunca lo ve."))
        interruptor("Permitir escribir en GitHub", Ajustes.githubEscritura,
            "Ramas nuevas devchat/…, pull requests y lanzar workflows, siempre con tu confirmación. No fusiona ni borra.") { Ajustes.githubEscritura = it }
        interruptor("Permitir commits directos a la rama principal", Ajustes.githubRamaPrincipal,
            "⚠ Sin pull request: lo que confirmes se publica ya en la rama principal. Solo funciona con «Permitir escribir» activado y si la rama no está protegida.") { activo ->
            if (activo) {
                AlertDialog.Builder(this)
                    .setTitle("¿Permitir commits directos?")
                    .setMessage("El asistente podrá publicar cambios directamente en la rama principal de ${Ajustes.githubRepo.ifEmpty { "tu repositorio" }}, sin pull request. Cada vez verás el cambio y tendrás que confirmarlo, pero si lo aceptas ya no hay revisión posterior.")
                    .setPositiveButton("Permitir") { _, _ -> Ajustes.githubRamaPrincipal = true; construir() }
                    .setNegativeButton("Cancelar") { _, _ -> construir() }
                    .setOnCancelListener { construir() }
                    .show()
            } else {
                Ajustes.githubRamaPrincipal = false
            }
        }
        val listo = com.ejemplo.chat.ia.GitHub.configurado(this)
        if (listo) anadir(nota("Repositorio: ${Ajustes.githubRepo}" + (if (Ajustes.githubRama.isNotEmpty()) " (rama ${Ajustes.githubRama})" else "") + " · token guardado"))
        anadir(boton(if (listo) "Cambiar repositorio o token" else "Configurar repositorio y token") { dialogoGitHub() })
        if (listo) {
            anadir(boton("Probar conexión") { ejecutarGitHub("Probando…") { com.ejemplo.chat.ia.GitHub.probar(this) } })
            anadir(boton("Importar o actualizar en el Conocimiento") {
                ejecutarGitHub("Descargando el repositorio…") {
                    val r = com.ejemplo.chat.ia.GitHub.sincronizar(this)
                    "Importados ${r.documentos} archivos (${r.partes} partes)." +
                        if (r.omitidos > 0) "\nOmitidos ${r.omitidos}: binarios, muy grandes o de más." else ""
                }
            })
            anadir(boton("Olvidar token y repositorio") {
                com.ejemplo.chat.ia.Secretos.borrar(this, com.ejemplo.chat.ia.GitHub.CLAVE_TOKEN)
                Ajustes.githubRepo = ""; Ajustes.githubRama = ""
                construir()
            })
        }
    }

    private fun ejecutarGitHub(aviso: String, tarea: () -> String) {
        Toast.makeText(this, aviso, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val resultado = try {
                withContext(Dispatchers.IO) { tarea() }
            } catch (e: Exception) {
                DebugLog.log("GITHUB", "⚠ ${e.javaClass.simpleName}: ${e.message}")
                "Error: ${e.message ?: e.javaClass.simpleName}"
            }
            AlertDialog.Builder(this@AjustesGitHubActivity).setMessage(resultado).setPositiveButton("Aceptar", null).show()
            construir()
        }
    }

    private fun dialogoGitHub() {
        val dp = resources.displayMetrics.density
        fun campo(pista: String, texto: String = "") = EditText(this).apply { hint = pista; setText(texto); setSingleLine() }
        val repo = campo("usuario/repositorio", Ajustes.githubRepo)
        val rama = campo("rama (vacío = la principal)", Ajustes.githubRama)
        val token = campo(if (com.ejemplo.chat.ia.GitHub.configurado(this)) "Token guardado (vacío = mantenerlo)" else "Token github_pat_…")
        token.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(repo); addView(rama); addView(token)
        }
        AlertDialog.Builder(this)
            .setTitle("Repositorio de GitHub")
            .setView(caja)
            .setPositiveButton("Guardar") { _, _ ->
                val r = repo.text.toString().trim().removePrefix("https://github.com/").removeSuffix(".git").trim('/')
                val b = rama.text.toString().trim()
                val t = token.text.toString().trim()
                when {
                    !com.ejemplo.chat.ia.GitHub.repoValido(r) -> Toast.makeText(this, "Escribe el repositorio como usuario/repositorio", Toast.LENGTH_LONG).show()
                    !com.ejemplo.chat.ia.GitHub.ramaValida(b) -> Toast.makeText(this, "Nombre de rama no válido", Toast.LENGTH_LONG).show()
                    t.isEmpty() && !com.ejemplo.chat.ia.GitHub.configurado(this) -> Toast.makeText(this, "Falta el token", Toast.LENGTH_LONG).show()
                    else -> {
                        Ajustes.githubRepo = r; Ajustes.githubRama = b
                        if (t.isNotEmpty()) com.ejemplo.chat.ia.Secretos.guardar(this, com.ejemplo.chat.ia.GitHub.CLAVE_TOKEN, t)
                        if (t.startsWith("ghp_")) Toast.makeText(this, "Ese es un token clásico, con permisos amplios. Es más seguro uno fine-grained.", Toast.LENGTH_LONG).show()
                        construir()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    override fun construirPantalla() {
        seccionGitHub()
    }
}
