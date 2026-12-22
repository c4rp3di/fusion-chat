# DevChat — chat de IA local con adjuntos (solo texto)

App independiente, **sin generación de imagen ni vídeo**. Identidad propia: `applicationId` `com.ejemplo.devchat`, nombre DevChat,
icono con `</>` y acento verde azulado. Namespace interno `com.ejemplo.chat` (no cambiar: de él dependen los nombres JNI).

## Modelos (todos entienden y escriben bien en español)
| Modelo | Motor | Tamaño | Notas |
|---|---|---|---|
| **Llama 3.2 3B Instruct** (Q4_K_M) | llama.cpp | 2.0 GB | recomendado; SHA-256 verificado al descargar |
| Llama 3.2 1B Instruct (Q4_K_M) | llama.cpp | 0.8 GB | ligero, menos preciso; revisión fijada |
| **Gemma 4 E2B** | LiteRT-LM | 2.6 GB | ve imágenes (+ OCR) |
| Gemma 4 E4B | LiteRT-LM | ~3.7 GB | ve imágenes (+ OCR); necesita mucha RAM libre |
Se han quitado Qwen 3, Qwen 2.5, SmolLM2 y DeepSeek-R1-Distill-Qwen (respondían en chino o en inglés).
Por defecto hay una instrucción del sistema que pide responder siempre en español (editable en Ajustes).

## Ajustes (⚙ en la barra superior)
- **Dispositivo**: RAM, almacenamiento, extensiones de CPU y recomendación de tamaño de modelo.
- **Generación**: tokens máximos, temperatura, top-p, penalización de repetición (llama.cpp), instrucciones del sistema con plantillas, ver/ocultar razonamiento.
- **Rendimiento**: hilos, tamaño de contexto (con su coste en memoria), CPU/GPU en LiteRT, liberar el modelo tras N minutos en segundo plano, pantalla encendida.
- **Adjuntos**: límite de caracteres, % inicial/final al recortar, compactar líneas repetidas, OCR siempre o solo sin visión, tamaño de imagen.
- **Modelos y almacenamiento**: borrar, verificar integridad, solo WiFi, borrar imágenes adjuntas.
- **Depuración**: registro detallado de llama.cpp, ver/copiar/compartir/borrar el registro, adjuntarlo a la conversación, **benchmark** (tokens/s).
- **Conversaciones y aspecto**: exportar a Markdown, borrar todo, tamaño de texto, tema. Botón para restablecer.
Cambios en hilos, contexto o motor LiteRT recargan el modelo al volver al chat.

## Adjuntos (＋)
Archivos de texto (.log, .txt, .json, .kt, .xml…) e imágenes/capturas con OCR en el móvil (ML Kit, sin conexión); con Gemma 4 el modelo además ve la imagen.

## Compilación
`native/prepare_native_engines.sh` compila solo llama.cpp (CPU, arm64, `-march=armv8.6-a+fp16+dotprod+i8mm`; exige SoC con i8mm: Dimensity 9000+, Snapdragon 8 Gen 1+…).
El editor v10 publica `native/` en `app/src/main/native/`; `build.gradle` detecta también `app/native/`. Hay que publicar los 3 archivos de `native/`.
Icono: `res/mipmap-xxxhdpi/ic_launcher.png` (el editor genera los demás tamaños).

## Herramientas (solo Gemma)
Calculadora, fecha y lectura de páginas web (desactivada por defecto), en Ajustes. Al adjuntar un `.zip` se abre como proyecto (listar, buscar y leer; solo lectura). Conocimiento local (Ajustes › Conocimiento): documentos largos o ZIP troceados e indexados (SQLite FTS4) que Gemma consulta entre conversaciones; un adjunto que no cabe en el contexto se guarda ahí. Recuperación de datos de mensajes antiguos (`ia/Recuperador.kt`) y aviso al modelo; el motor solo interviene en `perfilContexto()` y `recrearContextoMotor()`. Compactación de contexto independiente del motor (`ia/Compactador.kt`): recrea la conversación del motor con los mensajes recientes cuando no cabe el siguiente, y recorta los resultados de las herramientas. Commits directos a la rama principal: interruptor opcional, apagado por defecto (Ajustes › GitHub). Contexto de Gemma configurable (Ajustes › Modelos y rendimiento), aviso y reinicio si se llena, coste estimado de las herramientas y `githubProponerArchivo` (un archivo a una rama nueva, con vista previa). ChatActivity dividido: `FormatoMensajes`, `EntregaArchivos`, `ConfirmacionesIA`, `AlmacenConversaciones` y `ProcesadorAdjuntos` (carpeta `ui/`). Ajustes refactorizado: pantalla principal con categorías y una pantalla por categoría (`ui/AjustesBase.kt` + `ui/Ajustes*Activity.kt`); perfiles de herramientas en `ia/Perfiles.kt`. GitHub con acciones: workflows, ejecuciones y errores de compilación (lectura) y, si se activa, subir cambios a una rama `devchat/…`, abrir pull requests y lanzar workflows, con confirmación (`ia/GitHub.kt`, `ia/HerramientaGitHub.kt`). Conocimiento editable: Ajustes › Conocimiento › «Ver y editar documentos…» (filtro por nombre, edición hasta 100.000 caracteres) y «Nueva nota». Al empezar una conversación el modelo recibe un resumen de lo que hay guardado. Archivos en el chat: el asistente puede entregar un archivo (`entregarArchivo`) o el ZIP del proyecto con los cambios (`exportarProyecto`) como una tarjeta pulsable para guardar o compartir (FileProvider, `ia/Entregas.kt`). Cambios al código: con un proyecto ZIP abierto, Gemma puede proponer cambios (`proponerCambio`, `crearArchivo`); el usuario ve el antes y el después y, si acepta, se guardan en una copia exportable como ZIP; el original nunca se modifica. Memoria (Ajustes › Memoria): datos breves que se añaden a cada conversación nueva, notas en el Conocimiento (`Notas/…`) y búsqueda en conversaciones anteriores; todo lo que guarda el asistente pide confirmación. GitHub en solo lectura (Ajustes › GitHub): token fine-grained cifrado con el Keystore (`ia/Secretos.kt`), el repositorio se descarga como ZIP al Conocimiento. Los enlaces de las respuestas se abren en el navegador, en una ventana nueva. Código en `ia/Herramientas.kt` e `ia/HerramientaWeb.kt`.

Apartados (`ia/Apartados.kt`): al compactar, los mensajes que salen del contexto se agrupan en apartados con resumen extractivo y enlace a los originales; el modelo ve un índice, la app sigue el enlace si la pregunta encaja y Gemma dispone de `abrirApartado`. Tarjetas 📝 en el chat y «Compactar contexto ahora» en la barra lateral.
