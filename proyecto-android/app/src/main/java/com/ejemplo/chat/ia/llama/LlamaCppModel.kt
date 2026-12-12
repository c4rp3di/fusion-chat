package com.ejemplo.chat.ia.llama

/**
 * Modelo GGUF para el runtime nativo de llama.cpp. Todos los modelos del catálogo entienden y escriben bien en español
 * (Llama 3.2 lo incluye entre sus idiomas oficiales) y están en repositorios públicos de Hugging Face (sin login).
 * El SHA-256 se comprueba tras la descarga: si no coincide, el archivo se rechaza.
 */
data class LlamaCppModel(
    val id: String,
    val nombre: String,
    val url: String,
    val archivo: String,
    val sha256: String,
    val tamanoAproximadoMb: Int,
    val arquitectura: String,
    val cuantizacion: String,
    /** Memoria de contexto por token (KB) para estimar el consumo: 2 · capas · cabezas KV · dim. cabeza · 2 bytes. */
    val kvKbPorToken: Int
) {
    companion object {
        /** Llama 3.2 3B Instruct Q4_K_M (bartowski). 2.02 GB. Recomendado: mejor calidad y español. */
        val LLAMA_3_2_3B_Q4_K_M = LlamaCppModel(
            id = "llama-3.2-3b-instruct-q4_k_m",
            nombre = "Llama 3.2 3B Instruct",
            url = "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            archivo = "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            sha256 = "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff",
            tamanoAproximadoMb = 2020,
            arquitectura = "Llama",
            cuantizacion = "Q4_K_M",
            kvKbPorToken = 112
        )

        /** Llama 3.2 1B Instruct Q4_K_M (bartowski), fijado a la revisión cuyo SHA-256 se verificó. 808 MB. Ligero, menos preciso. */
        val LLAMA_3_2_1B_Q4_K_M = LlamaCppModel(
            id = "llama-3.2-1b-instruct-q4_k_m",
            nombre = "Llama 3.2 1B Instruct (ligero)",
            url = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/d52af3776f99ddf220e5ffd3f93b2a4e4df105be/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            archivo = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sha256 = "6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83",
            tamanoAproximadoMb = 808,
            arquitectura = "Llama",
            cuantizacion = "Q4_K_M",
            kvKbPorToken = 64
        )

        val CATALOGO: List<LlamaCppModel> = listOf(LLAMA_3_2_3B_Q4_K_M, LLAMA_3_2_1B_Q4_K_M)

        fun porId(id: String?): LlamaCppModel? = CATALOGO.firstOrNull { it.id == id }
    }
}
