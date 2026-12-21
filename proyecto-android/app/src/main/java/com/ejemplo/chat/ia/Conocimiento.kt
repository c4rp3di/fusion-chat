package com.ejemplo.chat.ia

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.OpenableColumns
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Espacio de conocimiento local: documentos troceados e indexados con SQLite FTS4.
 * Todo se queda en el móvil y es independiente de las conversaciones.
 */
object Conocimiento {
    private const val TROZO = 2_500                       // caracteres por parte
    private const val MAX_ARCHIVO = 3 * 1024 * 1024       // por archivo
    private const val MAX_TOTAL = 30_000_000L             // por importación
    private const val MAX_ARCHIVOS = 1_500                // por ZIP

    class Doc(val id: Long, val nombre: String, val partes: Int, val caracteres: Int)
    class Importacion(val documentos: Int, val partes: Int, val omitidos: Int)

    private val binarios = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "ico", "so", "jar", "apk", "aar", "class",
        "dex", "zip", "gguf", "litertlm", "tflite", "bin", "keystore", "jks", "ttf", "otf", "woff", "woff2", "mp3", "mp4",
        "mkv", "pdf", "docx", "xlsx", "pptx", "7z", "rar", "gz", "exe", "dll", "o", "a")
    private val rutasIgnoradas = listOf("/.git/", "node_modules/", "/build/", "/.gradle/", "/.idea/")
    private val sinValor = setOf("para", "con", "que", "los", "las", "del", "una", "por", "como", "donde", "cual",
        "cuales", "este", "esta", "sobre", "the", "and", "for", "with", "what", "where")

    private class Helper(c: Context) : SQLiteOpenHelper(c, "conocimiento.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE doc(id INTEGER PRIMARY KEY AUTOINCREMENT, nombre TEXT UNIQUE NOT NULL, caracteres INTEGER, partes INTEGER, esquema TEXT, fecha INTEGER)")
            db.execSQL("CREATE TABLE trozo(id INTEGER PRIMARY KEY AUTOINCREMENT, doc INTEGER NOT NULL, n INTEGER NOT NULL, linea INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX trozo_doc ON trozo(doc, n)")
            db.execSQL("CREATE VIRTUAL TABLE ft USING fts4(texto, extra, tokenize=unicode61)")
        }
        override fun onUpgrade(db: SQLiteDatabase, antes: Int, ahora: Int) {}
    }

    private val lock = Any()
    private var helper: Helper? = null
    private fun bd(c: Context): SQLiteDatabase = synchronized(lock) {
        (helper ?: Helper(c.applicationContext).also { helper = it }).writableDatabase
    }

    // ── Gestión ────────────────────────────────────────────────────────────────────────────

    fun resumen(c: Context): Pair<Int, Int> =
        bd(c).rawQuery("SELECT COUNT(*), COALESCE(SUM(partes), 0) FROM doc", null).use { it.moveToFirst(); it.getInt(0) to it.getInt(1) }

    fun listarDocs(c: Context, filtro: String = "", limite: Int = 400): List<Doc> =
        bd(c).rawQuery(
            "SELECT id, nombre, partes, caracteres FROM doc WHERE (? = '' OR instr(lower(nombre), lower(?)) > 0) ORDER BY nombre LIMIT $limite",
            arrayOf(filtro.trim(), filtro.trim())
        ).use { cur ->
            buildList { while (cur.moveToNext()) add(Doc(cur.getLong(0), cur.getString(1), cur.getInt(2), cur.getInt(3))) }
        }

    /** Texto completo de un documento, uniendo sus partes. (Una línea de más de 2.500 caracteres puede quedar partida.) */
    fun leerCompleto(c: Context, id: Long): String =
        bd(c).rawQuery("SELECT ft.texto FROM trozo t JOIN ft ON ft.docid = t.id WHERE t.doc = ? ORDER BY t.n", arrayOf(id.toString()))
            .use { cur -> buildList { while (cur.moveToNext()) add(cur.getString(0)) }.joinToString("\n") }

    /** Resumen de una línea de lo que hay guardado, para decírselo al modelo al empezar una conversación. */
    fun resumenParaModelo(c: Context): String {
        val nombres = bd(c).rawQuery("SELECT nombre FROM doc LIMIT 5000", null).use { cur -> buildList { while (cur.moveToNext()) add(cur.getString(0)) } }
        if (nombres.isEmpty()) return ""
        val grupos = nombres.groupingBy { if ('/' in it) it.split('/').take(if (it.startsWith("Notas/")) 1 else 2).joinToString("/") else "archivos sueltos" }
            .eachCount().entries.sortedByDescending { it.value }.take(5)
        return grupos.joinToString(", ") { (g, n) ->
            "$g ($n ${if (n == 1) "archivo" else "archivos"}${if (g == Ajustes.githubRepo) ", repositorio de GitHub importado" else ""})"
        }
    }

    fun borrar(c: Context, ids: List<Long>) {
        val db = bd(c)
        db.beginTransaction()
        try {
            ids.forEach { borrarDoc(db, it) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun vaciar(c: Context) {
        val db = bd(c)
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM ft"); db.execSQL("DELETE FROM trozo"); db.execSQL("DELETE FROM doc")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun borrarDoc(db: SQLiteDatabase, id: Long) {
        db.execSQL("DELETE FROM ft WHERE docid IN (SELECT id FROM trozo WHERE doc = ?)", arrayOf<Any>(id))
        db.execSQL("DELETE FROM trozo WHERE doc = ?", arrayOf<Any>(id))
        db.execSQL("DELETE FROM doc WHERE id = ?", arrayOf<Any>(id))
    }

    // ── Importación ────────────────────────────────────────────────────────────────────────

    /** Importa un archivo de texto o un ZIP. Llamar fuera del hilo principal. */
    fun importar(c: Context, uri: Uri): Importacion {
        val nombre = nombreVisible(c, uri)
        val entrada = c.contentResolver.openInputStream(uri) ?: error("No se pudo abrir $nombre")
        return importarFlujo(c, entrada, nombre, quitarRaiz = false, reemplazarPrefijo = null)
    }

    /**
     * Importa un flujo (archivo o ZIP). Con [quitarRaiz] se elimina la carpeta superior del ZIP (como en GitHub) y con
     * [reemplazarPrefijo] se borran antes, en la misma transacción, los documentos anteriores con ese prefijo.
     */
    fun importarFlujo(c: Context, flujo: InputStream, nombre: String, quitarRaiz: Boolean, reemplazarPrefijo: String?): Importacion {
        var docs = 0; var partes = 0; var omitidos = 0
        val db = bd(c)
        db.beginTransaction()
        try {
            BufferedInputStream(flujo).use { ins ->
                ins.mark(8)
                val m = ByteArray(4)
                val n = ins.read(m)
                ins.reset()
                val esZip = n == 4 && m[0] == 0x50.toByte() && m[1] == 0x4B.toByte() && m[2] == 3.toByte() && m[3] == 4.toByte()
                if (reemplazarPrefijo != null) {
                    val viejos = db.rawQuery("SELECT id FROM doc WHERE substr(nombre, 1, ?) = ?", arrayOf(reemplazarPrefijo.length.toString(), reemplazarPrefijo))
                        .use { cur -> buildList { while (cur.moveToNext()) add(cur.getLong(0)) } }
                    viejos.forEach { borrarDoc(db, it) }
                }
                if (esZip) {
                    var total = 0L
                    val zin = ZipInputStream(ins)
                    while (true) {
                        val e = zin.nextEntry ?: break
                        if (e.isDirectory) continue
                        if (docs >= MAX_ARCHIVOS || total >= MAX_TOTAL) { omitidos++; break } // no se sigue leyendo
                        val ruta = "/" + e.name
                        if (e.name.substringAfterLast('.').lowercase() in binarios || rutasIgnoradas.any { it in ruta }) { omitidos++; continue }
                        val (bytes, cortado) = leerLimitado(zin)
                        if (cortado || esBinario(bytes) || bytes.isEmpty()) { omitidos++; continue }
                        val texto = decodificar(bytes)
                        total += texto.length
                        val interno = if (quitarRaiz) e.name.substringAfter('/') else e.name
                        partes += anadirTexto(c, "$nombre/$interno", texto)
                        docs++
                    }
                } else {
                    val (bytes, cortado) = leerLimitado(ins)
                    require(!esBinario(bytes)) { "$nombre no parece un archivo de texto" }
                    require(bytes.isNotEmpty()) { "$nombre está vacío" }
                    partes += anadirTexto(c, nombre, decodificar(bytes))
                    docs++
                    if (cortado) omitidos++
                }
                Unit
            }
            check(docs > 0) { "No se encontró texto que añadir en $nombre" }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return Importacion(docs, partes, omitidos)
    }

    /** Guarda (o reemplaza) un documento y devuelve cuántas partes tiene. */
    fun anadirTexto(c: Context, nombre: String, textoCrudo: String): Int {
        val texto = textoCrudo.replace("\u0000", "")
        val trozos = trocear(texto)
        require(trozos.isNotEmpty()) { "sin texto" }
        val db = bd(c)
        db.beginTransaction()
        try {
            val existente = db.rawQuery("SELECT id FROM doc WHERE nombre = ?", arrayOf(nombre)).use { if (it.moveToFirst()) it.getLong(0) else null }
            if (existente != null) borrarDoc(db, existente)
            val idDoc = db.insert("doc", null, ContentValues().apply {
                put("nombre", nombre); put("caracteres", texto.length); put("partes", trozos.size)
                put("esquema", esquema(texto)); put("fecha", System.currentTimeMillis())
            })
            trozos.forEachIndexed { i, (linea, contenido) ->
                val idTrozo = db.insert("trozo", null, ContentValues().apply {
                    put("doc", idDoc); put("n", i + 1); put("linea", linea)
                })
                db.execSQL("INSERT INTO ft(docid, texto, extra) VALUES (?, ?, ?)", arrayOf<Any>(idTrozo, contenido, palabrasDeNombres(contenido)))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return trozos.size
    }

    /** Partes de unos 2.500 caracteres, cortadas por líneas, con el número de línea donde empiezan. */
    private fun trocear(texto: String): List<Pair<Int, String>> {
        val salida = mutableListOf<Pair<Int, String>>()
        val sb = StringBuilder()
        var inicio = 1
        var linea = 0
        for (l in texto.lineSequence()) {
            linea++
            var resto = l
            do {
                val pedazo = resto.take(TROZO)
                resto = resto.drop(TROZO)
                if (sb.isNotEmpty() && sb.length + pedazo.length + 1 > TROZO) {
                    salida.add(inicio to sb.toString()); sb.setLength(0)
                }
                if (sb.isEmpty()) inicio = linea else sb.append('\n')
                sb.append(pedazo)
            } while (resto.isNotEmpty())
        }
        if (sb.isNotBlank()) salida.add(inicio to sb.toString())
        return salida.filter { it.second.isNotBlank() }
    }

    private val patronEsquema = Regex(
        "^\\s*(#{1,4}\\s+\\S.*|(?:(?:public|private|protected|internal|static|override|suspend|abstract|open|data|sealed|async|export|default)\\s+)*" +
            "(?:class|object|interface|fun|def|function|struct|enum|trait|impl|type)\\s+\\S.*)$"
    )

    /** Esquema aproximado: títulos de Markdown y declaraciones de clases y funciones, con su línea. */
    private fun esquema(texto: String): String {
        val sb = StringBuilder()
        var n = 0
        for ((i, l) in texto.lineSequence().withIndex()) {
            if (l.length < 300 && patronEsquema.matches(l)) {
                sb.append(i + 1).append(": ").append(l.trim().take(110)).append('\n')
                if (++n >= 150) break
            }
        }
        return sb.toString()
    }

    private val identificador = Regex("[A-Za-z][A-Za-z0-9_]{4,}")
    private val saltoDeMayuscula = Regex("([a-z0-9])([A-Z])")

    /** calcularPorcentaje → «calcular porcentaje»: así se encuentran los nombres de código por sus palabras. */
    private fun palabrasDeNombres(texto: String): String {
        val sb = StringBuilder()
        for (m in identificador.findAll(texto)) {
            val v = m.value
            if (v.any { it.isUpperCase() } && v.any { it.isLowerCase() }) {
                sb.append(v.replace(saltoDeMayuscula, "$1 $2").lowercase()).append(' ')
                if (sb.length > 3_000) break
            }
        }
        return sb.toString()
    }

    private fun leerLimitado(entrada: InputStream): Pair<ByteArray, Boolean> {
        val salida = ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        var cortado = false
        while (true) {
            val n = entrada.read(buf)
            if (n < 0) break
            if (salida.size() + n > MAX_ARCHIVO) { salida.write(buf, 0, MAX_ARCHIVO - salida.size()); cortado = true; break }
            salida.write(buf, 0, n)
        }
        return salida.toByteArray() to cortado
    }

    private fun esBinario(b: ByteArray) = b.take(4_096).any { it == 0.toByte() }

    private fun decodificar(b: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(b)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        String(b, Charsets.ISO_8859_1)
    }

    private fun nombreVisible(c: Context, uri: Uri): String =
        c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "documento"

    // ── Consulta ───────────────────────────────────────────────────────────────────────────

    fun buscar(c: Context, consulta: String): String {
        val t = Regex("[\\p{L}\\p{N}]{3,}").findAll(consulta).map { it.value.lowercase() }
            .filter { it !in sinValor }.distinct().take(8).toList()
        require(t.isNotEmpty()) { "escribe palabras más concretas" }
        val db = bd(c)
        for (union in listOf(" ", " OR ")) {
            val q = t.joinToString(union) { "$it*" }
            val filas = db.rawQuery(
                "SELECT d.nombre, t.n, d.partes, t.linea, snippet(ft, '', '', '…', 0, 28) " +
                    "FROM ft JOIN trozo t ON t.id = ft.docid JOIN doc d ON d.id = t.doc WHERE ft MATCH ? LIMIT 8",
                arrayOf(q)
            ).use { cur ->
                buildList {
                    while (cur.moveToNext())
                        add("${cur.getString(0)} · parte ${cur.getInt(1)} de ${cur.getInt(2)} · desde la línea ${cur.getInt(3)}\n${cur.getString(4).replace('\n', ' ')}")
                }
            }
            if (filas.isNotEmpty()) return filas.joinToString("\n\n") +
                "\n\nSon solo fragmentos. Para el contenido exacto de un documento usa leerParte con su nombre y el número de parte."
        }
        return if (resumen(c).first == 0) "El conocimiento está vacío." else "Sin resultados para «$consulta». Prueba con otras palabras o con listarConocimiento."
    }

    private fun resolver(c: Context, nombre: String): Doc {
        val exacto = listarDocs(c, nombre, 400).filter { it.nombre.equals(nombre.trim(), ignoreCase = true) }
        if (exacto.size == 1) return exacto[0]
        val parecidos = listarDocs(c, nombre, 8)
        return when {
            parecidos.size == 1 -> parecidos[0]
            parecidos.isEmpty() -> throw IllegalArgumentException("no hay ningún documento llamado «$nombre»")
            else -> throw IllegalArgumentException("hay varios: " + parecidos.joinToString("; ") { it.nombre } + ". Usa el nombre completo")
        }
    }

    fun esquemaDe(c: Context, nombre: String): String {
        val d = resolver(c, nombre)
        val e = bd(c).rawQuery("SELECT esquema FROM doc WHERE id = ?", arrayOf(d.id.toString())).use { if (it.moveToFirst()) it.getString(0) else "" }
        return "${d.nombre} · ${d.partes} partes, ${d.caracteres} caracteres\n" +
            if (e.isBlank()) "No se detectaron títulos ni funciones; lee las partes en orden." else "Línea: declaración\n$e"
    }

    fun leerParte(c: Context, nombre: String, parte: Int): String {
        val d = resolver(c, nombre)
        val n = parte.coerceIn(1, d.partes)
        val db = bd(c)
        val (idTrozo, linea) = db.rawQuery("SELECT id, linea FROM trozo WHERE doc = ? AND n = ?", arrayOf(d.id.toString(), n.toString()))
            .use { if (it.moveToFirst()) it.getLong(0) to it.getInt(1) else throw IllegalStateException("parte no encontrada") }
        val texto = db.rawQuery("SELECT texto FROM ft WHERE docid = ?", arrayOf(idTrozo.toString()))
            .use { if (it.moveToFirst()) it.getString(0) else "" }
        return "${d.nombre} · parte $n de ${d.partes} · desde la línea $linea\n\n$texto" +
            if (n < d.partes) "\n\n[Siguiente: parte ${n + 1}]" else "\n\n[Fin del documento]"
    }
}

class HerramientaConocimiento(private val c: Context, private val alUsar: (String) -> Unit) : ToolSet {
    @Tool(description = "Busca palabras en los documentos guardados en el conocimiento del usuario (archivos largos, proyectos, notas). Devuelve fragmentos con su documento y parte.")
    fun buscarConocimiento(
        @ToolParam(description = "Palabras clave, por ejemplo: calculadora porcentaje") consulta: String
    ): String = hacer("Buscando en el conocimiento «$consulta»") { Conocimiento.buscar(c, consulta) }

    @Tool(description = "Lista los documentos guardados en el conocimiento, con su número de partes.")
    fun listarConocimiento(
        @ToolParam(description = "Parte del nombre; vacío para ver todos") filtro: String = ""
    ): String = hacer("Listando el conocimiento $filtro") {
        val docs = Conocimiento.listarDocs(c, filtro, 60)
        if (docs.isEmpty()) "No hay documentos."
        else docs.joinToString("\n") { "${it.nombre} · ${it.partes} partes" } +
            if (docs.size == 60) "\n[Puede haber más: usa un filtro]" else ""
    }

    @Tool(description = "Muestra el esquema de un documento largo: títulos o funciones con su línea. Úsalo antes de leer partes.")
    fun esquemaDocumento(
        @ToolParam(description = "Nombre del documento") nombre: String
    ): String = hacer("Esquema de $nombre") { Conocimiento.esquemaDe(c, nombre) }

    @Tool(description = "Lee una parte (unos 2.500 caracteres) de un documento largo guardado en el conocimiento.")
    fun leerParte(
        @ToolParam(description = "Nombre del documento") nombre: String,
        @ToolParam(description = "Número de parte, empezando en 1") parte: Int = 1
    ): String = hacer("Leyendo $nombre, parte $parte") { Conocimiento.leerParte(c, nombre, parte) }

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
