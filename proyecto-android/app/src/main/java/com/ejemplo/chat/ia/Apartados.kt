package com.ejemplo.chat.ia

import org.json.JSONArray
import org.json.JSONObject

/**
 * Un tramo de la conversación que ya no está en el motor. Guarda un resumen extractivo (sin modelo, sin inventar) y el
 * rango de mensajes originales [desde, hasta] (índices en la lista de mensajes), que hace de enlace al detalle exacto.
 */
class Apartado(val desde: Int, val hasta: Int, var titulo: String, var resumen: String, val palabras: List<String>)

object Apartados {
    private const val MAX_MENSAJES = 8
    private const val MAX_CARACTERES = 6_000
    private val archivos = Regex("[\\w./-]{2,60}\\.(?:kt|java|md|json|xml|gradle|py|js|ts|txt|yml|yaml|html|css|zip|csv|sh|properties)\\b")
    private val nombres = Regex("`([^`\\n]{3,40})`")
    private val cifras = Regex("\\b\\d{4,}\\b|\\b\\d{1,2}/\\d{1,2}/\\d{2,4}\\b")
    private val acciones = Regex("(?m)^🔧 Herramienta · (.+)$")
    private val espacios = Regex("\\s+")

    /**
     * Apartados para los mensajes [desde, hasta): uno por cada tramo de hasta 8 mensajes o 6.000 caracteres.
     * [brutos] son los mensajes guardados, [base] lo que ve el modelo y [visible] el texto de un mensaje de usuario sin adjuntos.
     */
    fun crear(brutos: List<Pair<String, String>>, base: List<Pair<String, String>>, desde: Int, hasta: Int, visible: (String) -> String): List<Apartado> {
        val fin = minOf(hasta, base.size, brutos.size)
        val tramos = mutableListOf<Apartado>()
        var i = desde.coerceAtLeast(0)
        while (i < fin) {
            var j = i
            var caracteres = 0
            while (j < fin && j - i < MAX_MENSAJES && (j == i || caracteres + base[j].second.length <= MAX_CARACTERES)) {
                caracteres += base[j].second.length
                j++
            }
            tramos.add(resumir(brutos, base, i, j - 1, visible))
            i = j
        }
        return tramos
    }

    private fun resumir(brutos: List<Pair<String, String>>, base: List<Pair<String, String>>, desde: Int, hasta: Int, visible: (String) -> String): Apartado {
        val usuario = (desde..hasta).filter { brutos[it].first == "u" }.map { visible(brutos[it].second).replace(espacios, " ").trim() }.filter { it.isNotEmpty() }
        val todo = (desde..hasta).joinToString("\n") { base[it].second }
        val titulo = (usuario.firstOrNull() ?: "Mensajes ${desde + 1}–${hasta + 1}").take(60)
        val hechas = (desde..hasta).filter { brutos[it].first == "m" }
            .flatMap { acciones.findAll(brutos[it].second).map { m -> m.groupValues[1].trim().take(60) }.toList() }.distinct().take(5)
        val ficheros = archivos.findAll(todo).map { it.value }.distinct().take(6).toList()
        val identificadores = nombres.findAll(todo).map { it.groupValues[1] }.distinct().take(6).toList()
        val datos = cifras.findAll(todo).map { it.value }.distinct().take(4).toList()
        val partes = mutableListOf<String>()
        if (usuario.isNotEmpty()) partes.add("Preguntas: " + usuario.take(3).joinToString("; ") { "«${it.take(90)}»" })
        if (hechas.isNotEmpty()) partes.add("Herramientas: " + hechas.joinToString(", "))
        if (ficheros.isNotEmpty()) partes.add("Archivos: " + ficheros.joinToString(", "))
        if (identificadores.isNotEmpty()) partes.add("Nombres: " + identificadores.joinToString(", "))
        if (datos.isNotEmpty()) partes.add("Datos: " + datos.joinToString(", "))
        val frecuentes = Recuperador.frecuencias(todo).entries.sortedByDescending { it.value }.take(10).map { it.key }
        val palabras = (frecuentes + ficheros.map { it.lowercase() } + identificadores.map { it.lowercase() }).distinct().take(20)
        return Apartado(desde, hasta, titulo, partes.joinToString(". ").take(450), palabras)
    }

