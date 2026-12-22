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

/** Conversaciones guardadas en disco: un JSON por conversación en filesDir/conversaciones y, opcional, un .title con su nombre. */
class AlmacenConversaciones(private val c: Context) {
    private val prefs get() = c.getSharedPreferences("chat_local", Context.MODE_PRIVATE)

    fun carpeta(): File = File(c.filesDir, "conversaciones").apply { mkdirs() }
    fun archivo(id: String): File = File(carpeta(), "$id.json")

    /** Archivos de conversación, de más reciente a más antiguo. */
    fun archivosOrdenados(): List<File> =
        carpeta().listFiles()?.filter { it.extension == "json" }?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** Id de la conversación activa; migra el historial de versiones antiguas si hace falta. */
    fun idActual(): String {
        val id = prefs.getString("sesion", null) ?: "actual"
        val viejo = File(c.filesDir, "chat_historial.json")
        if (!archivo(id).exists() && viejo.exists()) {
            try { archivo(id).writeText(viejo.readText()) } catch (_: Exception) {}
        }
        return id
    }

    fun fijarActual(id: String) { prefs.edit().putString("sesion", id).apply() }

    fun cargar(id: String): List<Pair<String, String>> = try {
        val arr = JSONArray(archivo(id).readText())
        (0 until arr.length()).map { i -> arr.getJSONObject(i).let { o -> o.getString("r") to o.getString("t") } }
    } catch (_: Exception) { emptyList() }

    fun guardar(id: String, mensajes: List<Pair<String, String>>) {
        val arr = JSONArray()
        mensajes.forEach { arr.put(JSONObject().put("r", it.first).put("t", it.second)) }
        archivo(id).writeText(arr.toString())
    }

    /** Título personalizado (archivo <id>.title), o null si no existe. */
    fun tituloGuardado(id: String): String? =
        File(carpeta(), "$id.title").takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    /** Guarda el título; vacío lo borra y vuelve al automático. */
    fun guardarTitulo(id: String, titulo: String) {
        val f = File(carpeta(), "$id.title")
        if (titulo.isBlank()) f.delete() else f.writeText(titulo.trim().take(60))
    }

    /** Apartados de la conversación (archivo <id>.apartados; la extensión evita que cuente como conversación). */
    fun cargarApartados(id: String): List<com.ejemplo.chat.ia.Apartado> {
        val f = File(carpeta(), "$id.apartados")
        return if (f.exists()) com.ejemplo.chat.ia.Apartados.deJson(f.readText()) else emptyList()
    }

    fun guardarApartados(id: String, lista: List<com.ejemplo.chat.ia.Apartado>) {
        val f = File(carpeta(), "$id.apartados")
        if (lista.isEmpty()) f.delete() else f.writeText(com.ejemplo.chat.ia.Apartados.aJson(lista))
    }

    fun borrar(id: String) {
        File(carpeta(), "$id.apartados").delete()
        archivo(id).delete()
        File(carpeta(), "$id.title").delete()
    }
}
