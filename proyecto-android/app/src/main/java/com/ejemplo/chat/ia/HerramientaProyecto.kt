package com.ejemplo.chat.ia

import android.content.Context
import android.net.Uri
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Un único proyecto abierto: una copia del ZIP en filesDir. El ZIP nunca se modifica ni se descomprime en disco.
 * Los cambios que acepta el usuario se guardan aparte (proyecto_cambios.json) y se exportan como un ZIP nuevo.
 */
object Proyecto {
    private const val MAX_ZIP = 50L * 1024 * 1024
    private const val MAX_ARCHIVO = 500_000
    private val binarios = setOf("png", "jpg", "jpeg", "webp", "gif", "so", "jar", "apk", "aar", "class", "dex",
        "zip", "gguf", "litertlm", "tflite", "bin", "keystore", "jks", "ttf", "otf", "mp3", "mp4", "pdf")

    private fun archivo(c: Context) = File(c.filesDir, "proyecto.zip")
    private fun archivoCambios(c: Context) = File(c.filesDir, "proyecto_cambios.json")

    /** Archivo del ZIP o archivo nuevo creado por el asistente (entry == null). */
    private class Fuente(val nombre: String, val entry: ZipEntry?)

    // ── Apertura y cambios pendientes ──────────────────────────────────────────────────────

    /** Copia el ZIP elegido y devuelve cuántos archivos contiene. Descarta los cambios pendientes. Llamar fuera del hilo principal. */
    fun abrir(c: Context, uri: Uri): Int {
        val nuevo = File(c.filesDir, "proyecto.zip.part")
        try {
            c.contentResolver.openInputStream(uri)!!.use { entrada ->
                nuevo.outputStream().use { salida ->
                    val buf = ByteArray(65_536)
                    var total = 0L
                    while (true) {
                        val n = entrada.read(buf)
                        if (n < 0) break
                        total += n
                        check(total <= MAX_ZIP) { "El ZIP supera los 50 MB" }
                        salida.write(buf, 0, n)
                    }
                }
            }
            val cuantos = ZipFile(nuevo).use { z -> z.entries().asSequence().count { !it.isDirectory } }
            check(cuantos > 0) { "El ZIP está vacío" }
            check(nuevo.renameTo(archivo(c))) { "No se pudo guardar el proyecto" }
            archivoCambios(c).delete()
            return cuantos
        } finally {
            nuevo.delete()
        }
    }

    fun cerrar(c: Context) { archivo(c).delete(); archivoCambios(c).delete() }

    private fun cargarCambios(c: Context): MutableMap<String, String> = try {
        val json = JSONObject(archivoCambios(c).readText())
        json.keys().asSequence().associateWith { json.getString(it) }.toMutableMap()
    } catch (_: Exception) { mutableMapOf() }

    private fun guardarCambios(c: Context, m: Map<String, String>) {
        val json = JSONObject()
        m.forEach { (k, v) -> json.put(k, v) }
        archivoCambios(c).writeText(json.toString())
    }

    fun cuantosCambios(c: Context): Int = cargarCambios(c).size

    fun descartarCambios(c: Context) { archivoCambios(c).delete() }

    /** Una línea por archivo cambiado: «ruta · modificado» o «ruta · nuevo». */
    fun resumenCambios(c: Context): List<String> {
        val cambios = cargarCambios(c)
        if (cambios.isEmpty() || !archivo(c).exists()) return emptyList()
        val existentes = ZipFile(archivo(c)).use { z -> z.entries().asSequence().map { it.name }.toSet() }
        return cambios.keys.sorted().map { "$it · ${if (it in existentes) "modificado" else "nuevo"}" }
    }

    /** Los cambios aceptados con rutas de repositorio: se quita la carpeta raíz del ZIP, como en «Download ZIP» de GitHub. */
    fun cambiosParaRepositorio(c: Context): Map<String, String> {
        val cambios = cargarCambios(c)
        if (cambios.isEmpty() || !archivo(c).exists()) return emptyMap()
        val raiz = ZipFile(archivo(c)).use { z -> z.entries().asSequence().map { it.name.substringBefore('/', "") }.distinct().toList() }
            .singleOrNull()?.takeIf { it.isNotEmpty() }
        return cambios.mapKeys { (k, _) -> if (raiz != null && k.startsWith("$raiz/")) k.removePrefix("$raiz/") else k }
    }

