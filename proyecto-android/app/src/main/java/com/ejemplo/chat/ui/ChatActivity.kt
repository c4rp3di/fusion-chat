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

class ChatActivity : AppCompatActivity() {
    private lateinit var motor: MotorIA
    private lateinit var drawer: DrawerLayout
    private lateinit var listaConversaciones: LinearLayout
    private lateinit var tvEstado: TextView
    private lateinit var tvAdjunto: TextView
    private lateinit var scroll: ScrollView
    private lateinit var progreso: ProgressBar
    private lateinit var etMensaje: EditText
    private lateinit var btnEnviar: MaterialButton
    private lateinit var btnImagen: MaterialButton
    private lateinit var btnModelo: MaterialButton
    private lateinit var contenedor: LinearLayout
    private lateinit var llamaManager: LlamaCppModelManager
    private val llamaEngine = NativeLlamaCppTextEngine()

    private val mensajes = mutableListOf<Pair<String, String>>()
    /** Adjunto pendiente de enviar: archivo de texto (bloque) y/o imagen (ruta + OCR). */
    private class Adjunto(val nombre: String, val detalle: String, val bloque: String?, val imagenRuta: String?)
    private val adjuntos = mutableListOf<Adjunto>()
    private var generando = false
    private var modeloActual: MotorIA.Modelo? = null
    private var modeloLlamaActual: LlamaCppModel? = null
    private var sesionId = "actual"

    private var tituloSesion = "Nueva conversación"

    private val entrega = EntregaArchivos(this)
    private val confirmaciones = ConfirmacionesIA(this)
    private val almacen by lazy { AlmacenConversaciones(this) }
    private val adjuntosProc by lazy { ProcesadorAdjuntos(this) }

    /** Markdown de las burbujas; los enlaces y las tarjetas de archivo se abren con [entrega]. */
    private fun markdown(texto: String) = FormatoMensajes.markdown(texto, entrega::abrirEnlace, entrega::ofrecer)

