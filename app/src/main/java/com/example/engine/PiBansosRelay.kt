package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URI

data class BansosRelayState(
    val enabled: Boolean = false,
    val activeUrl: String = "",
    val savedUrls: List<String> = emptyList(),
    val cliAvailable: Boolean = true,
    val rootfsInstalled: Boolean = true,
    val rawStatus: String = "",
    val rawList: String = "",
    val error: String? = null
)

/**
 * Integración con el subcomando `bansos relay <on|off|status|url|use|list|remove>`
 * incluido en el CLI `bansos-router` dentro del rootfs Linux.
 */
object PiBansosRelay {
    private const val BANSOS_PATH_EXPORT =
        "export HOME=/root PATH=\"/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/root/.local/bin:/root/.npm-global/bin:\$PATH\""

    private val urlRegex = Regex("""https?://[^\s"'<>|;&`]+""")
    private val forbiddenShellChars = setOf('\'', '"', '`', '$', ';', '|', '&', '<', '>', '\\', '\n', '\r', '\t')

    fun shellSingleQuote(value: String): String =
        "'" + value.replace("'", "'\"'\"'") + "'"

    fun validateRelayUrl(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Ingresa una URL http:// o https:// para el relay."))
        }
        if (trimmed.any { it.isWhitespace() || it in forbiddenShellChars || it.code < 0x20 }) {
            return Result.failure(IllegalArgumentException("La URL contiene caracteres no permitidos."))
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Formato de URL inválido."))
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") {
            return Result.failure(IllegalArgumentException("El relay debe usar http:// o https://."))
        }
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty()) {
            return Result.failure(IllegalArgumentException("La URL del relay no tiene un host válido."))
        }
        return Result.success(trimmed.trimEnd('/'))
    }

    internal fun buildRelayCommandLine(action: String, url: String? = null): Result<String> {
        val act = action.trim().lowercase()
        val args = when (act) {
            "status", "on", "off", "list" -> act
            "url", "use", "remove" -> {
                val valid = validateRelayUrl(url.orEmpty()).getOrElse { return Result.failure(it) }
                "$act ${shellSingleQuote(valid)}"
            }
            else -> return Result.failure(IllegalArgumentException("Acción de relay no soportada: $act"))
        }
        return Result.success("$BANSOS_PATH_EXPORT; bansos relay $args")
    }

    internal fun parseRelayStatus(raw: String): Pair<Boolean, String> {
        val clean = stripAnsi(raw)
        val lower = clean.lowercase()
        val enabled = when {
            Regex("""\brelay\s*[:=]?\s*(off|disabled|inactive|false|no|direct)\b""").containsMatchIn(lower) -> false
            Regex("""\bstatus\s*[:=]?\s*(off|disabled|inactive)\b""").containsMatchIn(lower) -> false
            Regex("""\b(enabled|disabled)\b""").find(lower)?.groupValues?.get(1) == "disabled" -> false
            Regex("""\brelay\s*[:=]?\s*(on|enabled|active|true)\b""").containsMatchIn(lower) -> true
            Regex("""\bstatus\s*[:=]?\s*(on|enabled|active)\b""").containsMatchIn(lower) -> true
            Regex("""\benabled\b""").containsMatchIn(lower) -> true
            lower.contains("active") && !lower.contains("inactive") -> true
            else -> false
        }
        val url = urlRegex.find(clean)?.value?.trimEnd('.', ',', ';', ')').orEmpty().trimEnd('/')
        return enabled to url
    }

    internal fun parseRelayList(raw: String): Pair<List<String>, String> {
        val clean = stripAnsi(raw)
        val saved = LinkedHashSet<String>()
        var active = ""
        clean.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            val matches = urlRegex.findAll(trimmed)
                .map { it.value.trimEnd('.', ',', ';', ')').trimEnd('/') }
                .filter { it.isNotBlank() }
                .toList()
            if (matches.isEmpty()) return@forEach
            val isActiveLine = trimmed.contains('★') ||
                trimmed.contains('☆') ||
                trimmed.startsWith("* ") ||
                trimmed.contains("(active", ignoreCase = true) ||
                trimmed.contains("[active", ignoreCase = true) ||
                trimmed.contains("active:", ignoreCase = true)
            matches.forEach { u ->
                saved += u
                if (isActiveLine && active.isEmpty()) active = u
            }
        }
        return saved.toList() to active
    }

    private fun stripAnsi(input: String): String =
        input.replace(Regex("""\u001B\[[0-9;]*[A-Za-z]"""), "")

    suspend fun queryState(
        diag: LinuxEnvDiagnostics,
        launchPlan: LaunchPlan?
    ): BansosRelayState = withContext(Dispatchers.IO) {
        if (!diag.rootfsInstalled || launchPlan == null) {
            return@withContext BansosRelayState(
                cliAvailable = false,
                rootfsInstalled = false,
                error = "Instala primero una distribución Linux en «entorno» para usar bansos relay."
            )
        }
        val cliCheck = AndroidLinuxEnv.executeInRootfs(
            launchPlan,
            "$BANSOS_PATH_EXPORT; command -v bansos || true",
            timeoutSeconds = 12L
        ).output.trim()
        if (cliCheck.isBlank() || !cliCheck.lines().any { it.trim().startsWith("/") }) {
            return@withContext BansosRelayState(
                cliAvailable = false,
                rootfsInstalled = true,
                error = "CLI 'bansos' no encontrado en rootfs. Reinstala pi-bansos desde /extensions."
            )
        }

        val statusCmd = buildRelayCommandLine("status").getOrThrow()
        val listCmd = buildRelayCommandLine("list").getOrThrow()
        val statusRes = AndroidLinuxEnv.executeInRootfs(launchPlan, statusCmd, timeoutSeconds = 15L, maxOutputChars = 3000)
        val listRes = AndroidLinuxEnv.executeInRootfs(launchPlan, listCmd, timeoutSeconds = 15L, maxOutputChars = 3000)

        val statusClean = stripAnsi(statusRes.output).trim()
        val listClean = stripAnsi(listRes.output).trim()
        val (enabled, activeFromStatus) = parseRelayStatus(statusClean)
        val (savedFromList, activeFromList) = parseRelayList(listClean)

        val mergedUrls = LinkedHashSet<String>()
        if (activeFromStatus.isNotBlank()) mergedUrls += activeFromStatus
        mergedUrls.addAll(savedFromList)
        val effectiveActive = activeFromStatus.ifBlank { activeFromList }

        val err = when {
            statusRes.exitCode != 0 && listRes.exitCode != 0 ->
                statusClean.ifBlank { "bansos relay devolvió código ${statusRes.exitCode}" }.take(300)
            else -> null
        }

        BansosRelayState(
            enabled = enabled,
            activeUrl = effectiveActive,
            savedUrls = mergedUrls.toList(),
            cliAvailable = true,
            rootfsInstalled = true,
            rawStatus = statusClean,
            rawList = listClean,
            error = err
        )
    }

    suspend fun runAction(
        action: String,
        rawUrl: String?,
        diag: LinuxEnvDiagnostics,
        launchPlan: LaunchPlan?
    ): Result<BansosRelayState> = withContext(Dispatchers.IO) {
        if (!diag.rootfsInstalled || launchPlan == null) {
            return@withContext Result.failure(
                IllegalStateException("Instala primero una distribución Linux en «entorno» para usar bansos relay.")
            )
        }
        val cmdLine = buildRelayCommandLine(action, rawUrl).getOrElse { return@withContext Result.failure(it) }
        val res = AndroidLinuxEnv.executeInRootfs(launchPlan, cmdLine, timeoutSeconds = 20L, maxOutputChars = 3000)
        val out = stripAnsi(res.output).trim()
        if (res.exitCode != 0) {
            return@withContext Result.failure(
                IllegalStateException(out.ifBlank { "Falló 'bansos relay $action' (código ${res.exitCode})" })
            )
        }
        val refreshed = queryState(diag, launchPlan)
        Result.success(refreshed)
    }

    suspend fun executeCommand(
        rawArg: String,
        diag: LinuxEnvDiagnostics,
        launchPlan: LaunchPlan?
    ): JSONObject {
        val tokens = rawArg.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val sub = tokens.firstOrNull()?.lowercase() ?: "status"
        val rest = tokens.drop(1).joinToString(" ").trim()

        return when (sub) {
            "help", "-h", "--help" -> buildHelpCard()
            "status" -> buildStateCard(
                title = "Relay de pi-bansos",
                state = queryState(diag, launchPlan),
                notify = null
            )
            "list" -> buildStateCard(
                title = "Relays guardados (pi-bansos)",
                state = queryState(diag, launchPlan),
                notify = null,
                showListFocus = true
            )
            "on" -> handleMutatingAction("on", null, "Relay activado", diag, launchPlan)
            "off" -> handleMutatingAction("off", null, "Relay desactivado", diag, launchPlan)
            "url", "add" -> {
                if (rest.isBlank()) buildUsageErrorCard("url", "Uso: /bansos relay url https://tu-relay.example.com")
                else handleMutatingAction("url", rest, "Relay guardado", diag, launchPlan)
            }
            "use" -> {
                if (rest.isBlank()) buildUsageErrorCard("use", "Uso: /bansos relay use https://tu-relay.example.com")
                else handleMutatingAction("use", rest, "Relay activado", diag, launchPlan)
            }
            "remove", "rm", "del" -> {
                if (rest.isBlank()) buildUsageErrorCard("remove", "Uso: /bansos relay remove https://tu-relay.example.com")
                else handleMutatingAction("remove", rest, "Relay eliminado", diag, launchPlan)
            }
            else -> buildUsageErrorCard(sub, "Subcomando de relay desconocido '$sub'. Usa: status | on | off | list | url | use | remove | help")
        }
    }

    private suspend fun handleMutatingAction(
        action: String,
        url: String?,
        okLabel: String,
        diag: LinuxEnvDiagnostics,
        launchPlan: LaunchPlan?
    ): JSONObject {
        val result = runAction(action, url, diag, launchPlan)
        return result.fold(
            onSuccess = { state ->
                buildStateCard(
                    title = okLabel,
                    state = state,
                    notify = ExtUiNotify("$okLabel (${if (state.enabled) "ON" else "OFF"})", "⇄")
                )
            },
            onFailure = { err ->
                val state = queryState(diag, launchPlan)
                val rows = listOf(
                    PiExtWidgetRow("acción", "bansos relay $action", "amber"),
                    PiExtWidgetRow("detalle", err.message?.take(180).orEmpty().ifBlank { "error" }, "red")
                )
                PiBansosExtension.buildRelayCardResult(
                    text = "Error en /bansos relay $action: ${err.message}",
                    pillLabel = if (state.enabled) "bansos:RLY" else "bansos",
                    pillAccent = "amber",
                    widgetBadge = "relay err",
                    widgetAccent = "amber",
                    widgetRows = rows,
                    card = ExtUiCardSpec(
                        title = "Error en bansos relay",
                        subtitle = "bansos relay $action",
                        badge = "error",
                        accent = "red",
                        body = err.message ?: "No se pudo ejecutar el comando de relay.",
                        rows = rows,
                        actions = listOf(
                            PiExtWidgetAction("gestionar relay", "/bansos-relay", "cyan"),
                            PiExtWidgetAction("estado relay", "/bansos relay status", "pri")
                        )
                    ),
                    notify = ExtUiNotify("Error en relay", "⚠", isWarning = true)
                )
            }
        )
    }

    private fun buildStateCard(
        title: String,
        state: BansosRelayState,
        notify: ExtUiNotify?,
        showListFocus: Boolean = false
    ): JSONObject {
        val accent = when {
            !state.rootfsInstalled || !state.cliAvailable -> "amber"
            state.enabled -> "green"
            else -> "cyan"
        }
        val badge = when {
            !state.rootfsInstalled -> "sin rootfs"
            !state.cliAvailable -> "sin CLI"
            state.enabled -> "relay ON"
            else -> "relay off"
        }
        val rows = mutableListOf<PiExtWidgetRow>()
        rows += PiExtWidgetRow(
            "estado egress",
            when {
                !state.rootfsInstalled -> "requiere Linux en «entorno»"
                !state.cliAvailable -> "CLI bansos no instalado"
                state.enabled -> "✔ activo (salida por relay)"
                else -> "○ directo (rotación de modelos activa)"
            },
            accent
        )
        rows += PiExtWidgetRow(
            "relay activo",
            state.activeUrl.ifBlank { "(ninguno seleccionado)" },
            if (state.activeUrl.isNotBlank()) "pri" else "dim"
        )
        if (showListFocus || state.savedUrls.isNotEmpty()) {
            rows += PiExtWidgetRow("guardados", "${state.savedUrls.size} relay(s)", "cyan")
        }
        val body = buildString {
            when {
                !state.error.isNullOrBlank() -> append(state.error)
                showListFocus && state.savedUrls.isEmpty() ->
                    append("Aún no tienes relays guardados. Pulsa «gestionar relay» para añadir uno.")
                showListFocus ->
                    state.savedUrls.forEach { u ->
                        val mark = if (u == state.activeUrl) "★ " else "• "
                        appendLine("$mark$u")
                    }
                state.rawStatus.isNotBlank() -> append(state.rawStatus.take(900))
                else -> append("Usa «gestionar relay» para configurar una URL externa opcional o activar/desactivar el relay.")
            }
        }.trim()

        val actions = mutableListOf<PiExtWidgetAction>()
        actions += PiExtWidgetAction("gestionar relay", "/bansos-relay", "pri")
        if (state.cliAvailable && state.rootfsInstalled) {
            if (state.enabled) {
                actions += PiExtWidgetAction("desactivar", "/bansos relay off", "amber")
            } else {
                actions += PiExtWidgetAction("activar", "/bansos relay on", "green")
            }
            actions += PiExtWidgetAction("listar", "/bansos relay list", "cyan")
            state.savedUrls.filter { it != state.activeUrl }.take(2).forEach { u ->
                val host = runCatching { URI(u).host }.getOrNull().orEmpty().ifBlank { u }.take(18)
                actions += PiExtWidgetAction("usar $host", "/bansos relay use $u", "green")
            }
        }
        actions += PiExtWidgetAction("ayuda relay", "/bansos relay help", "violet")

        return PiBansosExtension.buildRelayCardResult(
            text = "$title [$badge] | active=${state.activeUrl.ifBlank { "none" }} | saved=${state.savedUrls.size}",
            pillLabel = if (state.enabled) "bansos:RLY" else "bansos",
            pillAccent = accent,
            widgetBadge = badge,
            widgetAccent = accent,
            widgetRows = rows.take(3),
            card = ExtUiCardSpec(
                title = title,
                subtitle = "Egress relay opcional de bansos-router",
                badge = badge,
                accent = accent,
                body = body,
                rows = rows,
                actions = actions
            ),
            notify = notify
        )
    }

    private fun buildUsageErrorCard(sub: String, message: String): JSONObject {
        val rows = listOf(
            PiExtWidgetRow("comando", "/bansos relay $sub", "amber"),
            PiExtWidgetRow("panel", "/bansos-relay", "cyan")
        )
        return PiBansosExtension.buildRelayCardResult(
            text = message,
            pillLabel = "bansos",
            pillAccent = "amber",
            widgetBadge = "relay",
            widgetAccent = "amber",
            widgetRows = rows,
            card = ExtUiCardSpec(
                title = "Uso de /bansos relay",
                subtitle = "Gestión de relay de salida",
                badge = "uso",
                accent = "amber",
                body = message,
                rows = rows,
                actions = listOf(
                    PiExtWidgetAction("gestionar relay", "/bansos-relay", "pri"),
                    PiExtWidgetAction("estado relay", "/bansos relay status", "cyan"),
                    PiExtWidgetAction("ayuda relay", "/bansos relay help", "violet")
                )
            )
        )
    }

    private fun buildHelpCard(): JSONObject {
        val rows = listOf(
            PiExtWidgetRow("/bansos-relay", "Abre el panel gráfico de relay", "pri"),
            PiExtWidgetRow("/bansos relay status", "Estado actual del relay de salida", "cyan"),
            PiExtWidgetRow("/bansos relay on", "Activa el relay seleccionado", "green"),
            PiExtWidgetRow("/bansos relay off", "Vuelve a salida directa", "amber"),
            PiExtWidgetRow("/bansos relay list", "Lista los relays guardados", "cyan"),
            PiExtWidgetRow("/bansos relay url <URL>", "Guarda una URL sin activarla", "pri"),
            PiExtWidgetRow("/bansos relay use <URL>", "Guarda, selecciona y activa una URL", "green"),
            PiExtWidgetRow("/bansos relay remove <URL>", "Elimina un relay guardado (no activo)", "amber")
        )
        return PiBansosExtension.buildRelayCardResult(
            text = "Comandos /bansos relay: status, on, off, list, url <URL>, use <URL>, remove <URL>",
            pillLabel = "bansos",
            pillAccent = "cyan",
            widgetBadge = "relay",
            widgetAccent = "cyan",
            widgetRows = rows.take(3),
            card = ExtUiCardSpec(
                title = "Ayuda de /bansos relay",
                subtitle = "Rotación de IP opcional con relays externos",
                badge = "relay",
                accent = "cyan",
                body = "bansos-router ya rota modelos automáticamente al alcanzar límites 429. Los relays son endpoints externos opcionales para cambiar la IP de salida.",
                rows = rows,
                actions = listOf(
                    PiExtWidgetAction("gestionar relay", "/bansos-relay", "pri"),
                    PiExtWidgetAction("estado relay", "/bansos relay status", "cyan")
                )
            )
        )
    }
}