    /** Prepara el ZIP con los cambios en la carpeta de entregas, para mostrarlo en el chat. */
    fun entregar(c: Context): File {
        check(archivo(c).exists()) { "No hay ningún proyecto abierto" }
        check(cuantosCambios(c) > 0) { "No hay cambios aceptados que exportar" }
        val base = Ajustes.proyecto.removeSuffix(".zip").ifBlank { "proyecto" }
        Entregas.carpeta(c).mkdirs()
        val f = File(Entregas.carpeta(c), Entregas.nombreSeguro("${base}_modificado.zip"))
        f.outputStream().use { exportar(c, it) }
        return f
    }

    /** Escribe un ZIP con el proyecto original más los cambios aceptados. Devuelve cuántos archivos cambian. */
    fun exportar(c: Context, destino: OutputStream): Int {
        val cambios = cargarCambios(c)
        ZipFile(archivo(c)).use { z ->
            ZipOutputStream(destino).use { zo ->
                val vistos = mutableSetOf<String>()
                for (e in z.entries().asSequence()) {
                    vistos.add(e.name)
                    zo.putNextEntry(ZipEntry(e.name))
                    val nuevo = cambios[e.name]
                    if (!e.isDirectory) {
                        if (nuevo != null) zo.write(nuevo.toByteArray(Charsets.UTF_8))
                        else z.getInputStream(e).use { it.copyTo(zo) }
                    }
                    zo.closeEntry()
                }
                for ((nombre, texto) in cambios) {
                    if (nombre in vistos) continue
                    zo.putNextEntry(ZipEntry(nombre))
                    zo.write(texto.toByteArray(Charsets.UTF_8))
                    zo.closeEntry()
                }
            }
        }
        return cambios.size
    }

    // ── Lectura (ve también los cambios aceptados) ─────────────────────────────────────────

    private fun <T> usar(c: Context, f: (ZipFile, List<Fuente>, Map<String, String>) -> T): T {
        val cambios = cargarCambios(c)
        return ZipFile(archivo(c)).use { z ->
            val deZip = z.entries().asSequence().filter { !it.isDirectory }.map { Fuente(it.name, it) }.toList()
            val nombres = deZip.map { it.nombre }.toSet()
            val nuevos = cambios.keys.filter { it !in nombres }.sorted().map { Fuente(it, null) }
            f(z, deZip + nuevos, cambios)
        }
    }

