package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Implementación completa de la extensión `pi-bansos` (pi-bansos-router) para Android:
 *  - Detecta y consulta el daemon local `bansos-router` en `http://127.0.0.1:17070`
 *  - Consulta en vivo catálogos gratuitos sin API key (OpenCode Zen / KiloCode)
 *  - Expone comandos `/bansos`, `/bansos-models`, `/bansos-use`, tools LLM (`ext_bansos_*`)
 *    y UI declarativa (status bar pill, widget interactivo y tarjetas en la terminal).
 */
object PiBansosExtension {
    const val EXTENSION_ID = "ext_pi_bansos"
    const val EXTENSION_NAME = "pi-bansos"
    const val LOCAL_DAEMON_BASE = "http://127.0.0.1:17070"
    const val OPENCODE_ZEN_MODELS_URL = "https://opencode.ai/zen/v1/models"
    const val OPENCODE_ZEN_CHAT_URL = "https://opencode.ai/zen/v1/chat/completions"
    const val KILOCODE_MODELS_URL = "https://api.kilo.ai/api/openrouter/models"

    private val localClient = OkHttpClient.Builder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(3500, TimeUnit.MILLISECONDS)
        .build()

    private val remoteClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    fun buildExtensionItem(): PiExtensionItem = PiExtensionItem(
        id = EXTENSION_ID,
        name = EXTENSION_NAME,
        version = "1.0.0",
        description = "Router sin API key de modelos gratuitos (bansos-router :17070 + OpenCode Zen / KiloCode)",
        enabled = true,
        source = "builtin",
        systemPrompt = "Extensión pi-bansos activa: puedes consultar modelos gratuitos disponibles con ext_bansos_models y el estado del router con ext_bansos_status.",
        commands = listOf(
            PiExtensionCommand(
                cmd = "/bansos",
                description = "[pi-bansos] router gratuito (status | models | ping | use | start | stop | logs | refresh | doctor)",
                actionType = "builtin",
                payload = "bansos:cmd"
            ),
            PiExtensionCommand(
                cmd = "/bansos-models",
                description = "[pi-bansos] lista modelos gratuitos en vivo (daemon + OpenCode Zen)",
                actionType = "builtin",
                payload = "bansos:models"
            ),
            PiExtensionCommand(
                cmd = "/bansos-use",
                description = "[pi-bansos] activa Bansos Router o Zen como proveedor del agente",
                actionType = "builtin",
                payload = "bansos:use"
            )
        ),
        tools = listOf(
            PiExtensionToolDef(
                extensionId = EXTENSION_ID,
                extensionName = EXTENSION_NAME,
                rawName = "bansos_status",
                exposedName = "ext_bansos_status",
                description = "Consulta el estado real del daemon local bansos-router (:17070) y la conectividad con OpenCode Zen / KiloCode.",
                inputSchemaJson = """{"type":"object","properties":{}}""",
                executor = "builtin",
                target = "bansos:status"
            ),
            PiExtensionToolDef(
                extensionId = EXTENSION_ID,
                extensionName = EXTENSION_NAME,
                rawName = "bansos_models",
                exposedName = "ext_bansos_models",
                description = "Lista los modelos gratuitos detectados en bansos-router local (:17070) y OpenCode Zen.",
                inputSchemaJson = """{"type":"object","properties":{"ping":{"type":"boolean","description":"Si true, mide latencia de cada fuente"}}}""",
                executor = "builtin",
                target = "bansos:models"
            )
        ),
        hooks = emptyList(),
        ui = PiExtUiSpec(
            statusPills = listOf(
                PiExtStatusPill(
                    extensionId = EXTENSION_ID,
                    id = "bansos_pill",
                    icon = "⚡",
                    label = "bansos",
                    accent = "cyan",
                    onClickCmd = "/bansos status"
                )
            ),
            widgets = listOf(
                PiExtWidget(
                    extensionId = EXTENSION_ID,
                    id = "bansos_panel",
                    title = "pi-bansos router",
                    subtitle = "127.0.0.1:17070 · OpenCode Zen & KiloCode",
                    badge = "keyless",
                    accent = "cyan",
                    rows = listOf(
                        PiExtWidgetRow("endpoint", "http://127.0.0.1:17070/v1", "pri"),
                        PiExtWidgetRow("upstreams", "OpenCode Zen · KiloCode · bansosd", "dim")
                    ),
                    actions = listOf(
                        PiExtWidgetAction("estado", "/bansos status", "cyan"),
                        PiExtWidgetAction("modelos", "/bansos models", "pri"),
                        PiExtWidgetAction("ping", "/bansos ping", "amber"),
                        PiExtWidgetAction("activar", "/bansos use", "green"),
                        PiExtWidgetAction("doctor", "/bansos doctor", "violet")
                    )
                )
            )
        )
    )

    private val managedDaemon = AtomicReference<Process?>(null)
    private val daemonLogRing = ArrayDeque<String>(120)

