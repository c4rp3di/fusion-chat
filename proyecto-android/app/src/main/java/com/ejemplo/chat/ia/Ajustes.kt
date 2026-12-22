package com.ejemplo.chat.ia

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate

/**
 * Ajustes de DevChat, guardados en SharedPreferences ("devchat_ajustes"). Cada propiedad lee y escribe al instante,
 * así que la pantalla de Ajustes no necesita botón de guardar. Los valores por defecto son los que tenía la app antes.
 */
object Ajustes {
    private const val PREFS = "devchat_ajustes"
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    private fun p(): SharedPreferences = checkNotNull(prefs) { "Ajustes.init(context) no se ha llamado" }

    private fun int(k: String, d: Int) = p().getInt(k, d)
    private fun float(k: String, d: Float) = p().getFloat(k, d)
    private fun bool(k: String, d: Boolean) = p().getBoolean(k, d)
    private fun str(k: String, d: String) = p().getString(k, d) ?: d

    // ── Generación ──────────────────────────────────────────────────────────────────────────────
    /** Tokens máximos por respuesta (solo llama.cpp; LiteRT decide el suyo). */
    var maxTokens: Int
        get() = int("max_tokens", 2048)
        set(v) { p().edit().putInt("max_tokens", v.coerceIn(64, 8192)).apply() }
    /** Muestreo de llama.cpp (LiteRT usa los valores del modelo). */
    var temperatura: Float
        get() = float("temperatura", 0.6f)
        set(v) { p().edit().putFloat("temperatura", v.coerceIn(0f, 2f)).apply() }
    var topP: Float
        get() = float("top_p", 0.95f)
        set(v) { p().edit().putFloat("top_p", v.coerceIn(0.05f, 1f)).apply() }
    var penalizacion: Float
        get() = float("penalizacion", 1.05f)
        set(v) { p().edit().putFloat("penalizacion", v.coerceIn(1f, 1.5f)).apply() }
    var usarSistema: Boolean
        get() = bool("usar_sistema", true)
        set(v) { p().edit().putBoolean("usar_sistema", v).apply() }
    var promptSistema: String
        get() = str("prompt_sistema", PROMPT_POR_DEFECTO)
        set(v) { p().edit().putString("prompt_sistema", v).apply() }
    /** Muestra el razonamiento <think>…</think> en las respuestas (solo los modelos que razonan lo escriben). */
    var mostrarPensamiento: Boolean
        get() = bool("mostrar_pensamiento", false)
        set(v) { p().edit().putBoolean("mostrar_pensamiento", v).apply() }

    // ── Herramientas (solo modelos Gemma / LiteRT) ──────────────────────────────────────────────
    var herramientaCalculadora: Boolean
        get() = bool("herr_calculadora", true)
        set(v) { p().edit().putBoolean("herr_calculadora", v).apply() }
    var herramientaFecha: Boolean
        get() = bool("herr_fecha", true)
        set(v) { p().edit().putBoolean("herr_fecha", v).apply() }

    var herramientaWeb: Boolean
        get() = bool("herr_web", false)
        set(v) { p().edit().putBoolean("herr_web", v).apply() }

    /** Nombre del ZIP abierto como proyecto ("" = ninguno). */
    var proyecto: String
        get() = str("proyecto", "")
        set(v) { p().edit().putString("proyecto", v).apply() }

    var herramientaConocimiento: Boolean
        get() = bool("herr_conocimiento", true)
        set(v) { p().edit().putBoolean("herr_conocimiento", v).apply() }

    /** Repositorio de GitHub («usuario/repositorio») y rama; el token va cifrado en [Secretos]. */
    var githubRepo: String
        get() = str("github_repo", "")
        set(v) { p().edit().putString("github_repo", v).apply() }
    var githubRama: String
        get() = str("github_rama", "")
        set(v) { p().edit().putString("github_rama", v).apply() }

    var herramientaEntrega: Boolean
        get() = bool("herr_entrega", true)
        set(v) { p().edit().putBoolean("herr_entrega", v).apply() }

    /** Permite al asistente escribir en GitHub (ramas nuevas, pull requests, lanzar workflows), siempre con confirmación. */
    var githubEscritura: Boolean
        get() = bool("github_escritura", false)
        set(v) { p().edit().putBoolean("github_escritura", v).apply() }

    /** Permite commits directos en la rama principal, sin pull request. Solo tiene efecto con [githubEscritura]. */
    var githubRamaPrincipal: Boolean
        get() = bool("github_rama_principal", false)
        set(v) { p().edit().putBoolean("github_rama_principal", v).apply() }

    /** Herramientas de GitHub (workflows, ejecuciones…); además hace falta haber configurado el token. */
    var githubHerramientas: Boolean
        get() = bool("github_herramientas", true)
        set(v) { p().edit().putBoolean("github_herramientas", v).apply() }

    /** Dejar de enviar al modelo los mensajes más antiguos cuando la conversación se acerca al límite del contexto. */
    var compactarContexto: Boolean
        get() = bool("compactar_contexto", true)
        set(v) { p().edit().putBoolean("compactar_contexto", v).apply() }

    /** Añadir al mensaje datos de la conversación que ya no caben en el contexto del modelo. */
    var recuperarOmitido: Boolean
        get() = bool("recuperar_omitido", true)
        set(v) { p().edit().putBoolean("recuperar_omitido", v).apply() }

    /** Al compactar, los mensajes que salen del contexto pasan a apartados (resumen + enlace a los originales). */
    var apartados: Boolean
        get() = bool("apartados", true)
        set(v) { p().edit().putBoolean("apartados", v).apply() }