    private fun textoDe(z: ZipFile, f: Fuente, cambios: Map<String, String>): String? {
        cambios[f.nombre]?.let { return it }
        val e = f.entry ?: return null
        if (e.name.substringAfterLast('.').lowercase() in binarios || e.size > MAX_ARCHIVO) return null
        val datos = z.getInputStream(e).use { entrada ->
            val salida = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16_384)
            while (salida.size() <= MAX_ARCHIVO) {
                val n = entrada.read(buf)
                if (n < 0) break
                salida.write(buf, 0, n)
            }
            salida.toByteArray()
        }
        if (datos.size > MAX_ARCHIVO || datos.any { it == 0.toByte() }) return null
        return String(datos, Charsets.UTF_8)
    }

    private fun resolver(fuentes: List<Fuente>, ruta: String): Fuente =
        fuentes.firstOrNull { it.nombre == ruta }
            ?: fuentes.singleOrNull { it.nombre.endsWith("/$ruta") }
            ?: throw IllegalArgumentException("no existe o hay varios con ese nombre; usa la ruta completa")

    fun listar(c: Context, filtro: String): String = usar(c) { _, todos, cambios ->
        val vistos = todos.filter { it.nombre.contains(filtro.trim(), ignoreCase = true) }
        if (vistos.isEmpty()) "No hay archivos que coincidan."
        else vistos.take(150).joinToString("\n") {
            it.nombre + when {
                it.entry == null -> " (nuevo)"
                it.nombre in cambios -> " (modificado)"
                else -> " (${it.entry?.size ?: 0} bytes)"
            }
        } + if (vistos.size > 150) "\n[Hay ${vistos.size - 150} más: usa un filtro]" else ""
    }

    fun buscar(c: Context, texto: String): String = usar(c) { z, todos, cambios ->
        require(texto.isNotBlank()) { "texto vacío" }
        val salida = mutableListOf<String>()
        for (f in todos) {
            val ls = textoDe(z, f, cambios)?.lines() ?: continue
            for ((i, linea) in ls.withIndex()) {
                if (linea.contains(texto, ignoreCase = true)) salida.add("${f.nombre}:${i + 1}: ${linea.trim().take(160)}")
                if (salida.size >= 30) break
            }
            if (salida.size >= 30) break
        }
        if (salida.isEmpty()) "No se encontró «$texto»." else salida.joinToString("\n")
    }

    fun leer(c: Context, ruta: String, desde: Int): String = usar(c) { z, todos, cambios ->
        val f = resolver(todos, ruta)
        val ls = textoDe(z, f, cambios)?.lines() ?: throw IllegalArgumentException("no es un archivo de texto o es demasiado grande")
        val inicio = desde.coerceIn(1, ls.size.coerceAtLeast(1))
        val salida = StringBuilder("${f.nombre} (${ls.size} líneas)\n")
        var i = inicio - 1
        val tope = ConsumoContexto.limite() - 250   // para que el aviso «Sigue…» no lo recorte ConsumoContexto
        while (i < ls.size && salida.length < tope) {
            salida.append(i + 1).append(": ").append(ls[i].take(300)).append('\n')
            i++
        }
        if (i < ls.size) salida.append("[Sigue: pide desde la línea ${i + 1}]")
        salida.toString()
    }

    // ── Cambios propuestos ─────────────────────────────────────────────────────────────────

    private val numeroDeLinea = Regex("^\\s*\\d+: ?")

    /** Quita los «12: » que añade leerArchivo, por si el modelo los copia. */
    private fun sinNumeros(t: String): String {
        val ls = t.lines()
        val con = ls.filter { it.isNotBlank() }
        return if (con.isNotEmpty() && con.all { numeroDeLinea.containsMatchIn(it) }) ls.joinToString("\n") { it.replace(numeroDeLinea, "") } else t
    }

    private fun rutaValida(ruta: String) {
        require(ruta.isNotBlank() && ruta.length <= 200 && !ruta.startsWith("/") && '\\' !in ruta && ".." !in ruta.split('/')) { "ruta no válida" }
    }

    /** Si todo el ZIP está dentro de una carpeta raíz, los archivos nuevos van dentro de ella. */
    private fun conRaiz(z: ZipFile, ruta: String): String {
        val raices = z.entries().asSequence().map { it.name.substringBefore('/', "") }.distinct().toList()
        val raiz = raices.singleOrNull()?.takeIf { it.isNotEmpty() } ?: return ruta
        return if (ruta.startsWith("$raiz/")) ruta else "$raiz/$ruta"
    }

    fun proponerCambio(c: Context, ruta: String, actual: String, nuevo: String, confirmar: (String) -> Boolean): String =
        usar(c) { z, todos, cambios ->
            val f = resolver(todos, ruta)
            val contenido = textoDe(z, f, cambios) ?: throw IllegalArgumentException("no es un archivo de texto o es demasiado grande")
            var buscar = sinNumeros(actual)
            var reemplazo = sinNumeros(nuevo)
            require(buscar.isNotEmpty()) { "el texto actual está vacío" }
            if ("\r\n" in contenido && "\r\n" !in buscar) {
                buscar = buscar.replace("\n", "\r\n"); reemplazo = reemplazo.replace("\n", "\r\n")
            }
            val pos = contenido.indexOf(buscar)
            require(pos >= 0) { "el texto actual no aparece en el archivo; cópialo exactamente de leerArchivo, sin los números de línea" }
            require(contenido.indexOf(buscar, pos + 1) < 0) { "el texto actual aparece más de una vez; incluye más líneas alrededor" }
            val resultado = contenido.substring(0, pos) + reemplazo + contenido.substring(pos + buscar.length)
            require(resultado.length <= MAX_ARCHIVO) { "el archivo resultante es demasiado grande" }
            require(resultado != contenido) { "el cambio no modifica nada" }
            if (!confirmar("Archivo: ${f.nombre}\n\n" + vistaPrevia(contenido, pos, buscar, reemplazo)))
                return@usar "El usuario ha rechazado el cambio. No lo repitas sin que te lo pida."
            val todosLosCambios = cargarCambios(c)
            todosLosCambios[f.nombre] = resultado
            guardarCambios(c, todosLosCambios)
            "Cambio aplicado a la copia de ${f.nombre}. El proyecto original no se ha modificado; el usuario puede exportar la copia desde Ajustes."
        }

    fun crearArchivo(c: Context, ruta: String, contenido: String, confirmar: (String) -> Boolean): String =
        usar(c) { z, todos, cambios ->
            rutaValida(ruta)
            require(ruta.substringAfterLast('.').lowercase() !in binarios) { "solo se pueden crear archivos de texto" }
            require(contenido.isNotEmpty() && contenido.length <= MAX_ARCHIVO) { "el contenido está vacío o es demasiado grande" }
            val nombre = conRaiz(z, ruta.trim())
            require(todos.none { it.nombre == nombre }) { "ese archivo ya existe; usa proponerCambio" }
            val lineas = contenido.lines()
            val vista = lineas.take(40).joinToString("\n") { "+ $it" } + if (lineas.size > 40) "\n… (${lineas.size - 40} líneas más)" else ""
            if (!confirmar("Archivo nuevo: $nombre\n\n$vista")) return@usar "El usuario ha rechazado el archivo."
            val todosLosCambios = cargarCambios(c)
            todosLosCambios[nombre] = contenido
            guardarCambios(c, todosLosCambios)
            "Archivo $nombre creado en la copia."
        }

    /** Antes y después con dos líneas de contexto: «-» lo que sale, «+» lo que entra. */
    private fun vistaPrevia(contenido: String, pos: Int, antiguo: String, nuevo: String): String {
        val antes = contenido.substring(0, pos).split('\n')
        val despues = contenido.substring(pos + antiguo.length).split('\n')
        val comienzo = antes.last()
        val cola = despues.first()
        val salida = mutableListOf("Línea ${antes.size}")
        antes.dropLast(1).takeLast(2).forEach { salida.add("  " + it.trimEnd('\r')) }
        (comienzo + antiguo + cola).split('\n').forEach { salida.add("- " + it.trimEnd('\r')) }
        (comienzo + nuevo + cola).split('\n').forEach { salida.add("+ " + it.trimEnd('\r')) }
        despues.drop(1).take(2).forEach { salida.add("  " + it.trimEnd('\r')) }
        return if (salida.size > 70) salida.take(70).joinToString("\n") + "\n… (${salida.size - 70} líneas más)" else salida.joinToString("\n")
    }
}

