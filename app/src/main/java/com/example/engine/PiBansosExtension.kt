package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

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
                description = "[pi-bansos] router gratuito (status | models | ping | use | start | refresh | doctor)",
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
            "setup" -> buildSetupResponse(diag)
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
        val zen = probeOpenCodeZen()
        val kilo = probeKiloCodeFree()

        val rows = mutableListOf<PiExtWidgetRow>()
        if (local.alive) {
            val preview = local.models.take(8).joinToString(", ").ifBlank { "auto" }
            rows += PiExtWidgetRow("daemon :17070 (${local.latencyMs}ms)", "${local.models.size} · $preview", "green")
        } else {
            rows += PiExtWidgetRow("daemon :17070", "inactivo (usa /bansos start en PRoot)", "amber")
        }
        if (zen.alive) {
            val preview = zen.models.take(8).joinToString(", ").ifBlank { "(vacío)" }
            rows += PiExtWidgetRow("opencode zen (${zen.latencyMs}ms)", "${zen.models.size} · $preview", "cyan")
        } else {
            rows += PiExtWidgetRow("opencode zen", zen.detail, "red")
        }
        if (kilo.alive) {
            val preview = kilo.models.take(6).joinToString(", ").ifBlank { "(ninguno gratis)" }
            rows += PiExtWidgetRow("kilocode free (${kilo.latencyMs}ms)", "${kilo.models.size} · $preview", "violet")
        } else {
            rows += PiExtWidgetRow("kilocode free", kilo.detail, "red")
        }

        val allModels = (local.models + zen.models + kilo.models).distinct()
        val firstModel = local.models.firstOrNull() ?: zen.models.firstOrNull() ?: "auto"
        val body = if (allModels.isEmpty()) {
            "No se obtuvieron modelos ahora mismo. Revisa conexión o inicia bansosd en Linux."
        } else {
            allModels.take(24).joinToString("\n") { "• $it" } +
                if (allModels.size > 24) "\n… y ${allModels.size - 24} más" else ""
        }
        val title = if (withPing) "Ping de upstreams pi-bansos" else "Catálogo gratuito pi-bansos"
        val badge = "${allModels.size} modelos"
        val accent = if (allModels.isNotEmpty()) "green" else "amber"
        return buildUiResult(
            text = "$title ($badge)\n$body",
            pillLabel = if (local.alive) "bansos:${local.models.size}" else "zen:${zen.models.size}",
            pillAccent = accent,
            widget = buildMainWidget(badge, accent, rows.take(2)),
            card = ExtUiCardSpec(
                title = title,
                subtitle = if (withPing) "Latencias medidas en tiempo real" else "Modelos live en local + OpenCode Zen + KiloCode",
                badge = badge,
                accent = accent,
                body = body,
                rows = rows,
                actions = listOf(
                    PiExtWidgetAction("usar $firstModel", "/bansos use $firstModel", "green"),
                    PiExtWidgetAction("refrescar", "/bansos refresh", "cyan")
                )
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
        val zen = if (local.alive) ProbeResult(false, 0, emptyList(), "") else probeOpenCodeZen()
        val tokens = arg.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val forceZen = tokens.any { it.equals("zen", ignoreCase = true) }
        val explicitModel = tokens.firstOrNull { !it.equals("zen", ignoreCase = true) && !it.equals("local", ignoreCase = true) }

        val useLocal = !forceZen && local.alive
        val endpoint = if (useLocal) "$LOCAL_DAEMON_BASE/v1/chat/completions" else OPENCODE_ZEN_CHAT_URL
        val pickedModel = explicitModel
            ?: (if (useLocal) local.models.firstOrNull() else zen.models.firstOrNull())
            ?: "auto"

        val rows = listOf(
            PiExtWidgetRow("proveedor", PiProvider.BANSOS.label, "green"),
            PiExtWidgetRow("endpoint", endpoint, "pri"),
            PiExtWidgetRow("modelo", pickedModel, "cyan"),
            PiExtWidgetRow("coste", "$0.00 (keyless)", "green")
        )
        val note = if (useLocal) {
            "Conectado al daemon local bansos-router (:17070) con rotación y fallback automático."
        } else {
            "Daemon :17070 no activo; configurado contra OpenCode Zen directo. Si quieres rotación completa + KiloCode, ejecuta /bansos start."
        }
        return buildUiResult(
            text = "Proveedor activado: Bansos Router ($pickedModel) → $endpoint",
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
                providerKey = PiProvider.BANSOS.key,
                model = pickedModel,
                baseUrl = endpoint
            ),
            notify = ExtUiNotify("Bansos activado ($pickedModel)", "⚡")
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
                PiExtWidgetRow("opción 1 (sin Linux)", "usa /bansos use zen para modelos Zen directos", "cyan"),
                PiExtWidgetRow("opción 2 (PRoot)", "instala Debian en la pestaña «entorno» y corre: npm i -g bansos-router && bansos start --bg", "pri")
            )
            return buildUiResult(
                text = "bansos-router necesita rootfs Linux (Node >= 22.5) para el daemon local :17070, o usa /bansos use zen.",
                pillLabel = "bansos:zen",
                pillAccent = "amber",
                widget = buildMainWidget("sin rootfs", "amber", rows.take(2)),
                card = ExtUiCardSpec(
                    title = "Iniciar daemon bansos-router",
                    subtitle = "127.0.0.1:17070",
                    badge = "requiere Linux",
                    accent = "amber",
                    body = "Para correr el daemon local en Android necesitas instalar Debian en «entorno» o ejecutar `bansos start --bg` en Termux. También puedes usar OpenCode Zen directo sin daemon.",
                    rows = rows,
                    actions = listOf(
                        PiExtWidgetAction("usar Zen directo", "/bansos use zen", "green"),
                        PiExtWidgetAction("doctor", "/bansos doctor", "violet")
                    )
                )
            )
        }

        val checkCmd = "if command -v bansos >/dev/null 2>&1; then bansos start --bg && sleep 1 && echo BANSOS_STARTED; " +
            "elif command -v npm >/dev/null 2>&1; then echo NPM_READY; else echo NO_NODE; fi"
        val res = AndroidLinuxEnv.executeInRootfs(launchPlan, checkCmd)
        val out = res.output.trim()
        val postProbe = probeLocalDaemon()
        return when {
            postProbe.alive || out.contains("BANSOS_STARTED") -> {
                buildStatusResponse()
            }
            out.contains("NPM_READY") -> {
                val rows = listOf(
                    PiExtWidgetRow("Node/npm en PRoot", "✔ detectado", "green"),
                    PiExtWidgetRow("paquete", "bansos-router (npm) no instalado aún", "amber"),
                    PiExtWidgetRow("comando", "/linux npm i -g bansos-router && bansos start --bg", "pri")
                )
                buildUiResult(
                    text = "npm está listo en PRoot. Instala el daemon con: /linux npm i -g bansos-router && bansos start --bg",
                    pillLabel = "bansos:setup",
                    pillAccent = "amber",
                    widget = buildMainWidget("setup npm", "amber", rows.take(2)),
                    card = ExtUiCardSpec(
                        title = "Instalar bansos-router en PRoot",
                        subtitle = "Node/npm detectado en rootfs",
                        badge = "1 paso",
                        accent = "amber",
                        body = "Ejecuta el comando en PRoot para instalar y arrancar el daemon en segundo plano (127.0.0.1:17070).",
                        rows = rows,
                        actions = listOf(
                            PiExtWidgetAction("instalar en Linux", "/linux npm i -g bansos-router && bansos start --bg", "green"),
                            PiExtWidgetAction("usar Zen mientras", "/bansos use zen", "cyan")
                        )
                    )
                )
            }
            else -> {
                val rows = listOf(
                    PiExtWidgetRow("rootfs", if (diag.rootfsInstalled) "✔ instalado" else "✖ pendiente", "pri"),
                    PiExtWidgetRow("Node.js", "no encontrado en PATH del rootfs", "amber"),
                    PiExtWidgetRow("salida", out.take(180).ifBlank { "(sin salida)" }, "dim")
                )
                buildUiResult(
                    text = "Node.js >= 22 no encontrado en PRoot. Instala nodejs en rootfs o usa /bansos use zen.",
                    pillLabel = "bansos:zen",
                    pillAccent = "amber",
                    widget = buildMainWidget("falta node", "amber", rows.take(2)),
                    card = ExtUiCardSpec(
                        title = "Node.js requerido para bansosd",
                        subtitle = "Debian / PRoot",
                        badge = "setup",
                        accent = "amber",
                        body = "Para ejecutar el proxy local `bansos-router` hace falta Node >= 22.5 en el rootfs Linux. Puedes usar OpenCode Zen directo mientras tanto.",
                        rows = rows,
                        actions = listOf(
                            PiExtWidgetAction("instalar nodejs+bansos", "/linux apt-get update && apt-get install -y nodejs npm && npm i -g bansos-router", "pri"),
                            PiExtWidgetAction("usar Zen directo", "/bansos use zen", "green")
                        )
                    )
                )
            }
        }
    }

    private suspend fun buildSetupResponse(diag: LinuxEnvDiagnostics): JSONObject =
        buildDoctorResponse(diag, null)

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
            PiExtWidgetRow("/bansos start", "Arranca/instala bansosd en PRoot Linux", "violet"),
            PiExtWidgetRow("/bansos refresh", "Refresca catálogo de modelos", "cyan"),
            PiExtWidgetRow("/bansos doctor", "Diagnóstico completo de entorno y red", "pri")
        )
        return buildUiResult(
            text = "Comandos pi-bansos: status, models, ping, use [modelo], start, refresh, doctor",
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
