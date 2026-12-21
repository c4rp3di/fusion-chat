package com.ejemplo.chat.ia

import android.content.Context
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet

/** Lectura de GitHub: workflows, ejecuciones y errores. Solo necesita un token con Actions en lectura. */
class HerramientaGitHubLectura(
    private val c: Context,
    private val alUsar: (String) -> Unit
) : ToolSet {
    @Tool(description = "Lista los workflows (acciones de compilación) del repositorio de GitHub del usuario.")
    fun githubWorkflows(): String = hacer("GitHub: workflows") { GitHub.workflows(c) }

    @Tool(description = "Muestra las últimas ejecuciones de los workflows del repositorio de GitHub, con su id, rama y resultado.")
    fun githubEjecuciones(): String = hacer("GitHub: últimas ejecuciones") { GitHub.ejecuciones(c) }

    @Tool(description = "Resume por qué falló una ejecución de GitHub Actions: paso fallido y líneas de error del registro. Sin id usa la última ejecución fallida.")
    fun githubErroresDeEjecucion(
        @ToolParam(description = "Id de la ejecución, que da githubEjecuciones; vacío para la última fallida") idEjecucion: String = ""
    ): String = hacer("GitHub: errores de la ejecución $idEjecucion") { GitHub.errores(c, idEjecucion) }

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

/** Escritura en GitHub: solo ramas nuevas devchat/…, pull requests y lanzar workflows. Todo pide confirmación. */
class HerramientaGitHubEscritura(
    private val c: Context,
    private val alUsar: (String) -> Unit,
    private val confirmar: (String) -> Boolean
) : ToolSet {
    @Tool(description = "Sube a GitHub los cambios aceptados del proyecto abierto, en un solo commit y en una rama nueva devchat/…; en la rama principal solo si el usuario lo ha permitido y lo pide expresamente. El usuario debe confirmar.")
    fun githubSubirCambios(
        @ToolParam(description = "Mensaje del commit, claro y breve") mensaje: String,
        @ToolParam(description = "Nombre corto para la rama, por ejemplo arreglo-fechas") nombreRama: String,
        @ToolParam(description = "Vacío para una rama nueva (recomendado). «principal» solo si el usuario pide expresamente publicar directo en la rama principal") destino: String = ""
    ): String = hacer("GitHub: subir cambios") { GitHub.subirCambios(c, mensaje, nombreRama, destino, confirmar) }

    @Tool(description = "Crea o reemplaza UN archivo del repositorio en una rama nueva devchat/… (o, solo si el usuario lo ha permitido y lo pide, directamente en la principal) y muestra el cambio al usuario antes de pedirle confirmación. No necesita proyecto abierto. Para modificar un archivo que ya existe, léelo antes y da el contenido completo nuevo.")
    fun githubProponerArchivo(
        @ToolParam(description = "Ruta del archivo en el repositorio, por ejemplo README.md") ruta: String,
        @ToolParam(description = "Contenido completo del archivo") contenido: String,
        @ToolParam(description = "Mensaje del commit, claro y breve") mensaje: String,
        @ToolParam(description = "Nombre corto para la rama, por ejemplo readme") nombreRama: String,
        @ToolParam(description = "Vacío para una rama nueva (recomendado). «principal» solo si el usuario pide expresamente publicar directo en la rama principal") destino: String = ""
    ): String = hacer("GitHub: proponer archivo $ruta") { GitHub.subirArchivo(c, ruta, contenido, mensaje, nombreRama, destino, confirmar) }

    @Tool(description = "Abre un pull request desde una rama devchat/… hacia la rama principal. No lo fusiona. El usuario debe confirmar.")
    fun githubAbrirPullRequest(
        @ToolParam(description = "Título del pull request") titulo: String,
        @ToolParam(description = "Descripción de los cambios") descripcion: String,
        @ToolParam(description = "Rama devchat/… que devolvió githubSubirCambios") rama: String
    ): String = hacer("GitHub: abrir pull request") { GitHub.abrirPullRequest(c, titulo, descripcion, rama, confirmar) }

    @Tool(description = "Lanza un workflow de GitHub Actions (por ejemplo la compilación del APK) en una rama. El usuario debe confirmar.")
    fun githubEjecutarWorkflow(
        @ToolParam(description = "Nombre o archivo del workflow") workflow: String,
        @ToolParam(description = "Rama donde ejecutarlo; vacío para la principal") rama: String = ""
    ): String = hacer("GitHub: lanzar workflow") { GitHub.ejecutarWorkflow(c, workflow, rama, confirmar) }

    private fun hacer(aviso: String, tarea: () -> String): String {
        alUsar(aviso.trim())
        return try {
            ConsumoContexto.resultado(tarea())
        } catch (e: Exception) {
            alUsar("Falló: ${e.message}")
            "Error: ${e.message}. No inventes el resultado."
        }
    }
}
