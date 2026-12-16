package com.ejemplo.chat.ia

import android.content.Context
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet
import java.io.File

/** Archivos que el asistente prepara para el usuario; se muestran en el chat como una tarjeta pulsable. */
object Entregas {
    private const val MAX_CONTENIDO = 1_000_000
    private val prohibidas = setOf("apk", "exe", "bat", "cmd", "dex", "jar", "msi", "scr", "com")
    private val patronNombre = Regex("^[A-Za-z0-9._ -]{1,80}$")

    fun carpeta(c: Context): File = File(c.filesDir, "entregas").apply { mkdirs() }

    fun nombreSeguro(nombre: String): String {
        val limpio = nombre.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().trimStart('.').take(80)
        return limpio.ifEmpty { "archivo.txt" }
    }

    /** Devuelve el archivo solo si el nombre es válido y está dentro de la carpeta de entregas. */
    fun abrir(c: Context, nombre: String): File? {
        if (!patronNombre.matches(nombre) || ".." in nombre) return null
        val f = File(carpeta(c), nombre)
        return if (f.isFile && f.canonicalFile.parentFile == carpeta(c).canonicalFile) f else null
    }

    private fun limpiar(c: Context) {
        val limite = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
        val todos = carpeta(c).listFiles()?.sortedByDescending { it.lastModified() } ?: return
        todos.forEachIndexed { i, f -> if (i >= 30 || f.lastModified() < limite) f.delete() }
    }

    fun guardarTexto(c: Context, nombre: String, contenido: String): File {
        val n = nombreSeguro(nombre)
        require(n.substringAfterLast('.', "").lowercase() !in prohibidas) { "no se pueden entregar archivos ejecutables" }
        require(contenido.isNotEmpty() && contenido.length <= MAX_CONTENIDO) { "el contenido está vacío o supera 1 MB" }
        limpiar(c)
        return File(carpeta(c), n).also { it.writeText(contenido, Charsets.UTF_8) }
    }

    fun tamano(f: File): String = if (f.length() < 1024) "${f.length()} B" else if (f.length() < 1024 * 1024) "${f.length() / 1024} KB" else "${f.length() / 1024 / 1024} MB"

    /** Línea que se guarda en el mensaje y que el chat convierte en pulsable. */
    fun linea(f: File) = "📦 Archivo · ${f.name} · ${tamano(f)} · toca para guardar o compartir"
}

class HerramientaEntrega(
    private val c: Context,
    private val alUsar: (String) -> Unit,
    private val entregar: (File) -> Unit
) : ToolSet {
    @Tool(description = "Entrega al usuario un archivo de texto (código, markdown, csv, json…) para que lo guarde o lo comparta desde el chat. Úsala solo cuando el usuario pida un archivo, no para respuestas normales.")
    fun entregarArchivo(
        @ToolParam(description = "Nombre del archivo con extensión, por ejemplo informe.md") nombre: String,
        @ToolParam(description = "Contenido completo del archivo") contenido: String
    ): String {
        alUsar("Preparando el archivo $nombre")
        return try {
            val f = Entregas.guardarTexto(c, nombre, contenido)
            entregar(f)
            "Archivo ${f.name} preparado. El usuario lo verá en el chat para guardarlo o compartirlo; no hace falta que repitas su contenido."
        } catch (e: Exception) {
            alUsar("Falló: ${e.message}")
            "Error: ${e.message}."
        }
    }
}
