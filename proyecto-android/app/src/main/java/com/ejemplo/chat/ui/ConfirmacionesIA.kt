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

/** Diálogo con el que el usuario acepta o rechaza lo que el asistente quiere guardar, cambiar o hacer en GitHub. */
class ConfirmacionesIA(private val act: AppCompatActivity) {
    /** Se llama desde el hilo de una herramienta (no el principal) y espera hasta 90 s la respuesta; si no hay, es un «no». */
    fun pedir(titulo: String, texto: String): Boolean {
        val respuesta = java.util.concurrent.CompletableFuture<Boolean>()
        var dialogo: androidx.appcompat.app.AlertDialog? = null
        act.runOnUiThread {
            if (act.isFinishing || act.isDestroyed) {
                respuesta.complete(false)
            } else {
                dialogo = androidx.appcompat.app.AlertDialog.Builder(act)
                    .setTitle(titulo)
                    .setMessage(texto)
                    .setCancelable(false)
                    .setPositiveButton(if ("GitHub" in titulo) "Confirmar" else if ("cambio" in titulo) "Aplicar a la copia" else "Guardar") { _, _ -> respuesta.complete(true) }
                    .setNegativeButton("No") { _, _ -> respuesta.complete(false) }
                    .show()
            }
        }
        return try {
            respuesta.get(90, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Exception) {
            act.runOnUiThread { dialogo?.dismiss() }
            false
        }
    }
}
