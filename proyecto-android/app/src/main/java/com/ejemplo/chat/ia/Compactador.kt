package com.ejemplo.chat.ia

import java.util.concurrent.atomic.AtomicInteger

/**
 * Cálculos de la ventana de contexto. No dependen del motor: valen igual para Gemma (LiteRT) y para llama.cpp, que
 * ya se reconstruyen desde la misma lista de pares (rol, texto).
 */
object Compactador {
    /** Estimación para español e inglés mezclados con código; sin tokenizador del modelo no se puede ser exacto. */
    const val CARACTERES_POR_TOKEN = 3.3

    fun tokens(caracteres: Int): Int = (caracteres / CARACTERES_POR_TOKEN).toInt() + 1

    /**
     * Índice del primer mensaje que se conserva: los más recientes que caben en [presupuestoTokens]. Siempre se conserva
     * el último, y lo conservado empieza por un mensaje del usuario (si no queda ninguno, devuelve el tamaño de la lista).
     */
    fun desde(roles: List<String>, longitudes: List<Int>, presupuestoTokens: Int): Int {
        if (longitudes.isEmpty()) return 0
        var acumulado = 0
        var i = longitudes.size
        while (i > 0) {
            val t = tokens(longitudes[i - 1])
            if (acumulado + t > presupuestoTokens && i < longitudes.size) break
            acumulado += t
            i--
        }
        while (i < roles.size && roles[i] != "u") i++
        return i
    }
}

/** Lo que cambia de un modelo a otro: ventana, espacio reservado a la respuesta y tokens que ocupan siempre las herramientas. */
class PerfilContexto(val ventana: Int, val reservaRespuesta: Int, val tokensFijos: Int)

/**
 * Lo que las herramientas han metido en el contexto del motor desde que se creó su conversación (los resultados no
 * están en el historial guardado). También recorta los resultados demasiado largos.
 */
object ConsumoContexto {
    private val usado = AtomicInteger(0)

    fun caracteres(): Int = usado.get()
    fun reiniciar() { usado.set(0) }

    /** Máximo de caracteres por resultado: un 12 % del contexto, entre 2.800 y 8.000. */
    fun limite(): Int = (Ajustes.contextoLiteRT * 0.12 * Compactador.CARACTERES_POR_TOKEN).toInt().coerceIn(2_800, 8_000)

    fun resultado(texto: String): String {
        val t = if (!Ajustes.compactarContexto || texto.length <= limite()) texto
        else texto.take(limite()) + "\n[Resultado recortado para no llenar el contexto: pide otra parte o afina la consulta.]"
        usado.addAndGet(t.length)
        return t
    }
}
