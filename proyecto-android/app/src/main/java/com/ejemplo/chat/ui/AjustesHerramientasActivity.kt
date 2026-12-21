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

class AjustesHerramientasActivity : AjustesBase() {
    override val tituloPantalla = "Herramientas"

    private val selectorExportar = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) lifecycleScope.launch {
            val mensaje = try {
                withContext(Dispatchers.IO) {
                    val salida = contentResolver.openOutputStream(uri) ?: error("No se pudo escribir el archivo")
                    "Exportado con ${com.ejemplo.chat.ia.Proyecto.exportar(this@AjustesHerramientasActivity, salida)} archivos cambiados."
                }
            } catch (e: Exception) {
                DebugLog.log("PROYECTO", "⚠ exportar: ${e.javaClass.simpleName}: ${e.message}")
                "Error al exportar: ${e.message ?: e.javaClass.simpleName}"
            }
            Toast.makeText(this@AjustesHerramientasActivity, mensaje, Toast.LENGTH_LONG).show()
        }
    }

    override fun construirPantalla() {
        anadir(nota("Solo los modelos Gemma usan herramientas. Cuantas más haya activas, más fácil es que el modelo elija mal y más contexto gasta: elige el perfil que necesites."))
        val nombres = Perfiles.TODOS.map { it.nombre } + "Personalizado"
        val actual = Perfiles.actual().let { if (it < 0) nombres.lastIndex else it }
        selector("Perfil", nombres, actual, Perfiles.TODOS.getOrNull(actual)?.descripcion ?: "Has activado o desactivado herramientas a mano.") { i ->
            if (i < Perfiles.TODOS.size) { Perfiles.aplicar(Perfiles.TODOS[i]); construir() }
        }
        val coste = Perfiles.costeTokens(Ajustes.proyecto.isNotEmpty(), com.ejemplo.chat.ia.GitHub.configurado(this))
        val contexto = Ajustes.contextoLiteRT
        anadir(nota("Las herramientas activas ocupan unos $coste tokens de los $contexto de contexto (${coste * 100 / contexto} %)." +
            if (coste * 100 / contexto > 35) " Es mucho: quedará poco sitio para la conversación. Reduce el perfil o sube el contexto en Modelos y rendimiento." else ""))
        titulo("Herramientas activas")
        interruptor("Calculadora", Ajustes.herramientaCalculadora) { Ajustes.herramientaCalculadora = it }
        interruptor("Fecha y hora", Ajustes.herramientaFecha) { Ajustes.herramientaFecha = it }
        interruptor("Buscar y leer en internet", Ajustes.herramientaWeb,
            "Necesita internet. Las búsquedas van a DuckDuckGo y cada web verá tu dirección IP.") { Ajustes.herramientaWeb = it }
        interruptor("Conocimiento", Ajustes.herramientaConocimiento,
            "Consultar por partes los documentos guardados (Ajustes › Conocimiento y memoria).") { Ajustes.herramientaConocimiento = it }
        interruptor("Memoria y notas", Ajustes.memoriaActiva,
            "Recordar datos entre conversaciones, guardar notas y buscar en conversaciones anteriores.") { Ajustes.memoriaActiva = it }
        interruptor("Entregar archivos en el chat", Ajustes.herramientaEntrega,
            "El asistente puede dejar en el chat archivos o el ZIP del proyecto, para guardarlos o compartirlos.") { Ajustes.herramientaEntrega = it }
        interruptor("GitHub", Ajustes.githubHerramientas,
            "Ver compilaciones y, si lo permites, subir ramas. Se configura en Ajustes › GitHub.") { Ajustes.githubHerramientas = it }
        titulo("Proyecto abierto")
        if (Ajustes.proyecto.isNotEmpty()) {
            anadir(nota("Proyecto abierto: ${Ajustes.proyecto}"))
            val cambios = com.ejemplo.chat.ia.Proyecto.resumenCambios(this)
            if (cambios.isNotEmpty()) {
                anadir(nota("Cambios aceptados en la copia (el ZIP original no se toca):\n" + cambios.joinToString("\n")))
                anadir(boton("Exportar el proyecto con los cambios") { selectorExportar.launch("proyecto_modificado.zip") })
                anadir(boton("Descartar los cambios") {
                    AlertDialog.Builder(this).setMessage("¿Descartar ${cambios.size} cambios?")
                        .setPositiveButton("Descartar") { _, _ -> com.ejemplo.chat.ia.Proyecto.descartarCambios(this); construir() }
                        .setNegativeButton("Cancelar", null).show()
                })
            }
            anadir(boton("Cerrar proyecto") {
                com.ejemplo.chat.ia.Proyecto.cerrar(this)
                Ajustes.proyecto = ""
                construir()
            })
        } else anadir(nota("Para abrir un proyecto, adjunta un archivo .zip desde el chat."))
    }
}