    /** Índice breve para el modelo: los apartados que ya no están en el motor (hasta < [desdeMotor]), los más recientes primero en el presupuesto. */
    fun indice(todos: List<Apartado>, desdeMotor: Int, maxCaracteres: Int = 800): String {
        val fuera = todos.withIndex().filter { it.value.hasta < desdeMotor }
        if (fuera.isEmpty()) return ""
        val lineas = mutableListOf<String>()
        var usado = 0
        for (v in fuera.reversed()) {
            val l = "${v.index + 1}. ${v.value.titulo} — ${v.value.palabras.take(5).joinToString(", ")}".take(150)
            if (usado + l.length > maxCaracteres) break
            lineas.add(0, l)
            usado += l.length + 1
        }
        val omitidos = fuera.size - lineas.size
        return (if (omitidos > 0) "(+$omitidos apartados más antiguos)\n" else "") + lineas.joinToString("\n")
    }

    /** El apartado de [candidatos] más afín a la consulta (al menos dos palabras en común, o una si la consulta solo tiene una). */
    fun mejor(candidatos: List<Apartado>, consulta: String): Apartado? {
        val t = Recuperador.terminos(consulta)
        if (t.isEmpty()) return null
        val minimo = if (t.size == 1) 1 else 2
        var elegido: Apartado? = null
        var mejorPuntos = 0
        candidatos.forEach { a ->
            val p = Recuperador.plano(a.palabras.joinToString(" ") + " " + a.titulo + " " + a.resumen)
            val puntos = t.count { it in p }
            if (puntos >= minimo && puntos >= mejorPuntos) { elegido = a; mejorPuntos = puntos }   // a igualdad gana el más reciente
        }
        return elegido
    }

    /** Sigue el enlace: los mensajes originales del tramo, recortados a [maxCaracteres]. */
    fun abrir(a: Apartado, base: List<Pair<String, String>>, maxCaracteres: Int): String {
        val sb = StringBuilder()
        for (i in a.desde..minOf(a.hasta, base.size - 1)) {
            val (rol, texto) = base[i]
            val linea = (if (rol == "u") "Usuario: " else "Asistente: ") + texto.replace(espacios, " ").trim().take(if (rol == "u") 350 else 550)
            if (sb.length + linea.length > maxCaracteres) { sb.append("…(tramo recortado)"); break }
            sb.append(linea).append('\n')
        }
        return sb.toString().trimEnd()
    }

    fun aJson(lista: List<Apartado>): String {
        val arr = JSONArray()
        lista.forEach { arr.put(JSONObject().put("d", it.desde).put("h", it.hasta).put("t", it.titulo).put("r", it.resumen).put("p", JSONArray(it.palabras))) }
        return arr.toString()
    }

    fun deJson(texto: String): List<Apartado> = try {
        val arr = JSONArray(texto)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val p = o.optJSONArray("p")
            Apartado(o.getInt("d"), o.getInt("h"), o.getString("t"), o.getString("r"), if (p == null) emptyList() else (0 until p.length()).map { p.getString(it) })
        }
    } catch (_: Exception) { emptyList() }
}

/** Lo que ve la herramienta abrirApartado: los apartados y los mensajes de la conversación en curso (una copia). */
object ConversacionActual {
    @Volatile private var apartados: List<Apartado> = emptyList()
    @Volatile private var mensajes: List<Pair<String, String>> = emptyList()

    fun fijar(a: List<Apartado>, m: List<Pair<String, String>>) { apartados = a.toList(); mensajes = m }

    fun abrir(numero: Int): String {
        val a = apartados.getOrNull(numero - 1) ?: throw IllegalArgumentException("no hay un apartado $numero")
        return "Apartado $numero «${a.titulo}» (mensajes ${a.desde + 1}–${a.hasta + 1}):\n" + Apartados.abrir(a, mensajes, ConsumoContexto.limite() - 200)
    }
}
