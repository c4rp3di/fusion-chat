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

/** Lectura y preparación de adjuntos: nombre, texto (con límite de tamaño), recorte para el contexto, reducción de imágenes y OCR. */
class ProcesadorAdjuntos(private val c: Context) {
    /** Reconocedor de texto en el dispositivo (ML Kit, alfabeto latino: español/inglés...). Se crea al usarlo. */
    private val reconocedor by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    fun nombreDe(uri: Uri): String = try {
        c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
            if (cur.moveToFirst()) cur.getString(0) else null
        } ?: uri.lastPathSegment ?: "archivo"
    } catch (_: Exception) { uri.lastPathSegment ?: "archivo" }

    /** Lee un archivo como texto (UTF-8, o Latin-1 si no es UTF-8 válido). Rechaza binarios. Máx. 3 MB. */
    fun leerTexto(uri: Uri): Pair<String, Boolean> {
        val max = 3 * 1024 * 1024
        val salida = java.io.ByteArrayOutputStream()
        var cortado = false
        c.contentResolver.openInputStream(uri)?.use { entrada ->
            val tmp = ByteArray(8192)
            var total = 0
            while (true) {
                val n = entrada.read(tmp)
                if (n < 0) break
                if (total + n > max) { salida.write(tmp, 0, max - total); cortado = true; break }
                salida.write(tmp, 0, n)
                total += n
            }
        } ?: throw IllegalStateException("No se pudo abrir el archivo")
        val bytes = salida.toByteArray()
        if (bytes.isEmpty()) throw IllegalStateException("El archivo está vacío")
        if (bytes.take(4096).any { it == 0.toByte() }) throw IllegalStateException("Eso no parece un archivo de texto (es binario).")
        val texto = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            if (cortado) String(bytes, Charsets.UTF_8) else String(bytes, Charsets.ISO_8859_1)
        }
        return texto to cortado
    }

    /**
     * Prepara un texto (log, código, OCR) para el contexto: colapsa líneas idénticas consecutivas (los logs repiten mucho),
     * acorta líneas enormes y, si aún no cabe, conserva el principio (30 %) y el final (70 %), que es donde suelen estar los errores.
     * Devuelve el texto y si hubo que recortar por el medio.
     */
    fun ajustar(original: String, limite: Int): Pair<String, Boolean> {
        val sb = StringBuilder()
        val colapsar = Ajustes.compactarRepetidas
        var anterior: String? = null
        var repes = 0
        fun volcar() {
            val a = anterior ?: return
            sb.append(a)
            if (repes > 1) sb.append("  (×$repes)")
            sb.append('\n')
        }
        for (linea in original.lineSequence()) {
            val l = (if (linea.length > 300) linea.take(300) + "…" else linea).trimEnd()
            if (colapsar && l == anterior) repes++ else { volcar(); anterior = l; repes = 1 }
        }
        volcar()
        val t = sb.toString().trimEnd()
        if (t.length <= limite) return t to false
        val cabeza = (limite * Ajustes.recorteCabeza / 100.0).toInt()
        val cola = limite - cabeza
        val omitidas = t.substring(cabeza, t.length - cola).count { it == '\n' }
        return (t.take(cabeza) + "\n[… recortado: ~$omitidas líneas omitidas …]\n" + t.takeLast(cola)) to true
    }

    suspend fun ocr(ruta: String): String = suspendCancellableCoroutine { cont ->
        val imagen = InputImage.fromFilePath(c, Uri.fromFile(File(ruta)))
        reconocedor.process(imagen)
            .addOnSuccessListener { r -> if (cont.isActive) cont.resume(r.text) }
            .addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
    }

    /** Copia la imagen (máx. 1280 px, con la rotación EXIF aplicada) a c.filesDir/adjuntos para OCR, visión y "Regenerar". */
    fun reducirImagen(uri: Uri): String? {
        val limites = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, limites) }
        if (limites.outWidth <= 0 || limites.outHeight <= 0) return null
        var muestra = 1
        while (maxOf(limites.outWidth, limites.outHeight) / muestra > Ajustes.imagenMaxPx) muestra *= 2
        val opciones = android.graphics.BitmapFactory.Options().apply { inSampleSize = muestra }
        val bmp = c.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opciones) } ?: return null
        val orientacion = try {
            c.contentResolver.openInputStream(uri)?.use {
                android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
            } ?: android.media.ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) { android.media.ExifInterface.ORIENTATION_NORMAL }
        val grados = when (orientacion) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val final = if (grados != 0f) {
            android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, android.graphics.Matrix().apply { postRotate(grados) }, true)
        } else bmp
        val dir = File(c.filesDir, "adjuntos").apply { mkdirs() }
        val f = File(dir, "img-${System.currentTimeMillis()}.jpg")
        java.io.FileOutputStream(f).use { final.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
        return f.absolutePath
    }

    // ───────────────────────── Conversación ─────────────────────────

}
