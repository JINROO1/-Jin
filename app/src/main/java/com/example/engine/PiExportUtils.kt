package com.example.engine

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import com.example.ui.theme.piPaletteFor
import com.example.ui.theme.toHexString
import org.json.JSONArray
import org.json.JSONObject

object PiExportUtils {

    fun buildThemeJson(themeId: PiThemeId, fx: PiFxSettings): String {
        val p = piPaletteFor(themeId)
        val colors = JSONObject().apply {
            put("bg0", p.bg0.toHexString())
            put("bg1", p.bg1.toHexString())
            put("surface", p.surface.toHexString())
            put("overlay", p.overlay.toHexString())
            put("border", p.border.toHexString())
            put("pri", p.pri.toHexString())
            put("priDim", p.priDim.toHexString())
            put("priBright", p.priBright.toHexString())
            put("text", p.text.toHexString())
            put("dim", p.dim.toHexString())
            put("faint", p.faint.toHexString())
            put("accents", JSONObject().apply {
                put("amber", p.accents.amber.toHexString())
                put("cyan", p.accents.cyan.toHexString())
                put("magenta", p.accents.magenta.toHexString())
                put("red", p.accents.red.toHexString())
                put("green", p.accents.green.toHexString())
                put("violet", p.accents.violet.toHexString())
                put("blue", p.accents.blue.toHexString())
            })
            put("semantic", JSONObject().apply {
                put("success", p.accents.green.toHexString())
                put("warning", p.accents.amber.toHexString())
                put("danger", p.accents.red.toHexString())
                put("info", p.accents.cyan.toHexString())
            })
        }
        val ansi = JSONArray().apply {
            p.ansi16().forEach { put(it.second.toHexString()) }
        }
        val root = JSONObject().apply {
            put("name", "pi-${themeId.key}")
            put("version", "1.0.0")
            put("description", "Tema para la TUI de pi — generado desde Pi Terminal · fósforo")
            put("colors", colors)
            put("ansi16", ansi)
            put("typography", JSONObject().apply {
                put("family", "JetBrains Mono")
                put("fallback", JSONArray(listOf("Cascadia Code", "Menlo", "monospace")))
                put("sizePx", fx.fontSizeSp)
                put("lineHeight", fx.lineHeight)
            })
            put("effects", JSONObject().apply {
                put("phosphorGlow", "%.2f".format(fx.glow).toDouble())
                put("bloom", "%.2f".format(fx.bloom).toDouble())
                put("scanlines", "%.2f".format(fx.scanlines).toDouble())
                put("curvaturePx", fx.curvatureDp.toInt())
                put("flicker", fx.flicker)
                put("particles", fx.particles)
            })
            put("ui", JSONObject().apply {
                put("radiusPx", 10)
                put("gutterCh", 2)
                put("statusBarHeightPx", 28)
                put("diffStyle", "unified")
                put("toolBlocks", "collapsible")
            })
            put("principles", JSONArray(listOf(
                "color con significado",
                "feedback <100ms",
                "densidad con aire",
                "todo alcanzable por teclado"
            )))
        }
        return root.toString(2)
    }

    fun buildCssVars(themeId: PiThemeId, fx: PiFxSettings): String {
        val p = piPaletteFor(themeId)
        return buildString {
            appendLine(":root {")
            appendLine("  --bg0: ${p.bg0.toHexString()};")
            appendLine("  --bg1: ${p.bg1.toHexString()};")
            appendLine("  --surface: ${p.surface.toHexString()};")
            appendLine("  --overlay: ${p.overlay.toHexString()};")
            appendLine("  --border: ${p.border.toHexString()};")
            appendLine("  --pri: ${p.pri.toHexString()};")
            appendLine("  --priDim: ${p.priDim.toHexString()};")
            appendLine("  --priBright: ${p.priBright.toHexString()};")
            appendLine("  --text: ${p.text.toHexString()};")
            appendLine("  --dim: ${p.dim.toHexString()};")
            appendLine("  --faint: ${p.faint.toHexString()};")
            appendLine("  --amber: ${p.accents.amber.toHexString()};")
            appendLine("  --cyan: ${p.accents.cyan.toHexString()};")
            appendLine("  --magenta: ${p.accents.magenta.toHexString()};")
            appendLine("  --red: ${p.accents.red.toHexString()};")
            appendLine("  --green: ${p.accents.green.toHexString()};")
            appendLine("  --violet: ${p.accents.violet.toHexString()};")
            appendLine("  --blue: ${p.accents.blue.toHexString()};")
            appendLine("  --glow: ${"%.2f".format(fx.glow)};")
            appendLine("  --bloom: ${"%.2f".format(fx.bloom)};")
            appendLine("  --scan: ${"%.2f".format(fx.scanlines)};")
            appendLine("  --curve: ${fx.curvatureDp.toInt()}px;")
            appendLine("  --tfs: ${fx.fontSizeSp}px;")
            appendLine("  --tlh: ${"%.2f".format(fx.lineHeight)};")
            append("}")
        }
    }

    fun buildAnsiJson(themeId: PiThemeId): String {
        val p = piPaletteFor(themeId)
        return JSONObject().put(
            "ansi16",
            JSONArray().apply { p.ansi16().forEach { put(it.second.toHexString()) } }
        ).toString(2)
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun shareText(context: Context, subject: String, text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(intent, subject).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
