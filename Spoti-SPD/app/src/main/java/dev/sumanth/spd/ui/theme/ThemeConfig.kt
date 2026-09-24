package dev.sumanth.spd.ui.theme

import android.content.Context
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

enum class ThemeVisualStyle {
    SOLID,
    GRADIENT,
    GLASS
}

data class SpdThemeConfig(
    val presetId: String = "spotify",
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val accent: Color = SpotifyGreen,
    val secondaryAccent: Color = Color(0xFF6BE6A0),
    val lightBackground: Color = Color(0xFFF6FBF7),
    val lightSurface: Color = Color(0xFFEAEFEB),
    val lightElevated: Color = Color(0xFFFFFFFF),
    val lightOnSurface: Color = Color(0xFF181D19),
    val darkBackground: Color = Color(0xFF101410),
    val darkSurface: Color = Color(0xFF1C211D),
    val darkElevated: Color = Color(0xFF272B27),
    // Keep the default high-emphasis text as bright as the pre-Studio UI.
    val darkOnSurface: Color = Color(0xFFF5F7F5),
    val visualStyle: ThemeVisualStyle = ThemeVisualStyle.GRADIENT,
    val cornerRadius: Float = 20f,
    val glowStrength: Float = 0.28f,
    val compactLibrary: Boolean = false,
    val animatedAccents: Boolean = true
)

data class ThemePreset(
    val id: String,
    val name: String,
    val description: String,
    val config: SpdThemeConfig,
    val swatches: List<Color>
)

