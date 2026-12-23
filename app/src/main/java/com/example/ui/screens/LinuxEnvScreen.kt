package com.example.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.BadgeKind
import com.example.engine.LinuxBackend
import com.example.engine.LinuxDistro
import com.example.engine.PiNativeBridge
import com.example.engine.PiUiState
import com.example.ui.components.PiActionChip
import com.example.ui.components.StatusBadge
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme
import com.example.ui.theme.SpaceGroteskFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LinuxEnvScreen(
    state: PiUiState,
    onSelectBackend: (LinuxBackend) -> Unit,
    onSelectDistro: (LinuxDistro) -> Unit,
    onToggleBind: (String) -> Unit,
    onToggleLink2Symlink: () -> Unit,
    onToggleKillOnExit: () -> Unit,
    onRefresh: () -> Unit,
    onTestInTerminal: () -> Unit,
    onInstallDistro: (LinuxDistro) -> Unit,
    onInstallFromUri: (Uri, String) -> Unit,
    onDeleteRootfs: () -> Unit,
    onBootstrapPackages: () -> Unit,
    onSelfCheckProot: () -> Unit,
    onOpenOllamaManager: () -> Unit = {},
    onInstallOllama: () -> Unit = {},
    onCancelOllamaInstall: () -> Unit = {},
    onInstallLocalCpu: () -> Unit = {},
    onCancelLocalCpuInstall: () -> Unit = {},
    onCopy: (String, String) -> Unit
) {
    val palette = PiTheme.palette
    val diag = state.envDiagnostics
    val plan = state.launchPlan
    val context = LocalContext.current
    val tarballPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                ?: "rootfs.tar.gz"
            onInstallFromUri(uri, name)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Encabezado
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("00", fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = palette.pri)
            Text(
                "Entorno Android 15 · ARM64",
                fontFamily = SpaceGroteskFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 21.sp,
                color = palette.text,
                modifier = Modifier.weight(1f)
            )
            PiActionChip(
                label = "↺ refrescar",
                fg = palette.pri,
                bg = Color.Transparent,
                border = palette.priDim,
                tag = "env_refresh",
                onClick = onRefresh
            )
        }
        Text(
            "Elige entre proot (sin root) o chroot (root detectado) y revisa la compatibilidad real del dispositivo para ejecutar el motor Rust (libpi_engine.so) con alineación de página de 16KB.",
            fontFamily = SpaceGroteskFamily,
            fontSize = 13.5.sp,
            color = palette.dim
        )

        // Diagnóstico real del dispositivo
        EnvCard("▸ diagnóstico real del dispositivo") {
            if (diag != null) {
                DiagRow("Android / SDK", "${diag.androidRelease} (API ${diag.sdkInt})", palette.priBright)
                DiagRow("ABI primaria", "${diag.primaryAbi} · [${diag.supportedAbis.joinToString(", ")}]", palette.accents.cyan)
                DiagRow(
                    "Página ELF/Kernel",
                    "${diag.pageSizeBytes} B · ${if (diag.is16KbReady) "16KB ready" else "4KB legacy"}",
                    if (diag.is16KbReady) palette.accents.green else palette.accents.amber
                )
                DiagRow(
                    "Root",
                    if (diag.hasRoot) "✔ ${diag.rootMethod}" else "✖ no detectado",
                    if (diag.hasRoot) palette.accents.green else palette.accents.amber
                )
                DiagRow(
                    "Motor Rust JNI",
                    PiNativeBridge.engineLabel,
                    if (diag.rustSoLoaded) palette.accents.green else palette.accents.violet
                )
                DiagRow(
                    "libproot.so (talloc estático)",
                    if (diag.prootBinaryPresent) "✔ en nativeLibraryDir" else "pendiente en jniLibs/${diag.primaryAbi}",
                    if (diag.prootBinaryPresent) palette.accents.green else palette.dim
                )
                DiagRow(
                    "libproot_loader.so",
                    if (diag.loaderBinaryPresent) "✔ en nativeLibraryDir" else "pendiente en jniLibs/${diag.primaryAbi}",
                    if (diag.loaderBinaryPresent) palette.accents.green else palette.dim
                )
                DiagRow(
                    "rootfs ${state.distro.key}",
                    if (diag.rootfsInstalled) "✔ instalado (${state.rootfsSizeMb} MB)" else "pendiente de extracción",
                    if (diag.rootfsInstalled) palette.accents.green else palette.dim
                )
                HorizontalDivider(color = palette.border, modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    text = "nativeLibraryDir: ${diag.nativeLibDir}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = palette.faint
                )
            }
        }

        // Selector Backend proot vs chroot
        EnvCard("▸ modo de ejecución (proot / chroot)") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LinuxBackend.entries.forEach { b ->
                    val selected = state.backend == b
                    val locked = b == LinuxBackend.CHROOT && diag?.hasRoot != true
                    val borderColor = when {
                        selected -> palette.pri
                        locked -> palette.accents.amber.copy(alpha = 0.35f)
                        else -> palette.border
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (selected) palette.pri.copy(alpha = 0.12f)
                                else palette.bg1
                            )
                            .border(1.5.dp, borderColor, RoundedCornerShape(12.dp))
                            .clickable { onSelectBackend(b) }
                            .testTag("backend_${b.key}")
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = b.key.uppercase(),
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = if (selected) palette.pri else palette.text
                            )
                            StatusBadge(
                                text = when {
                                    selected -> "activo"
                                    locked -> "root req."
                                    else -> "libre"
                                },
                                kind = when {
                                    selected -> BadgeKind.OK
                                    locked -> BadgeKind.RUN
                                    else -> BadgeKind.INFO
                                }
                            )
                        }
                        Text(
                            text = if (b == LinuxBackend.PROOT) {
                                "Sin root · ptrace + PROOT_NO_SECCOMP en API 35"
                            } else {
                                "Mount real /dev /proc /sys · sin overhead"
                            },
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp,
                            color = palette.dim
                        )
                    }
                }
            }
        }

        // Distribución Linux incluida
        EnvCard("▸ distribución linux arm64") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinuxDistro.entries.forEach { d ->
                    val selected = state.distro == d
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) palette.pri.copy(alpha = 0.10f) else palette.bg1)
                            .border(1.dp, if (selected) palette.pri else palette.border, RoundedCornerShape(10.dp))
                            .clickable { onSelectDistro(d) }
                            .testTag("distro_${d.key}")
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = d.label,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = if (selected) palette.priBright else palette.text
                            )
                            Text(
                                text = "${d.archiveHint} · shell: ${d.shell}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.5.sp,
                                color = palette.dim
                            )
                        }
                        StatusBadge(
                            text = d.sizeEstimate,
                            kind = if (selected) BadgeKind.OK else BadgeKind.INFO
                        )
                    }
                }
                if (state.rootfsBusy || state.rootfsStatus.isNotBlank()) {
                    EnvDownloadProgressBlock(
                        title = "Linux (${state.distro.label})",
                        busy = state.rootfsBusy,
                        percent = state.rootfsPercent,
                        statusText = state.rootfsStatus.ifBlank { "preparando descarga…" }
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PiActionChip(
                        label = if (state.rootfsBusy) "instalando…" else "↓ instalar Alpine 3.21",
                        fg = palette.bg0,
                        bg = palette.pri,
                        border = palette.pri,
                        tag = "env_install_alpine",
                        onClick = { if (!state.rootfsBusy) onInstallDistro(LinuxDistro.ALPINE_321) }
                    )
                    PiActionChip(
                        label = if (state.rootfsBusy) "instalando…" else "↓ Ubuntu 24.04",
                        fg = palette.pri,
                        bg = palette.pri.copy(alpha = 0.12f),
                        border = palette.priDim,
                        tag = "env_install_ubuntu",
                        onClick = { if (!state.rootfsBusy) onInstallDistro(LinuxDistro.DEBIAN_BOOKWORM) }
                    )
                    PiActionChip(
                        label = if (state.rootfsBusy) "instalando…" else "↓ Debian 12",
                        fg = palette.accents.violet,
                        bg = palette.accents.violet.copy(alpha = 0.12f),
                        border = palette.accents.violet.copy(alpha = 0.55f),
                        tag = "env_install_debian",
                        onClick = { if (!state.rootfsBusy) onInstallDistro(LinuxDistro.DEBIAN_12) }
                    )
                    PiActionChip(
                        label = "◫ importar .gz/.zst/.xz",
                        fg = palette.accents.cyan,
                        bg = Color.Transparent,
                        border = palette.accents.cyan.copy(alpha = 0.5f),
                        tag = "env_import_tarball",
                        onClick = {
                            if (!state.rootfsBusy) {
                                tarballPicker.launch(arrayOf("application/gzip", "application/x-gzip", "application/zstd", "application/x-xz", "application/x-tar", "application/octet-stream"))
                            }
                        }
                    )
                    if (diag?.rootfsInstalled == true) {
                        PiActionChip(
                            label = "↓ paquetes dev (git/py/node)",
                            fg = palette.pri,
                            bg = palette.pri.copy(alpha = 0.12f),
                            border = palette.priDim,
                            tag = "env_bootstrap_pkgs",
                            onClick = { if (!state.rootfsBusy) onBootstrapPackages() }
                        )
                        PiActionChip(
                            label = "⌫ borrar rootfs",
                            fg = palette.accents.red,
                            bg = Color.Transparent,
                            border = palette.accents.red.copy(alpha = 0.5f),
                            tag = "env_delete_rootfs",
                            onClick = onDeleteRootfs
                        )
                    }
                    PiActionChip(
                        label = "✔ probar libproot.so",
                        fg = palette.pri,
                        bg = Color.Transparent,
                        border = palette.priDim,
                        tag = "env_selfcheck_proot",
                        onClick = onSelfCheckProot
                    )
                }
                Text(
                    text = "Extractor integrado (.tar.gz, .tar.zst vía libzstd, .tar.xz vía XZ puro y .tar) en segundo plano con ForegroundService: evita fallos de GNU tar/mknod sin root, convierte hardlinks y configura /etc/resolv.conf, /etc/hosts y /tmp.",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    lineHeight = 14.5.sp,
                    color = palette.faint
                )
            }
        }

        // IA local ligera (solo-CPU ~35 MB o Ollama sin CUDA)
        EnvCard("▸ ia local en dispositivo (motor cpu ~35 MB / ollama)") {
            DiagRow(
                "Motor CPU (llama.cpp)",
                when {
                    state.localCpuInstallBusy -> state.localCpuInstallPercent?.let { "⟳ $it%" } ?: "⟳ conectando…"
                    state.localCpuServerAlive -> "● activo :11435 (${state.localCpuGgufModels.size} GGUF)"
                    state.localCpuInstalled -> "✔ listo (${state.localCpuGgufModels.size} GGUF)"
                    else -> "○ sin instalar (~35 MB)"
                },
                when {
                    state.localCpuInstallBusy -> palette.accents.amber
                    state.localCpuServerAlive || state.localCpuInstalled -> palette.accents.green
                    else -> palette.dim
                }
            )
            DiagRow(
                "Ollama (sin CUDA)",
                when {
                    state.ollamaInstallBusy -> state.ollamaInstallPercent?.let { "⟳ $it%" } ?: "⟳ conectando…"
                    state.ollamaServerAlive -> "● activo :11434 (${state.ollamaLocalModels.size} modelos)"
                    state.ollamaInstalled -> "✔ instalado${if (state.ollamaCliVersion.isNotBlank()) " (${state.ollamaCliVersion})" else ""}"
                    else -> "○ opcional (~150 MB en disco)"
                },
                when {
                    state.ollamaInstallBusy -> palette.accents.amber
                    state.ollamaServerAlive || state.ollamaInstalled -> palette.accents.green
                    else -> palette.dim
                }
            )
            if (state.localCpuInstallBusy || state.localCpuStatusText.isNotBlank()) {
                EnvDownloadProgressBlock(
                    title = "Motor CPU (llama.cpp)",
                    busy = state.localCpuInstallBusy,
                    percent = state.localCpuInstallPercent,
                    statusText = state.localCpuStatusText.ifBlank { "consultando binario CPU…" },
                    onCancel = if (state.localCpuInstallBusy) onCancelLocalCpuInstall else null,
                    cancelTag = "env_cancel_cpu_btn"
                )
            }
            if (state.ollamaInstallBusy || state.ollamaStatusText.isNotBlank()) {
                EnvDownloadProgressBlock(
                    title = "Ollama (sin CUDA)",
                    busy = state.ollamaInstallBusy,
                    percent = state.ollamaInstallPercent,
                    statusText = state.ollamaStatusText.ifBlank { "preparando descarga…" },
                    onCancel = if (state.ollamaInstallBusy) onCancelOllamaInstall else null,
                    cancelTag = "env_cancel_ollama_btn"
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PiActionChip(
                    label = when {
                        state.localCpuInstallBusy -> state.localCpuInstallPercent?.let { "motor CPU ($it%)…" } ?: "descargando motor…"
                        state.localCpuInstalled -> "↻ actualizar CPU (~35 MB)"
                        else -> "⚡ motor CPU (~35 MB)"
                    },
                    fg = if (state.localCpuInstalled) palette.pri else palette.bg0,
                    bg = if (state.localCpuInstalled) palette.pri.copy(alpha = 0.12f) else palette.pri,
                    border = palette.pri,
                    tag = "env_install_cpu_lite_btn",
                    onClick = { if (!state.localCpuInstallBusy) onInstallLocalCpu() }
                )
                PiActionChip(
                    label = when {
                        state.ollamaInstallBusy -> state.ollamaInstallPercent?.let { "ollama ($it%)…" } ?: "descargando ollama…"
                        state.ollamaInstalled -> "↻ actualizar ollama"
                        else -> "🦙 ollama (sin CUDA)"
                    },
                    fg = palette.dim,
                    bg = palette.bg1,
                    border = palette.border,
                    tag = "env_download_ollama_btn",
                    onClick = { if (!state.ollamaInstallBusy) onInstallOllama() }
                )
                PiActionChip(
                    label = "⌕ buscar / gestionar modelos (${state.localCpuGgufModels.size + state.ollamaLocalModels.size})",
                    fg = palette.accents.cyan,
                    bg = palette.accents.cyan.copy(alpha = 0.12f),
                    border = palette.accents.cyan.copy(alpha = 0.5f),
                    tag = "env_ollama_manager_btn",
                    onClick = onOpenOllamaManager
                )
            }
            Text(
                text = "Recomendado: «motor CPU (~35 MB)» instala llama-server (${diag?.primaryAbi ?: "arm64"}) evitando 1.7 GB de librerías GPU/CUDA; Ollama también omite archivos CUDA al extraerse en streaming.",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                lineHeight = 14.5.sp,
                color = palette.faint
            )
        }

        // Binds y optimizaciones Android 15
        EnvCard("▸ binds y flags android 15 (w^x / selinux)") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("/sdcard", "/dev", "/proc", "/sys", "/tmp").forEach { path ->
                    val active = path in state.binds
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(99.dp))
                            .background(if (active) palette.pri.copy(alpha = 0.14f) else palette.bg1)
                            .border(1.dp, if (active) palette.pri else palette.border, RoundedCornerShape(99.dp))
                            .clickable { onToggleBind(path) }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = if (active) "✔ $path" else path,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.5.sp,
                            color = if (active) palette.pri else palette.dim
                        )
                    }
                }
            }
            Text(
                text = "En SDK ≥ 34 (Android 14/15), /sdcard se resuelve automáticamente a /storage/self/primary=/sdcard para evitar rechazos de SELinux.",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                color = palette.faint
            )
            EnvToggleRow("flag --link2symlink (evita fallos de hardlinks)", state.link2Symlink, onToggleLink2Symlink)
            EnvToggleRow("flag --kill-on-exit (limpia subprocesos)", state.killOnExit, onToggleKillOnExit)
        }

        // Plan de lanzamiento generado
        if (plan != null) {
            val rendered = plan.renderShellLine()
            EnvCard("▸ comando de arranque generado") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.bg0)
                        .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = rendered,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = palette.priBright
                    )
                }
                plan.warnings.forEach { w ->
                    Text(
                        text = "⚠ $w",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.accents.amber
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PiActionChip(
                        label = "▶ probar en terminal",
                        fg = palette.bg0,
                        bg = palette.pri,
                        border = palette.pri,
                        tag = "env_test_in_terminal",
                        onClick = onTestInTerminal
                    )
                    PiActionChip(
                        label = "⧉ copiar comando",
                        fg = palette.pri,
                        bg = Color.Transparent,
                        border = palette.priDim,
                        tag = "env_copy_cmd",
                        onClick = { onCopy("comando ${state.backend.key}", rendered) }
                    )
                }
            }
        }

        // Pipeline nativo (16KB ARM64 + x86_64)
        EnvCard("▸ librerías nativas precompiladas (16kb / w^x)") {
            val cmd = "./rust/pi_engine/build_arm64.sh\npython3 rust/proot_build/build_proot.py"
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.bg0)
                    .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            ) {
                Text(
                    text = cmd,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = palette.accents.cyan
                )
            }
            Text(
                text = "Empaquetadas en app/src/main/jniLibs/{arm64-v8a,x86_64}/: libpi_engine.so (Rust JNI), libproot.so (termux/proot con libtalloc estático) y libproot_loader.so. Todos los segmentos LOAD están alineados a 16KB (0x4000) y useLegacyPackaging=true los extrae a nativeLibraryDir para cumplir SELinux W^X en Android 15.",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                lineHeight = 15.5.sp,
                color = palette.dim
            )
            PiActionChip(
                label = "⧉ copiar comandos build",
                fg = palette.accents.cyan,
                bg = Color.Transparent,
                border = palette.accents.cyan.copy(alpha = 0.5f),
                tag = "env_copy_build_cmd",
                onClick = { onCopy("scripts de compilación", cmd) }
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun EnvCard(title: String, content: @Composable () -> Unit) {
    val palette = PiTheme.palette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surface.copy(alpha = 0.80f))
            .border(1.dp, palette.border, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title.uppercase(),
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.5.sp,
            letterSpacing = 1.6.sp,
            color = palette.pri,
            fontWeight = FontWeight.Bold
        )
        content()
    }
}

