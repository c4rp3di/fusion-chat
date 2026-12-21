package com.ejemplo.chat.ia

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.tool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

// Motor de IA local (LiteRT-LM). Descarga un modelo .litertlm a filesDir la
// primera vez y luego responde sin conexion. Usa MotorIA desde tu propia UI:
//   val motor = MotorIA(this)
//   val m = MotorIA.MODELOS[0]
//   lifecycleScope.launch {
//       if (!motor.modeloDescargado(m)) motor.descargarModelo(m) { p -> /* 0..100 */ }
//       motor.inicializar(m)
//       motor.generar("Hola").collect { trozo -> /* texto en streaming */ }
//   }
class MotorIA(private val context: Context) {

    data class Modelo(val id: String, val nombre: String, val url: String, val archivo: String, val tamanoMb: Int, val vision: Boolean = false)

    enum class Estado { NO_DESCARGADO, DESCARGANDO, LISTO, ERROR }

    companion object {
        val MODELOS = listOf(
            Modelo(
                "gemma4-e2b", "Gemma 4 E2B",
                "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
                "gemma-4-E2B-it.litertlm", 2600, true
            ),
            Modelo(
                "gemma4-e4b", "Gemma 4 E4B",
                "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
                "gemma-4-E4B-it.litertlm", 3700, true
            )
        )
    }

    var estado: Estado = Estado.NO_DESCARGADO
        private set

    private var engine: Engine? = null
    private var conversacion: Conversation? = null

    /** Herramientas usadas en la respuesta en curso. */
    val usosHerramientas = java.util.concurrent.CopyOnWriteArrayList<String>()
    /** Archivos entregados en la respuesta en curso, como líneas para el mensaje. */
    val entregas = java.util.concurrent.CopyOnWriteArrayList<String>()

    private fun anotarEntrega(f: java.io.File) {
        entregas.add(Entregas.linea(f))
        anotarUso("Archivo preparado: ${f.name}")
    }

    /** Aviso para la interfaz; se llama fuera del hilo principal. */
    var alUsarHerramienta: ((String) -> Unit)? = null

    private fun anotarUso(texto: String) {
        usosHerramientas.add(texto)
        DebugLog.log("TOOL", texto)
        alUsarHerramienta?.invoke(texto)
    }

    /** Pide al usuario que acepte lo que el asistente quiere guardar. Se llama fuera del hilo principal. */
    var confirmar: ((titulo: String, texto: String) -> Boolean)? = null

    private fun pedirConfirmacion(texto: String): Boolean =
        if (!Ajustes.confirmarMemoria) true else (confirmar?.invoke("El asistente quiere guardar", texto) ?: false)

    /** Todo lo que escribe en GitHub se confirma siempre. */
    private fun pedirGitHub(texto: String): Boolean = confirmar?.invoke("El asistente quiere usar GitHub", texto) ?: false

    /** Los cambios al código siempre se confirman. */
    private fun pedirCambio(texto: String): Boolean = confirmar?.invoke("El asistente propone un cambio", texto) ?: false

    private fun herramientas() = listOfNotNull(
        if (Ajustes.herramientaCalculadora) tool(HerramientaCalculadora(::anotarUso)) else null,
        if (Ajustes.herramientaFecha) tool(HerramientaFecha(::anotarUso)) else null,
        if (Ajustes.herramientaWeb) tool(HerramientaWeb(::anotarUso)) else null,
        if (Ajustes.proyecto.isNotEmpty()) tool(HerramientaProyecto(context, ::anotarUso, ::pedirCambio, ::anotarEntrega)) else null,
        if (Ajustes.herramientaConocimiento) tool(HerramientaConocimiento(context, ::anotarUso)) else null,
        if (Ajustes.memoriaActiva) tool(HerramientaMemoria(context, ::anotarUso, ::pedirConfirmacion)) else null,
        if (Ajustes.herramientaEntrega) tool(HerramientaEntrega(context, ::anotarUso, ::anotarEntrega)) else null,
        if (Ajustes.githubHerramientas && GitHub.configurado(context)) tool(HerramientaGitHubLectura(context, ::anotarUso)) else null,
        if (Ajustes.githubHerramientas && GitHub.configurado(context) && Ajustes.githubEscritura) tool(HerramientaGitHubEscritura(context, ::anotarUso, ::pedirGitHub)) else null
    )

    private fun carpeta(): File = File(context.filesDir, "modelos-ia").apply { mkdirs() }
    private fun archivoDe(m: Modelo): File = File(carpeta(), m.archivo)

    fun modeloDescargado(m: Modelo): Boolean = archivoDe(m).exists()

    /** Borra el modelo (y su descarga parcial) del móvil. */
    fun eliminarModelo(m: Modelo): Boolean {
        val destino = archivoDe(m)
        val parcial = File(carpeta(), m.archivo + ".part")
        return (!destino.exists() || destino.delete()) && (!parcial.exists() || parcial.delete())
    }

    fun espacioLibreMb(): Long = carpeta().usableSpace / (1024 * 1024)

