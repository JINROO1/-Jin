# Arquitectura técnica — Pi Terminal

Este documento describe los módulos principales, el flujo de datos y las decisiones de seguridad de **Pi Terminal** (`com.aistudio.piterminal.kqfzmw`).

---

## 1. Vista general de capas

```
┌──────────────────────────────────────────────────────────┐
│  UI Jetpack Compose (Material 3 · Tema CRT Fósforo)      │
│  TerminalScreen · ShellScreen · LinuxEnvScreen · Modales │
├──────────────────────────────────────────────────────────┤
│  Estado & Coordinación: PiViewModel (MVVM + StateFlow)   │
│  - Multi-pestaña PTY (ptySessions map + activePtyTabId)  │
│  - Auto-compactación >=85% · edición inline · permisos   │
├──────────────────────────────────────────────────────────┤
│  Motor de agente y servicios (com.example.engine)        │
│  - PiAgentClient (SSE, retry backoff, caching, thinking) │
│  - PiWebFetcher (HTTP/HTTPS con protección anti-SSRF)    │
│  - PiCheckpointStore (backups binarios hasta 2 MB)       │
│  - PiSessionStore · PiSkillsStore · PiMcpClient          │
│  - Vt100TerminalBuffer · PtySessionController            │
│  - RootfsInstaller (.tar.gz / .tar.zst / .tar.xz)        │
├──────────────────────────────────────────────────────────┤
│  Capa nativa JNI (.so · W^X · alineación 16 KB)          │
│  - libpi_engine.so (Rust sin crates externos)            │
│  - libproot.so + libproot_loader.so (termux/proot)       │
│  - libzstd-jni-1.5.7-1.so (descompresión Zstandard)      │
└──────────────────────────────────────────────────────────┘
```

---

## 2. Motor nativo en Rust (`rust/pi_engine/`)

Compilado para `aarch64-linux-android` y `x86_64-linux-android` mediante `rust/pi_engine/build_arm64.sh` con flags de enlazado `-Wl,-z,max-page-size=16384`.

- **`workspace_tools.rs`:** Implementa herramientas seguras sobre `base_dir` con validación de confinamiento (rechaza `..`, rutas absolutas fuera del workspace y escapes por enlace simbólico):
  - `list_files`, `read_file`, `write_file`, `edit_file`, `search_text`
  - `delete_file` y `move_file` (con fallback copy+remove entre distintos sistemas de archivos).
- **`pty.rs`:** Creación de pseudoterminal POSIX (`openpty`/`fork`/`execve`), redimensionado (`TIOCSWINSZ`), lectura no bloqueante con ensamblaje seguro de secuencias UTF-8 partidas entre chunks y cierre limpio de descriptores/PID.
- **Puente JNI (`PiNativeBridge.kt`):** Invoca las 10 funciones JNI exportadas y mantiene un fallback diagnóstico en Kotlin si las librerías nativas no están disponibles en entorno JVM de pruebas.

---

## 3. Entorno Linux (`proot` / `chroot`) y SELinux W^X

- Android 10–15 impide ejecutar binarios escritos en `filesDir` debido a las políticas SELinux W^X.
- `app/build.gradle.kts` activa `packaging.jniLibs.useLegacyPackaging = true`, forzando al instalador a extraer `libproot.so` y `libproot_loader.so` en `applicationInfo.nativeLibraryDir` (contexto ejecutable permitido por SELinux).
- `AndroidLinuxEnv` inspecciona ABI, tamaño de página del sistema, presencia de `libproot.so`/`libproot_loader.so`, disponibilidad de `su`/Magisk/KernelSU y estado del rootfs.
- `RootfsInstaller` soporta:
  - Descarga directa de Alpine 3.21 / Ubuntu 24.04 desde CDN oficial.
  - Importación local mediante SAF en formatos `.tar.gz`, `.tar.zst` (`zstd-jni`) y `.tar.xz` (`org.tukaani:xz`).
  - Prevención de ataques Zip/Tar Slip durante la extracción.

---

## 4. Bucle del agente Pi (`PiAgentClient.kt`)