object ThemePresets {
    val all: List<ThemePreset> = listOf(
        ThemePreset(
            id = "spotify",
            name = "Spotify",
            description = "The signature green listening room",
            config = SpdThemeConfig(),
            swatches = listOf(SpotifyGreen, Color(0xFF101410), Color(0xFF1C211D))
        ),
        ThemePreset(
            id = "ivory",
            name = "Ivory",
            description = "Warm paper, espresso ink, brass accents",
            config = SpdThemeConfig(
                presetId = "ivory",
                accent = Color(0xFFB87535),
                secondaryAccent = Color(0xFFE3B878),
                lightBackground = Color(0xFFFFF9F0),
                lightSurface = Color(0xFFF4EBDD),
                lightElevated = Color(0xFFFFFCF7),
                lightOnSurface = Color(0xFF2D241C),
                darkBackground = Color(0xFF201A16),
                darkSurface = Color(0xFF2B231C),
                darkElevated = Color(0xFF3A2F25),
                darkOnSurface = Color(0xFFF7EBDD),
                visualStyle = ThemeVisualStyle.SOLID,
                cornerRadius = 18f,
                glowStrength = 0.16f
            ),
            swatches = listOf(Color(0xFFB87535), Color(0xFFFFF9F0), Color(0xFF2D241C))
        ),
        ThemePreset(
            id = "aurora",
            name = "Aurora",
            description = "Deep space with a teal-violet glow",
            config = SpdThemeConfig(
                presetId = "aurora",
                accent = Color(0xFF65E6D2),
                secondaryAccent = Color(0xFFB78CFF),
                lightBackground = Color(0xFFF1FFFC),
                lightSurface = Color(0xFFE2F5F0),
                lightElevated = Color(0xFFFFFFFF),
                lightOnSurface = Color(0xFF102522),
                darkBackground = Color(0xFF0B1120),
                darkSurface = Color(0xFF111D30),
                darkElevated = Color(0xFF1B2A42),
                darkOnSurface = Color(0xFFE3FFFA),
                visualStyle = ThemeVisualStyle.GRADIENT,
                cornerRadius = 24f,
                glowStrength = 0.42f
            ),
            swatches = listOf(Color(0xFF65E6D2), Color(0xFFB78CFF), Color(0xFF0B1120))
        ),
        ThemePreset(
            id = "ocean",
            name = "Ocean",
            description = "Calm blue water and clean surfaces",
            config = SpdThemeConfig(
                presetId = "ocean",
                accent = Color(0xFF48A8FF),
                secondaryAccent = Color(0xFF79D7FF),
                lightBackground = Color(0xFFF3FAFF),
                lightSurface = Color(0xFFE5F2FC),
                lightElevated = Color(0xFFFFFFFF),
                lightOnSurface = Color(0xFF152331),
                darkBackground = Color(0xFF0B1520),
                darkSurface = Color(0xFF122333),
                darkElevated = Color(0xFF1A3045),
                darkOnSurface = Color(0xFFE6F4FF),
                visualStyle = ThemeVisualStyle.GRADIENT,
                cornerRadius = 22f,
                glowStrength = 0.3f
            ),
            swatches = listOf(Color(0xFF48A8FF), Color(0xFF79D7FF), Color(0xFF0B1520))
        ),
        ThemePreset(
            id = "sunset",
            name = "Sunset",
            description = "Warm coral, plum, and late-night energy",
            config = SpdThemeConfig(
                presetId = "sunset",
                accent = Color(0xFFFF7A5C),
                secondaryAccent = Color(0xFFFFC16B),
                lightBackground = Color(0xFFFFF7F4),
                lightSurface = Color(0xFFFBE7E0),
                lightElevated = Color(0xFFFFFCFB),
                lightOnSurface = Color(0xFF321E1C),
                darkBackground = Color(0xFF1A1015),
                darkSurface = Color(0xFF29161D),
                darkElevated = Color(0xFF3B2027),
                darkOnSurface = Color(0xFFFFE9E1),
                visualStyle = ThemeVisualStyle.GRADIENT,
                cornerRadius = 26f,
                glowStrength = 0.34f
            ),
            swatches = listOf(Color(0xFFFF7A5C), Color(0xFFFFC16B), Color(0xFF1A1015))
        ),
        ThemePreset(
            id = "mono",
            name = "Mono",
            description = "Focused grayscale for zero distraction",
            config = SpdThemeConfig(
                presetId = "mono",
                accent = Color(0xFFE9EDF0),
                secondaryAccent = Color(0xFF9CA7B0),
                lightBackground = Color(0xFFF6F7F8),
                lightSurface = Color(0xFFE8EBEE),
                lightElevated = Color(0xFFFFFFFF),
                lightOnSurface = Color(0xFF1D2024),
                darkBackground = Color(0xFF101214),
                darkSurface = Color(0xFF1C2024),
                darkElevated = Color(0xFF2A3036),
                darkOnSurface = Color(0xFFE8EBEE),
                visualStyle = ThemeVisualStyle.SOLID,
                cornerRadius = 14f,
                glowStrength = 0.04f,
                animatedAccents = false
            ),
            swatches = listOf(Color(0xFFE9EDF0), Color(0xFF9CA7B0), Color(0xFF101214))
        ),
        ThemePreset(
            id = "midnight-club",
            name = "Midnight Club",
            description = "Ink black, electric cyan, after-hours listening",
            config = SpdThemeConfig(
                presetId = "midnight-club",
                accent = Color(0xFF64E8FF),
                secondaryAccent = Color(0xFFA78BFA),
                lightBackground = Color(0xFFF4FCFF),
                lightSurface = Color(0xFFE2F2F7),
                lightElevated = Color(0xFFFFFFFF),
                lightOnSurface = Color(0xFF12232B),
                darkBackground = Color(0xFF070B14),
                darkSurface = Color(0xFF111827),
                darkElevated = Color(0xFF1B2940),
                darkOnSurface = Color(0xFFE7F9FF),
                visualStyle = ThemeVisualStyle.GLASS,
                cornerRadius = 24f,
                glowStrength = 0.5f
            ),
            swatches = listOf(Color(0xFF64E8FF), Color(0xFFA78BFA), Color(0xFF070B14))
        ),
        ThemePreset(
            id = "velvet-room",
            name = "Velvet Room",
            description = "Plum shadows, soft pink light, late-night luxury",
            config = SpdThemeConfig(
                presetId = "velvet-room",
                accent = Color(0xFFFF5EA8),
                secondaryAccent = Color(0xFFDDA0FF),
                lightBackground = Color(0xFFFFF5FA),
                lightSurface = Color(0xFFF5E4F0),
                lightElevated = Color(0xFFFFFBFE),
                lightOnSurface = Color(0xFF351B2A),
                darkBackground = Color(0xFF190C18),
                darkSurface = Color(0xFF281329),
                darkElevated = Color(0xFF3A1B3A),
                darkOnSurface = Color(0xFFFFE8F5),
                visualStyle = ThemeVisualStyle.GRADIENT,
                cornerRadius = 28f,
                glowStrength = 0.4f
            ),
            swatches = listOf(Color(0xFFFF5EA8), Color(0xFFDDA0FF), Color(0xFF190C18))
        ),
        ThemePreset(
            id = "matcha-atelier",
            name = "Matcha Atelier",
            description = "Sage calm with a crafted, organic finish",
            config = SpdThemeConfig(
                presetId = "matcha-atelier",
                accent = Color(0xFF75C991),
                secondaryAccent = Color(0xFFD7D36E),
                lightBackground = Color(0xFFF4FAF1),
                lightSurface = Color(0xFFE3F0E1),
                lightElevated = Color(0xFFFFFFFF),
                lightOnSurface = Color(0xFF1B2D1F),
                darkBackground = Color(0xFF0C1510),
                darkSurface = Color(0xFF16251A),
                darkElevated = Color(0xFF233824),
                darkOnSurface = Color(0xFFE5F7E5),
                visualStyle = ThemeVisualStyle.GLASS,
                cornerRadius = 20f,
                glowStrength = 0.28f
            ),
            swatches = listOf(Color(0xFF75C991), Color(0xFFD7D36E), Color(0xFF0C1510))
        ),
        ThemePreset(
            id = "ember-noir",
            name = "Ember Noir",
            description = "Burnt orange, gold heat, cinematic contrast",
            config = SpdThemeConfig(
                presetId = "ember-noir",
                accent = Color(0xFFFF6A3D),
                secondaryAccent = Color(0xFFF6C453),
                lightBackground = Color(0xFFFFF8F3),
                lightSurface = Color(0xFFF9E8DD),
                lightElevated = Color(0xFFFFFEFC),
                lightOnSurface = Color(0xFF341D16),
                darkBackground = Color(0xFF150B08),
                darkSurface = Color(0xFF27130E),
                darkElevated = Color(0xFF3B1C13),
                darkOnSurface = Color(0xFFFFEBDD),
                visualStyle = ThemeVisualStyle.GLASS,
                cornerRadius = 22f,
                glowStrength = 0.44f
            ),
            swatches = listOf(Color(0xFFFF6A3D), Color(0xFFF6C453), Color(0xFF150B08))
        ),
        ThemePreset(
            id = "lavender-haze",
            name = "Lavender Haze",
            description = "Dreamy violet layers with a luminous pulse",
            config = SpdThemeConfig(
                presetId = "lavender-haze",
                accent = Color(0xFFA98BFF),
                secondaryAccent = Color(0xFFF09BFF),
                lightBackground = Color(0xFFFAF7FF),
                lightSurface = Color(0xFFEEE8FB),
                lightElevated = Color(0xFFFFFFFF),
                lightOnSurface = Color(0xFF241B34),
                darkBackground = Color(0xFF100B1A),
                darkSurface = Color(0xFF1D1530),
                darkElevated = Color(0xFF2B2045),
                darkOnSurface = Color(0xFFF3E9FF),
                visualStyle = ThemeVisualStyle.GRADIENT,
                cornerRadius = 26f,
                glowStrength = 0.38f
            ),
            swatches = listOf(Color(0xFFA98BFF), Color(0xFFF09BFF), Color(0xFF100B1A))
        ),
        ThemePreset(
            id = "cobalt-signal",
            name = "Cobalt Signal",
            description = "Electric blue focus for high-energy sessions",
            config = SpdThemeConfig(
                presetId = "cobalt-signal",
                accent = Color(0xFF4B7BFF),
                secondaryAccent = Color(0xFF6CF2FF),
                lightBackground = Color(0xFFF5F8FF),
                lightSurface = Color(0xFFE6ECFB),
                lightElevated = Color(0xFFFFFFFF),
                lightOnSurface = Color(0xFF17213C),
                darkBackground = Color(0xFF080C1A),
                darkSurface = Color(0xFF111932),
                darkElevated = Color(0xFF1B2751),
                darkOnSurface = Color(0xFFE8EEFF),
                visualStyle = ThemeVisualStyle.GLASS,
                cornerRadius = 18f,
                glowStrength = 0.46f
            ),
            swatches = listOf(Color(0xFF4B7BFF), Color(0xFF6CF2FF), Color(0xFF080C1A))
        ),
        ThemePreset(
            id = "desert-vinyl",
            name = "Desert Vinyl",
            description = "Sandstone warmth and analog listening-room calm",
            config = SpdThemeConfig(
                presetId = "desert-vinyl",
                accent = Color(0xFFD99A5E),
                secondaryAccent = Color(0xFFF1D08D),
                lightBackground = Color(0xFFFFF9F1),
                lightSurface = Color(0xFFF4E9D5),
                lightElevated = Color(0xFFFFFEFC),
                lightOnSurface = Color(0xFF332418),
                darkBackground = Color(0xFF1D150F),
                darkSurface = Color(0xFF2A1D14),
                darkElevated = Color(0xFF3A281A),
                darkOnSurface = Color(0xFFFFF1D5),
                visualStyle = ThemeVisualStyle.SOLID,
                cornerRadius = 16f,
                glowStrength = 0.18f,
                animatedAccents = false
            ),
            swatches = listOf(Color(0xFFD99A5E), Color(0xFFF1D08D), Color(0xFF1D150F))
        ),
        ThemePreset(
            id = "terminal-green",
            name = "Terminal Green",
            description = "Focused phosphor glow for deep work and discovery",
            config = SpdThemeConfig(
                presetId = "terminal-green",
                accent = Color(0xFF62E6A5),
                secondaryAccent = Color(0xFF8BE9FF),
                lightBackground = Color(0xFFF2FFF9),
                lightSurface = Color(0xFFE0F2E9),
                lightElevated = Color(0xFFFFFFFF),
                lightOnSurface = Color(0xFF123025),
                darkBackground = Color(0xFF07110D),
                darkSurface = Color(0xFF0E2119),
                darkElevated = Color(0xFF153227),
                darkOnSurface = Color(0xFFE1FFF0),
                visualStyle = ThemeVisualStyle.SOLID,
                cornerRadius = 12f,
                glowStrength = 0.12f,
                animatedAccents = false
            ),
            swatches = listOf(Color(0xFF62E6A5), Color(0xFF8BE9FF), Color(0xFF07110D))
        )
    )

