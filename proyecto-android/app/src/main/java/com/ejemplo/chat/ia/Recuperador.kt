package com.ejemplo.chat.ia

import java.text.Normalizer

/**
 * Recupera datos de mensajes que ya no caben en el contexto del modelo. Trabaja solo con la lista de mensajes, sin
 * conocer el motor: sirve igual para Gemma, Llama o cualquier modelo que se añada.
 */
object Recuperador {
    class Fragmento(val rol: String, val texto: String)

    private val marcas = Regex("\\p{Mn}+")
    private val palabras = Regex("[\\p{L}\\p{N}]{4,}")
    private val sinValor = setOf("para", "como", "donde", "cual", "cuales", "este", "esta", "sobre", "pero", "porque", "cuando",
        "tengo", "tiene", "hacer", "puedes", "quiero", "algo", "entonces", "vale", "hola", "gracias", "antes", "hemos", "dijiste",
        "habia", "hablamos", "that", "this", "with", "what", "where", "from", "have")

    fun plano(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marcas, "").lowercase()

    /** Cuántas veces aparece cada palabra con contenido (sin acentos ni mayúsculas). */
    fun frecuencias(texto: String): Map<String, Int> =
        palabras.findAll(plano(texto)).map { it.value }.filter { it !in sinValor }.groupingBy { it }.eachCount()

    fun terminos(consulta: String): List<String> =
        palabras.findAll(plano(consulta)).map { it.value }.filter { it !in sinValor }.distinct().take(8).toList()

    /**
     * Fragmentos de [fuera] (pares rol/texto de los mensajes que ya no están en el motor) que tratan de lo mismo que
     * [consulta]. Se exige que coincidan al menos dos palabras (una si la consulta solo tiene una) para no meter ruido.
     * Se devuelven en orden cronológico y sin pasar de [maxCaracteres] en total.
     */
    fun buscar(fuera: List<Pair<String, String>>, consulta: String, maxFragmentos: Int = 3, maxCaracteres: Int = 900): List<Fragmento> {
        val t = terminos(consulta)
        if (t.isEmpty() || fuera.isEmpty()) return emptyList()
        val minimo = if (t.size == 1) 1 else 2
        class Candidato(val indice: Int, val puntos: Int, val posicion: Int)
        val candidatos = fuera.mapIndexedNotNull { i, m ->
            val p = plano(m.second)
            val puntos = t.count { it in p }
            if (puntos < minimo) null else Candidato(i, puntos, t.mapNotNull { x -> p.indexOf(x).takeIf { it >= 0 } }.minOrNull() ?: 0)
        }
        val elegidos = candidatos.sortedWith(compareByDescending<Candidato> { it.puntos }.thenByDescending { it.indice }).take(maxFragmentos)
        var restante = maxCaracteres
        val salida = mutableListOf<Pair<Int, Fragmento>>()
        for (c in elegidos) {
            if (restante <= 80) break
            val texto = fuera[c.indice].second
            val ini = (c.posicion - 80).coerceIn(0, texto.length)
            val fin = (ini + 300).coerceAtMost(texto.length).coerceAtMost(ini + restante)
            val trozo = texto.substring(ini, fin).replace(Regex("\\s+"), " ").trim()
            if (trozo.isEmpty()) continue
            restante -= trozo.length
            salida.add(c.indice to Fragmento(fuera[c.indice].first, (if (ini > 0) "…" else "") + trozo + (if (fin < texto.length) "…" else "")))
        }
        return salida.sortedBy { it.first }.map { it.second }
    }
}