    fun dependencyInstallCommand(distro: LinuxDistro): String = when (distro) {
        LinuxDistro.ALPINE_321 -> """
            set -e
            echo "[1/4] Preparando apk en PRoot y limpiando bloqueos previos..."
            for p in /proc/[0-9]*/comm; do
              [ -r "${'$'}p" ] || continue
              cname=${'$'}(cat "${'$'}p" 2>/dev/null || true)
              case "${'$'}cname" in
                apk)
                  pid=${'$'}{p#/proc/}; pid=${'$'}{pid%/comm}
                  echo "[apk] deteniendo proceso huérfano apk (${'$'}pid)..."
                  kill -TERM "${'$'}pid" 2>/dev/null || true
                  sleep 1
                  kill -KILL "${'$'}pid" 2>/dev/null || true
                  ;;
              esac
            done
            rm -f /lib/apk/db/lock /var/cache/apk/*.lock 2>/dev/null || true
            echo "[1/4] Instalando Node.js, npm, curl, ca-certificates y git (Alpine)..."
            apk update
            apk fix 2>/dev/null || true
            apk add --no-cache nodejs npm curl ca-certificates git bash
            NODE_MAJ=${'$'}(node -p "parseInt(process.versions.node.split('.')[0], 10)" 2>/dev/null || echo 0)
            echo "[node] ${'$'}(node -v 2>/dev/null || echo no-node)"
            if [ "${'$'}NODE_MAJ" -lt 22 ]; then
              echo "ERROR: pi-bansos requiere Node.js >= 22 (detectado: ${'$'}(node -v 2>/dev/null || echo ninguno))"
              exit 11
            fi
            echo "[2/4] Instalando bansos-router globalmente con npm..."
            npm install -g --no-audit --no-fund bansos-router
            command -v bansos >/dev/null 2>&1 || { echo "ERROR: comando bansos no encontrado tras npm install -g bansos-router"; exit 12; }
            echo "[3/4] Verificando CLI bansos..."
            bansos --version 2>/dev/null || bansos --help >/dev/null 2>&1 || true
            echo "[4/4] Dependencias listas en ${'$'}(command -v bansos)"
        """.trimIndent()
        LinuxDistro.DEBIAN_BOOKWORM, LinuxDistro.DEBIAN_12 -> """
            set -e
            export DEBIAN_FRONTEND=noninteractive
            echo "[1/4] Preparando APT en PRoot y limpiando bloqueos previos (${distro.key})..."
            mkdir -p /etc/apt/apt.conf.d /var/lib/apt/lists/partial /var/cache/apt/archives/partial /tmp
            printf 'APT::Sandbox::User "root";\nDPkg::Lock::Timeout "60";\nAcquire::Retries "3";\n' > /etc/apt/apt.conf.d/99pi-proot
            for p in /proc/[0-9]*/comm; do
              [ -r "${'$'}p" ] || continue
              cname=${'$'}(cat "${'$'}p" 2>/dev/null || true)
              case "${'$'}cname" in
                apt-get|apt|dpkg|dpkg-deb)
                  pid=${'$'}{p#/proc/}; pid=${'$'}{pid%/comm}
                  echo "[apt] deteniendo proceso huérfano ${'$'}cname (${'$'}pid)..."
                  kill -TERM "${'$'}pid" 2>/dev/null || true
                  sleep 1
                  kill -KILL "${'$'}pid" 2>/dev/null || true
                  ;;
              esac
            done
            rm -f /var/lib/dpkg/lock-frontend /var/lib/dpkg/lock /var/lib/apt/lists/lock /var/cache/apt/archives/lock
            dpkg --configure -a --force-confdef --force-confold 2>/dev/null || true
            echo "[1/4] Instalando curl, ca-certificates, gnupg, git y xz (${distro.key})..."
            apt-get -o APT::Sandbox::User=root -o DPkg::Lock::Timeout=60 update
            apt-get -o APT::Sandbox::User=root -o DPkg::Lock::Timeout=60 install -y --no-install-recommends curl ca-certificates gnupg git bash xz-utils
            NEED_NODE22=1
            if command -v node >/dev/null 2>&1; then
              NODE_MAJ=${'$'}(node -p "parseInt(process.versions.node.split('.')[0], 10)" 2>/dev/null || echo 0)
              if [ "${'$'}NODE_MAJ" -ge 22 ]; then
                NEED_NODE22=0
                echo "[node] Ya instalado ${'$'}(node -v)"
              fi
            fi
            if [ "${'$'}NEED_NODE22" = "1" ]; then
              echo "[2/4] Instalando Node.js 22.x (NodeSource / binario oficial)..."
              apt-get -o APT::Sandbox::User=root -o DPkg::Lock::Timeout=60 remove -y npm nodejs libnode-dev 2>/dev/null || true
              if curl -fsSL https://deb.nodesource.com/setup_22.x | bash -; then
                apt-get -o APT::Sandbox::User=root -o DPkg::Lock::Timeout=60 install -y --no-install-recommends nodejs || true
              fi
              NODE_MAJ=${'$'}(node -p "parseInt(process.versions.node.split('.')[0], 10)" 2>/dev/null || echo 0)
              if [ "${'$'}NODE_MAJ" -lt 22 ]; then
                UNAME_M=${'$'}(uname -m)
                case "${'$'}UNAME_M" in
                  aarch64|arm64) NARCH="arm64" ;;
                  x86_64|amd64) NARCH="x64" ;;
                  *) NARCH="arm64" ;;
                esac
                echo "[2/4] Descargando binario oficial Node.js v22.14.0 (${'$'}NARCH)..."
                curl -fsSL "https://nodejs.org/dist/v22.14.0/node-v22.14.0-linux-${'$'}NARCH.tar.xz" -o /tmp/node22.tar.xz
                tar -xJf /tmp/node22.tar.xz -C /usr/local --strip-components=1
                rm -f /tmp/node22.tar.xz
              fi
            fi
            NODE_MAJ=${'$'}(node -p "parseInt(process.versions.node.split('.')[0], 10)" 2>/dev/null || echo 0)
            echo "[node] ${'$'}(node -v 2>/dev/null || echo no-node)"
            if [ "${'$'}NODE_MAJ" -lt 22 ]; then
              echo "ERROR: pi-bansos requiere Node.js >= 22 (detectado: ${'$'}(node -v 2>/dev/null || echo ninguno))"
              exit 11
            fi
            echo "[3/4] Instalando bansos-router globalmente con npm..."
            npm install -g --no-audit --no-fund bansos-router
            command -v bansos >/dev/null 2>&1 || { echo "ERROR: comando bansos no encontrado tras npm install -g bansos-router"; exit 12; }
            echo "[4/4] Verificando CLI bansos..."
            bansos --version 2>/dev/null || bansos --help >/dev/null 2>&1 || true
            echo "[4/4] Dependencias listas en ${'$'}(command -v bansos)"
        """.trimIndent()
    }