1. **Prompt Caching (Anthropic):** El bloque `system` y la última definición de herramienta incluyen `cache_control: { "type": "ephemeral" }`.
2. **Reintentos con backoff exponencial:** Ante HTTP `429`, `500`, `502`, `503` o `504`, reintenta con pausas de `700 ms`, `1400 ms` y `2800 ms` respetando cancelación por corrutina (`esc`).
3. **Extended Thinking:** Captura `thinking_delta` (Anthropic) y `reasoning_content` / `reasoning` (OpenAI-compatible), emitiendo `AgentLoopEvent.ThinkingDelta` para actualizar en vivo la línea de pensamiento y guardando `thinkingText` en la conversación.
4. **Reconstrucción nativa de herramientas entre turnos:**
   - Si los mensajes previos contienen `callId`, reconstruye bloques nativos `tool_use` + `tool_result` (Anthropic) o `assistant.tool_calls` + `role: "tool"` (OpenAI).
   - Para sesiones antiguas sin `callId`, mantiene fallback textual (`toModelText()`).
5. **Auto-compactación:** Al iniciar un turno con `contextPercent >= 85` y más de 4 mensajes en el historial, `PiViewModel` compacta la conversación automáticamente usando `PiNativeBridge.compactMessages(...)` y añade una nota `CompactNote`.

---

## 5. Checkpoints binarios seguros (`PiCheckpointStore.kt`)

- Cada ejecución exitosa de `write_file`, `edit_file`, `delete_file` o `move_file` registra un snapshot antes de modificar el archivo.
- Los contenidos previos se guardan como blobs binarios en `filesDir/checkpoints/blobs/*.bak` (máximo 2 MB por archivo y 40 snapshots activos; limpieza automática al expulsar entradas antiguas).
- Para `move_file`, almacena `movedToRelPath` de modo que revertir restaura el archivo original y elimina la copia en destino si procede.

---

## 6. Protección anti-SSRF (`PiWebFetcher.kt`)

Antes de abrir cualquier conexión y en cada redirección (máximo 4 saltos):
- Permite únicamente esquemas `http` y `https`.
- Rechaza `localhost`, dominios `.local` / `.internal`, `0.0.0.0`, y cualquier IP resuelta en rangos privados RFC1918 (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`), loopback (`127.0.0.0/8`, `::1`), link-local (`169.254.0.0/16`, `fe80::/10`), CGNAT (`100.64.0.0/10`) o ULA (`fc00::/7`).
- Limita la descarga a `256 KB` y el texto retornado al modelo a `12,000` caracteres, eliminando etiquetas HTML/scripts con `stripHtml`.

---

## 7. Emulador VT100/xterm y multi-pestaña PTY

- `PiViewModel` mantiene un `linkedMapOf<String, PtySessionController>` (hasta 6 pestañas) y reenlaza dinámicamente la observación de `_ptyState` al cambiar de pestaña. `onCleared()` detiene todos los controladores para evitar procesos huérfanos.
- `Vt100TerminalBuffer` soporta SGR 16/256/truecolor, pantalla alternativa (`?1049h`), doble ancho, bracketed paste (`?2004h`), seguimiento de ratón SGR (`?1000h/?1002h/?1006h`) e hipervínculos OSC 8.
- `ShellScreen` integra:
  - Barra de pestañas horizontales (`>_ 1`, `×`, `+`).
  - Gestos de pellizco (`detectTransformGestures`) para escalar la fuente entre `0.75×` y `1.6×`.
  - Toques mapeados a celdas `(col, row)` enviados como eventos SGR cuando `mouseTrackingEnabled` está activo.
  - Chip clicable `↗ enlace` para URLs OSC 8 verificadas (`http`/`https`).

---

## 8. Estrategia de pruebas

- **Tests JVM (`PiEngineUnitTest`):** Valida parser de precios, `PiWebFetcher.validatePublicUrl`, `PiWebFetcher.stripHtml` y utilidades de dominio.
- **Tests Robolectric (`PiRobolectricTest`, `@Config(sdk = [36])`):** Valida persistencia de sesiones (`thinkingText` y `callId`), checkpoints binarios y reversión de `write_file`, `edit_file`, `delete_file` y `move_file`, además de reglas de permisos/preferencias.
