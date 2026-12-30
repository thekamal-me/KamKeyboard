package com.kam.keyboard.ext.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.getActivity
import helium314.keyboard.settings.SettingsActivity

/**
 * 2-Column Visual Mini-Keyboard Gallery for Settings -> Appearance:
 * - Top section: Standard Keyboard Themes (2-column visual thumbnails + name below each).
 *   Automatically dims & disables when High Contrast is enabled, while preserving the selected theme.
 * - Bottom section: Separated High Contrast Keyboard toggle + 2-column visual thumbnails + name below each.
 *   Enabling High Contrast disables Standard themes; disabling High Contrast automatically restores Standard mode.
 */
@Composable
fun KamThemeGallerySection() {
    val ctx = LocalContext.current
    val prefTick = (ctx.getActivity() as? SettingsActivity)?.prefChanged?.collectAsState()
    @Suppress("UNUSED_VARIABLE")
    val tick = prefTick?.value ?: 0

    var hcEnabled by remember(tick) { mutableStateOf(KamThemeManager.isHighContrastEnabled(ctx)) }
    var selectedNormal by remember(tick) { mutableStateOf(KamThemeManager.getSelectedNormalTheme(ctx)) }
    var selectedHc by remember(tick) { mutableStateOf(KamThemeManager.getSelectedHighContrastTheme(ctx)) }

    val standardThemes = remember { KamThemeManager.getStandardThemes() }
    val hcThemes = remember { KamThemeManager.getHighContrastThemes() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        // --- 1. Standard Keyboard Themes Section ---
        Surface(
            tonalElevation = 2.dp,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.kam_themes_standard_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (hcEnabled) {
                                stringResource(R.string.kam_themes_standard_disabled_by_hc)
                            } else {
                                stringResource(R.string.kam_themes_standard_active)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hcEnabled) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                ThemeTwoColumnGrid(
                    specs = standardThemes,
                    selectedId = selectedNormal,
                    sectionEnabled = !hcEnabled,
                    onSelect = { pickedId ->
                        selectedNormal = pickedId
                        KamThemeManager.selectNormalTheme(ctx, pickedId)
                    }
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // --- 2. Separated High Contrast Keyboard Section ---
        Surface(
            tonalElevation = 3.dp,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val next = !hcEnabled
                            hcEnabled = next
                            KamThemeManager.setHighContrastEnabled(ctx, next)
                        }
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = stringResource(R.string.kam_hc_section_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.kam_hc_section_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = hcEnabled,
                        onCheckedChange = { next ->
                            hcEnabled = next
                            KamThemeManager.setHighContrastEnabled(ctx, next)
                        }
                    )
                }

                Spacer(Modifier.height(12.dp))

                ThemeTwoColumnGrid(
                    specs = hcThemes,
                    selectedId = selectedHc,
                    sectionEnabled = hcEnabled,
                    onSelect = { pickedId ->
                        selectedHc = pickedId
                        KamThemeManager.selectHighContrastTheme(ctx, pickedId)
                    }
                )
            }
        }
    }
}

