# Pi Terminal (`pi/ui · fósforo`)

Aplicación Android nativa (Kotlin + Jetpack Compose + Rust JNI) que empaqueta un agente de programación **Pi** completo con streaming SSE, ejecución de herramientas confinadas en workspace, terminal interactiva **VT100 / xterm-256color**, servidores **MCP** (`Streamable HTTP` y `stdio`), y entorno Linux sin root mediante **`proot`** (o `chroot` en dispositivos rooteados), preparada para **SELinux W^X** y páginas de memoria de **16 KB** en Android 15+.

---

## Vista previa visual

> **Nota transparente:** Estas imágenes son *vistas previas conceptuales (mockups)* generadas para documentar el diseño CRT fósforo y los flujos principales de la interfaz. Cuando ejecutes el APK en un dispositivo físico Android 15 ARM64, puedes reemplazarlas por capturas reales tomadas con el propio dispositivo.

| Agente & Diffs (SSE) | Terminal PTY VT100/xterm | Entorno Linux (`proot`/`chroot`) | MCP, Skills & Sesiones |
| :---: | :---: | :---: | :---: |
| ![Agente Pi y diffs en streaming](docs/screenshots/agent_terminal.jpg) | ![Terminal PTY multi-pestaña VT100](docs/screenshots/pty_vt100.jpg) | ![Diagnóstico Android 15 y rootfs](docs/screenshots/linux_env.jpg) | ![MCP HTTP/stdio, skills y checkpoints](docs/screenshots/mcp_sessions.jpg) |

---

## Características principales

### 1. Agente Pi completo (SSE Streaming)
- **Proveedores BYOK:** Anthropic, OpenAI, Google Gemini, OpenRouter, Ollama (local) y endpoints compatibles con OpenAI. Las claves API se guardan cifradas con **Android Keystore**.
- **Streaming real con resiliencia:** Lectura SSE token a token con reintentos automáticos y backoff exponencial (`700 ms / 1400 ms / 2800 ms`) ante errores `429`, `500`, `502`, `503` y `504`.
- **Anthropic Prompt Caching:** Envía bloques `cache_control: { "type": "ephemeral" }` en el prompt de sistema y la última herramienta para reducir latencia y coste.
- **Extended Thinking / Razonamiento en vivo:** Renderiza deltas `thinking_delta` y `reasoning_content`/`reasoning` en la línea de estado `pensando: …` y persiste `thinkingText` en la sesión.
- **Historial nativo multi-turno de herramientas:** Reconstruye `tool_use` / `tool_result` (Anthropic) y `tool_calls` / `role: tool` (OpenAI) entre turnos usando `callId`.
- **Herramientas del agente:**
  - `read_file`, `write_file`, `edit_file`, `list_files`, `search_text`, `delete_file`, `move_file` (implementadas en Rust con confinamiento estricto al workspace).
  - `web_fetch` con **protección anti-SSRF** (bloquea `localhost`, `.local`, `.internal`, rangos RFC1918/loopback/link-local/CGNAT/IPv6 privados, valida DNS y cada salto de redirección hasta 4 saltos, límite 256 KB y limpieza de HTML).
  - `run_shell` y ejecución dentro del rootfs Linux (`proot`/`chroot`) con flujo de permisos (`permitir`, `siempre`, `denegar`).
- **Control de sesión avanzado:**
  - **Checkpoints binarios seguros** (`filesDir/checkpoints/blobs/*.bak`, hasta 2 MB por archivo y 40 snapshots) capaces de revertir `write_file`, `edit_file`, `delete_file` y `move_file`.
  - **Auto-compactación** cuando el contexto alcanza `>= 85%` (y comando manual `/compact` respaldado por Rust).
  - **Edición inline** de mensajes enviados por el usuario, regeneración (`↻ regenerar`), bifurcación (`⑂ fork`), multi-sesión persistente y exportación a Markdown.
  - **Adjuntos** via Android Photo Picker y Storage Access Framework (SAF), además de importación/exportación completa de carpetas de proyecto.

### 2. MCP (`http` + `stdio`) y Skills locales
- Descubrimiento e invocación de herramientas **Model Context Protocol** por **Streamable HTTP** (JSON-RPC) o **`stdio`** dentro del rootfs PRoot.
- Gestión de **Skills** reutilizables inyectadas en el prompt de sistema según las reglas activas.

### 3. Terminal PTY interactiva (VT100 / xterm-256color)
- **Motor PTY nativo en Rust** (`libpi_engine.so`) con buffering UTF-8 seguro para caracteres multibyte y emojis.
- **Emulador VT100/xterm-256color** en Kotlin con ANSI 16/256/truecolor 24-bit, pantalla alternativa (`vim`, `nano`, `htop`, `less`), scrollback circular, doble ancho CJK/fullwidth y bracketed paste (`?2004h`).
- **Multi-pestaña PTY** (hasta 6 sesiones simultáneas con indicador de estado, creación `+` y cierre `×`).
- **Ratón SGR** (`?1000h/?1002h/?1006h`) traduciendo toques en pantalla a secuencias de clic.
- **Enlaces OSC 8** clicables (validados para `http://` y `https://`).
- **Zoom con pellizco** (`0.75×` a `1.6×`) y barra móvil de teclas (`ESC`, `TAB`, `^C`, `^D`, `^Z`, `^L`, flechas, símbolos, pegado y `:wq`).

