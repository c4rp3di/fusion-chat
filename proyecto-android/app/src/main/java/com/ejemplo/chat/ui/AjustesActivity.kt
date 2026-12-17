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
import org.json.JSONArray
import java.io.File
import java.util.Locale

/**
 * Pantalla de Ajustes. Todo se guarda al instante en [Ajustes]. Algunas acciones (benchmark, adjuntar el registro,
 * conversaciones borradas, modelos borrados) se comunican al chat con el resultado de la actividad.
 */
class AjustesActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ACCION = "accion"                       // "benchmark" | "adjuntar_log"
        const val EXTRA_CONVERSACIONES_BORRADAS = "conv_borradas"
        const val EXTRA_MODELOS_CAMBIADOS = "modelos_cambiados"
    }

    private lateinit var contenido: LinearLayout
    private val resultado = Intent()
    private val llamaManager by lazy { LlamaCppModelManager(this) }
    private val motorIA by lazy { MotorIA(this) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun colorAttr(attr: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return if (tv.resourceId != 0) ContextCompat.getColorStateList(this, tv.resourceId)?.defaultColor ?: tv.data else tv.data
    }

    private fun publicar() = setResult(RESULT_OK, resultado)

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
            text = "Ajustes"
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

    // ───────────────────────── Construcción ─────────────────────────

    private fun construir() {
        contenido.removeAllViews()
        seccionDispositivo()
        seccionGeneracion()
        seccionHerramientas()
        seccionConocimiento()
        seccionGitHub()
        seccionMemoria()
        seccionRendimiento()
        seccionAdjuntos()
        seccionModelos()
        seccionDepuracion()
        seccionConversaciones()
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

    private fun titulo(texto: String) = TextView(this).apply {
        text = texto
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(colorAttr(com.google.android.material.R.attr.colorPrimary))
        setPadding(0, dp(22), 0, dp(4))
        contenido.addView(this)
    }

    private fun nota(texto: String): TextView = TextView(this).apply {
        text = texto
        textSize = 12f
        setTextColor(colorAttr(android.R.attr.textColorSecondary))
        setPadding(0, dp(2), 0, dp(6))
    }

    private fun etiqueta(texto: String): TextView = TextView(this).apply {
        text = texto
        textSize = 15f
        setTextColor(colorAttr(android.R.attr.textColorPrimary))
    }

    private fun boton(texto: String, accion: () -> Unit): MaterialButton =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = texto
            isAllCaps = false
            setOnClickListener { accion() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        }

    private fun fila(vararg vistas: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        vistas.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }) }
    }

    private fun anadir(vararg vistas: View) = vistas.forEach { contenido.addView(it) }

    private fun interruptor(texto: String, valor: Boolean, ayuda: String? = null, alCambiar: (Boolean) -> Unit) {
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
    private fun deslizador(texto: String, minimo: Int, maximo: Int, paso: Int, valor: Int, formato: (Int) -> String,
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
    private fun selector(texto: String, opciones: List<String>, actual: Int, ayuda: String? = null, alElegir: (Int) -> Unit) {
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

    // ───────────────────────── 1. Dispositivo ─────────────────────────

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

    // ───────────────────────── 2. Generación ─────────────────────────

    private val selectorConocimiento = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) importarConocimiento(uris)
    }

    private val selectorExportar = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) lifecycleScope.launch {
            val mensaje = try {
                withContext(Dispatchers.IO) {
                    val salida = contentResolver.openOutputStream(uri) ?: error("No se pudo escribir el archivo")
                    "Exportado con ${com.ejemplo.chat.ia.Proyecto.exportar(this@AjustesActivity, salida)} archivos cambiados."
                }
            } catch (e: Exception) {
                DebugLog.log("PROYECTO", "⚠ exportar: ${e.javaClass.simpleName}: ${e.message}")
                "Error al exportar: ${e.message ?: e.javaClass.simpleName}"
            }
            Toast.makeText(this@AjustesActivity, mensaje, Toast.LENGTH_LONG).show()
        }
    }

    private fun importarConocimiento(uris: List<android.net.Uri>) {
        Toast.makeText(this, "Importando…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            var docs = 0; var partes = 0; var omitidos = 0
            val errores = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                uris.forEach { u ->
                    try {
                        val r = Conocimiento.importar(this@AjustesActivity, u)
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
            Toast.makeText(this@AjustesActivity, resumen, Toast.LENGTH_LONG).show()
            construir()
        }
    }

    private fun seccionConocimiento() {
        titulo("Conocimiento")
        val (docs, partes) = Conocimiento.resumen(this)
        anadir(nota("Archivos largos, proyectos o notas que el asistente puede consultar por partes en cualquier conversación. Se guardan solo en este móvil. Solo Gemma."))
        interruptor("Usar el conocimiento", Ajustes.herramientaConocimiento) { Ajustes.herramientaConocimiento = it }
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

    private fun seccionMemoria() {
        titulo("Memoria")
        anadir(nota("Datos breves que el asistente recuerda en todas las conversaciones nuevas, y notas que puede guardar y consultar después. Se guardan solo en este móvil. Los modelos Gemma pueden añadirlos; todos los modelos los leen."))
        interruptor("Usar memoria y notas", Ajustes.memoriaActiva) { Ajustes.memoriaActiva = it }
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

    private fun seccionGitHub() {
        titulo("GitHub (solo lectura)")
        anadir(nota("Crea en GitHub un token «fine-grained» limitado a ese repositorio. Para leer y ver compilaciones: Contents y Actions en «Read-only». Para escribir: Contents, Pull requests y Actions en «Read and write». No des el permiso «Workflows»: así no podrá modificar tus workflows. El token se guarda cifrado y el modelo nunca lo ve."))
        interruptor("Permitir escribir en GitHub", Ajustes.githubEscritura,
            "Ramas nuevas devchat/…, pull requests y lanzar workflows, siempre con tu confirmación. Nunca la rama principal ni fusionar.") { Ajustes.githubEscritura = it }
        val listo = com.ejemplo.chat.ia.GitHub.configurado(this)
        if (listo) anadir(nota("Repositorio: ${Ajustes.githubRepo}" + (if (Ajustes.githubRama.isNotEmpty()) " (rama ${Ajustes.githubRama})" else "") + " · token guardado"))
        anadir(boton(if (listo) "Cambiar repositorio o token" else "Configurar repositorio y token") { dialogoGitHub() })
        if (listo) {
            anadir(boton("Probar conexión") { ejecutarGitHub("Probando…") { com.ejemplo.chat.ia.GitHub.probar(this) } })
            anadir(boton("Importar o actualizar en el Conocimiento") {
                ejecutarGitHub("Descargando el repositorio…") {
                    val r = com.ejemplo.chat.ia.GitHub.sincronizar(this)
                    "Importados ${r.documentos} archivos (${r.partes} partes)." +
                        if (r.omitidos > 0) "\nOmitidos ${r.omitidos}: binarios, muy grandes o de más." else ""
                }
            })
            anadir(boton("Olvidar token y repositorio") {
                com.ejemplo.chat.ia.Secretos.borrar(this, com.ejemplo.chat.ia.GitHub.CLAVE_TOKEN)
                Ajustes.githubRepo = ""; Ajustes.githubRama = ""
                construir()
            })
        }
    }

    private fun ejecutarGitHub(aviso: String, tarea: () -> String) {
        Toast.makeText(this, aviso, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val resultado = try {
                withContext(Dispatchers.IO) { tarea() }
            } catch (e: Exception) {
                DebugLog.log("GITHUB", "⚠ ${e.javaClass.simpleName}: ${e.message}")
                "Error: ${e.message ?: e.javaClass.simpleName}"
            }
            AlertDialog.Builder(this@AjustesActivity).setMessage(resultado).setPositiveButton("Aceptar", null).show()
            construir()
        }
    }

    private fun dialogoGitHub() {
        val dp = resources.displayMetrics.density
        fun campo(pista: String, texto: String = "") = EditText(this).apply { hint = pista; setText(texto); setSingleLine() }
        val repo = campo("usuario/repositorio", Ajustes.githubRepo)
        val rama = campo("rama (vacío = la principal)", Ajustes.githubRama)
        val token = campo(if (com.ejemplo.chat.ia.GitHub.configurado(this)) "Token guardado (vacío = mantenerlo)" else "Token github_pat_…")
        token.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(repo); addView(rama); addView(token)
        }
        AlertDialog.Builder(this)
            .setTitle("Repositorio de GitHub")
            .setView(caja)
            .setPositiveButton("Guardar") { _, _ ->
                val r = repo.text.toString().trim().removePrefix("https://github.com/").removeSuffix(".git").trim('/')
                val b = rama.text.toString().trim()
                val t = token.text.toString().trim()
                when {
                    !com.ejemplo.chat.ia.GitHub.repoValido(r) -> Toast.makeText(this, "Escribe el repositorio como usuario/repositorio", Toast.LENGTH_LONG).show()
                    !com.ejemplo.chat.ia.GitHub.ramaValida(b) -> Toast.makeText(this, "Nombre de rama no válido", Toast.LENGTH_LONG).show()
                    t.isEmpty() && !com.ejemplo.chat.ia.GitHub.configurado(this) -> Toast.makeText(this, "Falta el token", Toast.LENGTH_LONG).show()
                    else -> {
                        Ajustes.githubRepo = r; Ajustes.githubRama = b
                        if (t.isNotEmpty()) com.ejemplo.chat.ia.Secretos.guardar(this, com.ejemplo.chat.ia.GitHub.CLAVE_TOKEN, t)
                        if (t.startsWith("ghp_")) Toast.makeText(this, "Ese es un token clásico, con permisos amplios. Es más seguro uno fine-grained.", Toast.LENGTH_LONG).show()
                        construir()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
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

    private fun seccionHerramientas() {
        titulo("Herramientas")
        anadir(nota("Solo modelos Gemma. El modelo decide cuándo usarlas."))
        interruptor("Calculadora", Ajustes.herramientaCalculadora) { Ajustes.herramientaCalculadora = it }
        interruptor("Fecha y hora", Ajustes.herramientaFecha) { Ajustes.herramientaFecha = it }
        interruptor("Entregar archivos en el chat", Ajustes.herramientaEntrega,
            "El asistente puede dejar en el chat archivos o el ZIP del proyecto, para guardarlos o compartirlos.") { Ajustes.herramientaEntrega = it }
        interruptor("Buscar y leer en internet", Ajustes.herramientaWeb,
            "Necesita internet. Las búsquedas van a DuckDuckGo y cada web verá tu dirección IP.") { Ajustes.herramientaWeb = it }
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

    // ───────────────────────── 3. Rendimiento ─────────────────────────

    private fun seccionRendimiento() {
        titulo("Rendimiento")
        deslizador("Hilos de CPU", 1, 8, 1, Ajustes.hilos, { "$it" },
            "Solo llama.cpp. Más hilos no siempre es más rápido: en móviles con núcleos grandes y pequeños suele ir mejor 3–5. Se aplica al recargar el modelo.") {
            Ajustes.hilos = it
        }
        val opcionesCtx = listOf(2048, 4096, 8192, 16384)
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

    // ───────────────────────── 4. Adjuntos ─────────────────────────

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

    // ───────────────────────── 5. Modelos y almacenamiento ─────────────────────────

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
                        Toast.makeText(this@AjustesActivity, "Verificando… (calcula el SHA-256)", Toast.LENGTH_SHORT).show()
                        val r = llamaManager.verificarModelo(g)
                        AlertDialog.Builder(this@AjustesActivity)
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

    // ───────────────────────── 6. Depuración ─────────────────────────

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

    // ───────────────────────── 7. Conversaciones y aspecto ─────────────────────────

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
}
