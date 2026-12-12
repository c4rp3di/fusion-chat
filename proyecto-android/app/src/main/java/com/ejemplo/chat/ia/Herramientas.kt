package com.ejemplo.chat.ia

import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sqrt

/** Herramientas que Gemma puede llamar. [alUsar] se invoca fuera del hilo principal. */
class HerramientaCalculadora(private val alUsar: (String) -> Unit) : ToolSet {
    @Tool(description = "Calcula una expresión aritmética exacta. Úsala para cualquier cuenta.")
    fun calcular(
        @ToolParam(description = "Expresión con + - * / ^ % paréntesis y sqrt(). Ejemplo: (1250*3)/7") expresion: String
    ): String {
        val resultado = try {
            Calculadora.formatear(Calculadora.evaluar(expresion))
        } catch (e: Exception) {
            "Error: ${e.message}"
        }
        alUsar("Calculadora: $expresion → $resultado")
        return resultado
    }
}

class HerramientaFecha(private val alUsar: (String) -> Unit) : ToolSet {
    @Tool(description = "Devuelve la fecha, el día de la semana y la hora actuales del móvil.")
    fun fechaActual(): String {
        val texto = ZonedDateTime.now().format(
            DateTimeFormatter.ofPattern("EEEE d 'de' MMMM 'de' yyyy, HH:mm (VV)", Locale("es", "ES"))
        )
        alUsar("Fecha: $texto")
        return texto
    }

    @Tool(description = "Días que faltan desde HOY hasta una fecha (negativo si ya pasó). Úsala siempre que una de las fechas sea hoy.")
    fun diasHasta(
        @ToolParam(description = "Fecha de destino, formato AAAA-MM-DD") fecha: String
    ): String {
        val hoy = LocalDate.now()
        val resultado = try {
            "${ChronoUnit.DAYS.between(hoy, LocalDate.parse(fecha))} días"
        } catch (e: Exception) {
            "Error: la fecha debe tener el formato AAAA-MM-DD"
        }
        alUsar("Días desde hoy ($hoy) hasta $fecha → $resultado")
        return resultado
    }

    @Tool(description = "Días entre dos fechas que el usuario ha indicado. Si una es hoy, usa la herramienta de días hasta una fecha.")
    fun diasEntre(
        @ToolParam(description = "Fecha inicial, formato AAAA-MM-DD") desde: String,
        @ToolParam(description = "Fecha final, formato AAAA-MM-DD") hasta: String
    ): String {
        val resultado = try {
            "${ChronoUnit.DAYS.between(LocalDate.parse(desde), LocalDate.parse(hasta))} días"
        } catch (e: Exception) {
            "Error: las fechas deben tener el formato AAAA-MM-DD"
        }
        alUsar("Días entre $desde y $hasta → $resultado")
        return resultado
    }
}

/** Evaluador propio (sin eval ni dependencias). La coma se admite como separador decimal. */
object Calculadora {
    fun evaluar(expresion: String): Double {
        require(expresion.length <= 300) { "expresión demasiado larga" }
        val s = expresion.replace(" ", "").replace(',', '.').replace('×', '*').replace('÷', '/')
        var i = 0

        fun comer(c: Char): Boolean = if (i < s.length && s[i] == c) { i++; true } else false

        // Las funciones locales no pueden llamarse antes de declararse: se usa una referencia.
        lateinit var suma: () -> Double
        lateinit var signo: () -> Double

        fun atomo(): Double {
            if (s.startsWith("sqrt(", i)) {
                i += 5
                val v = suma()
                require(comer(')')) { "falta un paréntesis" }
                return sqrt(v)
            }
            if (comer('(')) {
                val v = suma()
                require(comer(')')) { "falta un paréntesis" }
                return v
            }
            val ini = i
            while (i < s.length && (s[i] in '0'..'9' || s[i] == '.')) i++
            return requireNotNull(s.substring(ini, i).toDoubleOrNull()) { "no entiendo la expresión" }
        }

        fun potencia(): Double {
            var v = atomo()
            while (comer('%')) v /= 100
            return if (comer('^')) v.pow(signo()) else v
        }

        signo = { if (comer('-')) -signo() else if (comer('+')) signo() else potencia() }

        fun producto(): Double {
            var v = signo()
            while (true) {
                v = when {
                    comer('*') -> v * signo()
                    comer('/') -> v / signo()
                    else -> return v
                }
            }
        }

        suma = {
            var v = producto()
            while (true) {
                if (comer('+')) v += producto()
                else if (comer('-')) v -= producto()
                else break
            }
            v
        }

        val r = suma()
        require(i == s.length) { "sobra «${s.substring(i)}»" }
        require(r.isFinite()) { "resultado no válido (¿división entre cero?)" }
        return r
    }

    fun formatear(v: Double): String =
        java.math.BigDecimal(v).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString()
}