@Composable
private fun DiagRow(label: String, value: String, color: Color) {
    val palette = PiTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = palette.dim)
        Text(value, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = color, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun EnvToggleRow(label: String, checked: Boolean, onToggle: () -> Unit) {
    val palette = PiTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable(onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = palette.dim, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.pri,
                checkedTrackColor = palette.pri.copy(alpha = 0.25f),
                uncheckedThumbColor = palette.faint,
                uncheckedTrackColor = palette.border
            )
        )
    }
}

@Composable
private fun EnvDownloadProgressBlock(
    title: String,
    busy: Boolean,
    percent: Int?,
    statusText: String,
    onCancel: (() -> Unit)? = null,
    cancelTag: String = ""
) {
    val palette = PiTheme.palette
    val isError = statusText.startsWith("✖")
    val isOk = statusText.startsWith("✔")
    val accent = when {
        isError -> palette.accents.red
        busy -> palette.accents.amber
        isOk -> palette.accents.green
        else -> palette.accents.cyan
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.08f))
            .border(1.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = when {
                    busy && percent != null -> "⟳ $title · $percent%"
                    busy -> "⟳ $title"
                    else -> title
                },
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 10.5.sp,
                color = accent,
                modifier = Modifier.weight(1f)
            )
            if (busy && onCancel != null) {
                PiActionChip(
                    label = "⏸ pausar",
                    fg = palette.accents.amber,
                    bg = palette.bg1,
                    border = palette.accents.amber.copy(alpha = 0.55f),
                    tag = cancelTag.ifBlank { "env_cancel_dl" },
                    onClick = onCancel
                )
            }
        }
        if (busy) {
            if (percent != null) {
                LinearProgressIndicator(
                    progress = { (percent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = accent,
                    trackColor = palette.bg0
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = accent,
                    trackColor = palette.bg0
                )
            }
        }
        if (statusText.isNotBlank()) {
            Text(
                text = statusText,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                lineHeight = 14.5.sp,
                color = if (isError) palette.accents.red else palette.text
            )
        }
    }
}
