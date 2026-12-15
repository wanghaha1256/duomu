package io.github.taosama.collie.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
internal data class CollieColors(
    val bg: Color,
    val bg2: Color,
    val bg3: Color,
    val line: Color,
    val line2: Color,
    val fg: Color,
    val fg2: Color,
    val fg3: Color,
    val fg4: Color,
    val accent: Color,
    val onAccent: Color,
    val attn: Color,
    val attnSoft: Color,
    val ok: Color,
    val info: Color,
    val danger: Color,
    val onDanger: Color,
)

internal val LightCollieColors = CollieColors(
    bg = Color.White,
    bg2 = Color(0xFFF6F6F6),
    bg3 = Color(0xFFEAEAEA),
    line = Color(0xFFEDEDEE),
    line2 = Color(0xFFDCDCD8),
    fg = Color(0xFF1A1C1F),
    fg2 = Color(0xFF4D4E51),
    fg3 = Color(0xFF5C6069),
    fg4 = Color(0xFF80848C),
    accent = Color(0xFF1A1C1F),
    onAccent = Color.White,
    attn = Color(0xFFA3400B),
    attnSoft = Color(0xFFFBF3E8),
    ok = Color(0xFF13773A),
    info = Color(0xFF0B62C4),
    danger = Color(0xFFB42318),
    onDanger = Color.White,
)

internal val DarkCollieColors = CollieColors(
    bg = Color(0xFF181818),
    bg2 = Color(0xFF141414),
    bg3 = Color(0xFF262626),
    line = Color(0xFF232326),
    line2 = Color(0xFF313135),
    fg = Color(0xFFDFDFDF),
    fg2 = Color(0xFFB0B0B0),
    fg3 = Color(0xFF8E9299),
    fg4 = Color(0xFF64676E),
    accent = Color(0xFFF2F2F0),
    onAccent = Color(0xFF181818),
    attn = Color(0xFFF0A24A),
    attnSoft = Color(0xFF21190F),
    ok = Color(0xFF4ADE80),
    info = Color(0xFF83C3FF),
    danger = Color(0xFFF26D6D),
    onDanger = Color(0xFF181818),
)

internal val LocalCollieColors = staticCompositionLocalOf { LightCollieColors }

internal val collieColors: CollieColors
    @Composable get() = LocalCollieColors.current