    fun find(id: String): ThemePreset = all.firstOrNull { it.id == id } ?: all.first()
}

object ThemeStore {
    private const val PREFS_NAME = "spd_theme_studio"
    private const val KEY_CONFIG = "config"
    private var initialized = false
    private var prefs: android.content.SharedPreferences? = null
    private val _config = MutableStateFlow(SpdThemeConfig())
    val config: StateFlow<SpdThemeConfig> = _config.asStateFlow()

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _config.value = decode(prefs?.getString(KEY_CONFIG, null))
            initialized = true
        }
    }

    fun update(context: Context, config: SpdThemeConfig) {
        initialize(context)
        _config.value = config
        prefs?.edit()?.putString(KEY_CONFIG, encode(config))?.apply()
    }

    fun reset(context: Context) {
        update(context, ThemePresets.find("spotify").config)
    }

    private fun encode(config: SpdThemeConfig): String {
        return listOf(
            config.presetId,
            config.mode.name,
            config.accent.toHex(),
            config.secondaryAccent.toHex(),
            config.lightBackground.toHex(),
            config.lightSurface.toHex(),
            config.lightElevated.toHex(),
            config.lightOnSurface.toHex(),
            config.darkBackground.toHex(),
            config.darkSurface.toHex(),
            config.darkElevated.toHex(),
            config.darkOnSurface.toHex(),
            config.visualStyle.name,
            config.cornerRadius.toString(),
            config.glowStrength.toString(),
            config.compactLibrary.toString(),
            config.animatedAccents.toString()
        ).joinToString("|")
    }

    private fun decode(raw: String?): SpdThemeConfig {
        if (raw.isNullOrBlank()) return SpdThemeConfig()
        return try {
            val values = raw.split("|")
            val preset = ThemePresets.find(values[0]).config
            preset.copy(
                presetId = values[0],
                mode = ThemeMode.valueOf(values[1]),
                accent = values[2].toColor(),
                secondaryAccent = values[3].toColor(),
                lightBackground = values[4].toColor(),
                lightSurface = values[5].toColor(),
                lightElevated = values[6].toColor(),
                lightOnSurface = values[7].toColor(),
                darkBackground = values[8].toColor(),
                darkSurface = values[9].toColor(),
                darkElevated = values[10].toColor(),
                darkOnSurface = values[11].toColor(),
                visualStyle = ThemeVisualStyle.valueOf(values[12]),
                cornerRadius = values[13].toFloat(),
                glowStrength = values[14].toFloat(),
                compactLibrary = values[15].toBoolean(),
                animatedAccents = values[16].toBoolean()
            )
        } catch (_: Exception) {
            SpdThemeConfig()
        }
    }
}

private fun Color.toHex(): String {
    return "#%08X".format(java.lang.Long.parseLong(toArgbString(), 16))
}

private fun Color.toArgbString(): String {
    val red = (red * 255).toInt().coerceIn(0, 255)
    val green = (green * 255).toInt().coerceIn(0, 255)
    val blue = (blue * 255).toInt().coerceIn(0, 255)
    val alpha = (alpha * 255).toInt().coerceIn(0, 255)
    return "%02X%02X%02X%02X".format(alpha, red, green, blue)
}

private fun String.toColor(): Color {
    return Color(AndroidColor.parseColor(this))
}