    private val selectorAdjunto = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) adjuntar(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Ajustes.init(this)
        AppCompatDelegate.setDefaultNightMode(Ajustes.modoNoche())   // tema elegido en Ajustes (antes de crear la vista)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_chat)
        DebugLog.init(this)
        LlamaCppNative.estaDisponible() // activa pronto el registro nativo (stdout/stderr + crashes)
        LlamaCppNative.fijarNivelLog(Ajustes.logDetallado)
        motor = MotorIA(this)
        motor.confirmar = confirmaciones::pedir
        motor.alUsarHerramienta = { uso -> runOnUiThread { tvEstado.text = "🔧 $uso" } }
        llamaManager = LlamaCppModelManager(this)

        drawer = findViewById(R.id.drawer)
        listaConversaciones = findViewById(R.id.listaConversaciones)
        tvEstado = findViewById(R.id.tvEstado)
        tvAdjunto = findViewById(R.id.tvAdjunto)
        scroll = findViewById(R.id.scrollChat)
        progreso = findViewById(R.id.progreso)
        etMensaje = findViewById(R.id.etMensaje)
        btnEnviar = findViewById(R.id.btnEnviar)
        btnImagen = findViewById(R.id.btnImagen)
        btnModelo = findViewById(R.id.btnModelo)
        contenedor = findViewById(R.id.contenedorMensajes)

        findViewById<MaterialButton>(R.id.btnNuevo).setOnClickListener { nueva() }
        findViewById<MaterialButton>(R.id.btnSidebar).setOnClickListener { drawer.openDrawer(GravityCompat.START) }
        findViewById<MaterialButton>(R.id.btnCerrarSidebar).setOnClickListener { drawer.closeDrawer(GravityCompat.START) }
        findViewById<MaterialButton>(R.id.btnNuevaSidebar).setOnClickListener { nueva() }
        findViewById<MaterialButton>(R.id.btnDepuracion).setOnClickListener {
            drawer.closeDrawer(GravityCompat.START)
            abrirAjustes()
        }
        findViewById<View>(R.id.btnAjustes).setOnClickListener { abrirAjustes() }
        btnEnviar.setOnClickListener { if (generando) detenerGeneracion() else enviar() }
        btnImagen.setOnClickListener { selectorAdjunto.launch(arrayOf("*/*")) }
        btnModelo.setOnClickListener { elegirModelo() }
        tvAdjunto.setOnClickListener { quitarAdjuntos() }
        etMensaje.setOnEditorActionListener { _, actionId, _ -> if (actionId != 0) enviar() else false }
        btnEnviar.isEnabled = false

        actualizarBotonEnvio()

        cargarSesionActual()
        render(null)
        renderSidebar()
        if (DebugLog.interruptedLast) {
            Toast.makeText(
                this,
                "La última generación se interrumpió (la app se cerró). Mira ⚙ Ajustes → Depuración.",
                Toast.LENGTH_LONG
            ).show()
        }

        val prefs = getSharedPreferences("chat_local", Context.MODE_PRIVATE)
        val guardado = MotorIA.MODELOS.firstOrNull { it.id == prefs.getString("modelo", null) }
        val llamaGuardado = LlamaCppModel.porId(prefs.getString("modelo_llama", null))
        if (llamaGuardado != null && llamaManager.modeloListo(llamaGuardado)) prepararLlama(llamaGuardado) else if (guardado != null && motor.modeloDescargado(guardado)) preparar(guardado) else {
            tvEstado.text = "Elige un modelo para descargar y usarlo"
            elegirModelo()
        }
    }

    /**
     * Historial para el modelo. Los adjuntos (archivos / OCR) viajan dentro del mensaje del usuario entre marcas
     * [[ADJ:nombre]]…[[/ADJ]]; aquí se convierten a texto para el modelo. Solo el último mensaje con adjuntos conserva
     * su contenido: los anteriores se sustituyen por una nota para no llenar el contexto.
     */
    // ── Contexto del modelo ────────────────────────────────────────────────────────────────
    // Todo lo que depende del motor está en perfilContexto() y recrearContextoMotor(): un modelo nuevo solo añade ahí su rama.

    /** Índice del primer mensaje de [mensajes] que conoce el motor tras la última vez que se recreó su conversación. */
    private var desdeMotor = 0

    /** Tramos de la conversación que salieron del contexto del modelo: resumen + enlace a los mensajes originales. */
    private var apartados = mutableListOf<com.ejemplo.chat.ia.Apartado>()
    private var forzarCompactacion = false
    private val posiciones = mutableMapOf<Int, Int>()

    private fun limpiarMensajes() { mensajes.clear(); desdeMotor = 0; apartados.clear() }

    /** Quita los apartados que apuntan a mensajes que ya no existen (por ejemplo, tras regenerar). */
    private fun sanearApartados() {
        apartados.removeAll { it.desde < 0 || it.desde > it.hasta || it.hasta >= mensajes.size }
    }

    private fun perfilContexto(): com.ejemplo.chat.ia.PerfilContexto =
        if (modeloLlamaActual != null)
            com.ejemplo.chat.ia.PerfilContexto(Ajustes.contexto, Ajustes.maxTokens.coerceIn(256, Ajustes.contexto / 3), 0)
        else
            com.ejemplo.chat.ia.PerfilContexto(
                Ajustes.contextoLiteRT, 1200,
                com.ejemplo.chat.ia.Perfiles.costeTokens(Ajustes.proyecto.isNotEmpty(), com.ejemplo.chat.ia.GitHub.configurado(this))
            )

    /** Recrea la conversación del motor con el historial reciente, sin el último mensaje (que se envía a continuación). */
    private suspend fun recrearContextoMotor() {
        if (modeloLlamaActual != null) restaurarContextoLlama(excluirUltimo = true)
        else motor.nuevaConversacion(historialTexto().dropLast(1))
    }

    /** Aviso al modelo de que parte de la conversación ya no está en su memoria de trabajo, con el índice de apartados. */
    private fun notaOmitidos(): String {
        val conHerramientas = modeloLlamaActual == null && Ajustes.memoriaActiva
        val indice = if (Ajustes.apartados) com.ejemplo.chat.ia.Apartados.indice(apartados, desdeMotor) else ""
        return "Nota: los mensajes anteriores de esta conversación ya no están en tu memoria de trabajo." +
            (if (conHerramientas) " Si necesitas un dato de ellos, búscalo con buscarConversaciones." else "") +
            (if (indice.isNotEmpty()) "\nApartados anteriores de esta conversación:\n$indice" +
                (if (conHerramientas) "\nPara ver uno, usa abrirApartado con su número." else "") else "")
    }

    /** Todos los mensajes tal como los ve el modelo, sin recortar y sin las instrucciones del sistema. */
    private fun historialBase(): List<Pair<String, String>> {
        val ultimoConAdjuntos = mensajes.indexOfLast { it.first == "u" && it.second.contains("[[ADJ:") }
        return mensajes.mapIndexed { i, msg ->
            if (msg.first != "u") msg.first to FormatoMensajes.limpiarMarcas(msg.second)
            else {
                val t = if (i == ultimoConAdjuntos || !msg.second.contains("[[ADJ:")) FormatoMensajes.paraModelo(msg.second)
                        else FormatoMensajes.paraModelo(msg.second, omitirContenido = true)
                msg.first to t
            }
        }
    }

    /**
     * Historial con el que se (re)crea la conversación del motor: los mensajes recientes que caben con holgura (la mitad
     * del espacio libre). El chat que ve el usuario no se toca. Las instrucciones, la memoria y el aviso de que hay
     * mensajes fuera van en el primer mensaje que se conserva.
     */
    private fun historialTexto(): List<Pair<String, String>> {
        val base = historialBase()
        val desde = if (Ajustes.compactarContexto) {
            val p = perfilContexto()
            val indice = if (Ajustes.apartados) 300 else 0
            val presupuesto = if (forzarCompactacion) 500
                else ((p.ventana - p.reservaRespuesta - p.tokensFijos - indice) * 0.5).toInt().coerceAtLeast(600)
            com.ejemplo.chat.ia.Compactador.desde(base.map { it.first }, base.map { it.second.length }, presupuesto)
        } else 0
        desdeMotor = desde
        registrarApartados(base, desde)
        val corte = base.drop(desde)
        val primerUsuario = corte.indexOfFirst { it.first == "u" }
        return corte.mapIndexed { i, m ->
            if (i == primerUsuario) m.first to ((if (desde > 0) notaOmitidos() + "\n\n" else "") + conSistema(m.second)) else m
        }
    }

    /** Los mensajes anteriores a [hasta] ya no están en el motor: los que aún no tienen apartado se agrupan en uno nuevo. */
    private fun registrarApartados(base: List<Pair<String, String>>, hasta: Int) {
        if (!Ajustes.apartados || hasta <= 0) return
        val cubierto = (apartados.maxOfOrNull { it.hasta } ?: -1) + 1
        if (hasta <= cubierto) return
        val nuevos = com.ejemplo.chat.ia.Apartados.crear(mensajes, base, cubierto, hasta) { FormatoMensajes.visibleDeUsuario(it) }
        if (nuevos.isEmpty()) return
        apartados.addAll(nuevos)
        try { almacen.guardarApartados(sesionId, apartados) } catch (_: Exception) {}
        DebugLog.log("CTX", "apartados nuevos: ${nuevos.size} (mensajes ${cubierto + 1}–$hasta)")
    }

    /**
     * Antes de enviar: si el mensaje no cabe con holgura en lo que le queda al motor, se recrea su conversación solo con
     * los mensajes recientes. Devuelve null si no hizo falta, o si el motor se quedó sin historial (true) o con él (false).
     */
    private suspend fun compactarSiHaceFalta(prompt: String): Boolean? {
        if (!Ajustes.compactarContexto) return null
        val p = perfilContexto()
        val limite = p.ventana - p.reservaRespuesta
        val enMotor = historialBase().drop(desdeMotor).dropLast(1).sumOf { it.second.length }
        val usado = p.tokensFijos + com.ejemplo.chat.ia.Compactador.tokens(enMotor) +
            com.ejemplo.chat.ia.Compactador.tokens(com.ejemplo.chat.ia.ConsumoContexto.caracteres()) +
            com.ejemplo.chat.ia.Compactador.tokens(prompt.length) +
            (if (Ajustes.apartados && desdeMotor > 0) 300 else 0)
        if (usado <= limite * 0.85) return null
        val total = historialBase().size
        val antes = total - 1 - desdeMotor
        tvEstado.text = "Compactando el contexto…"
        recrearContextoMotor()
        val despues = (total - 1 - desdeMotor).coerceAtLeast(0)
        DebugLog.log("CTX", "compactado · uso estimado $usado de $limite tokens · mensajes en el motor $antes → $despues")
        return desdeMotor >= total - 1
    }

    /**
     * Si lo que se pregunta encaja con un apartado que ya no está en el motor, se sigue su enlace y se añaden los mensajes
     * originales; si no, se buscan fragmentos sueltos entre los mensajes que quedaron fuera.
     */
    private fun recuerdosDeLoOmitido(consulta: String): String {
        if (!Ajustes.recuperarOmitido || desdeMotor <= 0) return ""
        val base = historialBase()
        if (Ajustes.apartados) {
            val fuera = apartados.filter { it.hasta < desdeMotor }
            val elegido = com.ejemplo.chat.ia.Apartados.mejor(fuera, consulta)
            if (elegido != null) {
                val n = apartados.indexOf(elegido) + 1
                DebugLog.log("CTX", "enlace al apartado $n «${elegido.titulo}»")
                return "[Apartado $n «${elegido.titulo}» de esta conversación (ya no está en tu memoria de trabajo):\n" +
                    com.ejemplo.chat.ia.Apartados.abrir(elegido, base, 1_800) + "]"
            }
        }
        val fragmentos = com.ejemplo.chat.ia.Recuperador.buscar(base.take(desdeMotor), consulta)
        if (fragmentos.isEmpty()) return ""
        DebugLog.log("CTX", "recuperados ${fragmentos.size} fragmentos de mensajes anteriores")
        return "[Datos de esta conversación que ya no están en tu memoria de trabajo; úsalos solo si vienen al caso:\n" +
            fragmentos.joinToString("\n") { "- ${if (it.rol == "u") "Usuario" else "Asistente"}: ${it.texto}" } + "]"
    }

    /** Libera contexto ya: solo se conservan los mensajes más recientes en el motor; el resto pasa a apartados. */
    private fun compactarAhora() {
        if (generando) { Toast.makeText(this, "Espera a que termine la respuesta", Toast.LENGTH_SHORT).show(); return }
        if (modeloActual == null && modeloLlamaActual == null) { Toast.makeText(this, "Carga primero un modelo", Toast.LENGTH_SHORT).show(); return }
        if (mensajes.size < 4) { Toast.makeText(this, "Todavía no hay nada que compactar", Toast.LENGTH_SHORT).show(); return }
        lifecycleScope.launch {
            try {
                tvEstado.text = "Compactando el contexto…"
                val antes = desdeMotor
                forzarCompactacion = true
                if (modeloLlamaActual != null) restaurarContextoLlama(excluirUltimo = false)
                else motor.nuevaConversacion(historialTexto())
                forzarCompactacion = false
                render(null)
                tvEstado.text = "Contexto compactado"
                val movidos = (desdeMotor - antes).coerceAtLeast(0)
                Toast.makeText(this@ChatActivity, if (movidos > 0) "Contexto liberado: $movidos mensajes pasan a apartados" else "Ya estaba compactado", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                forzarCompactacion = false
                tvEstado.text = "No se pudo compactar: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    private fun agregarTarjetaApartado(a: com.ejemplo.chat.ia.Apartado) {
        val n = apartados.indexOf(a) + 1
        val tarjeta = TextView(this).apply {
            text = "📝 Apartado $n · ${a.titulo}\nMensajes ${a.desde + 1}–${a.hasta + 1} · toca para ver el resumen"
            textSize = 12f
            setTextColor(Color.GRAY)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundResource(R.drawable.bg_model)
            setOnClickListener { dialogoApartado(a) }
        }
        contenedor.addView(tarjeta)
    }

    private fun irAMensaje(indice: Int) {
        val pos = posiciones[indice] ?: return
        contenedor.getChildAt(pos)?.let { v -> scroll.post { scroll.smoothScrollTo(0, v.top) } }
    }

    private fun dialogoApartado(a: com.ejemplo.chat.ia.Apartado) {
        val n = apartados.indexOf(a) + 1
        val estado = if (a.hasta < desdeMotor) "ya no está en el contexto del modelo" else "todavía está en el contexto del modelo"
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Apartado $n · ${a.titulo}")
            .setMessage("Mensajes ${a.desde + 1}–${a.hasta + 1} ($estado).\n\n${a.resumen.ifEmpty { "(sin resumen)" }}\n\nPalabras clave: ${a.palabras.joinToString(", ")}")
            .setPositiveButton("Ir a los mensajes") { _, _ -> irAMensaje(a.desde) }
            .setNeutralButton("Editar") { _, _ -> editarApartado(a) }
            .setNegativeButton("Borrar") { _, _ ->
                androidx.appcompat.app.AlertDialog.Builder(this).setMessage("¿Borrar el apartado $n? Los mensajes originales no se tocan.")
                    .setPositiveButton("Borrar") { _, _ ->
                        apartados.remove(a)
                        try { almacen.guardarApartados(sesionId, apartados) } catch (_: Exception) {}
                        render(null)
                    }
                    .setNegativeButton("Cancelar", null).show()
            }
            .show()
    }

    private fun editarApartado(a: com.ejemplo.chat.ia.Apartado) {
        val titulo = EditText(this).apply { setText(a.titulo); hint = "Título"; setSingleLine() }
        val resumen = EditText(this).apply {
            setText(a.resumen); hint = "Resumen"; minLines = 4
            gravity = Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(titulo); addView(resumen)
        }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Editar apartado").setView(caja)
            .setPositiveButton("Guardar") { _, _ ->
                a.titulo = titulo.text.toString().trim().take(80).ifEmpty { a.titulo }
                a.resumen = resumen.text.toString().trim().take(600)
                try { almacen.guardarApartados(sesionId, apartados) } catch (_: Exception) {}
                render(null)
            }
            .setNegativeButton("Cancelar", null).show()
    }

    /** Instrucciones del sistema (Ajustes): se anteponen al primer mensaje del usuario de la conversación. */
    private fun conSistema(texto: String): String {
        val antes = mutableListOf<String>()
        if (Ajustes.usarSistema && Ajustes.promptSistema.isNotBlank()) antes.add("Instrucciones: ${Ajustes.promptSistema.trim()}")
        if (Ajustes.memoriaActiva && Ajustes.memoria.isNotBlank())
            antes.add("Memoria (datos que el usuario quiere que recuerdes; úsalos solo si vienen al caso):\n${Ajustes.memoria.trim()}")
        if (Ajustes.herramientaConocimiento && modeloLlamaActual == null) {
            val guardado = try { com.ejemplo.chat.ia.Conocimiento.resumenParaModelo(this) } catch (e: Exception) { "" }
            if (guardado.isNotEmpty())
                antes.add("Conocimiento guardado en el móvil: $guardado. Si el usuario pregunta por su código o por sus repositorios, " +
                    "consúltalo con buscarConocimiento, esquemaDocumento y leerParte.")
        }
        if (modeloLlamaActual == null && Ajustes.githubHerramientas && com.ejemplo.chat.ia.GitHub.configurado(this)) {
            antes.add("GitHub: tienes acceso al repositorio ${Ajustes.githubRepo} con las herramientas github… (workflows, ejecuciones y errores de compilación" +
                (if (Ajustes.githubEscritura) "; subir cambios a una rama nueva, abrir pull requests y lanzar workflows" else "") +
                "). " + (if (Ajustes.githubEscritura && Ajustes.githubRamaPrincipal)
                    "Por defecto escribes en una rama nueva; solo publicas directo en la rama principal (destino «principal») si el usuario lo pide expresamente. "
                else "Nunca escribes en la rama principal. ") + "No fusionas, y todo lo que escribes lo confirma el usuario.")
        }
        return if (antes.isEmpty()) texto else antes.joinToString("\n\n") + "\n\n" + texto
    }

    private fun cargarSesionActual() {
        cargarSesion(almacen.idActual())
    }

    private fun cargarSesion(id: String) {
        limpiarMensajes()
        sesionId = id
        mensajes.addAll(almacen.cargar(id))
        apartados = almacen.cargarApartados(id).toMutableList()
        sanearApartados()
        tituloSesion = almacen.tituloGuardado(id) ?: mensajes.firstOrNull { it.first == "u" }?.second
            ?.let { FormatoMensajes.visibleDeUsuario(it) }?.replace(Regex("\\s+"), " ")?.take(34) ?: "Nueva conversación"
        almacen.fijarActual(id)
    }

    private fun guardarSesion() {
        try {
            almacen.guardar(sesionId, mensajes)
            renderSidebar()
        } catch (_: Exception) {}
    }

    private fun renderSidebar() {
        listaConversaciones.removeAllViews()
        listaConversaciones.addView(TextView(this).apply {
            text = "🧹 Compactar contexto ahora"
            textSize = 14f
            setTextColor(resolveTextColor())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundResource(R.drawable.bg_model)
            setOnClickListener { drawer.closeDrawer(GravityCompat.START); compactarAhora() }
        })
        val files = almacen.archivosOrdenados()
        val fmt = SimpleDateFormat("d MMM · HH:mm", Locale.getDefault())
        val colorTexto = resolveTextColor()
        files.forEach { file ->
            val id = file.nameWithoutExtension
            val (title, count) = try {
                val arr = JSONArray(file.readText())
                val t = if (arr.length() > 0) FormatoMensajes.visibleDeUsuario(arr.getJSONObject(0).getString("t")).replace(Regex("\\s+"), " ").take(34)
                        else "Nueva conversación"
                t to arr.length()
            } catch (_: Exception) { "Nueva conversación" to 0 }
            val nombre = almacen.tituloGuardado(id) ?: title

            val fila = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_model)
                setPadding(dp(12), dp(6), dp(4), dp(6))
                setOnClickListener {
                    if (generando) return@setOnClickListener
                    cargarSesion(id)
                    render(null)
                    drawer.closeDrawer(GravityCompat.START)
                    if (modeloActual != null) motor.nuevaConversacion(historialTexto())
                    else if (modeloLlamaActual != null) lifecycleScope.launch { restaurarContextoLlama() }
                }
                setOnLongClickListener {
                    if (generando) return@setOnLongClickListener true
                    renombrarChat(id, nombre)
                    true
                }
            }
            val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            textos.addView(TextView(this).apply {
                text = (if (id == sesionId) "\u25CF  " else "") + nombre
                textSize = 14f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(colorTexto)
                setTypeface(typeface, if (id == sesionId) Typeface.BOLD else Typeface.NORMAL)
            }, LinearLayout.LayoutParams(-1, -2))
            textos.addView(TextView(this).apply {
                text = "$count mensajes · ${fmt.format(Date(file.lastModified()))}"
                textSize = 11f
                setTextColor(Color.GRAY)
                maxLines = 1
            }, LinearLayout.LayoutParams(-1, -2))
            fila.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
            fila.addView(TextView(this).apply {
                text = "✕"
                textSize = 16f
                setTextColor(Color.GRAY)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(10), dp(10), dp(10))
                setOnClickListener { confirmarBorrarChat(id, nombre) }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            listaConversaciones.addView(fila, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 2, 0, 2) })
        }
        if (files.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Todavía no hay conversaciones."
                textSize = 13f
                setTextColor(Color.GRAY)
                setPadding(12, 18, 12, 18)
            }
            listaConversaciones.addView(empty)
        }
    }

    /** Pulsación larga sobre un chat del historial: permite ponerle un nombre personalizado. */
    private fun renombrarChat(id: String, nombreActual: String) {
        val input = EditText(this).apply {
            setText(nombreActual)
            setSelectAllOnFocus(true)
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("Renombrar conversación")
            .setView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(6), dp(20), 0)
                addView(input, LinearLayout.LayoutParams(-1, -2))
            })
            .setPositiveButton("Guardar") { _, _ ->
                val nuevo = input.text.toString().trim()
                almacen.guardarTitulo(id, nuevo)
                if (id == sesionId) tituloSesion = nuevo.ifEmpty { "Nueva conversación" }
                DebugLog.log("UI", "Conversación renombrada: $id -> ${nuevo.take(40)}")
                renderSidebar()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** La ✕ de cada fila: pide confirmación y, si borra la sesión activa, abre una nueva vacía. */
    private fun confirmarBorrarChat(id: String, nombre: String) {
        AlertDialog.Builder(this)
            .setTitle("Borrar conversación")
            .setMessage("¿Borrar «$nombre»? Esta acción no se puede deshacer.")
            .setPositiveButton("Borrar") { _, _ ->
                almacen.borrar(id)
                DebugLog.log("UI", "Conversación borrada: $id")
                if (id == sesionId) {
                    limpiarMensajes()
                    sesionId = UUID.randomUUID().toString()
                    tituloSesion = "Nueva conversación"
                    almacen.fijarActual(sesionId)
                    motor.nuevaConversacion()
                    render(null)
                    tvEstado.text = "Nueva conversación"
                }
                renderSidebar()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun render(parcial: String?) {
        contenedor.removeAllViews()
        if (mensajes.isEmpty() && parcial == null) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(32, 80, 32, 32)
            }
            val title = TextView(this).apply {
                text = "¿En qué puedo ayudarte?"
                textSize = 27f
                setTextColor(resolveTextColor())
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            val subtitle = TextView(this).apply {
                text = "Tu asistente local. Privado, rápido y sin enviar tus chats a la nube."
                textSize = 14f
                setTextColor(Color.GRAY)
                gravity = Gravity.CENTER
                setPadding(0, 10, 0, 0)
            }
            empty.addView(title)
            empty.addView(subtitle)
            contenedor.addView(empty)
        }
        posiciones.clear()
        mensajes.forEachIndexed { index, pair ->
            posiciones[index] = contenedor.childCount
            agregarBurbuja(pair.first, pair.second, false, index)
            apartados.filter { it.hasta == index }.forEach { agregarTarjetaApartado(it) }
        }
        if (parcial != null) agregarBurbuja("m", parcial, true, mensajes.size)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun resolveTextColor(): Int = if ((resources.configuration.uiMode and 0x30) == 0x20) Color.WHITE else Color.rgb(24,24,27)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun mostrarDepuracion() {
        val tv = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            setTextColor(resolveTextColor())
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val sv = ScrollView(this).apply { addView(tv) }
        fun refrescar() {
            tv.text = DebugLog.resumen() + "\n\n" + DebugLog.read().ifBlank { "(sin registros)" }
            sv.post { sv.fullScroll(View.FOCUS_DOWN) }
        }
        fun boton(texto: String, accion: () -> Unit) = MaterialButton(this).apply {
            text = texto
            setAllCaps(false)
            textSize = 12f
            setOnClickListener { accion() }
        }
        val fila = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(boton("Actualizar") { refrescar() }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(boton("Copiar") {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("depuracion", tv.text))
                Toast.makeText(this@ChatActivity, "Registro copiado", Toast.LENGTH_SHORT).show()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(boton("Borrar") { DebugLog.clear(); refrescar() }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(fila)
            addView(sv, LinearLayout.LayoutParams(-1, dp(420)))
        }
        refrescar()
        AlertDialog.Builder(this)
            .setTitle("Depuración")
            .setView(raiz)
            .setPositiveButton("Cerrar", null)
            .show()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        DebugLog.log("MEM", "onTrimMemory nivel=$level · ${DebugLog.mem()}")
    }

    private fun agregarBurbuja(rol: String, texto: String, streaming: Boolean = false, index: Int = -1) {
        val fila = LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(6, 6, 6, 2) }
            orientation = LinearLayout.VERTICAL
            gravity = if (rol == "u") Gravity.END else Gravity.START
        }
        run {
            val bubble = TextView(this).apply {
                text = markdown(if (rol == "m") FormatoMensajes.visibleDeRespuesta(texto, !streaming) else FormatoMensajes.visibleDeUsuario(texto))
                textSize = Ajustes.tamanoTexto
                setTextColor(if (rol == "u") Color.WHITE else resolveTextColor())
                setPadding(16, 12, 16, 12)
                setBackgroundResource(if (rol == "u") R.drawable.bg_user else R.drawable.bg_model)
                maxWidth = (resources.displayMetrics.widthPixels * 0.86f).toInt()
                setTextIsSelectable(true)
                movementMethod = android.text.method.LinkMovementMethod.getInstance() // enlaces pulsables
                setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
            }
            fila.addView(bubble)
            if (streaming) burbujaStreaming = bubble
        }

        if (rol == "m" && !streaming) {
            val actions = LinearLayout(this).apply { gravity = Gravity.START }
            val copy = MaterialButton(this).apply {
                text = "Copiar"
                setAllCaps(false)
                minHeight = 34
                setOnClickListener { copiar(FormatoMensajes.visibleDeRespuesta(texto, true)) }
            }
            actions.addView(copy)
            val puedeRegenerar = index == mensajes.lastIndex && (modeloActual != null || modeloLlamaActual != null)
            if (puedeRegenerar) {
                val regen = MaterialButton(this).apply {
                    text = "Regenerar"
                    setAllCaps(false)
                    minHeight = 34
                    setOnClickListener { regenerarUltima() }
                }
                actions.addView(regen)
            }
            if (actions.childCount > 0) fila.addView(actions)
        }
        contenedor.addView(fila)
    }

    private fun copiar(texto: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("respuesta", texto))
        Toast.makeText(this, "Respuesta copiada", Toast.LENGTH_SHORT).show()
    }

    private fun regenerarUltima() {
        if (generando || mensajes.size < 2) return
        val ultimoUsuario = mensajes.indexOfLast { it.first == "u" }
        if (ultimoUsuario < 0) return
        if (modeloActual == null && modeloLlamaActual == null) return
        while (mensajes.size > ultimoUsuario + 1) mensajes.removeAt(mensajes.lastIndex)
        sanearApartados()
        val guardado = mensajes[ultimoUsuario].second
        if (modeloLlamaActual != null) {
            lifecycleScope.launch {
                restaurarContextoLlama(excluirUltimo = true)   // el último mensaje (la pregunta) se vuelve a enviar como turno nuevo
                generarDesde(guardado, guardar = true)
            }
        } else {
            // LiteRT: la conversación del motor ya contiene el turno anterior; se reconstruye hasta el mensaje previo.
            motor.nuevaConversacion(historialTexto().dropLast(1))
            generarDesde(guardado, guardar = true)
        }
    }

    /** Entrada del selector: modelo LiteRT o modelo llama.cpp. */
    private sealed class Entrada {
        abstract val id: String
        data class Texto(val m: MotorIA.Modelo) : Entrada() { override val id get() = m.id }
        data class Llama(val m: LlamaCppModel) : Entrada() { override val id get() = m.id }
    }

    private fun entradas(): List<Entrada> =
        MotorIA.MODELOS.map { Entrada.Texto(it) } + LlamaCppModel.CATALOGO.map { Entrada.Llama(it) }

    private fun estaDescargada(e: Entrada) = when (e) {
        is Entrada.Texto -> motor.modeloDescargado(e.m)
        is Entrada.Llama -> llamaManager.modeloListo(e.m)
    }

    private fun estaActiva(e: Entrada) = when (e) {
        is Entrada.Texto -> modeloActual?.id == e.m.id
        is Entrada.Llama -> modeloLlamaActual?.id == e.m.id
    }

    private fun tituloDe(e: Entrada): String = when (e) {
        is Entrada.Texto -> e.m.nombre + if (e.m.vision) " · visión" else ""
        is Entrada.Llama -> e.m.nombre
    }

    private fun detalleDe(e: Entrada): String = when (e) {
        is Entrada.Texto -> when {
            estaActiva(e) -> "✓ activo"
            estaDescargada(e) -> "✓ descargado"
            else -> "${e.m.tamanoMb} MB · descarga manual"
        }
        is Entrada.Llama -> when {
            estaActiva(e) -> "✓ seleccionado"
            estaDescargada(e) -> "✓ GGUF verificado"
            else -> "${e.m.tamanoAproximadoMb} MB · descarga manual"
        }
    }

    private fun colorAtributo(attr: Int, defecto: Int): Int {
        val ta = obtainStyledAttributes(intArrayOf(attr))
        return try { ta.getColor(0, defecto) } finally { ta.recycle() }
    }

    /** Selector de modelos en hoja inferior. */
    private fun elegirModelo(preseleccion: String? = null) {
        if (generando) return
        val lista = entradas()
        val hoja = BottomSheetDialog(this)
        val colorPrincipal = colorAtributo(android.R.attr.textColorPrimary, Color.WHITE)
        val colorSecundario = colorAtributo(android.R.attr.textColorSecondary, Color.GRAY)
        val acento = Color.parseColor("#0F766E")

        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        raiz.addView(TextView(this).apply {
            text = "Modelos"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(colorPrincipal)
            setPadding(dp(4), 0, 0, dp(4))
        })

        val secciones = listOf(
            "Modelos con visión (ven imágenes + OCR)" to lista.filter { it is Entrada.Texto && it.m.vision },
            "Modelos de texto (imágenes solo por OCR)" to lista.filter { (it is Entrada.Texto && !it.m.vision) || it is Entrada.Llama }
        )
        for ((nombreSeccion, items) in secciones) {
            if (items.isEmpty()) continue
            raiz.addView(TextView(this).apply {
                text = nombreSeccion.uppercase(Locale.getDefault())
                textSize = 12f
                letterSpacing = 0.08f
                setTextColor(colorSecundario)
                setPadding(dp(4), dp(14), 0, dp(6))
            })
            for (e in items) {
                val activa = estaActiva(e)
                val sugerida = !activa && e.id == preseleccion
                val fila = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(Color.parseColor(if (activa || sugerida) "#220F766E" else "#14808080"))
                        if (activa || sugerida) setStroke(dp(1), acento)
                    }
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        hoja.dismiss()
                        if (estaDescargada(e)) usar(e) else confirmarDescarga(e)
                    }
                }
                val columna = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                columna.addView(TextView(this).apply {
                    text = tituloDe(e)
                    textSize = 16f
                    setTextColor(colorPrincipal)
                })
                columna.addView(TextView(this).apply {
                    text = if (sugerida) "Descargado · toca para usar" else detalleDe(e)
                    textSize = 13f
                    setTextColor(colorSecundario)
                    setPadding(0, dp(2), 0, 0)
                })
                fila.addView(columna, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (activa) {
                    fila.addView(TextView(this).apply {
                        text = "✓"
                        textSize = 18f
                        setTextColor(acento)
                    })
                }
                raiz.addView(fila, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }
        }

        val sv = ScrollView(this)
        sv.addView(raiz)
        hoja.setContentView(sv)
        hoja.setOnShowListener { hoja.behavior.state = BottomSheetBehavior.STATE_EXPANDED }
        hoja.show()
    }

    private fun confirmarDescarga(e: Entrada) {
        if (!permitirDescarga()) return
        when (e) {
            is Entrada.Llama -> {
                AlertDialog.Builder(this)
                    .setTitle("Descargar ${e.m.nombre}")
                    .setMessage("Se descargará manualmente el GGUF (${e.m.tamanoAproximadoMb} MB). Solo se activará después de comprobar la cabecera GGUF y el SHA-256. ¿Continuar?")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Descargar") { _, _ ->
                        lifecycleScope.launch {
                            try {
                                progreso.visibility = View.VISIBLE
                                progreso.isIndeterminate = false
                                progreso.progress = 0
                                tvEstado.text = "Descargando ${e.m.nombre}…"
                                llamaManager.descargarModelo(e.m) { p ->
                                    if (p.porcentaje >= 0) progreso.progress = p.porcentaje
                                }
                                progreso.visibility = View.GONE
                                tvEstado.text = "GGUF verificado · ${e.m.nombre}"
                                Toast.makeText(this@ChatActivity, "GGUF descargado y verificado", Toast.LENGTH_SHORT).show()
                                elegirModelo(e.m.id)
                            } catch (ce: CancellationException) {
                                progreso.visibility = View.GONE
                                throw ce
                            } catch (ex: Exception) {
                                progreso.visibility = View.GONE
                                tvEstado.text = "Error verificando el GGUF"
                                Toast.makeText(this@ChatActivity, ex.message ?: "No se pudo descargar/verificar el GGUF", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    .show()
            }
            is Entrada.Texto -> {
                AlertDialog.Builder(this)
                    .setTitle("Descargar ${e.m.nombre}")
                    .setMessage("Se descargará manualmente el modelo (${e.m.tamanoMb} MB) y quedará guardado solo en el dispositivo. ¿Continuar?")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Descargar") { _, _ ->
                        lifecycleScope.launch {
                            try {
                                progreso.visibility = View.VISIBLE
                                progreso.isIndeterminate = false
                                progreso.progress = 0
                                tvEstado.text = "Descargando ${e.m.nombre}…"
                                motor.descargarModelo(e.m) { p ->
                                    progreso.progress = p
                                }
                                progreso.visibility = View.GONE
                                tvEstado.text = "Descarga verificada localmente · ${e.m.nombre}"
                                Toast.makeText(this@ChatActivity, "Descarga completada", Toast.LENGTH_SHORT).show()
                                elegirModelo(e.m.id)
                            } catch (ce: CancellationException) {
                                progreso.visibility = View.GONE
                                throw ce
                            } catch (ex: Exception) {
                                progreso.visibility = View.GONE
                                tvEstado.text = "Error al descargar el modelo"
                                Toast.makeText(this@ChatActivity, ex.message ?: "No se pudo descargar el modelo", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    .show()
            }
        }
    }

    private fun usar(e: Entrada) {
        when (e) {
            is Entrada.Texto -> {
                getSharedPreferences("chat_local", Context.MODE_PRIVATE).edit().remove("modelo_llama").putString("modelo", e.m.id).apply()
                preparar(e.m)
            }
            is Entrada.Llama -> {
                getSharedPreferences("chat_local", Context.MODE_PRIVATE).edit().remove("modelo").putString("modelo_llama", e.m.id).apply()
                prepararLlama(e.m)
            }
        }
    }

    private suspend fun restaurarContextoLlama(excluirUltimo: Boolean = false) {
        if (modeloLlamaActual == null) return
        val historial = historialTexto().let { if (excluirUltimo) it.dropLast(1) else it }
        try {
            val ok = llamaEngine.restaurarHistorial(historial)
            if (!ok) DebugLog.log("LLAMA", "⚠ no se pudo restaurar el contexto de la sesión actual · mensajes=${historial.size}")
        } catch (e: Exception) {
            DebugLog.log("LLAMA", "⚠ excepción restaurando contexto: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun prepararLlama(m: LlamaCppModel) {
        modeloLlamaActual = m
        modeloActual = null
        btnModelo.text = m.nombre
        btnEnviar.isEnabled = false
        if (!llamaManager.modeloListo(m)) {
            tvEstado.text = "GGUF no descargado"
            Toast.makeText(this, "Descarga primero este modelo desde el selector", Toast.LENGTH_LONG).show()
            return
        }
        lifecycleScope.launch {
            DebugLog.log("LLAMA", "preparando ${m.nombre} · archivo=${llamaManager.archivoDe(m).name}")
            val verificacion = llamaManager.verificarModelo(m)
            DebugLog.log("LLAMA", "verificación GGUF: válido=${verificacion.valido} · ${verificacion.mensaje}")
            if (!verificacion.valido) {
                tvEstado.text = "GGUF no válido"
                Toast.makeText(this@ChatActivity, verificacion.mensaje, Toast.LENGTH_LONG).show()
                return@launch
            }
            if (!LlamaCppNative.estaDisponible()) {
                tvEstado.text = "GGUF verificado · runtime nativo no disponible"
                Toast.makeText(this@ChatActivity, "La biblioteca nativa llama.cpp no se pudo cargar.", Toast.LENGTH_LONG).show()
                return@launch
            }
            try {
                motor.liberar()
                progreso.visibility = View.VISIBLE
                progreso.isIndeterminate = true
                tvEstado.text = "Cargando ${m.nombre} · llama.cpp…"
                llamaEngine.cargar(llamaManager.archivoDe(m), contexto = Ajustes.contexto, hilos = Ajustes.hilos)
                restaurarContextoLlama()
                progreso.visibility = View.GONE
                tvEstado.text = "Listo · ${m.nombre} · llama.cpp CPU"
                actualizarBotonEnvio()
            } catch (e: Exception) {
                DebugLog.log("LLAMA", "⚠ error al preparar ${m.nombre}: ${e.javaClass.simpleName}: ${e.message}")
                progreso.visibility = View.GONE
                tvEstado.text = "No se pudo cargar ${m.nombre}"
                Toast.makeText(this@ChatActivity, e.message ?: "Error al cargar llama.cpp", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun preparar(m: MotorIA.Modelo) {
        llamaEngine.liberar()
        modeloActual = m
        modeloLlamaActual = null
        btnModelo.text = m.nombre
        btnEnviar.isEnabled = false
        lifecycleScope.launch {
            try {
                if (!motor.modeloDescargado(m)) {
                    progreso.visibility = View.GONE
                    tvEstado.text = "Modelo no descargado"
                    Toast.makeText(this@ChatActivity, "Descarga primero este modelo desde el selector", Toast.LENGTH_LONG).show()
                    return@launch
                }
                progreso.visibility = View.VISIBLE
                progreso.isIndeterminate = true
                tvEstado.text = "Cargando ${m.nombre}…"
                motor.inicializar(m, historialTexto())
                progreso.visibility = View.GONE
                tvEstado.text = "Listo · privado y sin conexión"
                actualizarBotonEnvio()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                progreso.visibility = View.GONE
                tvEstado.text = "No se pudo cargar el modelo"
                Toast.makeText(this@ChatActivity, e.message ?: "Error desconocido", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ───────────────────────── Adjuntos: archivos de texto e imágenes (OCR) ─────────────────────────

    /** Caracteres de adjuntos que caben en el contexto del modelo activo (el resto se recorta por el medio). */
    private fun limiteCaracteres(): Int {
        if (!Ajustes.limiteAuto) return Ajustes.limiteManual
        return when {
            modeloLlamaActual != null -> 10_000
            modeloActual?.vision == true -> 10_000
            else -> 5_000
        }
    }

    private fun adjuntar(uri: Uri) {
        lifecycleScope.launch {
            val nombre = adjuntosProc.nombreDe(uri)
            val mime = contentResolver.getType(uri) ?: ""
            val esImagen = mime.startsWith("image/") ||
                Regex(".*\\.(jpe?g|png|webp|bmp|gif|heic)$", RegexOption.IGNORE_CASE).matches(nombre)
            try {
                tvEstado.text = "Leyendo $nombre…"
                if (nombre.endsWith(".zip", ignoreCase = true)) {
                    abrirProyecto(uri, nombre)
                    return@launch
                }
                if (esImagen) adjuntarImagen(uri, nombre) else adjuntarTexto(uri, nombre)
                mostrarAdjuntos()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.log("ADJ", "⚠ no se pudo adjuntar $nombre: ${e.javaClass.simpleName}: ${e.message}")
                Toast.makeText(this@ChatActivity, e.message ?: "No se pudo adjuntar $nombre", Toast.LENGTH_LONG).show()
                tvEstado.text = "No se pudo adjuntar $nombre"
            }
        }
    }

    private suspend fun abrirProyecto(uri: Uri, nombre: String) {
        check(!generando) { "Espera a que termine la respuesta" }
        check(com.ejemplo.chat.ia.Proyecto.cuantosCambios(this) == 0) { "Hay cambios sin exportar en el proyecto actual. Expórtalos o descártalos en Ajustes › Herramientas." }
        val cuantos = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.ejemplo.chat.ia.Proyecto.abrir(this@ChatActivity, uri)
        }
        Ajustes.proyecto = nombre
        if (modeloActual != null) motor.nuevaConversacion(historialTexto())
        tvEstado.text = "📁 $nombre abierto · $cuantos archivos"
        val aviso = if (modeloLlamaActual != null) "Los proyectos solo funcionan con Gemma." else "Proyecto abierto. Pregunta sobre su código."
        Toast.makeText(this, aviso, Toast.LENGTH_LONG).show()
    }

    private fun mostrarAdjuntos() {
        if (adjuntos.isEmpty()) { tvAdjunto.visibility = View.GONE; return }
        tvAdjunto.text = adjuntos.joinToString("\n") { "📎 ${it.nombre} · ${it.detalle}" } + "\n(toca para quitar todo)"
        tvAdjunto.visibility = View.VISIBLE
        tvEstado.text = "Adjuntos listos · escribe tu pregunta"
    }

    private fun quitarAdjuntos() { adjuntos.clear(); tvAdjunto.visibility = View.GONE }

    private suspend fun adjuntarTexto(uri: Uri, nombre: String) {
        val (texto, cortadoLectura) = withContext(Dispatchers.IO) { adjuntosProc.leerTexto(uri) }
        // Si no cabe en el contexto, se guarda en el Conocimiento y el asistente lo consulta por partes.
        val libre = limiteCaracteres() - adjuntos.sumOf { it.bloque?.length ?: 0 }
        if (Ajustes.herramientaConocimiento && modeloLlamaActual == null && (cortadoLectura || texto.length > libre)) {
            val partes = withContext(Dispatchers.IO) { com.ejemplo.chat.ia.Conocimiento.anadirTexto(this@ChatActivity, nombre, texto) }
            adjuntos.add(Adjunto(nombre, "guardado en Conocimiento · $partes partes",
                "[[ADJ:$nombre]]\nArchivo largo («$nombre», $partes partes) guardado en el conocimiento. Consúltalo con buscarConocimiento, esquemaDocumento y leerParte; no lo des por leído sin consultarlo.\n[[/ADJ]]", null))
            return
        }
        agregarAdjuntoTexto(nombre, texto, cortadoLectura)
    }

    private fun agregarAdjuntoTexto(nombre: String, texto: String, cortadoLectura: Boolean) {
        val usado = adjuntos.sumOf { it.bloque?.length ?: 0 }
        val libre = limiteCaracteres() - usado
        if (libre < 1_000) throw IllegalStateException("Ya hay demasiado contenido adjunto para este modelo. Quita algún adjunto (toca el aviso).")
        val (final, recortado) = adjuntosProc.ajustar(texto, libre)
        val limpio = final.replace("[[/ADJ]]", "[[ /ADJ]]")
        val lineas = limpio.count { it == '\n' } + 1
        val aviso = if (recortado || cortadoLectura) " · recortado" else ""
        adjuntos.add(Adjunto(nombre, "$lineas líneas$aviso", "[[ADJ:$nombre]]\n$limpio\n[[/ADJ]]", null))
        DebugLog.log("ADJ", "texto adjunto «$nombre» · ${texto.length} car → ${limpio.length}${if (recortado) " (recortado por el medio)" else ""} · límite ${limiteCaracteres()}")
    }

    private suspend fun adjuntarImagen(uri: Uri, nombre: String) {
        val ruta = withContext(Dispatchers.IO) { adjuntosProc.reducirImagen(uri) } ?: throw IllegalStateException("No se pudo leer la imagen")
        tvEstado.text = "Reconociendo texto de $nombre (OCR)…"
        val vision = modeloActual?.vision == true
        val textoOcr = if (!Ajustes.ocrSiempre && vision) "" else try { adjuntosProc.ocr(ruta) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            DebugLog.log("ADJ", "⚠ OCR falló: ${e.javaClass.simpleName}: ${e.message}")
            ""
        }
        if (textoOcr.isBlank() && !vision) {
            throw IllegalStateException("No se detectó texto en la imagen y este modelo no puede verla. Elige un modelo con visión (Gemma 4) para describirla.")
        }
        adjuntos.removeAll { it.imagenRuta != null }
        val usado = adjuntos.sumOf { it.bloque?.length ?: 0 }
        val libre = (limiteCaracteres() - usado).coerceAtLeast(1_500)
        val (final, recortado) = adjuntosProc.ajustar(textoOcr, libre)
        val bloque = if (final.isNotBlank()) "[[ADJ:$nombre · OCR]]\n${final.replace("[[/ADJ]]", "[[ /ADJ]]")}\n[[/ADJ]]" else null
        val lineas = if (final.isBlank()) 0 else final.count { it == '\n' } + 1
        val detalle = (if (vision) "la ve el modelo · " else "") + "OCR $lineas líneas" + if (recortado) " · recortado" else ""
        adjuntos.add(Adjunto(nombre, detalle, bloque, ruta))
        DebugLog.log("ADJ", "imagen adjunta «$nombre» · OCR ${textoOcr.length} car · visión=$vision · $ruta")
    }

    private fun nueva() {
        if (generando) return
        if (mensajes.isNotEmpty()) guardarSesion()
        sesionId = UUID.randomUUID().toString()
        limpiarMensajes()
        tituloSesion = "Nueva conversación"
        getSharedPreferences("chat_local", Context.MODE_PRIVATE).edit().putString("sesion", sesionId).apply()
        quitarAdjuntos()
        motor.nuevaConversacion()
        if (modeloLlamaActual != null) lifecycleScope.launch { restaurarContextoLlama() }
        render(null)
        renderSidebar()
        drawer.closeDrawer(GravityCompat.START)
        tvEstado.text = "Nueva conversación"
        etMensaje.requestFocus()
    }

    private fun enviar(): Boolean {
        val texto = etMensaje.text.toString().trim()
        if ((texto.isEmpty() && adjuntos.isEmpty()) || generando) return false
        if (modeloActual == null && modeloLlamaActual == null) return false
        val pregunta = texto.ifEmpty { "Analiza lo adjunto: resume qué ocurre, señala los errores o problemas y propón soluciones." }

        // Texto guardado = bloques de adjuntos + marca de imagen (solo modelos con visión) + pregunta.
        val sb = StringBuilder()
        adjuntos.mapNotNull { it.bloque }.forEach { sb.append(it).append('\n') }
        if (modeloActual?.vision == true) adjuntos.firstOrNull { it.imagenRuta != null }?.let { sb.append("[[IMG:${it.imagenRuta}]]\n") }
        sb.append(pregunta)
        val guardado = sb.toString()

        // Aviso si el mensaje ocupa casi todo el contexto: se quedaría sin sitio para la respuesta.
        val p = perfilContexto()
        val libre = p.ventana - p.reservaRespuesta - p.tokensFijos - 400
        val tokens = com.ejemplo.chat.ia.Compactador.tokens(FormatoMensajes.paraModelo(guardado).length)
        if (Ajustes.compactarContexto && libre > 0 && tokens > libre * 0.6) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Mensaje muy grande")
                .setMessage("Este mensaje ocupa unos $tokens tokens y al modelo le caben unos $libre entre conversación y respuesta, así que puede quedarse sin sitio para responder.\n\n" +
                    "Para archivos largos es mejor guardarlos en Conocimiento (Ajustes) y que el asistente los consulte por partes.")
                .setPositiveButton("Enviar igualmente") { _, _ -> completarEnvio(guardado) }
                .setNegativeButton("Cancelar", null)
                .show()
            return true
        }
        completarEnvio(guardado)
        return true
    }

    private fun completarEnvio(guardado: String) {
        etMensaje.setText("")
        quitarAdjuntos()
        mensajes.add("u" to guardado)
        render(null)
        generarDesde(guardado, guardar = true)
    }

    private fun detenerGeneracion() {
        tvEstado.text = "Deteniendo…"
        if (modeloLlamaActual != null) llamaEngine.detener() else jobTexto?.cancel()
    }

    /** Burbuja de la respuesta que se está escribiendo: se actualiza en sitio, sin reconstruir toda la lista. */
    private var burbujaStreaming: TextView? = null
    private var jobTexto: Job? = null

    private suspend fun generarLlama(prompt: String) {
        val respuesta = StringBuilder()
        render("")                       // crea la burbuja en streaming
        var ultimoRender = 0L
        var trozos = 0
        val inicio = System.currentTimeMillis()
        try {
            llamaEngine.generar(prompt, Ajustes.maxTokens).collect { trozo ->
                respuesta.append(trozo)
                trozos++
                val ahora = System.currentTimeMillis()
                if (ahora - ultimoRender >= 120) {
                    ultimoRender = ahora
                    burbujaStreaming?.text = markdown(FormatoMensajes.visibleDeRespuesta(respuesta.toString(), false))
                    val seg = ((ahora - inicio) / 1000.0).coerceAtLeast(0.1)
                    tvEstado.text = "${modeloLlamaActual?.nombre ?: "Modelo"} · $trozos trozos · ${"%.1f".format(trozos / seg)}/s · ■ para detener"
                    scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                }
            }
        } finally {
            if (respuesta.isNotEmpty()) mensajes.add("m" to respuesta.toString())   // se conserva aunque se detenga
            burbujaStreaming = null
        }
    }

    private suspend fun generarLiteRT(prompt: String, ruta: String?) {
        val respuesta = StringBuilder()
        var fallo: Throwable? = null
        render("")
        var ultimoRender = 0L
        val job = lifecycleScope.launch {
            try {
                motor.generar(prompt, ruta).collect { trozo ->
                    respuesta.append(trozo)
                    val ahora = System.currentTimeMillis()
                    if (ahora - ultimoRender >= 120) {
                        ultimoRender = ahora
                        burbujaStreaming?.text = markdown(FormatoMensajes.visibleDeRespuesta(respuesta.toString(), false))
                        tvEstado.text = "${modeloActual?.nombre ?: "Modelo"} · ${respuesta.length} caracteres · ■ para detener"
                        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                fallo = e
            }
        }
        jobTexto = job
        try {
            job.join()
        } finally {
            jobTexto = null
            val usos = motor.usosHerramientas.joinToString("\n") { "🔧 Herramienta · ${it.replace('\n', ' ')}" }
            val archivos = motor.entregas.joinToString("\n")
            val completa = listOf(respuesta.toString(), usos, archivos).filter { it.isNotEmpty() }.joinToString("\n\n")
            if (completa.isNotEmpty()) mensajes.add("m" to completa)   // se conserva aunque se detenga
            burbujaStreaming = null
        }
        fallo?.let { throw it }
    }

    private fun actualizarBotonEnvio() {
        btnEnviar.text = if (generando) "■" else "↑"
        btnEnviar.contentDescription = if (generando) "Detener" else "Enviar"
        btnEnviar.isEnabled = generando || modeloActual != null || modeloLlamaActual != null
    }

    /** [guardado] es el texto del mensaje tal como se guarda (con marcas de adjuntos); aquí se convierte para el modelo. */
    private fun generarDesde(guardado: String, guardar: Boolean) {
        generando = true; actualizarBotonEnvio()
        val esPrimero = mensajes.indexOfFirst { it.first == "u" } == mensajes.indexOfLast { it.first == "u" }
        val prompt = FormatoMensajes.paraModelo(guardado).let { if (esPrimero) conSistema(it) else it }
        if (Ajustes.mantenerPantalla) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ruta = FormatoMensajes.regexImagen.find(guardado)?.groupValues?.get(1)?.takeIf { File(it).exists() && modeloActual?.vision == true }
        val nombreModelo = modeloLlamaActual?.nombre ?: modeloActual?.nombre ?: ""
        val backend = if (modeloLlamaActual != null) "llama.cpp" else "LiteRT"
        tvEstado.text = "Generando · $nombreModelo"
        DebugLog.log("GEN", "inicio · $backend · $nombreModelo · prompt=${prompt.length} car · imagen=${ruta != null} · ${DebugLog.mem()}")
        DebugLog.markStart("$backend · ${prompt.take(80)}")
        val inicio = System.currentTimeMillis()
        lifecycleScope.launch {
            try {
                val sinHistorial = compactarSiHaceFalta(prompt)
                com.ejemplo.chat.ia.ConversacionActual.fijar(apartados, historialBase())
                // Si el motor no tiene historial (se vació al compactar), este mensaje lleva las instrucciones y el aviso.
                val motorVacio = sinHistorial == true || (desdeMotor > 0 && desdeMotor >= mensajes.size - 1)
                var promptFinal = if (motorVacio && !esPrimero) (if (desdeMotor > 0) notaOmitidos() + "\n\n" else "") + conSistema(prompt) else prompt
                val recuerdos = recuerdosDeLoOmitido(FormatoMensajes.visibleDeUsuario(guardado))
                if (recuerdos.isNotEmpty()) promptFinal = recuerdos + "\n\n" + promptFinal
                if (modeloLlamaActual != null) generarLlama(promptFinal) else generarLiteRT(promptFinal, ruta)
                if (guardar) guardarSesion()
                render(null)
                DebugLog.log("GEN", "fin · $backend · ${System.currentTimeMillis() - inicio} ms · ${DebugLog.mem()}")
            } catch (e: CancellationException) {
                DebugLog.log("GEN", "cancelada · $backend"); throw e
            } catch (e: Exception) {
                DebugLog.log("GEN", "⚠ excepción $backend: ${e.javaClass.name}: ${e.message}")
                val aviso = e.message ?: e.javaClass.simpleName
                val lleno = modeloLlamaActual == null && ("exceeds available state entries" in aviso || "Exceeding the maximum number of tokens" in aviso)
                if (lleno) {
                    // El motor no puede seguir con la conversación llena: se reinicia su contexto (el chat visible se conserva).
                    try { motor.nuevaConversacion() } catch (_: Exception) {}
                    mensajes.add("m" to "⚠ Se llenó el contexto del modelo (${Ajustes.contextoLiteRT} tokens): la conversación y las herramientas activas ocupan demasiado.\n\n" +
                        "He reiniciado la memoria de trabajo del modelo; el chat se conserva, pero no recordará lo anterior. Para que no se repita: " +
                        "elige un perfil con menos herramientas (Ajustes › Herramientas) o sube el contexto (Ajustes › Modelos y rendimiento).")
                    desdeMotor = mensajes.size
                } else {
                    mensajes.add("m" to "Error: $aviso")
                }
                render(null)
            } finally {
                progreso.visibility = View.GONE
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                DebugLog.markEnd()
                generando = false
                actualizarBotonEnvio()
                tvEstado.text = "Listo · $nombreModelo"
            }
        }
    }

    // ───────────────────────── Ajustes ─────────────────────────

    private var firmaAntesDeAjustes = ""

    private val lanzadorAjustes = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        alVolverDeAjustes(r.data)
    }

    private fun abrirAjustes() {
        firmaAntesDeAjustes = Ajustes.firmaRecarga()
        lanzadorAjustes.launch(Intent(this, AjustesActivity::class.java))
    }

    /** Aplica lo que pudo cambiar en Ajustes: aspecto, modelos borrados, conversaciones, recarga del modelo y acciones. */
    private fun alVolverDeAjustes(datos: Intent?) {
        render(null)   // tamaño de texto, razonamiento visible...

        // Modelos borrados desde Ajustes mientras estaban cargados
        val llamaActual = modeloLlamaActual
        if (llamaActual != null && !llamaManager.modeloListo(llamaActual)) {
            llamaEngine.liberar(); modeloLlamaActual = null; btnModelo.text = "Modelo"; actualizarBotonEnvio()
            tvEstado.text = "Has borrado el modelo en uso: elige otro"
        }
        val liteActual = modeloActual
        if (liteActual != null && !motor.modeloDescargado(liteActual)) {
            motor.liberar(); modeloActual = null; btnModelo.text = "Modelo"; actualizarBotonEnvio()
            tvEstado.text = "Has borrado el modelo en uso: elige otro"
        }

        // Todas las conversaciones borradas
        if (datos?.getBooleanExtra(AjustesActivity.EXTRA_CONVERSACIONES_BORRADAS, false) == true) {
            limpiarMensajes()
            sesionId = UUID.randomUUID().toString()
            tituloSesion = "Nueva conversación"
            getSharedPreferences("chat_local", Context.MODE_PRIVATE).edit().putString("sesion", sesionId).apply()
            quitarAdjuntos()
            motor.nuevaConversacion()
            if (modeloLlamaActual != null) lifecycleScope.launch { restaurarContextoLlama() }
            render(null)
            renderSidebar()
        }

        // Hilos, contexto o motor LiteRT cambiados: hay que recargar el modelo para que surtan efecto
        if (firmaAntesDeAjustes != Ajustes.firmaRecarga() && !generando && (modeloLlamaActual != null || modeloActual != null)) {
            DebugLog.log("APP", "ajustes de rendimiento cambiados (${firmaAntesDeAjustes} → ${Ajustes.firmaRecarga()}): se recarga el modelo")
            recargarModeloActual()
        }

        when (datos?.getStringExtra(AjustesActivity.EXTRA_ACCION)) {
            "benchmark" -> ejecutarBenchmark()
            "adjuntar_log" -> adjuntarRegistro()
        }
    }

    private fun recargarModeloActual() {
        val l = modeloLlamaActual
        if (l != null) { prepararLlama(l); return }
        val m = modeloActual
        if (m != null) preparar(m)
    }

    /** Ajustes → "Descargar solo con WiFi". */
    private fun permitirDescarga(): Boolean {
        if (!Ajustes.soloWifi) return true
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val wifi = caps != null && (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
        if (!wifi) Toast.makeText(this, "Las descargas están limitadas a WiFi (Ajustes). Conéctate a una red WiFi.", Toast.LENGTH_LONG).show()
        return wifi
    }

    /** Ajustes → "Adjuntar el registro a la conversación": el registro se compacta y recorta como cualquier otro adjunto. */
    private fun adjuntarRegistro() {
        val texto = DebugLog.read(120_000)
        if (texto.isBlank()) { Toast.makeText(this, "El registro está vacío", Toast.LENGTH_SHORT).show(); return }
        try {
            agregarAdjuntoTexto("debug.log", DebugLog.resumen() + "\n\n" + texto, false)
            mostrarAdjuntos()
            if (etMensaje.text.isNullOrBlank()) etMensaje.setText("Analiza este registro de la app: ¿qué falla y cómo se arregla?")
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: "No se pudo adjuntar el registro", Toast.LENGTH_LONG).show()
        }
    }

    /** Mide primer token, velocidad de generación y procesado del prompt con el modelo cargado y los ajustes actuales. */
    private fun ejecutarBenchmark() {
        if (generando) return
        val llama = modeloLlamaActual
        val lite = modeloActual
        if (llama == null && lite == null) {
            Toast.makeText(this, "Carga un modelo antes de medir.", Toast.LENGTH_LONG).show()
            return
        }
        val nombre = llama?.nombre ?: lite?.nombre ?: "modelo"
        generando = true
        actualizarBotonEnvio()
        tvEstado.text = "Benchmark en curso · $nombre…"
        progreso.visibility = View.VISIBLE
        progreso.isIndeterminate = true
        if (Ajustes.mantenerPantalla) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lifecycleScope.launch {
            jobTexto = coroutineContext[Job]
            var informe = ""
            try {
                val prompt = "Explica en unas 100 palabras qué es un servicio en Android y cuándo conviene usarlo."
                val t0 = System.currentTimeMillis()
                var primero = 0L
                var trozos = 0
                var caracteres = 0
                val flujo = if (llama != null) llamaEngine.generar(prompt, 160) else motor.generar(prompt, null)
                flujo.collect { t ->
                    if (trozos == 0) primero = System.currentTimeMillis() - t0
                    trozos++
                    caracteres += t.length
                }
                val total = System.currentTimeMillis() - t0
                val genMs = (total - primero).coerceAtLeast(1)
                informe = if (llama != null) {
                    val estado = LlamaCppNative.ultimoEstado()
                    val generados = Regex("generados=(\\d+)").find(estado)?.groupValues?.get(1)?.toIntOrNull() ?: trozos
                    val promptTok = Regex("tokens_prompt=(\\d+)").find(estado)?.groupValues?.get(1)?.toIntOrNull()
                    val tps = if (generados > 1) (generados - 1) * 1000.0 / genMs else 0.0
                    val prefill = if (promptTok != null && primero > 0) "Procesado del prompt: ≈ ${"%.0f".format(Locale.US, promptTok * 1000.0 / primero)} tokens/s ($promptTok tokens)\n" else ""
                    "Modelo: $nombre\nPrimer token: $primero ms\nGeneración: ${"%.1f".format(Locale.US, tps)} tokens/s ($generados tokens)\n$prefill" +
                        "Hilos: ${Ajustes.hilos} · contexto: ${Ajustes.contexto}\nMemoria: ${DebugLog.mem()}"
                } else {
                    val cps = caracteres * 1000.0 / genMs
                    "Modelo: $nombre\nPrimer fragmento: $primero ms\nGeneración: ≈ ${"%.0f".format(Locale.US, cps)} caracteres/s " +
                        "(≈ ${"%.1f".format(Locale.US, cps / 3.5)} tokens/s si cada token son ~3.5 caracteres)\nMemoria: ${DebugLog.mem()}"
                }
            } catch (e: CancellationException) {
                informe = "Benchmark detenido."
            } catch (e: Exception) {
                informe = "Error en el benchmark: ${e.message ?: e.javaClass.simpleName}"
            }
            // El benchmark deja su pregunta en el contexto del modelo: se restaura el de la conversación actual.
            withContext(kotlinx.coroutines.NonCancellable) {
                try {
                    if (llama != null) restaurarContextoLlama() else motor.nuevaConversacion(historialTexto())
                } catch (e: Exception) {
                    DebugLog.log("BENCH", "⚠ no se pudo restaurar el contexto: ${e.message}")
                }
            }
            DebugLog.log("BENCH", informe.replace("\n", " · "))
            jobTexto = null
            progreso.visibility = View.GONE
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            generando = false
            actualizarBotonEnvio()
            tvEstado.text = "Listo · $nombre"
            AlertDialog.Builder(this@ChatActivity)
                .setTitle("Benchmark")
                .setMessage(informe)
                .setPositiveButton("Cerrar", null)
                .setNeutralButton("Copiar") { _, _ ->
                    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("benchmark", informe))
                }
                .show()
        }
    }

    // ───────────────────────── Liberar el modelo por inactividad ─────────────────────────

    private val manejadorInactividad = android.os.Handler(android.os.Looper.getMainLooper())
    private var liberadoPorInactividad = false
    private val liberarPorInactividad = Runnable {
        if (!generando && (modeloLlamaActual != null || modeloActual != null)) {
            DebugLog.log("APP", "modelo liberado de la memoria tras ${Ajustes.inactividadMin} min en segundo plano · ${DebugLog.mem()}")
            llamaEngine.liberar()
            motor.liberar()
            liberadoPorInactividad = true
        }
    }

    override fun onStop() {
        super.onStop()
        val min = Ajustes.inactividadMin
        if (min > 0 && !generando) manejadorInactividad.postDelayed(liberarPorInactividad, min * 60_000L)
    }

    override fun onStart() {
        super.onStart()
        manejadorInactividad.removeCallbacks(liberarPorInactividad)
        if (liberadoPorInactividad) {
            liberadoPorInactividad = false
            DebugLog.log("APP", "regreso a la app: se recarga el modelo liberado por inactividad")
            recargarModeloActual()
        }
    }

    override fun onDestroy() {
        manejadorInactividad.removeCallbacks(liberarPorInactividad)
        llamaEngine.liberar()
        motor.liberar()
        super.onDestroy()
    }
}
