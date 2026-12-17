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

/** Base de todas las pantallas de Ajustes: barra superior, contenedor con scroll y los componentes comunes. */
abstract class AjustesBase : AppCompatActivity() {

    companion object {
        const val EXTRA_ACCION = "accion"                       // "benchmark" | "adjuntar_log"
        const val EXTRA_CONVERSACIONES_BORRADAS = "conv_borradas"
        const val EXTRA_MODELOS_CAMBIADOS = "modelos_cambiados"
    }

    protected abstract val tituloPantalla: String
    protected abstract fun construirPantalla()

    protected lateinit var contenido: LinearLayout
    protected val resultado = Intent()

    protected fun construir() {
        contenido.removeAllViews()
        construirPantalla()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Ajustes.init(this)
        super.onCreate(savedInstanceState)
        DebugLog.init(this)
        publicar()

        val barra = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(12), dp(4))
        }
        barra.addView(MaterialButton(this).apply {
            text = "←"
            textSize = 20f
            contentDescription = "Volver"
            backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            setTextColor(colorAttr(android.R.attr.textColorPrimary))
            elevation = 0f
            stateListAnimator = null
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(60), dp(48)))
        barra.addView(TextView(this).apply {
            text = tituloPantalla
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(colorAttr(android.R.attr.textColorPrimary))
        })

        contenido = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(32))
        }
        val scroll = ScrollView(this).apply { addView(contenido) }
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorAttr(android.R.attr.colorBackground))
            addView(barra)
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(raiz)
        construir()
    }


    protected fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    protected fun colorAttr(attr: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return if (tv.resourceId != 0) ContextCompat.getColorStateList(this, tv.resourceId)?.defaultColor ?: tv.data else tv.data
    }

    protected fun publicar() = setResult(RESULT_OK, resultado)

    protected fun titulo(texto: String) = TextView(this).apply {
        text = texto
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(colorAttr(com.google.android.material.R.attr.colorPrimary))
        setPadding(0, dp(22), 0, dp(4))
        contenido.addView(this)
    }

    protected fun nota(texto: String): TextView = TextView(this).apply {
        text = texto
        textSize = 12f
        setTextColor(colorAttr(android.R.attr.textColorSecondary))
        setPadding(0, dp(2), 0, dp(6))
    }

    protected fun etiqueta(texto: String): TextView = TextView(this).apply {
        text = texto
        textSize = 15f
        setTextColor(colorAttr(android.R.attr.textColorPrimary))
    }

    protected fun boton(texto: String, accion: () -> Unit): MaterialButton =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = texto
            isAllCaps = false
            setOnClickListener { accion() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        }

    protected fun fila(vararg vistas: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        vistas.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }) }
    }

    protected fun anadir(vararg vistas: View) = vistas.forEach { contenido.addView(it) }

    protected fun interruptor(texto: String, valor: Boolean, ayuda: String? = null, alCambiar: (Boolean) -> Unit) {
        val sw = SwitchMaterial(this).apply {
            text = texto
            isChecked = valor
            textSize = 15f
            setOnCheckedChangeListener { _, v -> alCambiar(v) }
        }
        anadir(sw)
        if (ayuda != null) anadir(nota(ayuda))
    }

    /** Deslizador con valores enteros en pasos: [min]..[max] de [paso] en [paso]. */
    protected fun deslizador(texto: String, minimo: Int, maximo: Int, paso: Int, valor: Int, formato: (Int) -> String,
                           ayuda: String? = null, alCambiar: (Int) -> Unit) {
        val etiquetaValor = etiqueta("$texto: ${formato(valor)}")
        val pasos = (maximo - minimo) / paso
        val barra = SeekBar(this).apply {
            max = pasos
            progress = ((valor - minimo) / paso).coerceIn(0, pasos)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progreso: Int, usuario: Boolean) {
                    val v = minimo + progreso * paso
                    etiquetaValor.text = "$texto: ${formato(v)}"
                    if (usuario) alCambiar(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        anadir(etiquetaValor, barra)
        if (ayuda != null) anadir(nota(ayuda))
    }

    /** Botón que abre una lista de opciones y muestra la elegida. */
    protected fun selector(texto: String, opciones: List<String>, actual: Int, ayuda: String? = null, alElegir: (Int) -> Unit) {
        lateinit var b: MaterialButton
        b = boton("$texto: ${opciones.getOrElse(actual) { "elegir…" }}  ▾") {
            AlertDialog.Builder(this)
                .setTitle(texto)
                .setItems(opciones.toTypedArray()) { _, i ->
                    alElegir(i)
                    b.text = "$texto: ${opciones[i]}  ▾"
                }
                .show()
        }
        anadir(b)
        if (ayuda != null) anadir(nota(ayuda))
    }

}
