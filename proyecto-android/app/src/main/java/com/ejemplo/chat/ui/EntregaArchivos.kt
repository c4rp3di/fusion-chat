package com.ejemplo.chat.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.os.Bundle
import android.text.SpannableString
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import com.ejemplo.chat.R
import com.ejemplo.chat.ia.Ajustes
import com.ejemplo.chat.ia.DebugLog
import com.ejemplo.chat.ia.MotorIA
import com.ejemplo.chat.ia.llama.LlamaCppModel
import com.ejemplo.chat.ia.llama.LlamaCppModelManager
import com.ejemplo.chat.ia.llama.LlamaCppNative
import com.ejemplo.chat.ia.llama.NativeLlamaCppTextEngine
import android.content.Intent
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Tarjetas de archivos entregados por el asistente y enlaces: guardar en el móvil, compartir y abrir en el navegador. */
class EntregaArchivos(private val act: AppCompatActivity) {
    private var pendiente: File? = null

    private val selectorGuardar = act.registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val f = pendiente
        pendiente = null
        if (uri != null && f != null) act.lifecycleScope.launch {
            val mensaje = try {
                withContext(Dispatchers.IO) {
                    val salida = act.contentResolver.openOutputStream(uri) ?: error("No se pudo escribir el archivo")
                    salida.use { o -> f.inputStream().use { it.copyTo(o) } }
                }
                "Guardado"
            } catch (e: Exception) {
                "No se pudo guardar: ${e.message ?: e.javaClass.simpleName}"
            }
            Toast.makeText(act, mensaje, Toast.LENGTH_LONG).show()
        }
    }

    /** Pregunta qué hacer con un archivo entregado (el nombre se valida: solo vale la carpeta de entregas). */
    fun ofrecer(nombre: String) {
        val f = com.ejemplo.chat.ia.Entregas.abrir(act, nombre)
        if (f == null) {
            Toast.makeText(act, "El archivo ya no está disponible", Toast.LENGTH_LONG).show()
            return
        }
        androidx.appcompat.app.AlertDialog.Builder(act)
            .setTitle(nombre)
            .setItems(arrayOf("Guardar en el móvil…", "Compartir o abrir con…")) { _, i ->
                if (i == 0) { pendiente = f; selectorGuardar.launch(nombre) } else compartir(f)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun compartir(f: File) {
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(act, "${act.packageName}.archivos", f)
            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"
            val envio = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            act.startActivity(Intent.createChooser(envio, "Compartir o abrir con…"))
        } catch (e: Exception) {
            Toast.makeText(act, "No se pudo compartir: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    /** Abre un enlace en el navegador, en una ventana nueva. */
    fun abrirEnlace(url: String) {
        try {
            act.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            )
        } catch (e: Exception) {
            Toast.makeText(act, "No hay ningún navegador para abrir el enlace", Toast.LENGTH_LONG).show()
        }
    }
}