@Composable
private fun ThemeTwoColumnGrid(
    specs: List<KamThemeManager.ThemeCardSpec>,
    selectedId: String,
    sectionEnabled: Boolean,
    onSelect: (String) -> Unit
) {
    val rows = specs.chunked(2)
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (sectionEnabled) 1f else 0.40f)
    ) {
        rows.forEach { rowSpecs ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                rowSpecs.forEach { spec ->
                    ThemePreviewCard(
                        spec = spec,
                        isSelected = spec.id == selectedId,
                        enabled = sectionEnabled,
                        onClick = { onSelect(spec.id) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (rowSpecs.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewCard(
    spec: KamThemeManager.ThemeCardSpec,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accentColor = MaterialTheme.colorScheme.primary
    val borderColor = if (isSelected) accentColor else MaterialTheme.colorScheme.outlineVariant
    val borderWidth = if (isSelected) 2.5.dp else 1.dp
    val cardShape = RoundedCornerShape(14.dp)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(cardShape)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(cardShape)
                .border(borderWidth, borderColor, cardShape)
        ) {
            MiniKeyboardPreviewCanvas(
                spec = spec,
                modifier = Modifier.fillMaxSize()
            )

            if (isSelected) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                ) {
                    Text(
                        text = "✓",
                        color = MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        Text(
            text = stringResource(spec.titleRes),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isSelected) accentColor else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun MiniKeyboardPreviewCanvas(
    spec: KamThemeManager.ThemeCardSpec,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        drawRect(color = Color(spec.boardBg), size = size)

        val padX = 7.dp.toPx()
        val padY = 7.dp.toPx()
        val gap = 2.6.dp.toPx()
        val rows = 4
        val rowH = ((h - padY * 2 - gap * (rows - 1)) / rows).coerceAtLeast(4f)
        val radius = if (spec.pillShape) rowH * 0.48f else 3.8.dp.toPx()
        val cr = CornerRadius(radius, radius)
        val shadowOffset = 1.4.dp.toPx()
        val strokeW = 1.1.dp.toPx()

        fun drawKey(x: Float, y: Float, kw: Float, bgInt: Int, fgInt: Int, borderInt: Int?, isBar: Boolean = false) {
            if (spec.dropShadow3d) {
                drawRoundRect(
                    color = Color(0xFF242424),
                    topLeft = Offset(x, y + shadowOffset),
                    size = Size(kw, rowH),
                    cornerRadius = cr
                )
            }
            drawRoundRect(
                color = Color(bgInt),
                topLeft = Offset(x, y),
                size = Size(kw, rowH),
                cornerRadius = cr
            )
            if (borderInt != null) {
                drawRoundRect(
                    color = Color(borderInt),
                    topLeft = Offset(x, y),
                    size = Size(kw, rowH),
                    cornerRadius = cr,
                    style = Stroke(width = strokeW)
                )
            }
            // Subtle keycap glyph indicator dot/line showing realistic key text contrast
            val glyphW = if (isBar) kw * 0.36f else (kw * 0.28f).coerceAtMost(rowH * 0.34f)
            val glyphH = (rowH * 0.16f).coerceAtLeast(1.6f)
            drawRoundRect(
                color = Color(fgInt).copy(alpha = 0.88f),
                topLeft = Offset(x + (kw - glyphW) * 0.5f, y + (rowH - glyphH) * 0.5f),
                size = Size(glyphW, glyphH),
                cornerRadius = CornerRadius(glyphH * 0.5f, glyphH * 0.5f)
            )
        }

        // Row 0: 7 number keys
        val cols = 7
        val kw = (w - padX * 2 - gap * (cols - 1)) / cols
        for (c in 0 until cols) {
            drawKey(padX + c * (kw + gap), padY, kw, spec.topRowKeyBg, spec.topRowText, spec.keyBorderColor)
        }

        // Row 1: 7 letter keys
        val y1 = padY + rowH + gap
        for (c in 0 until cols) {
            drawKey(padX + c * (kw + gap), y1, kw, spec.letterKeyBg, spec.letterText, spec.keyBorderColor)
        }

        // Row 2: Shift + 5 letter keys + Backspace
        val y2 = y1 + rowH + gap
        val innerW = w - padX * 2
        val funcW = innerW * 0.16f
        val midKw = (innerW - funcW * 2 - gap * 6) / 5f
        drawKey(padX, y2, funcW, spec.funcKeyBg, spec.funcText, spec.funcBorderColor)
        for (c in 0 until 5) {
            drawKey(padX + funcW + gap + c * (midKw + gap), y2, midKw, spec.letterKeyBg, spec.letterText, spec.keyBorderColor)
        }
        drawKey(w - padX - funcW, y2, funcW, spec.funcKeyBg, spec.funcText, spec.funcBorderColor)

        // Row 3: !#1 + , + Spacebar + . + Enter
        val y3 = y2 + rowH + gap
        val symW = innerW * 0.15f
        val puncW = innerW * 0.095f
        val entW = innerW * 0.165f
        val spcW = innerW - symW - puncW * 2 - entW - gap * 4
        val puncBg = if (spec.commaPeriodUseLetterStyle) spec.letterKeyBg else spec.funcKeyBg
        val puncFg = if (spec.commaPeriodUseLetterStyle) spec.letterText else spec.funcText

        var curX = padX
        drawKey(curX, y3, symW, spec.funcKeyBg, spec.funcText, spec.funcBorderColor)
        curX += symW + gap
        drawKey(curX, y3, puncW, puncBg, puncFg, spec.keyBorderColor)
        curX += puncW + gap
        drawKey(curX, y3, spcW, spec.letterKeyBg, spec.letterText, spec.keyBorderColor, isBar = true)
        curX += spcW + gap
        drawKey(curX, y3, puncW, puncBg, puncFg, spec.keyBorderColor)
        drawKey(w - padX - entW, y3, entW, spec.actionKeyBg, spec.actionText, spec.funcBorderColor)
    }
}
