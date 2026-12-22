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

class AjustesRespuestasActivity : AjustesBase() {
    override val tituloPantalla = "Respuestas y adjuntos"

    private fun seccionGeneracion() {
        titulo("Generación")
        deslizador("Máximo de tokens por respuesta", 256, 4096, 256, Ajustes.maxTokens, { "$it" },
            "Solo llama.cpp (Llama 3.2). Las respuestas largas (código completo) necesitan más tokens; si se cortan, sube este valor.") {
            Ajustes.maxTokens = it
        }
        deslizador("Temperatura", 10, 150, 5, (Ajustes.temperatura * 100).toInt(), { String.format(Locale.US, "%.2f", it / 100f) },
            "Solo llama.cpp. Más baja = más estable y repetitiva; más alta = más creativa. Para código y logs, 0.2–0.5; para chatear, 0.6–0.8.") {
            Ajustes.temperatura = it / 100f
        }
        deslizador("Top-p", 50, 100, 5, (Ajustes.topP * 100).toInt(), { String.format(Locale.US, "%.2f", it / 100f) },
            "Solo llama.cpp. Limita las palabras candidatas a las más probables.") {
            Ajustes.topP = it / 100f
        }
        deslizador("Penalización de repetición", 100, 130, 1, (Ajustes.penalizacion * 100).toInt(), { String.format(Locale.US, "%.2f", it / 100f) },
            "Solo llama.cpp. 1.00 = sin penalización. Súbela un poco si el modelo se repite en bucle.") {
            Ajustes.penalizacion = it / 100f
        }
        interruptor("Mostrar el razonamiento (<think>)", Ajustes.mostrarPensamiento,
            "Los modelos que razonan escriben primero su pensamiento. Desactivado: solo ves la respuesta.") { Ajustes.mostrarPensamiento = it }

        interruptor("Usar instrucciones del sistema", Ajustes.usarSistema,
            "Se añaden al principio de cada conversación nueva (van dentro del primer mensaje). Por defecto pide responder siempre en español.") { Ajustes.usarSistema = it }
        val et = EditText(this).apply {
            setText(Ajustes.promptSistema)
            hint = "Instrucciones fijas para el modelo…"
            minLines = 3
            maxLines = 8
            textSize = 13f
            gravity = android.view.Gravity.TOP
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { Ajustes.promptSistema = s?.toString() ?: "" }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        anadir(et)
        selector("Plantilla de instrucciones", Ajustes.PLANTILLAS.map { it.first }, -1,
            "Rellena el cuadro de arriba con un ejemplo. Puedes editarlo después.") { i ->
            et.setText(Ajustes.PLANTILLAS[i].second)
            if (i > 0) Ajustes.usarSistema = true
            construir()
        }
    }


    private fun seccionAdjuntos() {
        titulo("Adjuntos")
        interruptor("Límite de caracteres automático", Ajustes.limiteAuto,
            "Automático: 10 000 caracteres (≈ 3 500 tokens), pensado para el contexto de 8192. Desactívalo para elegir tú el límite.") {
            Ajustes.limiteAuto = it
            construir()
        }
        if (!Ajustes.limiteAuto) {
            deslizador("Límite de caracteres por mensaje", 2_000, 40_000, 1_000, Ajustes.limiteManual, { "$it" },
                "Si el texto no cabe en el contexto del modelo, la respuesta puede fallar o cortarse.") { Ajustes.limiteManual = it }
        }
        deslizador("Al recortar, conservar al principio", 0, 100, 5, Ajustes.recorteCabeza, { "$it %" },
            "El resto del límite se conserva al final. En los logs los errores suelen estar al final: 30 % es un buen valor.") { Ajustes.recorteCabeza = it }
        interruptor("Compactar líneas repetidas (×N)", Ajustes.compactarRepetidas,
            "Los logs repiten mucho las mismas líneas; así caben más líneas distintas.") { Ajustes.compactarRepetidas = it }
        selector("Reconocimiento de texto (OCR) en imágenes",
            listOf("Siempre", "Solo si el modelo no ve imágenes"), if (Ajustes.ocrSiempre) 0 else 1,
            "Con Gemma 4 el modelo ve la imagen; el OCR añade el texto exacto y suele ayudar con capturas de errores.") {
            Ajustes.ocrSiempre = it == 0
        }
        val opcionesPx = listOf(800, 1280, 1600, 2048)
        selector("Tamaño máximo de la imagen", opcionesPx.map { "$it px" }, opcionesPx.indexOf(Ajustes.imagenMaxPx).coerceAtLeast(0),
            "Más píxeles = OCR más preciso en capturas con letra pequeña, pero más lento.") {
            Ajustes.imagenMaxPx = opcionesPx[it]
        }
        anadir(boton("Borrar imágenes adjuntas guardadas") {
            val dir = File(filesDir, "adjuntos")
            val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            dir.deleteRecursively()
            Toast.makeText(this, "Liberados ${bytes / 1024} KB", Toast.LENGTH_SHORT).show()
        })
        anadir(nota("Las conversaciones antiguas que usaron esas imágenes ya no podrán volver a enviarlas a un modelo con visión."))
    }


    private fun seccionContexto() {
        titulo("Contexto")
        interruptor("Compactar el contexto automáticamente", Ajustes.compactarContexto,
            "Cuando la conversación se acerca al límite del modelo, los mensajes más antiguos dejan de enviarse al modelo (siguen en tu chat) y se recortan los resultados muy largos de las herramientas. Vale para Gemma y para Llama.") {
            Ajustes.compactarContexto = it
        }
        interruptor("Crear apartados al compactar", Ajustes.apartados,
            "Los mensajes que salen del contexto se agrupan en apartados: un resumen sin inventar nada (preguntas, archivos, herramientas, cifras) y un enlace a los mensajes originales. El modelo ve un índice y, si preguntas por algo de un apartado, la app abre el enlace.") {
            Ajustes.apartados = it
        }
        interruptor("Recuperar datos de mensajes antiguos", Ajustes.recuperarOmitido,
            "Si tu pregunta se parece a algo que quedó fuera del contexto, la app añade unos fragmentos de esa parte de la conversación al mensaje. Lo hace la app, así que funciona con cualquier modelo.") {
            Ajustes.recuperarOmitido = it
        }
    }

    override fun construirPantalla() {
        seccionContexto()
        seccionGeneracion()
        seccionAdjuntos()
    }
}
