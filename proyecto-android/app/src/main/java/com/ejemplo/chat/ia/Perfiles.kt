package com.ejemplo.chat.ia

/**
 * Perfiles de herramientas: con menos herramientas activas un modelo pequeño elige mejor y gasta menos contexto.
 * Las herramientas del proyecto abierto dependen de que haya un proyecto, no del perfil. El permiso de escritura en
 * GitHub y la confirmación de lo que guarda el asistente no los cambia ningún perfil.
 */
object Perfiles {
    class Perfil(
        val nombre: String,
        val descripcion: String,
        val calculadora: Boolean,
        val fecha: Boolean,
        val entrega: Boolean,
        val web: Boolean,
        val conocimiento: Boolean,
        val memoria: Boolean,
        val github: Boolean
    )

    val TODOS = listOf(
        Perfil("Solo chat", "Lo mínimo: cálculos, fecha y memoria.", true, true, false, false, false, true, false),
        Perfil("Programación", "Proyectos, conocimiento, notas y entrega de archivos.", true, false, true, false, true, true, false),
        Perfil("Programación + GitHub", "Lo anterior, más compilaciones y ramas de GitHub.", true, false, true, false, true, true, true),
        Perfil("Investigación", "Búsqueda en internet, conocimiento y notas.", true, true, true, true, true, true, false),
        Perfil("Todo", "Todas las herramientas activas.", true, true, true, true, true, true, true)
    )

    fun aplicar(p: Perfil) {
        Ajustes.herramientaCalculadora = p.calculadora
        Ajustes.herramientaFecha = p.fecha
        Ajustes.herramientaEntrega = p.entrega
        Ajustes.herramientaWeb = p.web
        Ajustes.herramientaConocimiento = p.conocimiento
        Ajustes.memoriaActiva = p.memoria
        Ajustes.githubHerramientas = p.github
    }

    private fun coincide(p: Perfil) =
        Ajustes.herramientaCalculadora == p.calculadora && Ajustes.herramientaFecha == p.fecha &&
            Ajustes.herramientaEntrega == p.entrega && Ajustes.herramientaWeb == p.web &&
            Ajustes.herramientaConocimiento == p.conocimiento && Ajustes.memoriaActiva == p.memoria &&
            Ajustes.githubHerramientas == p.github

    /** Tokens aproximados que ocupan las definiciones de las herramientas activas (medidos sobre sus descripciones). */
    fun costeTokens(proyectoAbierto: Boolean, githubConfigurado: Boolean): Int {
        var t = 0
        if (Ajustes.herramientaCalculadora) t += 100
        if (Ajustes.herramientaFecha) t += 290
        if (Ajustes.herramientaWeb) t += 200
        if (Ajustes.herramientaConocimiento) t += 420
        if (Ajustes.memoriaActiva) t += 550
        if (Ajustes.herramientaEntrega) t += 160
        if (proyectoAbierto) t += 730
        if (Ajustes.githubHerramientas && githubConfigurado) t += 270 + (if (Ajustes.githubEscritura) 660 else 0)
        return t
    }

    /** Índice del perfil que coincide con los interruptores actuales, o -1 si están personalizados. */
    fun actual(): Int = TODOS.indexOfFirst { coincide(it) }

    fun nombreActual(): String = TODOS.getOrNull(actual())?.nombre ?: "Personalizado"
}
