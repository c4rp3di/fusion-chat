package com.ejemplo.chat.ia

import android.content.Context
import android.net.Uri
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Un único proyecto abierto: una copia del ZIP en filesDir. Nunca se descomprime en disco ni se modifica. */
object Proyecto {
    private const val MAX_ZIP = 50L * 1024 * 1024
    private const val MAX_ARCHIVO = 500_000
    private val binarios = setOf("png", "jpg", "jpeg", "webp", "gif", "so", "jar", "apk", "aar", "class", "dex",
        "zip", "gguf", "litertlm", "tflite", "bin", "keystore", "jks", "ttf", "otf", "mp3", "mp4", "pdf")

    private fun archivo(c: Context) = File(c.filesDir, "proyecto.zip")

    /** Copia el ZIP elegido y devuelve cuántos archivos contiene. Llamar fuera del hilo principal. */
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
            return cuantos
        } finally {
            nuevo.delete()
        }
    }

    fun cerrar(c: Context) { archivo(c).delete() }

    private fun <T> usar(c: Context, f: (ZipFile, List<ZipEntry>) -> T): T =
        ZipFile(archivo(c)).use { z -> f(z, z.entries().asSequence().filter { !it.isDirectory }.toList()) }

    /** Líneas de un archivo de texto, o null si es binario o demasiado grande. */
    private fun lineas(z: ZipFile, e: ZipEntry): List<String>? {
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
        return String(datos, Charsets.UTF_8).lines()
    }

    fun listar(c: Context, filtro: String): String = usar(c) { _, todos ->
        val vistos = todos.filter { it.name.contains(filtro.trim(), ignoreCase = true) }
        if (vistos.isEmpty()) "No hay archivos que coincidan."
        else vistos.take(150).joinToString("\n") { "${it.name} (${it.size} bytes)" } +
            if (vistos.size > 150) "\n[Hay ${vistos.size - 150} más: usa un filtro]" else ""
    }

    fun buscar(c: Context, texto: String): String = usar(c) { z, todos ->
        require(texto.isNotBlank()) { "texto vacío" }
        val salida = mutableListOf<String>()
        for (e in todos) {
            val ls = lineas(z, e) ?: continue
            for ((i, linea) in ls.withIndex()) {
                if (linea.contains(texto, ignoreCase = true)) salida.add("${e.name}:${i + 1}: ${linea.trim().take(160)}")
                if (salida.size >= 30) break
            }
            if (salida.size >= 30) break
        }
        if (salida.isEmpty()) "No se encontró «$texto»." else salida.joinToString("\n")
    }

    fun leer(c: Context, ruta: String, desde: Int): String = usar(c) { z, todos ->
        val e = todos.firstOrNull { it.name == ruta }
            ?: todos.singleOrNull { it.name.endsWith("/$ruta") }
            ?: throw IllegalArgumentException("no existe o hay varios con ese nombre; usa la ruta completa")
        val ls = lineas(z, e) ?: throw IllegalArgumentException("no es un archivo de texto o es demasiado grande")
        val inicio = desde.coerceIn(1, ls.size.coerceAtLeast(1))
        val salida = StringBuilder("${e.name} (${ls.size} líneas)\n")
        var i = inicio - 1
        while (i < ls.size && salida.length < 6_000) {
            salida.append(i + 1).append(": ").append(ls[i].take(300)).append('\n')
            i++
        }
        if (i < ls.size) salida.append("[Sigue: pide desde la línea ${i + 1}]")
        salida.toString()
    }
}

class HerramientaProyecto(private val c: Context, private val alUsar: (String) -> Unit) : ToolSet {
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

    private fun hacer(aviso: String, tarea: () -> String): String {
        alUsar(aviso.trim())
        return try {
            tarea()
        } catch (e: Exception) {
            alUsar("Falló: ${e.message}")
            "Error: ${e.message}. No inventes el contenido."
        }
    }
}
