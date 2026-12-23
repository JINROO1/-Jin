package com.example.engine

import android.content.Context

class PiPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("pi_terminal_prefs", Context.MODE_PRIVATE)

    fun loadTheme(): PiThemeId {
        val key = prefs.getString("theme", PiThemeId.PHOSPHOR.key)
        return PiThemeId.entries.firstOrNull { it.key == key } ?: PiThemeId.PHOSPHOR
    }

    fun saveTheme(themeId: PiThemeId) {
        prefs.edit().putString("theme", themeId.key).apply()
    }

    fun loadFx(): PiFxSettings = PiFxSettings(
        glow = prefs.getFloat("fx_glow", 0.55f),
        bloom = prefs.getFloat("fx_bloom", 0.50f),
        scanlines = prefs.getFloat("fx_scan", 0.18f),
        curvatureDp = prefs.getFloat("fx_curve", 14f),
        fontSizeSp = prefs.getFloat("fx_font", 13.5f),
        lineHeight = prefs.getFloat("fx_lh", 1.60f),
        typingSpeed = prefs.getFloat("fx_speed", 1.0f),
        flicker = prefs.getBoolean("fx_flicker", true),
        particles = prefs.getBoolean("fx_particles", true),
        sound = prefs.getBoolean("fx_sound", true)
    )

    fun saveFx(fx: PiFxSettings) {
        prefs.edit()
            .putFloat("fx_glow", fx.glow)
            .putFloat("fx_bloom", fx.bloom)
            .putFloat("fx_scan", fx.scanlines)
            .putFloat("fx_curve", fx.curvatureDp)
            .putFloat("fx_font", fx.fontSizeSp)
            .putFloat("fx_lh", fx.lineHeight)
            .putFloat("fx_speed", fx.typingSpeed)
            .putBoolean("fx_flicker", fx.flicker)
            .putBoolean("fx_particles", fx.particles)
            .putBoolean("fx_sound", fx.sound)
            .apply()
    }

    fun loadBackend(): LinuxBackend {
        val key = prefs.getString("backend", LinuxBackend.PROOT.key)
        return LinuxBackend.entries.firstOrNull { it.key == key } ?: LinuxBackend.PROOT
    }

    fun saveBackend(backend: LinuxBackend) {
        prefs.edit().putString("backend", backend.key).apply()
    }

    fun loadDistro(): LinuxDistro {
        val key = prefs.getString("distro", LinuxDistro.DEBIAN_BOOKWORM.key)
        return LinuxDistro.entries.firstOrNull { it.key == key } ?: LinuxDistro.DEBIAN_BOOKWORM
    }

    fun saveDistro(distro: LinuxDistro) {
        prefs.edit().putString("distro", distro.key).apply()
    }

    fun loadAlwaysAllowed(): Set<String> =
        prefs.getStringSet("always_allowed_cmds", emptySet())?.toSet().orEmpty()

    fun saveAlwaysAllowed(commands: Set<String>) {
        prefs.edit().putStringSet("always_allowed_cmds", commands.toSet()).apply()
    }

    fun loadActiveSessionId(): String =
        prefs.getString("active_session_id", "default")?.takeIf { it.isNotBlank() } ?: "default"

    fun saveActiveSessionId(id: String) {
        prefs.edit().putString("active_session_id", id).apply()
    }

    fun loadActiveExtModeId(): String? =
        prefs.getString("active_ext_mode_id", null)?.takeIf { it.isNotBlank() }

    fun saveActiveExtModeId(fullId: String?) {
        val ed = prefs.edit()
        if (fullId.isNullOrBlank()) ed.remove("active_ext_mode_id")
        else ed.putString("active_ext_mode_id", fullId)
        ed.apply()
    }
}
