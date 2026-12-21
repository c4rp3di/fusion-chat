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

/** Transformaciones de texto de los mensajes: lo que ve el modelo, lo que ve el usuario y el Markdown de las burbujas. */
object FormatoMensajes {
    val regexAdjunto = Regex("\\[\\[ADJ:(.*?)\\]\\]\\n(.*?)\\n\\[\\[/ADJ\\]\\]\\n?", RegexOption.DOT_MATCHES_ALL)

    val regexEntrega = Regex("(?m)^📦 Archivo · .*$")

    val regexUsoHerramienta = Regex("(?m)^🔧 Herramienta · .*$")

    val regexImagen = Regex("\\[\\[IMG:(.*?)\\]\\]\\n?")

    /** Texto que ve el modelo: cada adjunto como bloque de código con su nombre. */
    fun paraModelo(guardado: String, omitirContenido: Boolean = false): String =
        guardado.replace(regexAdjunto) { m ->
            if (omitirContenido) "[Adjunto «${m.groupValues[1]}» omitido para ahorrar contexto]\n"
            else "Adjunto «${m.groupValues[1]}»:\n```\n${m.groupValues[2]}\n```\n\n"
        }.replace(regexImagen, "").trim()

    /** Texto que ve el usuario en la burbuja: chips compactos en vez del contenido de los adjuntos. */
    fun visibleDeUsuario(guardado: String): String =
        guardado.replace(regexAdjunto) { m ->
            val lineas = m.groupValues[2].count { it == '\n' } + 1
            "📎 ${m.groupValues[1]} ($lineas líneas)\n"
        }.replace(regexImagen, "🖼 imagen adjunta\n").trim()

    /** Los modelos "razonadores" (DeepSeek-R1, Gemma con razonamiento...) escriben su pensamiento entre <think>…</think>: se muestra solo la respuesta. */
    fun visibleDeRespuesta(texto: String, finalizado: Boolean): String {
        if (Ajustes.mostrarPensamiento && (texto.contains("<think>") || texto.contains("</think>"))) {
            return texto.replace("<think>", "💭 Razonamiento:\n").replace("</think>", "\n\n— Respuesta —\n").trim()
        }
        val cierre = texto.lastIndexOf("</think>")
        if (cierre >= 0) {
            val resp = texto.substring(cierre + "</think>".length).trimStart()
            return when {
                resp.isNotEmpty() -> resp
                finalizado -> "💭 El modelo terminó de pensar pero no escribió respuesta."
                else -> "💭 Pensando…"
            }
        }
        if (texto.contains("<think>")) {
            val palabras = texto.substringAfter("<think>").trim().split(Regex("\\s+")).count { it.isNotEmpty() }
            return if (finalizado) "💭 Se cortó mientras pensaba ($palabras palabras) y no llegó a responder. Prueba a repetir la pregunta."
                   else "💭 Pensando… ($palabras palabras)"
        }
        return texto
    }


    /** Quita de un mensaje del asistente las líneas 🔧 y 📦 que añade la app (el modelo no debe verlas). */
    fun limpiarMarcas(texto: String): String = texto.replace(regexUsoHerramienta, "").replace(regexEntrega, "").trim()

    fun markdown(original: String, alEnlace: (String) -> Unit, alArchivo: (String) -> Unit): SpannableString {
        val sinEnlaces = original.replace(Regex("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)")) {
            val (etiqueta, url) = it.destructured
            if (etiqueta.startsWith("http")) url else "$etiqueta ($url)"
        }
        val texto = sinEnlaces.replace(Regex("(?m)^([ \\t]*)\\*[ \\t]+"), "$1• ")
        val s = android.text.SpannableStringBuilder()
        var fin = 0
        Regex("\\*\\*(.+?)\\*\\*").findAll(texto).forEach {
            s.append(texto, fin, it.range.first)
            val inicio = s.length
            s.append(it.groupValues[1])
            s.setSpan(StyleSpan(Typeface.BOLD), inicio, s.length, 0)
            fin = it.range.last + 1
        }
        s.append(texto, fin, texto.length)
        // Enlaces pulsables: se abren en el navegador, en una ventana nueva.
        Regex("https?://[^\\s<>\"]+").findAll(s).forEach {
            val url = it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '»', '”', '*')
            if (url.length < 11) return@forEach
            val inicio = it.range.first
            s.setSpan(object : android.text.style.ClickableSpan() {
                override fun onClick(v: android.view.View) = alEnlace(url)
                override fun updateDrawState(ds: android.text.TextPaint) {
                    ds.isUnderlineText = true
                    ds.color = Color.parseColor("#4DB6AC")
                }
            }, inicio, inicio + url.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // Tarjetas de archivos entregados por el asistente.
        Regex("(?m)^📦 Archivo · (.+?) · .*$").findAll(s).forEach {
            val nombre = it.groupValues[1]
            s.setSpan(object : android.text.style.ClickableSpan() {
                override fun onClick(v: android.view.View) = alArchivo(nombre)
                override fun updateDrawState(ds: android.text.TextPaint) {
                    ds.isUnderlineText = true
                    ds.color = Color.parseColor("#4DB6AC")
                }
            }, it.range.first, it.range.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return SpannableString(s)
    }
}
