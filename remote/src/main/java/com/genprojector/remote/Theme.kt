package com.genprojector.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * GenTV-inspired "Alpine Midnight" design system for GenProjector Remote.
 */
object GenTheme {
    val BgTop = Color(0xFF13203A)
    val BgMid = Color(0xFF0C1220)
    val BgBottom = Color(0xFF070B13)

    val Glass = Color(0xCC161F33)
    val GlassElevated = Color(0xE61F2B44)
    val GlassSoft = Color(0x80152036)
    val GlassBorder = Color(0x2EFFFFFF)
    val GlassBorderAccent = Color(0x6638BDF8)

    val AccentCyan = Color(0xFF38BDF8)
    val AccentIndigo = Color(0xFF818CF8)
    val AccentEmerald = Color(0xFF34D399)
    val AccentAmber = Color(0xFFFBBF24)
    val AccentCoral = Color(0xFFFB7185)

    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val TextDim = Color(0xFF64748B)

    val NavBarBg = Color(0xEB0B111E)

    val HeroGradient = Brush.linearGradient(
        colors = listOf(Color(0xFF0EA5E9), Color(0xFF6366F1))
    )
    val PadGradient = Brush.verticalGradient(
        colors = listOf(Color(0xFF15223B), Color(0xFF0D1526))
    )
}

@Composable
fun AlpineBackdrop(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to GenTheme.BgTop,
                        0.38f to GenTheme.BgMid,
                        1.0f to GenTheme.BgBottom
                    )
                )
            )
    ) {
        content()
    }
}

fun Modifier.glassSurface(
    shape: Shape = RoundedCornerShape(20.dp),
    elevated: Boolean = false,
    accentBorder: Boolean = false
): Modifier = this
    .clip(shape)
    .background(if (elevated) GenTheme.GlassElevated else GenTheme.Glass)
    .border(
        BorderStroke(
            1.dp,
            if (accentBorder) GenTheme.GlassBorderAccent else GenTheme.GlassBorder
        ),
        shape
    )
