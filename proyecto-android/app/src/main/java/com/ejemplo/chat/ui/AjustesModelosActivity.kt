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

class AjustesModelosActivity : AjustesBase() {
    override val tituloPantalla = "Modelos y rendimiento"

    private val llamaManager by lazy { LlamaCppModelManager(this) }

    private val motorIA by lazy { MotorIA(this) }

    private fun seccionDispositivo() {
        titulo("Dispositivo")
        val mb = 1024L * 1024L
        val info = ActivityManager.MemoryInfo()
        (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        val ramTotal = info.totalMem / mb
        val ramLibre = info.availMem / mb
        val almacenLibre = try { StatFs(filesDir.path).availableBytes / mb } catch (_: Exception) { -1L }
        val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim() else Build.HARDWARE
        val cpu = try {
            if (LlamaCppNative.estaDisponible()) {
                Regex("([A-Za-z0-9_]+) = 1").findAll(LlamaCppNative.version()).map { it.groupValues[1] }.joinToString(", ")
            } else "motor nativo no disponible"
        } catch (e: Throwable) { "no disponible (${e.javaClass.simpleName})" }
        // Regla práctica: pesos del modelo + contexto + el resto de la app ≈ 1.2 × tamaño del GGUF + 1.5 GB de margen.
        val maxModeloMb = ((ramLibre - 1500) / 1.2).toLong().coerceAtLeast(0)
        anadir(etiqueta("${Build.MANUFACTURER} ${Build.MODEL} · $soc · Android ${Build.VERSION.RELEASE}"))
        anadir(nota(
            "RAM: $ramTotal MB en total, $ramLibre MB libres ahora\n" +
            "Almacenamiento libre para modelos: ${if (almacenLibre >= 0) "$almacenLibre MB" else "?"}\n" +
            "CPU (llama.cpp): $cpu\n" +
            "Recomendación: con la RAM libre actual caben modelos de hasta ≈ ${String.format(Locale.US, "%.1f", maxModeloMb / 1024.0)} GB " +
            "(archivo GGUF/LiteRT). Cierra otras apps para ganar margen."
        ))
        anadir(boton("Actualizar") { construir() })
    }


    private fun seccionRendimiento() {
        titulo("Rendimiento")
        deslizador("Hilos de CPU", 1, 8, 1, Ajustes.hilos, { "$it" },
            "Solo llama.cpp. Más hilos no siempre es más rápido: en móviles con núcleos grandes y pequeños suele ir mejor 3–5. Se aplica al recargar el modelo.") {
            Ajustes.hilos = it
        }
        val opcionesCtx = listOf(2048, 4096, 8192, 16384)
        val opcionesLite = listOf(4096, 6144, 8192, 12288, 16384)
        selector("Contexto de Gemma (LiteRT)", opcionesLite.map { "$it tokens" + if (it == 8192) " (recomendado)" else "" },
            opcionesLite.indexOf(Ajustes.contextoLiteRT).coerceAtLeast(0),
            "Cuánto cabe entre la conversación, las herramientas activas y la respuesta. Si sale «Se llenó el contexto», sube este valor o quita herramientas. Más contexto = más memoria. Se aplica al recargar el modelo.") {
            Ajustes.contextoLiteRT = opcionesLite[it]
        }
        val ctx = Ajustes.contexto
        selector("Tamaño de contexto", opcionesCtx.map { "$it tokens (≈ ${it * 112 / 1024} MB con Llama 3.2 3B · ${it * 64 / 1024} MB con el 1B)" },
            opcionesCtx.indexOf(ctx).coerceAtLeast(0),
            "Solo llama.cpp. Cuánto texto recuerda (conversación + adjuntos). Más contexto = más memoria y prompts más lentos. Se aplica al recargar el modelo.") {
            Ajustes.contexto = opcionesCtx[it]
        }
        selector("Motor de los modelos LiteRT (Gemma 4)", listOf("Automático (CPU)", "Solo CPU", "Solo GPU"), Ajustes.backendLiteRT,
            "La GPU puede ser más rápida, pero Gemma 4 puede equivocar cifras al usarla. Se aplica al recargar el modelo.") {
            Ajustes.backendLiteRT = it
        }
        val opcionesInact = listOf(0, 5, 15, 30)
        selector("Liberar el modelo de la memoria en segundo plano",
            listOf("Nunca", "Tras 5 min", "Tras 15 min", "Tras 30 min"), opcionesInact.indexOf(Ajustes.inactividadMin).coerceAtLeast(0),
            "Cuando sales de la app, el modelo se descarga de la RAM pasado ese tiempo y se vuelve a cargar al regresar.") {
            Ajustes.inactividadMin = opcionesInact[it]
        }
        interruptor("Mantener la pantalla encendida mientras genera", Ajustes.mantenerPantalla) { Ajustes.mantenerPantalla = it }
    }


    private fun seccionModelos() {
        titulo("Modelos y almacenamiento")
        interruptor("Descargar solo con WiFi", Ajustes.soloWifi) { Ajustes.soloWifi = it }
        val mb = 1024L * 1024L
        MotorIA.MODELOS.forEach { m ->
            val bajado = motorIA.modeloDescargado(m)
            filaModelo("${m.nombre}${if (m.vision) " · visión" else ""}", "${m.tamanoMb} MB", bajado,
                borrar = { motorIA.eliminarModelo(m) }, verificar = null)
        }
        LlamaCppModel.CATALOGO.forEach { g ->
            filaModelo(g.nombre, "${g.tamanoAproximadoMb} MB", llamaManager.modeloListo(g),
                borrar = { llamaManager.eliminarModelo(g) },
                verificar = {
                    lifecycleScope.launch {
                        Toast.makeText(this@AjustesModelosActivity, "Verificando… (calcula el SHA-256)", Toast.LENGTH_SHORT).show()
                        val r = llamaManager.verificarModelo(g)
                        AlertDialog.Builder(this@AjustesModelosActivity)
                            .setTitle(if (r.valido) "Modelo íntegro" else "Modelo no válido")
                            .setMessage(r.mensaje + "\nTamaño: ${r.tamanoBytes / mb} MB")
                            .setPositiveButton("Cerrar", null)
                            .show()
                    }
                })
        }
    }

    private fun filaModelo(nombre: String, tamano: String, descargado: Boolean, borrar: () -> Boolean, verificar: (() -> Unit)?) {
        anadir(etiqueta("$nombre · $tamano"))
        anadir(nota(if (descargado) "✓ Descargado en este móvil" else "No descargado (se descarga desde el selector de modelos del chat)"))
        if (descargado) {
            val b1 = boton("Borrar") {
                AlertDialog.Builder(this)
                    .setTitle("Borrar $nombre")
                    .setMessage("Se elimina el archivo del móvil y liberas $tamano. Tendrás que volver a descargarlo para usarlo.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Borrar") { _, _ ->
                        val ok = borrar()
                        resultado.putExtra(EXTRA_MODELOS_CAMBIADOS, true); publicar()
                        Toast.makeText(this, if (ok) "Borrado" else "No se pudo borrar", Toast.LENGTH_SHORT).show()
                        construir()
                    }
                    .show()
            }
            if (verificar != null) anadir(fila(b1, boton("Verificar integridad") { verificar() })) else anadir(b1)
        }
    }


    override fun construirPantalla() {
        seccionDispositivo()
        seccionRendimiento()
        seccionModelos()
    }
}
