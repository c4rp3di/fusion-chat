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

/**
 * Pantalla principal de Ajustes: una lista de categorías. Cada categoría es su propia pantalla (AjustesXxxActivity),
 * y lo que una de ellas comunica al chat (benchmark, registro, borrados) se reenvía desde aquí.
 */
class AjustesActivity : AjustesBase() {

    companion object {
        const val EXTRA_ACCION = AjustesBase.EXTRA_ACCION
        const val EXTRA_CONVERSACIONES_BORRADAS = AjustesBase.EXTRA_CONVERSACIONES_BORRADAS
        const val EXTRA_MODELOS_CAMBIADOS = AjustesBase.EXTRA_MODELOS_CAMBIADOS
    }

    override val tituloPantalla = "Ajustes"

    private val abrirPantalla = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.extras?.let { resultado.putExtras(it) }
        publicar()
        if (r.data?.hasExtra(EXTRA_ACCION) == true) finish()
    }

    private fun entrada(titulo: String, resumen: String, destino: Class<*>) {
        anadir(boton(titulo) { abrirPantalla.launch(Intent(this, destino)) })
        anadir(nota(resumen))
    }

    override fun construirPantalla() {
        val (docs, _) = try { Conocimiento.resumen(this) } catch (e: Exception) { 0 to 0 }
        entrada("Herramientas", "Perfil: ${Perfiles.nombreActual()}. Qué puede hacer el asistente y proyecto abierto.", AjustesHerramientasActivity::class.java)
        entrada("Conocimiento y memoria", "$docs documentos guardados · memoria ${Ajustes.memoria.length} de ${Ajustes.MAX_MEMORIA} caracteres.", AjustesConocimientoActivity::class.java)
        entrada("GitHub", if (Ajustes.githubRepo.isEmpty()) "Sin configurar." else "${Ajustes.githubRepo} · escritura ${if (!Ajustes.githubEscritura) "desactivada" else if (Ajustes.githubRamaPrincipal) "permitida, también en la rama principal" else "permitida"}.", AjustesGitHubActivity::class.java)
        entrada("Respuestas y adjuntos", "Temperatura, instrucciones del sistema, límites de texto y OCR.", AjustesRespuestasActivity::class.java)
        entrada("Modelos y rendimiento", "Dispositivo, motor (CPU/GPU), hilos, contexto y modelos descargados.", AjustesModelosActivity::class.java)
        entrada("Aspecto y avanzado", "Tema y tamaño del texto, conversaciones, registro de depuración y restablecer.", AjustesAvanzadoActivity::class.java)
    }
}
