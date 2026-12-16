package com.ejemplo.chat.ia

import android.content.Context
import org.json.JSONObject
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Acceso de solo lectura a un repositorio de GitHub. El token solo se envía a api.github.com y nunca se registra. */
object GitHub {
    private val patronRepo = Regex("^[A-Za-z0-9._-]{1,100}/[A-Za-z0-9._-]{1,100}$")
    private val patronRama = Regex("^[A-Za-z0-9._/-]{1,200}$")
    private const val MAX_DESCARGA = 120L * 1024 * 1024
    const val CLAVE_TOKEN = "github"

    fun repoValido(r: String) = patronRepo.matches(r) && ".." !in r
    fun ramaValida(r: String) = r.isEmpty() || (patronRama.matches(r) && ".." !in r)
    fun configurado(c: Context) = Ajustes.githubRepo.isNotEmpty() && Secretos.leer(c, CLAVE_TOKEN) != null

    private fun mensajeError(codigo: Int) = when (codigo) {
        401 -> "El token no es válido o ha caducado"
        403 -> "Acceso denegado o límite de GitHub alcanzado: revisa los permisos del token"
        404 -> "No se encuentra el repositorio, o el token no tiene acceso a él"
        else -> "GitHub respondió HTTP $codigo"
    }

    private fun pedir(inicial: String, token: String): HttpURLConnection {
        var url = URL(inicial)
        repeat(4) {
            require(url.protocol == "https" && (url.host == "api.github.com" || url.host == "codeload.github.com" ||
                url.host.endsWith(".githubusercontent.com"))) { "destino no permitido: ${url.host}" }
            val con = url.openConnection() as HttpURLConnection
            con.instanceFollowRedirects = false // el token no debe seguir a otros servidores
            con.connectTimeout = 15_000
            con.readTimeout = 30_000
            con.setRequestProperty("User-Agent", "DevChat")
            con.setRequestProperty("Accept", "application/vnd.github+json")
            con.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (url.host == "api.github.com") con.setRequestProperty("Authorization", "Bearer $token")
            val codigo = con.responseCode
            if (codigo in 300..399) {
                val destino = con.getHeaderField("Location") ?: throw IllegalStateException("redirección sin destino")
                con.disconnect()
                url = URL(url, destino)
                return@repeat
            }
            if (codigo != 200) {
                con.disconnect()
                throw IllegalStateException(mensajeError(codigo))
            }
            return con
        }
        throw IllegalStateException("demasiadas redirecciones")
    }

    private fun datos(c: Context): Pair<String, String> {
        val repo = Ajustes.githubRepo
        require(repoValido(repo)) { "Falta el repositorio (formato usuario/repositorio)" }
        val token = Secretos.leer(c, CLAVE_TOKEN) ?: throw IllegalStateException("Falta el token")
        return repo to token
    }

    /** Comprueba el acceso y avisa si el token puede escribir. Llamar fuera del hilo principal. */
    fun probar(c: Context): String {
        val (repo, token) = datos(c)
        val con = pedir("https://api.github.com/repos/$repo", token)
        val json = try { JSONObject(con.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }) } finally { con.disconnect() }
        val permisos = json.optJSONObject("permissions")
        val escritura = permisos != null && (permisos.optBoolean("push") || permisos.optBoolean("admin"))
        return "Conectado a ${json.optString("full_name")} (${if (json.optBoolean("private")) "privado" else "público"}). " +
            "Rama principal: ${json.optString("default_branch")}." +
            if (escritura) "\n\n⚠ Este token también puede escribir. DevChat solo lee, pero es más seguro crear uno con Contents: Read-only." else ""
    }

    /** Descarga el repositorio y lo guarda en el Conocimiento, reemplazando la versión anterior. */
    fun sincronizar(c: Context): Conocimiento.Importacion {
        val (repo, token) = datos(c)
        val rama = Ajustes.githubRama
        require(ramaValida(rama)) { "Nombre de rama no válido" }
        val con = pedir("https://api.github.com/repos/$repo/zipball" + if (rama.isNotEmpty()) "/$rama" else "", token)
        try {
            return Conocimiento.importarFlujo(c, Limitado(con.inputStream, MAX_DESCARGA), repo, quitarRaiz = true, reemplazarPrefijo = "$repo/")
        } finally {
            con.disconnect()
        }
    }

    private class Limitado(entrada: InputStream, private val max: Long) : FilterInputStream(entrada) {
        private var total = 0L
        private fun contar(n: Int): Int {
            if (n > 0) {
                total += n
                if (total > max) throw IOException("El repositorio supera ${max / 1024 / 1024} MB")
            }
            return n
        }
        override fun read(): Int { val b = super.read(); if (b >= 0) contar(1); return b }
        override fun read(b: ByteArray, off: Int, len: Int): Int = contar(super.read(b, off, len))
    }
}
