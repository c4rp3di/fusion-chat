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

class AjustesAvanzadoActivity : AjustesBase() {
    override val tituloPantalla = "Aspecto y avanzado"

    private fun seccionConversaciones() {
        titulo("Conversaciones y aspecto")
        val tamanos = listOf(13.5f, 15.5f, 17.5f, 19.5f)
        selector("Tamaño del texto", listOf("Pequeño", "Normal", "Grande", "Muy grande"),
            tamanos.indexOfFirst { it == Ajustes.tamanoTexto }.coerceAtLeast(1)) { Ajustes.tamanoTexto = tamanos[it] }
        selector("Tema", listOf("Según el sistema", "Claro", "Oscuro"), Ajustes.tema,
            "Cambiar el tema recarga la pantalla del chat y el modelo.") {
            Ajustes.tema = it
            AppCompatDelegate.setDefaultNightMode(Ajustes.modoNoche())
        }
        anadir(boton("Exportar la conversación actual (Markdown)") { exportarConversacion() })
        anadir(boton("Borrar todas las conversaciones") {
            AlertDialog.Builder(this)
                .setTitle("Borrar todas las conversaciones")
                .setMessage("Se eliminan todas las conversaciones guardadas en este móvil. No se puede deshacer.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Borrar todo") { _, _ ->
                    File(filesDir, "conversaciones").deleteRecursively()
                    File(filesDir, "chat_historial.json").delete()
                    getSharedPreferences("chat_local", Context.MODE_PRIVATE).edit().remove("sesion").apply()
                    resultado.putExtra(EXTRA_CONVERSACIONES_BORRADAS, true); publicar()
                    Toast.makeText(this, "Conversaciones borradas", Toast.LENGTH_SHORT).show()
                }
                .show()
        })
    }

    private fun seccionDepuracion() {
        titulo("Depuración")
        interruptor("Registro detallado de llama.cpp", Ajustes.logDetallado,
            "Añade al registro lo que cuenta llama.cpp al cargar un modelo (capas, memoria, contexto). Útil para diagnosticar; llena el registro más rápido.") {
            Ajustes.logDetallado = it
            LlamaCppNative.fijarNivelLog(it)
        }
        anadir(nota(DebugLog.resumen()))
        anadir(fila(boton("Ver registro") { verRegistro() }, boton("Copiar") {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("depuracion", DebugLog.resumen() + "\n\n" + DebugLog.read()))
            Toast.makeText(this, "Registro copiado", Toast.LENGTH_SHORT).show()
        }))
        anadir(fila(boton("Compartir") {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Registro de DevChat")
                putExtra(Intent.EXTRA_TEXT, DebugLog.resumen() + "\n\n" + DebugLog.read(200_000))
            }
            startActivity(Intent.createChooser(i, "Compartir registro"))
        }, boton("Borrar registro") {
            DebugLog.clear()
            Toast.makeText(this, "Registro borrado", Toast.LENGTH_SHORT).show()
            construir()
        }))
        anadir(boton("Adjuntar el registro a la conversación") {
            resultado.putExtra(EXTRA_ACCION, "adjuntar_log"); publicar(); finish()
        })
        anadir(nota("Para que el propio modelo analice el registro (se compacta y recorta según el límite de adjuntos)."))
        anadir(boton("Benchmark: medir tokens por segundo") {
            resultado.putExtra(EXTRA_ACCION, "benchmark"); publicar(); finish()
        })
        anadir(nota("Genera un texto corto con el modelo cargado y mide el primer token, la velocidad de generación y el procesado del prompt."))
    }

    private fun verRegistro() {
        val tv = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            setTextColor(colorAttr(android.R.attr.textColorPrimary))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            text = DebugLog.resumen() + "\n\n" + DebugLog.read().ifBlank { "(sin registros)" }
        }
        val sv = ScrollView(this).apply { addView(tv); post { fullScroll(View.FOCUS_DOWN) } }
        AlertDialog.Builder(this)
            .setTitle("Registro de depuración")
            .setView(sv)
            .setPositiveButton("Cerrar", null)
            .show()
    }


    private fun exportarConversacion() {
        val id = getSharedPreferences("chat_local", Context.MODE_PRIVATE).getString("sesion", null)
        val f = if (id != null) File(File(filesDir, "conversaciones"), "$id.json") else null
        if (f == null || !f.isFile) { Toast.makeText(this, "No hay conversación que exportar", Toast.LENGTH_SHORT).show(); return }
        val adj = Regex("\\[\\[ADJ:(.*?)\\]\\]\\n(.*?)\\n\\[\\[/ADJ\\]\\]\\n?", RegexOption.DOT_MATCHES_ALL)
        val img = Regex("\\[\\[IMG:(.*?)\\]\\]\\n?")
        val md = StringBuilder("# Conversación DevChat\n\n")
        try {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val t = o.getString("t")
                if (o.getString("r") == "u") {
                    val limpio = t.replace(adj) { m -> "_📎 ${m.groupValues[1]}_\n" }.replace(img, "_🖼 imagen adjunta_\n").trim()
                    md.append("**Tú:**\n\n").append(limpio).append("\n\n")
                } else {
                    md.append("**DevChat:**\n\n").append(t.trim()).append("\n\n")
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo leer la conversación", Toast.LENGTH_SHORT).show(); return
        }
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Conversación DevChat")
            putExtra(Intent.EXTRA_TEXT, md.toString())
        }
        startActivity(Intent.createChooser(i, "Exportar conversación"))
    }

    override fun construirPantalla() {
        seccionConversaciones()
        seccionDepuracion()
        contenido.addView(boton("Restablecer todos los ajustes") {
            AlertDialog.Builder(this)
                .setTitle("Restablecer ajustes")
                .setMessage("Se vuelve a los valores por defecto. No se borran modelos ni conversaciones.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Restablecer") { _, _ ->
                    Ajustes.restablecer()
                    LlamaCppNative.fijarNivelLog(false)
                    AppCompatDelegate.setDefaultNightMode(Ajustes.modoNoche())
                    construir()
                }
                .show()
        })
    }
}