### 4. Entorno Linux (`proot` / `chroot`) y Rootfs
- **Binarios precompilados incluidos** en `app/src/main/jniLibs/{arm64-v8a,x86_64}/`:
  - `libpi_engine.so` (motor Rust JNI sin dependencias externas, alineado a 16 KB)
  - `libproot.so` + `libproot_loader.so` (`termux/proot` + Samba `talloc` estático, alineados a 16 KB)
- **Descompresión integrada:** `.tar.gz`, `.tar.zst` (vía `zstd-jni`) y `.tar.xz` (vía `org.tukaani:xz` en Java puro).
- **Instalación y bootstrap:** Alpine 3.21, Ubuntu 24.04 y carga de tarballs locales vía SAF, con auto-check de `libproot.so --version` bajo W^X.

---

## Cumplimiento Android 15 (SELinux W^X y 16 KB)

| Librería | `arm64-v8a` | `x86_64` | Origen |
| :--- | :---: | :---: | :--- |
| `libpi_engine.so` | `0x4000` (16 KB) | `0x4000` (16 KB) | Rust JNI (`rust/pi_engine/`) |
| `libproot.so` | `0x4000` (16 KB) | `0x4000` (16 KB) | `termux/proot` + `talloc` estático |
| `libproot_loader.so` | `0x4000` (16 KB) | `0x4000` (16 KB) | `termux/proot` loader |
| `libzstd-jni-1.5.7-1.so` | `0x10000` (64 KB) | `0x1000` (4 KB)* | `com.github.luben:zstd-jni:1.5.7-1@aar` |

\* Artefacto upstream para `x86_64`; dispositivos reales ARM64 Android 15 reciben la variante `0x10000`.

En `app/build.gradle.kts` se configura `packaging.jniLibs.useLegacyPackaging = true` para que Android 10–15 extraiga `libproot.so` y `libproot_loader.so` dentro de `nativeLibraryDir`, donde SELinux permite su ejecución bajo política W^X.

---

## Compilación local y pruebas

### Requisitos
- JDK 21
- Android SDK (API 36/37) + **NDK r27c** (`27.2.12479018`)
- Rust `stable` con targets `aarch64-linux-android` y `x86_64-linux-android`
- Python 3 (para compilar `proot`)

### 1. Recompilar librerías nativas `.so`
```bash
# Motor Rust JNI (arm64-v8a y x86_64, alineado a 16KB)
chmod +x rust/pi_engine/build_arm64.sh
./rust/pi_engine/build_arm64.sh

# PRoot + loader con talloc estático
python3 rust/proot_build/build_proot.py
```

### 2. Ejecutar tests unitarios y Robolectric
```bash
./gradlew :app:testDebugUnitTest
```

### 3. Generar APK debug
```bash
./gradlew :app:assembleDebug
```
El APK queda en `app/build/outputs/apk/debug/app-debug.apk`.

---

## Integración continua (GitHub Actions)

El workflow [`.github/workflows/android-apk.yml`](.github/workflows/android-apk.yml) se ejecuta en cada `push` a `main`/`master`, `pull_request` o `workflow_dispatch`:
1. Configura JDK 21, Android SDK, NDK r27c y Rust.
2. Compila `libpi_engine.so`, `libproot.so` y `libproot_loader.so`.
3. Verifica la alineación ELF (`>= 0x4000`) con `llvm-readelf`.
4. Ejecuta `./gradlew :app:testDebugUnitTest`.
5. Compila `:app:assembleDebug` y comprueba que las 4 librerías `.so` (incluyendo `libzstd-jni-1.5.7-1.so`) estén dentro del APK para `arm64-v8a` y `x86_64`.
6. Publica `PiTerminal-debug-apk` como artefacto descargable (y opcionalmente `PiTerminal-release-apk` si configuras `RELEASE_KEYSTORE_BASE64`, `STORE_PASSWORD` y `KEY_PASSWORD` en Secrets).

---

## Seguridad

- **Claves API:** Almacenadas en Android Keystore; nunca se escriben en texto plano ni en el repositorio.
- **Confinamiento de rutas:** Todas las operaciones de archivo en Rust canonicalizan rutas y rechazan escapes fuera de `workspaceDir`.
- **Anti-SSRF en `web_fetch`:** Bloquea IPs privadas, loopback, link-local, metadata cloud (`169.254.169.254`) y esquemas distintos de `http`/`https`, revalidando cada redirección.
- **Permisos explícitos:** Ejecución de shell/rootfs protegida con diálogo `permitir / siempre / denegar`.
- **Edge-to-edge y teclado:** `WindowInsets` gestionados para que los botones de navegación del sistema y el teclado IME nunca oculten los campos de entrada.

---

## Checklist de verificación en dispositivo físico

Dado que `ptrace`, SELinux y páginas de 16 KB dependen del kernel real del teléfono, se recomienda validar en hardware Android 15 ARM64:
- [ ] Instalar APK debug y confirmar en la pestaña **entorno** que `libpi_engine.so`, `libproot.so` y `Página 16KB` aparecen en verde.
- [ ] Ejecutar **Auto-check PRoot** (`libproot.so --version`).
- [ ] Instalar **Alpine 3.21** o **Ubuntu 24.04** y abrir una sesión **PTY `proot`**.
- [ ] Probar `vim` / `htop` (pantalla alternativa + ratón SGR) y abrir varias pestañas PTY (`+`).
- [ ] Verificar que los botones de navegación del sistema y el teclado no tapan la caja de escritura ni la barra de estado.
- [ ] Reemplazar las vistas previas de `docs/screenshots/` con capturas reales del dispositivo.

Para detalles técnicos internos, consulta [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