    private fun appendDaemonLog(line: String) {
        synchronized(daemonLogRing) {
            if (daemonLogRing.size >= 120) daemonLogRing.removeFirst()
            daemonLogRing.addLast(line)
        }
    }

    fun recentDaemonLogs(): String = synchronized(daemonLogRing) {
        daemonLogRing.joinToString("\n").ifBlank { "(sin registros recientes del daemon bansosd)" }
    }

    fun stopManagedDaemon(): Boolean {
        val prev = managedDaemon.getAndSet(null) ?: return false
        runCatching { prev.destroyForcibly() }
        appendDaemonLog("[bansosd] daemon detenido")
        return true
    }

    suspend fun startManagedDaemon(launchPlan: LaunchPlan): Boolean = withContext(Dispatchers.IO) {
        if (probeLocalDaemon().alive) return@withContext true
        stopManagedDaemon()
        val hasBansos = AndroidLinuxEnv.executeInRootfs(
            launchPlan,
            "command -v bansos >/dev/null 2>&1 && echo YES || echo NO",
            timeoutSeconds = 12L
        ).output.contains("YES")
        if (!hasBansos) return@withContext false

        runCatching {
            val pb = AndroidLinuxEnv.buildRootfsProcessBuilder(launchPlan, "exec bansos start 2>&1")
            val proc = pb.start()
            managedDaemon.set(proc)
            appendDaemonLog("[bansosd] iniciando bansos start en $LOCAL_DAEMON_BASE...")
            Thread {
                runCatching {
                    proc.inputStream.bufferedReader().use { br ->
                        while (true) {
                            val line = br.readLine() ?: break
                            appendDaemonLog(line)
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
            for (attempt in 0 until 10) {
                delay(400L)
                if (probeLocalDaemon().alive) return@withContext true
                if (!proc.isAlive) break
            }
            // Fallback por si bansos requiere --bg en su versión instalada
            AndroidLinuxEnv.executeInRootfs(
                launchPlan,
                "bansos start --bg 2>&1 || true",
                timeoutSeconds = 15L
            )
            delay(600L)
            probeLocalDaemon().alive
        }.getOrDefault(false)
    }

    suspend fun installDependenciesAndStartDaemon(
        distro: LinuxDistro,
        diag: LinuxEnvDiagnostics,
        launchPlan: LaunchPlan?,
        onProgress: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!diag.rootfsInstalled || launchPlan == null) {
            return@withContext Result.failure(
                IllegalStateException("Instala primero una distribución Linux (${distro.label}) en «entorno».")
            )
        }
        onProgress("instalando Node.js >= 22, npm, curl y bansos-router en ${distro.key}…")
        val cmd = dependencyInstallCommand(distro)
        val res = AndroidLinuxEnv.executeInRootfs(
            plan = launchPlan,
            command = cmd,
            timeoutSeconds = 300L,
            maxOutputChars = 8000,
            onOutputLine = { line ->
                val clean = line.trim()
                if (clean.isNotEmpty()) onProgress(clean)
            }
        )
        if (res.exitCode != 0) {
            return@withContext Result.failure(
                IllegalStateException("Falló instalación de dependencias (código ${res.exitCode}):\n${res.output}")
            )
        }
        onProgress("iniciando daemon bansos-router (:17070)…")
        val daemonUp = startManagedDaemon(launchPlan)
        val summary = buildString {
            appendLine(res.output)
            appendLine()
            append(
                if (daemonUp) "✔ Daemon bansos-router activo en $LOCAL_DAEMON_BASE"
                else "✔ Dependencias y bansos-router instalados (inicia daemon cuando quieras con /bansos start)"
            )
        }
        Result.success(summary.trim())
    }

    internal suspend fun executeBuiltin(
        target: String,
        payloadJson: JSONObject,
        diag: LinuxEnvDiagnostics,
        launchPlan: LaunchPlan?
    ): Result<String> = withContext(Dispatchers.IO) {
        val rawInput = payloadJson.optString("input", "").trim()
        val parts = rawInput.split(Regex("\\s+")).filter { it.isNotBlank() }
        val (sub, arg) = when (target) {
            "bansos:status" -> "status" to ""
            "bansos:models" -> (if (payloadJson.optBoolean("ping", false)) "ping" else "models") to rawInput
            "bansos:use" -> "use" to rawInput
            else -> {
                val s = parts.firstOrNull()?.lowercase() ?: "status"
                val rest = parts.drop(1).joinToString(" ")
                s to rest
            }
        }

        val responseObj = when (sub) {
            "status" -> buildStatusResponse()
            "models" -> buildModelsResponse(withPing = false)
            "ping" -> buildModelsResponse(withPing = true)
            "refresh" -> buildRefreshResponse()
            "use" -> buildUseResponse(arg)
            "start" -> buildStartResponse(diag, launchPlan)
            "stop" -> buildStopResponse(diag, launchPlan)
            "logs" -> buildLogsResponse()
            "setup" -> buildSetupResponse(diag, launchPlan)
            "doctor" -> buildDoctorResponse(diag, launchPlan)
            "help" -> buildHelpResponse()
            else -> buildStatusResponse(unknownSub = sub)
        }
        Result.success(responseObj.toString())
    }

    private data class ProbeResult(
        val alive: Boolean,
        val latencyMs: Long,
        val models: List<String>,
        val detail: String
    )

    private fun probeLocalDaemon(): ProbeResult {
        val t0 = System.currentTimeMillis()
        val healthOk = runCatching {
            val req = Request.Builder().url("$LOCAL_DAEMON_BASE/healthz").get().build()
            localClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        val latency = System.currentTimeMillis() - t0
        if (!healthOk) {
            return ProbeResult(false, latency, emptyList(), "sin respuesta en $LOCAL_DAEMON_BASE")
        }
        val models = runCatching {
            val req = Request.Builder().url("$LOCAL_DAEMON_BASE/v1/models").get().build()
            localClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyList()
                else parseOpenAiModels(resp.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
        val statusDetail = runCatching {
            val req = Request.Builder().url("$LOCAL_DAEMON_BASE/bansos/status").get().build()
            localClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) ""
                else {
                    val j = JSONObject(resp.body?.string().orEmpty())
                    val uptime = j.optString("uptime", "").ifBlank { "${j.optLong("uptime_s", 0)}s" }
                    "uptime=$uptime"
                }
            }
        }.getOrDefault("")
        val detail = buildString {
            append("activo (${latency}ms)")
            if (statusDetail.isNotBlank()) append(" · $statusDetail")
            append(" · ${models.size} modelos")
        }
        return ProbeResult(true, latency, models, detail)
    }

    private fun probeOpenCodeZen(): ProbeResult {
        val t0 = System.currentTimeMillis()
        return runCatching {
            val req = Request.Builder()
                .url(OPENCODE_ZEN_MODELS_URL)
                .header("User-Agent", "PiTerminal-Bansos/1.0")
                .get()
                .build()
            remoteClient.newCall(req).execute().use { resp ->
                val ms = System.currentTimeMillis() - t0
                if (!resp.isSuccessful) {
                    ProbeResult(false, ms, emptyList(), "HTTP ${resp.code}")
                } else {
                    val models = parseOpenAiModels(resp.body?.string().orEmpty())
                    ProbeResult(true, ms, models, "${models.size} modelos (${ms}ms)")
                }
            }
        }.getOrElse { e ->
            ProbeResult(false, System.currentTimeMillis() - t0, emptyList(), e.message ?: "error de red")
        }
    }

    private fun probeKiloCodeFree(): ProbeResult {
        val t0 = System.currentTimeMillis()
        return runCatching {
            val req = Request.Builder()
                .url(KILOCODE_MODELS_URL)
                .header("User-Agent", "PiTerminal-Bansos/1.0")
                .get()
                .build()
            remoteClient.newCall(req).execute().use { resp ->
                val ms = System.currentTimeMillis() - t0
                if (!resp.isSuccessful) {
                    ProbeResult(false, ms, emptyList(), "HTTP ${resp.code}")
                } else {
                    val root = JSONObject(resp.body?.string().orEmpty())
                    val arr = root.optJSONArray("data") ?: JSONArray()
                    val freeIds = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val m = arr.optJSONObject(i) ?: continue
                        val id = m.optString("id").trim()
                        val pricing = m.optJSONObject("pricing")
                        val promptPrice = pricing?.optString("prompt")?.toDoubleOrNull()
                        val isFree = id.endsWith(":free") || (promptPrice != null && promptPrice == 0.0)
                        if (id.isNotEmpty() && isFree) freeIds += id
                    }
                    ProbeResult(true, ms, freeIds, "${freeIds.size} gratis (${ms}ms)")
                }
            }
        }.getOrElse { e ->
            ProbeResult(false, System.currentTimeMillis() - t0, emptyList(), e.message ?: "error de red")
        }
    }

    private fun parseOpenAiModels(raw: String): List<String> {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val arr = obj.optJSONArray("data") ?: return emptyList()
        return (0 until arr.length())
            .mapNotNull { i -> arr.optJSONObject(i)?.optString("id")?.trim()?.takeIf { it.isNotEmpty() } }
            .distinct()
    }

    private fun buildStatusResponse(unknownSub: String? = null): JSONObject {
        val local = probeLocalDaemon()
        val zen = probeOpenCodeZen()
        val accent = if (local.alive) "green" else if (zen.alive) "cyan" else "amber"
        val badge = if (local.alive) "daemon ON" else if (zen.alive) "zen online" else "offline"
        val rows = listOf(
            PiExtWidgetRow("bansosd (:17070)", if (local.alive) "✔ ${local.detail}" else "○ inactivo (usa /bansos start)", if (local.alive) "green" else "amber"),
            PiExtWidgetRow("opencode zen", if (zen.alive) "✔ ${zen.detail}" else "✖ ${zen.detail}", if (zen.alive) "green" else "red"),
            PiExtWidgetRow("endpoint local", "$LOCAL_DAEMON_BASE/v1/chat/completions", "pri")
        )
        val note = if (unknownSub != null) "Subcomando desconocido '$unknownSub'. " else ""
        val body = "${note}Comandos: /bansos status · models · ping · use · start · refresh · doctor"
        return buildUiResult(
            text = "pi-bansos · $badge | daemon=${local.detail} | zen=${zen.detail}",
            pillLabel = if (local.alive) "bansos:ON" else "bansos",
            pillAccent = accent,
            widget = buildMainWidget(badge, accent, rows),
            card = ExtUiCardSpec(
                title = "Estado de pi-bansos",
                subtitle = "Router de modelos gratuitos sin API key",
                badge = badge,
                accent = accent,
                body = body,
                rows = rows,
                actions = listOf(
                    PiExtWidgetAction("ver modelos", "/bansos models", "pri"),
                    PiExtWidgetAction("activar proveedor", "/bansos use", "green"),
                    PiExtWidgetAction("iniciar daemon", "/bansos start", "amber")
                )
            )
        )
    }

    private fun buildModelsResponse(withPing: Boolean): JSONObject {
        val local = probeLocalDaemon()

        val rows = mutableListOf<PiExtWidgetRow>()
        val extModels = local.models.distinct()
        if (local.alive) {
            val preview = extModels.take(8).joinToString(", ").ifBlank { "auto" }
            rows += PiExtWidgetRow("bansosd :17070 (${local.latencyMs}ms)", "${extModels.size} · $preview", "green")
        } else {
            rows += PiExtWidgetRow("bansosd :17070", "inactivo (ejecuta /bansos start)", "amber")
        }

        val body = when {
            !local.alive -> "El daemon local bansos-router (:17070) no está activo. Inicia el daemon con /bansos start para cargar y usar únicamente los modelos que ofrece la extensión."
            extModels.isEmpty() -> "Daemon bansos-router activo, pero no devolvió modelos en /v1/models todavía. Prueba /bansos refresh."
            else -> extModels.take(24).joinToString("\n") { "• $it" } +
                if (extModels.size > 24) "\n… y ${extModels.size - 24} más" else ""
        }
        val firstModel = extModels.firstOrNull() ?: "auto"
        val title = if (withPing) "Ping de daemon pi-bansos" else "Modelos de la extensión pi-bansos"
        val badge = if (local.alive) "${extModels.size} modelos" else "daemon off"
        val accent = if (local.alive && extModels.isNotEmpty()) "green" else "amber"
        val actions = if (local.alive) {
            listOf(
                PiExtWidgetAction("usar $firstModel", "/bansos use $firstModel", "green"),
                PiExtWidgetAction("refrescar", "/bansos refresh", "cyan")
            )
        } else {
            listOf(
                PiExtWidgetAction("iniciar daemon", "/bansos start", "green"),
                PiExtWidgetAction("doctor", "/bansos doctor", "violet")
            )
        }
        return buildUiResult(
            text = "$title ($badge)\n$body",
            pillLabel = if (local.alive) "bansos:${extModels.size}" else "bansos:off",
            pillAccent = accent,
            widget = buildMainWidget(badge, accent, rows),
            card = ExtUiCardSpec(
                title = title,
                subtitle = if (withPing) "Latencia medida contra bansosd (:17070)" else "Solo modelos ofrecidos por el daemon pi-bansos",
                badge = badge,
                accent = accent,
                body = body,
                rows = rows,
                actions = actions
            )
        )
    }

    private fun buildRefreshResponse(): JSONObject {
        val t0 = System.currentTimeMillis()
        val refreshedLocal = runCatching {
            val req = Request.Builder()
                .url("$LOCAL_DAEMON_BASE/bansos/refresh")
                .post("{}".toRequestBody())
                .build()
            localClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        val ms = System.currentTimeMillis() - t0
        val res = buildModelsResponse(withPing = true)
        val ui = res.optJSONObject("ui")
        if (ui != null) {
            ui.put(
                "notify",
                JSONObject()
                    .put("message", if (refreshedLocal) "bansosd refrescado (${ms}ms)" else "catálogos remotos refrescados (${ms}ms)")
                    .put("icon", "↻")
            )
        }
        return res
    }

    private fun buildUseResponse(arg: String): JSONObject {
        val local = probeLocalDaemon()
        val requested = arg.trim().split(Regex("\\s+")).firstOrNull { it.isNotBlank() && !it.equals("local", ignoreCase = true) }

        if (!local.alive) {
            val rows = listOf(
                PiExtWidgetRow("bansosd (:17070)", "○ inactivo", "amber"),
                PiExtWidgetRow("acción requerida", "ejecuta /bansos start para iniciar la extensión", "pri")
            )
            return buildUiResult(
                text = "Daemon bansos-router (:17070) no activo. Inicia el daemon con /bansos start antes de activar los modelos de la extensión.",
                pillLabel = "bansos:off",
                pillAccent = "amber",
                widget = buildMainWidget("daemon off", "amber", rows),
                card = ExtUiCardSpec(
                    title = "Daemon pi-bansos no iniciado",
                    subtitle = LOCAL_DAEMON_BASE,
                    badge = "⚠ inactivo",
                    accent = "amber",
                    body = "Para evitar errores HTTP 401 con credenciales inválidas, no se cambia el proveedor hasta que el daemon local bansos-router (:17070) esté activo.",
                    rows = rows,
                    actions = listOf(
                        PiExtWidgetAction("iniciar daemon", "/bansos start", "green"),
                        PiExtWidgetAction("doctor", "/bansos doctor", "violet")
                    )
                ),
                notify = ExtUiNotify("Inicia bansosd primero (/bansos start)", "⚠", isWarning = true)
            )
        }

        val offeredModels = local.models.distinct().ifEmpty { listOf("auto") }
        val pickedModel = when {
            requested != null && offeredModels.contains(requested) -> requested
            requested != null && local.models.isEmpty() -> requested
            else -> offeredModels.first()
        }
        val endpoint = "$LOCAL_DAEMON_BASE/v1/chat/completions"

        val rows = listOf(
            PiExtWidgetRow("vía", "extensión pi-bansos (custom)", "green"),
            PiExtWidgetRow("endpoint", endpoint, "pri"),
            PiExtWidgetRow("modelo", pickedModel, "cyan"),
            PiExtWidgetRow("modelos disp.", "${offeredModels.size}", "dim"),
            PiExtWidgetRow("coste", "$0.00 (local keyless)", "green")
        )
        val note = if (requested != null && !offeredModels.contains(requested) && local.models.isNotEmpty()) {
            "El modelo «$requested» no está en la lista del daemon; se activó «$pickedModel»."
        } else {
            "Conectado al daemon local bansos-router (:17070). Solo se muestran los modelos ofrecidos por la extensión."
        }
        return buildUiResult(
            text = "Extensión pi-bansos activada ($pickedModel) → $endpoint",
            pillLabel = "bansos:$pickedModel".take(20),
            pillAccent = "green",
            widget = buildMainWidget("activo", "green", rows.take(3)),
            card = ExtUiCardSpec(
                title = "pi-bansos activado",
                subtitle = pickedModel,
                badge = "✔ activo",
                accent = "green",
                body = note,
                rows = rows,
                actions = listOf(
                    PiExtWidgetAction("ver modelos", "/bansos models", "pri"),
                    PiExtWidgetAction("estado", "/bansos status", "cyan")
                )
            ),
            providerOverride = ExtUiProviderOverride(
                providerKey = PiProvider.CUSTOM.key,
                model = pickedModel,
                baseUrl = endpoint,
                models = offeredModels
            ),
            notify = ExtUiNotify("pi-bansos activado ($pickedModel)", "⚡")
        )
    }

    private suspend fun buildStartResponse(diag: LinuxEnvDiagnostics, launchPlan: LaunchPlan?): JSONObject {
        val already = probeLocalDaemon()
        if (already.alive) {
            return buildStatusResponse()
        }
        if (!diag.rootfsInstalled || launchPlan == null) {
            val rows = listOf(
                PiExtWidgetRow("rootfs Linux", "no instalado", "amber"),
                PiExtWidgetRow("requisito", "instala una distro Linux en «entorno» y reinstala pi-bansos", "pri")
            )
            return buildUiResult(
                text = "bansos-router necesita rootfs Linux (Node >= 22) para iniciar el daemon local :17070.",
                pillLabel = "bansos:off",
                pillAccent = "amber",
                widget = buildMainWidget("sin rootfs", "amber", rows.take(2)),
                card = ExtUiCardSpec(
                    title = "Iniciar daemon bansos-router",
                    subtitle = "127.0.0.1:17070",
                    badge = "requiere Linux",
                    accent = "amber",
                    body = "Para usar los modelos de la extensión pi-bansos necesitas instalar una distribución Linux en «entorno» para ejecutar el daemon local bansos-router.",
                    rows = rows,
                    actions = listOf(
                        PiExtWidgetAction("doctor", "/bansos doctor", "violet")
                    )
                )
            )
        }

        val checkCmd = "if command -v bansos >/dev/null 2>&1; then echo BANSOS_CLI_OK; " +
            "elif command -v npm >/dev/null 2>&1; then echo NPM_READY; else echo NO_NODE; fi"
        val res = AndroidLinuxEnv.executeInRootfs(launchPlan, checkCmd, timeoutSeconds = 20L)
        val out = res.output.trim()
        return when {
            out.contains("BANSOS_CLI_OK") -> {
                val started = startManagedDaemon(launchPlan)
                val postProbe = probeLocalDaemon()
                if (started || postProbe.alive) {
                    buildStatusResponse()
                } else {
                    val rows = listOf(
                        PiExtWidgetRow("bansos CLI", "✔ instalado en rootfs", "green"),
                        PiExtWidgetRow("daemon :17070", "no respondió tras arranque", "amber"),
                        PiExtWidgetRow("logs", recentDaemonLogs().lines().lastOrNull().orEmpty().take(120), "dim")
                    )
                    buildUiResult(
                        text = "bansos está instalado pero el daemon no respondió en :17070.\n${recentDaemonLogs()}",
                        pillLabel = "bansos:err",
                        pillAccent = "amber",
                        widget = buildMainWidget("daemon err", "amber", rows.take(2)),
                        card = ExtUiCardSpec(
                            title = "Daemon bansosd no respondió",
                            subtitle = "127.0.0.1:17070",
                            badge = "revisar logs",
                            accent = "amber",
                            body = recentDaemonLogs(),
                            rows = rows,
                            actions = listOf(
                                PiExtWidgetAction("ver logs", "/bansos logs", "pri"),
                                PiExtWidgetAction("reintentar", "/bansos start", "green")
                            )
                        )
                    )
                }
            }
            out.contains("NPM_READY") -> {
                val rows = listOf(
                    PiExtWidgetRow("Node/npm en PRoot", "✔ detectado", "green"),
                    PiExtWidgetRow("paquete", "bansos-router (npm) no instalado aún", "amber"),
                    PiExtWidgetRow("comando", "/linux npm i -g bansos-router", "pri")
                )
                buildUiResult(
                    text = "npm está listo en PRoot. Instala bansos-router o reinstala pi-bansos desde /extensions.",
                    pillLabel = "bansos:setup",
                    pillAccent = "amber",
                    widget = buildMainWidget("setup npm", "amber", rows.take(2)),
                    card = ExtUiCardSpec(
                        title = "Instalar bansos-router en PRoot",
                        subtitle = "Node/npm detectado en rootfs",
                        badge = "dependencia",
                        accent = "amber",
                        body = "Ejecuta el instalador en /extensions o el comando en PRoot para instalar bansos-router.",
                        rows = rows,
                        actions = listOf(
                            PiExtWidgetAction("instalar en Linux", "/linux npm i -g --no-audit --no-fund bansos-router", "green"),
                            PiExtWidgetAction("doctor", "/bansos doctor", "violet")
                        )
                    )
                )
            }
            else -> {
                val rows = listOf(
                    PiExtWidgetRow("rootfs", if (diag.rootfsInstalled) "✔ instalado" else "✖ pendiente", "pri"),
                    PiExtWidgetRow("Node.js", "no encontrado (>= 22 requerido)", "amber"),
                    PiExtWidgetRow("salida", out.take(180).ifBlank { "(sin salida)" }, "dim")
                )
                buildUiResult(
                    text = "Node.js >= 22 no encontrado en PRoot. Reinstala pi-bansos desde /extensions para instalar dependencias.",
                    pillLabel = "bansos:zen",
                    pillAccent = "amber",
                    widget = buildMainWidget("falta node", "amber", rows.take(2)),
                    card = ExtUiCardSpec(
                        title = "Node.js >= 22 requerido para bansosd",
                        subtitle = "Linux PRoot",
                        badge = "setup",
                        accent = "amber",
                        body = "Reinstala pi-bansos desde /extensions para instalar Node.js >= 22, npm y bansos-router automáticamente.",
                        rows = rows,
                        actions = listOf(
                            PiExtWidgetAction("abrir /extensions", "/extensions", "pri"),
                            PiExtWidgetAction("doctor", "/bansos doctor", "violet")
                        )
                    )
                )
            }
        }
    }

    private suspend fun buildStopResponse(diag: LinuxEnvDiagnostics, launchPlan: LaunchPlan?): JSONObject {
        val stoppedManaged = stopManagedDaemon()
        if (diag.rootfsInstalled && launchPlan != null) {
            AndroidLinuxEnv.executeInRootfs(
                launchPlan,
                "bansos stop 2>/dev/null || pkill -f bansos-router 2>/dev/null || true",
                timeoutSeconds = 10L
            )
        }
        val alive = probeLocalDaemon().alive
        val rows = listOf(
            PiExtWidgetRow("daemon :17070", if (alive) "aún activo externamente" else "✔ detenido", if (alive) "amber" else "green"),
            PiExtWidgetRow("proceso gestionado", if (stoppedManaged) "cerrado" else "no estaba gestionado", "dim")
        )
        return buildUiResult(
            text = if (alive) "bansosd sigue respondiendo externamente en :17070" else "Daemon bansos-router detenido.",
            pillLabel = if (alive) "bansos:ON" else "bansos",
            pillAccent = if (alive) "amber" else "cyan",
            widget = buildMainWidget(if (alive) "activo" else "detenido", if (alive) "amber" else "cyan", rows),
            card = ExtUiCardSpec(
                title = "Control de daemon pi-bansos",
                subtitle = LOCAL_DAEMON_BASE,
                badge = if (alive) "activo" else "detenido",
                accent = if (alive) "amber" else "cyan",
                rows = rows,
                actions = listOf(
                    PiExtWidgetAction("iniciar", "/bansos start", "green"),
                    PiExtWidgetAction("estado", "/bansos status", "cyan")
                )
            )
        )
    }

    private fun buildLogsResponse(): JSONObject {
        val logs = recentDaemonLogs()
        val rows = listOf(
            PiExtWidgetRow("fuente", "bansosd (:17070)", "pri"),
            PiExtWidgetRow("líneas", "${logs.lines().size}", "dim")
        )
        return buildUiResult(
            text = logs,
            pillLabel = "bansos",
            pillAccent = "cyan",
            widget = buildMainWidget("logs", "cyan", rows),
            card = ExtUiCardSpec(
                title = "Registros de bansosd",
                subtitle = LOCAL_DAEMON_BASE,
                badge = "logs",
                accent = "cyan",
                body = logs.takeLast(1800),
                rows = rows,
                actions = listOf(
                    PiExtWidgetAction("estado", "/bansos status", "cyan"),
                    PiExtWidgetAction("detener", "/bansos stop", "amber")
                )
            )
        )
    }

    private suspend fun buildSetupResponse(diag: LinuxEnvDiagnostics, launchPlan: LaunchPlan?): JSONObject =
        buildDoctorResponse(diag, launchPlan)

    private suspend fun buildDoctorResponse(diag: LinuxEnvDiagnostics, launchPlan: LaunchPlan?): JSONObject {
        val local = probeLocalDaemon()
        val zen = probeOpenCodeZen()
        val kilo = probeKiloCodeFree()
        val nodeInfo = if (diag.rootfsInstalled && launchPlan != null) {
            val r = AndroidLinuxEnv.executeInRootfs(launchPlan, "node -v 2>/dev/null || echo no-node; command -v bansos 2>/dev/null || echo no-bansos")
            r.output.lines().joinToString(" · ").take(80)
        } else "rootfs no instalado"

        val rows = listOf(
            PiExtWidgetRow("daemon :17070", if (local.alive) "✔ ${local.detail}" else "✖ no activo", if (local.alive) "green" else "amber"),
            PiExtWidgetRow("opencode zen", if (zen.alive) "✔ ${zen.detail}" else "✖ ${zen.detail}", if (zen.alive) "green" else "red"),
            PiExtWidgetRow("kilocode free", if (kilo.alive) "✔ ${kilo.detail}" else "✖ ${kilo.detail}", if (kilo.alive) "green" else "red"),
            PiExtWidgetRow("entorno Linux", nodeInfo, "pri"),
            PiExtWidgetRow("ABI / página", "${diag.primaryAbi} · ${diag.pageSizeBytes}B", "dim")
        )
        val okCount = listOf(local.alive, zen.alive, kilo.alive).count { it }
        val accent = if (okCount >= 2) "green" else if (okCount == 1) "cyan" else "red"
        return buildUiResult(
            text = "pi-bansos doctor: daemon=${local.alive}, zen=${zen.alive}, kilo=${kilo.alive}, linux=$nodeInfo",
            pillLabel = if (local.alive) "bansos:ON" else "bansos:$okCount/3",
            pillAccent = accent,
            widget = buildMainWidget("doctor $okCount/3", accent, rows.take(3)),
            card = ExtUiCardSpec(
                title = "Diagnóstico pi-bansos",
                subtitle = "Comprobación completa de daemon, red y rootfs",
                badge = "$okCount/3 OK",
                accent = accent,
                rows = rows,
                actions = listOf(
                    PiExtWidgetAction("activar bansos", "/bansos use", "green"),
                    PiExtWidgetAction("ver modelos", "/bansos models", "pri"),
                    PiExtWidgetAction("iniciar daemon", "/bansos start", "amber")
                )
            )
        )
    }

    private fun buildHelpResponse(): JSONObject {
        val rows = listOf(
            PiExtWidgetRow("/bansos status", "Estado del daemon :17070 y OpenCode Zen", "cyan"),
            PiExtWidgetRow("/bansos models", "Lista modelos gratuitos disponibles", "pri"),
            PiExtWidgetRow("/bansos ping", "Mide latencia real hacia cada fuente", "amber"),
            PiExtWidgetRow("/bansos use [mod]", "Activa Bansos Router o Zen como proveedor", "green"),
            PiExtWidgetRow("/bansos start", "Arranca el daemon bansosd en PRoot Linux", "violet"),
            PiExtWidgetRow("/bansos stop", "Detiene el daemon bansosd gestionado", "amber"),
            PiExtWidgetRow("/bansos logs", "Muestra los logs recientes de bansosd", "dim"),
            PiExtWidgetRow("/bansos refresh", "Refresca catálogo de modelos", "cyan"),
            PiExtWidgetRow("/bansos doctor", "Diagnóstico completo de entorno y red", "pri")
        )
        return buildUiResult(
            text = "Comandos pi-bansos: status, models, ping, use [modelo], start, stop, logs, refresh, doctor",
            pillLabel = "bansos",
            pillAccent = "cyan",
            widget = buildMainWidget("ayuda", "cyan", rows.take(3)),
            card = ExtUiCardSpec(
                title = "Ayuda de pi-bansos",
                subtitle = "Extensión de modelos gratuitos sin API key",
                badge = "comandos",
                accent = "cyan",
                rows = rows,
                actions = listOf(
                    PiExtWidgetAction("estado", "/bansos status", "cyan"),
                    PiExtWidgetAction("modelos", "/bansos models", "pri"),
                    PiExtWidgetAction("activar", "/bansos use", "green")
                )
            )
        )
    }

    private fun buildMainWidget(badge: String, accent: String, rows: List<PiExtWidgetRow>): PiExtWidget =
        PiExtWidget(
            extensionId = EXTENSION_ID,
            id = "bansos_panel",
            title = "pi-bansos router",
            subtitle = "127.0.0.1:17070 · OpenCode Zen & KiloCode",
            badge = badge,
            accent = accent,
            rows = rows,
            actions = listOf(
                PiExtWidgetAction("estado", "/bansos status", "cyan"),
                PiExtWidgetAction("modelos", "/bansos models", "pri"),
                PiExtWidgetAction("ping", "/bansos ping", "amber"),
                PiExtWidgetAction("activar", "/bansos use", "green"),
                PiExtWidgetAction("doctor", "/bansos doctor", "violet")
            )
        )

    private fun buildUiResult(
        text: String,
        pillLabel: String,
        pillAccent: String,
        widget: PiExtWidget,
        card: ExtUiCardSpec,
        providerOverride: ExtUiProviderOverride? = null,
        notify: ExtUiNotify? = null
    ): JSONObject {
        val ui = JSONObject()
            .put(
                "status_pills",
                JSONArray().put(
                    JSONObject()
                        .put("id", "bansos_pill")
                        .put("icon", "⚡")
                        .put("label", pillLabel)
                        .put("accent", pillAccent)
                        .put("cmd", "/bansos status")
                )
            )
            .put("widgets", JSONArray().put(widgetToJson(widget)))
            .put("card", cardToJson(card))

        if (providerOverride != null) {
            ui.put(
                "set_provider",
                JSONObject()
                    .put("provider", providerOverride.providerKey)
                    .put("model", providerOverride.model)
                    .put("base_url", providerOverride.baseUrl)
                    .put("models", JSONArray(providerOverride.models))
            )
        }
        if (notify != null) {
            ui.put(
                "notify",
                JSONObject()
                    .put("message", notify.message)
                    .put("icon", notify.icon)
                    .put("warning", notify.isWarning)
                    .put("error", notify.isError)
            )
        }
        return JSONObject()
            .put("text", text)
            .put("ui", ui)
    }

    private fun widgetToJson(w: PiExtWidget): JSONObject = JSONObject()
        .put("id", w.id)
        .put("title", w.title)
        .put("subtitle", w.subtitle)
        .put("badge", w.badge)
        .put("accent", w.accent)
        .put("body", w.body)
        .put("rows", JSONArray().apply { w.rows.forEach { put(JSONObject().put("label", it.label).put("value", it.value).put("accent", it.accent)) } })
        .put("actions", JSONArray().apply { w.actions.forEach { put(JSONObject().put("label", it.label).put("cmd", it.cmd).put("accent", it.accent)) } })

    private fun cardToJson(c: ExtUiCardSpec): JSONObject = JSONObject()
        .put("title", c.title)
        .put("subtitle", c.subtitle)
        .put("badge", c.badge)
        .put("accent", c.accent)
        .put("body", c.body)
        .put("rows", JSONArray().apply { c.rows.forEach { put(JSONObject().put("label", it.label).put("value", it.value).put("accent", it.accent)) } })
        .put("actions", JSONArray().apply { c.actions.forEach { put(JSONObject().put("label", it.label).put("cmd", it.cmd).put("accent", it.accent)) } })
}