    private fun hayRed(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // Descarga con reanudacion (archivo .part + cabecera Range).
    // onProgreso (0..100) se llama en el hilo principal.
    suspend fun descargarModelo(m: Modelo, onProgreso: (Int) -> Unit) {
        if (modeloDescargado(m)) { estado = Estado.LISTO; return }
        if (!hayRed()) { estado = Estado.ERROR; throw IllegalStateException("Sin conexion para descargar el modelo") }
        if (espacioLibreMb() < m.tamanoMb + 200) {
            estado = Estado.ERROR
            throw IllegalStateException("Espacio insuficiente: hacen falta unos " + (m.tamanoMb + 200) + " MB libres")
        }
        estado = Estado.DESCARGANDO
        try {
            withContext(Dispatchers.IO) {
                val destino = archivoDe(m)
                val parcial = File(carpeta(), m.archivo + ".part")
                val yaBajado = if (parcial.exists()) parcial.length() else 0L
                val con = URL(m.url).openConnection() as HttpURLConnection
                con.connectTimeout = 15000
                con.readTimeout = 30000
                con.instanceFollowRedirects = true
                if (yaBajado > 0) con.setRequestProperty("Range", "bytes=" + yaBajado + "-")
                val codigo = con.responseCode
                if (codigo == 416 && parcial.exists()) {
                    parcial.renameTo(destino)
                    return@withContext
                }
                if (codigo != 200 && codigo != 206) throw IllegalStateException("Descarga rechazada (HTTP " + codigo + ")")
                val reanuda = codigo == 206
                var leidos = if (reanuda) yaBajado else 0L
                val total = leidos + con.contentLengthLong
                var ultimo = -1
                con.inputStream.use { entrada ->
                    FileOutputStream(parcial, reanuda).use { salida ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = entrada.read(buf)
                            if (n < 0) break
                            salida.write(buf, 0, n)
                            leidos += n
                            ensureActive()
                            if (total > 0) {
                                val p = (leidos * 100 / total).toInt()
                                if (p != ultimo) {
                                    ultimo = p
                                    withContext(Dispatchers.Main) { onProgreso(p) }
                                }
                            }
                        }
                    }
                }
                if (!parcial.renameTo(destino)) throw IllegalStateException("No se pudo guardar el modelo")
            }
            estado = Estado.LISTO
        } catch (e: CancellationException) {
            estado = Estado.NO_DESCARGADO
            throw e
        } catch (e: Exception) {
            estado = Estado.ERROR
            throw e
        }
    }

    private fun config(ruta: String, cache: String, gpu: Boolean, vision: Boolean): EngineConfig {
        val fondo = if (gpu) Backend.GPU() else Backend.CPU()
        // maxNumTokens es la ventana de contexto: sin ella se usa la del modelo, y con muchas herramientas se llena enseguida.
        val contexto = Ajustes.contextoLiteRT
        return if (vision) EngineConfig(modelPath = ruta, backend = fondo, visionBackend = fondo, maxNumTokens = contexto, cacheDir = cache)
        else EngineConfig(modelPath = ruta, backend = fondo, maxNumTokens = contexto, cacheDir = cache)
    }

    // historial: lista de pares (rol, texto) con rol "u" (usuario) o "m" (modelo).
    private fun crearConversacion(e: Engine, historial: List<Pair<String, String>>): Conversation {
        ConsumoContexto.reiniciar()
        val iniciales = historial.takeLast(60).map {
            if (it.first == "u") Message.user(it.second) else Message.model(it.second)
        }
        return e.createConversation(ConversationConfig(initialMessages = iniciales, tools = herramientas()))
    }

    // Carga el modelo (puede tardar unos segundos).
    suspend fun inicializar(m: Modelo, historial: List<Pair<String, String>> = emptyList()) {
        withContext(Dispatchers.IO) {
            liberar()
            val ruta = archivoDe(m).absolutePath
            val cache = context.cacheDir.path
            Ajustes.init(context)
            // Automático = CPU: en GPU, Gemma 4 puede alterar cifras al copiarlas. La GPU queda como opción manual.
            val gpu = Ajustes.backendLiteRT == 2
            val nuevo = Engine(config(ruta, cache, gpu, m.vision)).also { it.initialize() }
            engine = nuevo
            conversacion = crearConversacion(nuevo, historial)
        }
    }

    fun nuevaConversacion(historial: List<Pair<String, String>> = emptyList()) {
        val e = engine ?: return
        try { conversacion?.close() } catch (ex: Exception) { }
        conversacion = crearConversacion(e, historial)
    }

    // Respuesta en streaming. rutaImagen solo funciona con modelos con vision = true.
    fun generar(prompt: String, rutaImagen: String? = null): Flow<String> {
        val c = conversacion ?: throw IllegalStateException("Llama a inicializar() antes de generar()")
        usosHerramientas.clear()
        entregas.clear()
        val flujo = if (rutaImagen != null) {
            c.sendMessageAsync(Contents.of(Content.ImageFile(rutaImagen), Content.Text(prompt)))
        } else {
            c.sendMessageAsync(prompt)
        }
        return flujo.map { it.toString() }
    }

    fun liberar() {
        try { conversacion?.close() } catch (e: Exception) { }
        try { engine?.close() } catch (e: Exception) { }
        conversacion = null
        engine = null
    }
}
