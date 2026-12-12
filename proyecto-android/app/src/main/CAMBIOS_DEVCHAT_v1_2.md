# DevChat v1.2
- Catálogo de modelos nuevo: Llama 3.2 3B/1B (llama.cpp) y Gemma 4 E2B/E4B (LiteRT). Quitados Qwen, SmolLM2 y DeepSeek-R1-Distill.
- Pantalla de Ajustes completa (⚙): ver README. Los ajustes se guardan al instante en SharedPreferences ("devchat_ajustes").
- llama.cpp: temperatura/top-p/penalización configurables en caliente (el sampler se recrea si cambian), nivel de log configurable.
- Instrucciones del sistema (por defecto: responder en español) antepuestas al primer mensaje de cada conversación.
- Benchmark, adjuntar registro, liberar modelo por inactividad, descargas solo con WiFi, exportar conversación.
- Heredado de v1.1: build compatible con la ruta `app/src/main/native/` del editor v10, icono PNG importable.
