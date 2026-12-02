package com.tennanova.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class SoftShadow(
    val color: Color,
    val offsetY: Dp,
    val blurRadius: Dp,
    val inset: Dp
)

@Immutable
data class GlassTokens(
    val backdropTop: Color,
    val backdropMid: Color,
    val backdropBottom: Color,
    val ribbon: Color,
    val panel: Color,
    val panelFlat: Color,
    val panelSunk: Color,
    val hairline: Color,
    val hairlineStrong: Color,
    val specular: Color,
    val accent: Color,
    val connected: Color,
    val shadowSoft: SoftShadow?,
    val shadowLift: SoftShadow?
)

internal val TennaGlassLight = GlassTokens(
    backdropTop = Color(0xFFF3F6FB),
    backdropMid = Color(0xFFF6F8FC),
    backdropBottom = Color(0xFFEEF2F9),
    ribbon = Color(0x280EA5E9),
    panel = Color(0xFFFFFFFF),
    panelFlat = Color(0xF5FFFFFF),
    panelSunk = Color(0xFFF1F5F9),
    hairline = Color(0x140F172A),
    hairlineStrong = Color(0x1F0F172A),
    specular = Color(0x00FFFFFF),
    accent = Color(0xFF0273B0),
    connected = Color(0xFF16A34A),
    shadowSoft = SoftShadow(Color(0x120F172A), offsetY = 10.dp, blurRadius = 24.dp, inset = 10.dp),
    shadowLift = SoftShadow(Color(0x0B0F172A), offsetY = 4.dp, blurRadius = 14.dp, inset = 6.dp)
)

internal val TennaGlassDark = GlassTokens(
    backdropTop = Color(0xFF0A0E16),
    backdropMid = Color(0xFF0D121D),
    backdropBottom = Color(0xFF0A0E16),
    ribbon = Color(0x1838BDF8),
    panel = Color(0xFF141B29),
    panelFlat = Color(0xFF121825),
    panelSunk = Color(0xFF1B2436),
    hairline = Color(0x14FFFFFF),
    hairlineStrong = Color(0x22FFFFFF),
    specular = Color(0x0AFFFFFF),
    accent = Color(0xFF38BDF8),
    connected = Color(0xFF4ADE80),
    shadowSoft = null,
    shadowLift = null
)

val LocalGlass = staticCompositionLocalOf<GlassTokens> {
    error("GlassTokens not provided — wrap the content in TennaTheme")
}

@Composable
fun Modifier.tennaBackdrop(): Modifier {
    val g = LocalGlass.current
    return this.drawWithCache {
        val base = Brush.verticalGradient(
            0f to g.backdropTop,
            0.55f to g.backdropMid,
            1f to g.backdropBottom
        )
        val ribbon = Brush.radialGradient(
            colors = listOf(g.ribbon, Color.Transparent),
            center = Offset(size.width * 0.5f, 0f),
            radius = size.maxDimension * 0.55f
        )
        onDrawBehind {
            drawRect(base)
            drawRect(ribbon)
        }
    }
}

fun Modifier.softShadow(shadow: SoftShadow, cornerRadius: Dp): Modifier =
    this.drawWithCache {
        val paint = Paint().apply {
            asFrameworkPaint().apply {
                color = android.graphics.Color.TRANSPARENT
                setShadowLayer(
                    shadow.blurRadius.toPx(),
                    0f,
                    shadow.offsetY.toPx(),
                    shadow.color.toArgb()
                )
            }
        }
        val radius = cornerRadius.toPx()
        val insetX = shadow.inset.toPx().coerceIn(0f, size.width / 2f - 1f)
        val insetY = shadow.inset.toPx().coerceIn(0f, size.height / 2f - 1f)
        onDrawBehind {
            drawIntoCanvas { canvas ->
                canvas.drawRoundRect(
                    insetX,
                    insetY,
                    size.width - insetX,
                    size.height - insetY,
                    radius,
                    radius,
                    paint
                )
            }
        }
    }

enum class GlassTone { Raised, Flat, Sunk }

@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    tone: GlassTone = GlassTone.Raised,
    shape: CornerBasedShape = MaterialTheme.shapes.large,
    cornerRadius: Dp = 22.dp,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val g = LocalGlass.current
    val fill = when (tone) {
        GlassTone.Raised -> g.panel
        GlassTone.Flat -> g.panelFlat
        GlassTone.Sunk -> g.panelSunk
    }
    val shadow = when (tone) {
        GlassTone.Raised -> g.shadowSoft
        GlassTone.Flat -> g.shadowLift
        GlassTone.Sunk -> null
    }

    var m = modifier
    if (shadow != null) m = m.softShadow(shadow, cornerRadius)
    m = m.clip(shape).background(fill)
    if (tone == GlassTone.Raised && g.specular.alpha > 0f) {
        m = m.background(Brush.verticalGradient(0f to g.specular, 0.35f to Color.Transparent))
    }
    if (onClick != null) m = m.clickable(onClick = onClick)
    m = m.border(1.dp, g.hairline, shape)

    Column(
        modifier = m.padding(contentPadding),
        verticalArrangement = verticalArrangement,
        content = content
    )
}