class HerramientaProyecto(
    private val c: Context,
    private val alUsar: (String) -> Unit,
    private val confirmar: (String) -> Boolean,
    private val entregar: (File) -> Unit
) : ToolSet {
    @Tool(description = "Lista los archivos del proyecto que el usuario ha abierto.")
    fun listarArchivos(
        @ToolParam(description = "Parte del nombre o de la ruta; vacío para listar todo") filtro: String = ""
    ): String = hacer("Listando archivos $filtro") { Proyecto.listar(c, filtro) }

    @Tool(description = "Busca un texto en todos los archivos del proyecto abierto. Devuelve archivo, número de línea y línea.")
    fun buscarEnProyecto(
        @ToolParam(description = "Texto exacto a buscar, por ejemplo un nombre de función") texto: String
    ): String = hacer("Buscando en el proyecto «$texto»") { Proyecto.buscar(c, texto) }

    @Tool(description = "Lee un archivo del proyecto abierto, con números de línea.")
    fun leerArchivo(
        @ToolParam(description = "Ruta del archivo dentro del proyecto") ruta: String,
        @ToolParam(description = "Línea desde la que leer. Por defecto 1") desdeLinea: Int = 1
    ): String = hacer("Leyendo $ruta desde la línea $desdeLinea") { Proyecto.leer(c, ruta, desdeLinea) }

    @Tool(description = "Propone un cambio en un archivo del proyecto: sustituye un fragmento exacto por otro. Lee antes el archivo con leerArchivo. El usuario verá el antes y el después y debe aceptarlo; el proyecto original no se modifica, solo una copia que se puede exportar.")
    fun proponerCambio(
        @ToolParam(description = "Ruta del archivo") ruta: String,
        @ToolParam(description = "Fragmento actual, copiado exactamente y sin números de línea. Debe aparecer una sola vez") textoActual: String,
        @ToolParam(description = "Texto que lo sustituye") textoNuevo: String
    ): String = hacer("Proponiendo un cambio en $ruta") { Proyecto.proponerCambio(c, ruta, textoActual, textoNuevo, confirmar) }

    @Tool(description = "Propone crear un archivo de texto nuevo en el proyecto. El usuario debe aceptarlo; se añade a la copia exportable.")
    fun crearArchivo(
        @ToolParam(description = "Ruta del archivo nuevo, por ejemplo ia/Ayuda.kt") ruta: String,
        @ToolParam(description = "Contenido completo del archivo") contenido: String
    ): String = hacer("Proponiendo crear $ruta") { Proyecto.crearArchivo(c, ruta, contenido, confirmar) }

    @Tool(description = "Entrega al usuario, dentro del chat, el proyecto como ZIP con los cambios aceptados, para que lo guarde o lo comparta. Úsala cuando el usuario pida el ZIP o el resultado final.")
    fun exportarProyecto(): String = hacer("Preparando el ZIP del proyecto") {
        val f = Proyecto.entregar(c)
        entregar(f)
        "ZIP preparado: ${f.name}. El usuario lo verá en el chat para guardarlo o compartirlo; no hace falta que lo repitas."
    }

    private fun hacer(aviso: String, tarea: () -> String): String {
        alUsar(aviso.trim())
        return try {
            ConsumoContexto.resultado(tarea())
        } catch (e: Exception) {
            alUsar("Falló: ${e.message}")
            "Error: ${e.message}. No inventes el contenido."
        }
    }
}