    // ── Memoria ─────────────────────────────────────────────────────────────────────────────────
    const val MAX_MEMORIA = 1500
    var memoriaActiva: Boolean
        get() = bool("memoria_activa", true)
        set(v) { p().edit().putBoolean("memoria_activa", v).apply() }
    var confirmarMemoria: Boolean
        get() = bool("memoria_confirmar", true)
        set(v) { p().edit().putBoolean("memoria_confirmar", v).apply() }
    /** Datos breves, uno por línea, que se añaden al principio de cada conversación nueva. */
    var memoria: String
        get() = str("memoria", "")
        set(v) { p().edit().putString("memoria", v.take(MAX_MEMORIA)).apply() }

    // ── Rendimiento ─────────────────────────────────────────────────────────────────────────────
    var hilos: Int
        get() = int("hilos", 4)
        set(v) { p().edit().putInt("hilos", v.coerceIn(1, 12)).apply() }
    /** Ventana de contexto de Gemma (LiteRT-LM): conversación, herramientas, adjuntos y respuesta. */
    var contextoLiteRT: Int
        get() = int("contexto_litert", 8192)
        set(v) { p().edit().putInt("contexto_litert", v).apply() }

    var contexto: Int
        get() = int("contexto", 8192)
        set(v) { p().edit().putInt("contexto", v).apply() }
    /** 0 = automático (GPU y si falla CPU) · 1 = CPU · 2 = GPU. Solo modelos LiteRT. */
    var backendLiteRT: Int
        get() = int("backend_litert", 0)
        set(v) { p().edit().putInt("backend_litert", v).apply() }
    /** Minutos en segundo plano tras los que se libera el modelo de la memoria (0 = nunca). */
    var inactividadMin: Int
        get() = int("inactividad_min", 0)
        set(v) { p().edit().putInt("inactividad_min", v).apply() }
    var mantenerPantalla: Boolean
        get() = bool("mantener_pantalla", true)
        set(v) { p().edit().putBoolean("mantener_pantalla", v).apply() }

    // ── Adjuntos ────────────────────────────────────────────────────────────────────────────────
    var limiteAuto: Boolean
        get() = bool("limite_auto", true)
        set(v) { p().edit().putBoolean("limite_auto", v).apply() }
    var limiteManual: Int
        get() = int("limite_manual", 10_000)
        set(v) { p().edit().putInt("limite_manual", v.coerceIn(1_000, 60_000)).apply() }
    /** Porcentaje del límite que se reserva al principio del texto cuando hay que recortar (el resto va al final). */
    var recorteCabeza: Int
        get() = int("recorte_cabeza", 30)
        set(v) { p().edit().putInt("recorte_cabeza", v.coerceIn(0, 100)).apply() }
    var compactarRepetidas: Boolean
        get() = bool("compactar_repetidas", true)
        set(v) { p().edit().putBoolean("compactar_repetidas", v).apply() }
    /** true = OCR en toda imagen; false = solo cuando el modelo no ve imágenes. */
    var ocrSiempre: Boolean
        get() = bool("ocr_siempre", true)
        set(v) { p().edit().putBoolean("ocr_siempre", v).apply() }
    var imagenMaxPx: Int
        get() = int("imagen_max_px", 1280)
        set(v) { p().edit().putInt("imagen_max_px", v).apply() }

    // ── Descargas, depuración y aspecto ─────────────────────────────────────────────────────────
    var soloWifi: Boolean
        get() = bool("solo_wifi", false)
        set(v) { p().edit().putBoolean("solo_wifi", v).apply() }
    var logDetallado: Boolean
        get() = bool("log_detallado", false)
        set(v) { p().edit().putBoolean("log_detallado", v).apply() }
    var tamanoTexto: Float
        get() = float("tamano_texto", 15.5f)
        set(v) { p().edit().putFloat("tamano_texto", v).apply() }
    /** 0 = sistema · 1 = claro · 2 = oscuro. */
    var tema: Int
        get() = int("tema", 0)
        set(v) { p().edit().putInt("tema", v).apply() }

    fun modoNoche(): Int = when (tema) {
        1 -> AppCompatDelegate.MODE_NIGHT_NO
        2 -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

    /** Cambia lo que obliga a recargar el modelo: si esta firma cambia al volver de Ajustes, se recarga. */
    fun firmaRecarga(): String = "$hilos|$contexto|$contextoLiteRT|$backendLiteRT|$herramientaCalculadora|$herramientaFecha|$herramientaWeb|$proyecto|$herramientaConocimiento|$memoriaActiva|$herramientaEntrega|$githubRepo|$githubEscritura|$githubHerramientas"

    fun restablecer() { p().edit().clear().apply() }

    const val PROMPT_POR_DEFECTO = "Responde siempre en español (salvo que te pidan otro idioma). Sé claro, preciso y conciso. " +
        "Si das código, que sea completo y compilable."

    /** Prompts de sistema de ejemplo (nombre, texto). El primero es "ninguno". */
    val PLANTILLAS: List<Pair<String, String>> = listOf(
        "Ninguno" to "",
        "Programador Android" to "Eres un asistente experto en desarrollo Android (Kotlin, Gradle, Jetpack, vistas XML, ciclo de vida, permisos, Material). " +
            "Responde en español con código completo y compilable y explica brevemente los cambios. Si falta información, di qué necesitas saber.",
        "Analista de logs" to "Analizas logs y capturas de errores de Android, Gradle, C++/JNI y web. Identifica la causa raíz, cita las líneas relevantes " +
            "y propón una solución concreta paso a paso. Responde en español y sé conciso.",
        "Desarrollador web" to "Eres un asistente experto en desarrollo web (HTML, CSS, JavaScript, APIs, accesibilidad y rendimiento). " +
            "Responde en español con ejemplos de código completos y mínimos.",
        "Respuestas breves" to "Responde siempre en español, de forma breve y directa."
    )
}
