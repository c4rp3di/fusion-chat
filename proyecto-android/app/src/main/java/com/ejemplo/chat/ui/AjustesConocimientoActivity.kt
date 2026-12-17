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

class AjustesConocimientoActivity : AjustesBase() {
    override val tituloPantalla = "Conocimiento y memoria"

    private val selectorConocimiento = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) importarConocimiento(uris)
    }

    private fun importarConocimiento(uris: List<android.net.Uri>) {
        Toast.makeText(this, "Importando…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            var docs = 0; var partes = 0; var omitidos = 0
            val errores = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                uris.forEach { u ->
                    try {
                        val r = Conocimiento.importar(this@AjustesConocimientoActivity, u)
                        docs += r.documentos; partes += r.partes; omitidos += r.omitidos
                    } catch (e: Exception) {
                        errores.add(e.message ?: e.javaClass.simpleName)
                        DebugLog.log("CONOC", "⚠ importación: ${e.javaClass.simpleName}: ${e.message}")
                    }
                }
            }
            val resumen = "Añadidos $docs documentos ($partes partes)" +
                (if (omitidos > 0) " · omitidos $omitidos (binarios, muy grandes o de más)" else "") +
                (if (errores.isNotEmpty()) "\n" + errores.first() else "")
            Toast.makeText(this@AjustesConocimientoActivity, resumen, Toast.LENGTH_LONG).show()
            construir()
        }
    }

    private fun seccionConocimiento() {
        titulo("Conocimiento")
        val (docs, partes) = Conocimiento.resumen(this)
        anadir(nota("Archivos largos, proyectos o notas que el asistente puede consultar por partes en cualquier conversación. Se guardan solo en este móvil. Solo Gemma."))
        anadir(nota("$docs documentos · $partes partes"))
        anadir(boton("Añadir archivos o ZIP") { selectorConocimiento.launch(arrayOf("*/*")) })
        anadir(boton("Nueva nota") { dialogoNuevaNota() })
        if (docs > 0) {
            anadir(boton("Ver y editar documentos…") { dialogoDocumentos() })
            anadir(boton("Quitar varios…") { dialogoQuitarConocimiento() })
        }
    }

    private fun dialogoDocumentos() {
        val dp = resources.displayMetrics.density
        val filtro = EditText(this).apply { hint = "Filtrar por nombre"; setSingleLine() }
        val lista = android.widget.ListView(this)
        var docs = emptyList<Conocimiento.Doc>()
        fun refrescar() {
            docs = Conocimiento.listarDocs(this, filtro.text.toString(), 200)
            lista.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, docs.map { "${it.nombre} (${it.partes})" })
        }
        filtro.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) = refrescar()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        refrescar()
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), 0)
            addView(filtro)
            addView(lista, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (360 * dp).toInt()))
        }
        val dialogo = AlertDialog.Builder(this).setTitle("Conocimiento").setView(caja).setNegativeButton("Cerrar", null).create()
        lista.setOnItemClickListener { _, _, i, _ -> dialogo.dismiss(); dialogoDocumento(docs[i]) }
        dialogo.show()
    }

    private fun dialogoDocumento(doc: Conocimiento.Doc) {
        val limite = 100_000
        val completo = try { Conocimiento.leerCompleto(this, doc.id) } catch (e: Exception) {
            Toast.makeText(this, "No se pudo leer: ${e.message}", Toast.LENGTH_LONG).show(); return
        }
        val editable = completo.length <= limite
        val campo = EditText(this).apply {
            setText(completo.take(limite))
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 12f
            gravity = android.view.Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            if (!editable) keyListener = null
        }
        val dp = resources.displayMetrics.density
        val caja = android.widget.ScrollView(this).apply {
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), 0)
            addView(campo)
        }
        val generador = AlertDialog.Builder(this)
            .setTitle(doc.nombre + if (editable) "" else " (solo lectura: primeros $limite caracteres)")
            .setView(caja)
            .setNegativeButton("Cerrar", null)
            .setNeutralButton("Borrar") { _, _ ->
                AlertDialog.Builder(this).setMessage("¿Borrar «${doc.nombre}»?")
                    .setPositiveButton("Borrar") { _, _ -> Conocimiento.borrar(this, listOf(doc.id)); construir() }
                    .setNegativeButton("Cancelar", null).show()
            }
        if (editable) generador.setPositiveButton("Guardar") { _, _ ->
            try {
                val partes = Conocimiento.anadirTexto(this, doc.nombre, campo.text.toString())
                Toast.makeText(this, "Guardado ($partes partes)", Toast.LENGTH_SHORT).show()
                construir()
            } catch (e: Exception) {
                Toast.makeText(this, "No se pudo guardar: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
        generador.show()
    }

    private fun dialogoNuevaNota() {
        val dp = resources.displayMetrics.density
        val titulo = EditText(this).apply { hint = "Título"; setSingleLine() }
        val texto = EditText(this).apply {
            hint = "Contenido"
            minLines = 6
            gravity = android.view.Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(titulo); addView(texto)
        }
        AlertDialog.Builder(this).setTitle("Nueva nota").setView(caja)
            .setPositiveButton("Guardar") { _, _ ->
                val t = titulo.text.toString().replace(Regex("[/\\\\\n]"), " ").trim().take(80)
                try {
                    require(t.isNotEmpty() && texto.text.isNotBlank()) { "faltan el título o el contenido" }
                    Conocimiento.anadirTexto(this, "Notas/$t", texto.text.toString())
                    construir()
                } catch (e: Exception) {
                    Toast.makeText(this, "No se pudo guardar: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun dialogoQuitarConocimiento() {
        val lista = Conocimiento.listarDocs(this)
        val marcados = BooleanArray(lista.size)
        AlertDialog.Builder(this)
            .setTitle("Quitar documentos")
            .setMultiChoiceItems(lista.map { "${it.nombre} (${it.partes})" }.toTypedArray(), marcados) { _, i, v -> marcados[i] = v }
            .setPositiveButton("Quitar") { _, _ ->
                Conocimiento.borrar(this, lista.filterIndexed { i, _ -> marcados[i] }.map { it.id })
                construir()
            }
            .setNeutralButton("Quitar todo") { _, _ -> Conocimiento.vaciar(this); construir() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun seccionMemoria() {
        titulo("Memoria")
        anadir(nota("Datos breves que el asistente recuerda en todas las conversaciones nuevas, y notas que puede guardar y consultar después. Se guardan solo en este móvil. Los modelos Gemma pueden añadirlos; todos los modelos los leen."))
        interruptor("Pedir confirmación antes de guardar", Ajustes.confirmarMemoria,
            "Recomendado: una página web o un documento podrían intentar que el asistente guarde datos falsos.") { Ajustes.confirmarMemoria = it }
        anadir(nota("Memoria: ${Ajustes.memoria.length} de ${Ajustes.MAX_MEMORIA} caracteres. Las notas están en Conocimiento, con el nombre «Notas/…»."))
        anadir(boton("Ver y editar la memoria") { dialogoMemoria() })
    }

    private fun dialogoMemoria() {
        val dp = resources.displayMetrics.density
        val campo = EditText(this).apply {
            setText(Ajustes.memoria)
            hint = "Un dato por línea. Ejemplo: - Prefiero respuestas cortas"
            minLines = 6
            gravity = android.view.Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val caja = LinearLayout(this).apply {
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(campo, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle("Memoria (máx. ${Ajustes.MAX_MEMORIA} caracteres)")
            .setView(caja)
            .setPositiveButton("Guardar") { _, _ ->
                val texto = campo.text.toString().trim()
                if (texto.length > Ajustes.MAX_MEMORIA) Toast.makeText(this, "Demasiado largo: se han guardado los primeros ${Ajustes.MAX_MEMORIA} caracteres", Toast.LENGTH_LONG).show()
                Ajustes.memoria = texto
                construir()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    override fun construirPantalla() {
        seccionConocimiento()
        seccionMemoria()
    }
}
