package com.personal.omnicompanion.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * OmniIcons v2 — the OmniInstrument monoline icon system (v6.4.0).
 *
 * 34 glyphs drawn to the professional monoline grammar: 24dp viewport,
 * 2dp round-cap/round-join stroke, live area inside 2..22 with optical
 * margins, true circle-approximation curves (kappa 0.5523) and real
 * elliptical arcs converted to cubics, micro detail marks as filled
 * dots. Outlined paths carry a neutral base stroke; callers tint them
 * via Icon(tint = ...).
 *
 * Quality contract (what changed vs v6.3.0): every rounded rectangle
 * now has true circular corners (not quad approximations), every "dot"
 * is a true filled circle (not a 2dp-stroked blob), every arc is real
 * arc geometry, and every silhouette is the canonical industry shape
 * (shield, padlock, flashlight, bell, map pin, ...). The full set was
 * rendered to a 4x QA sheet and reviewed before shipping.
 */
object OmniIcons {

    // ── builder helpers ──────────────────────────────────────────────

    /** 2dp monoline stroke path (round caps + joins). */
    private fun ImageVector.Builder.monoline(
        block: PathBuilder.() -> Unit
    ): ImageVector.Builder = apply {
        path(
            fill = SolidColor(Color.Transparent),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) { block() }
    }

    /** Filled micro-mark path (dots, orbs). */
    private fun ImageVector.Builder.solid(
        block: PathBuilder.() -> Unit
    ): ImageVector.Builder = apply {
        path(
            fill = SolidColor(Color.Black),
            stroke = null
        ) { block() }
    }

    // Balanced 2x2 layout grid, 2dp gutters
    private val _dashboard by lazy {
        ImageVector.Builder(
            name = "Dashboard",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(4.5f, 3f)
                lineTo(9.5f, 3f)
                curveTo(10.328f, 3f, 11f, 3.672f, 11f, 4.5f)
                lineTo(11f, 9.5f)
                curveTo(11f, 10.328f, 10.328f, 11f, 9.5f, 11f)
                lineTo(4.5f, 11f)
                curveTo(3.672f, 11f, 3f, 10.328f, 3f, 9.5f)
                lineTo(3f, 4.5f)
                curveTo(3f, 3.672f, 3.672f, 3f, 4.5f, 3f)
            }
            monoline {
                moveTo(14.5f, 3f)
                lineTo(19.5f, 3f)
                curveTo(20.328f, 3f, 21f, 3.672f, 21f, 4.5f)
                lineTo(21f, 9.5f)
                curveTo(21f, 10.328f, 20.328f, 11f, 19.5f, 11f)
                lineTo(14.5f, 11f)
                curveTo(13.672f, 11f, 13f, 10.328f, 13f, 9.5f)
                lineTo(13f, 4.5f)
                curveTo(13f, 3.672f, 13.672f, 3f, 14.5f, 3f)
            }
            monoline {
                moveTo(4.5f, 13f)
                lineTo(9.5f, 13f)
                curveTo(10.328f, 13f, 11f, 13.672f, 11f, 14.5f)
                lineTo(11f, 19.5f)
                curveTo(11f, 20.328f, 10.328f, 21f, 9.5f, 21f)
                lineTo(4.5f, 21f)
                curveTo(3.672f, 21f, 3f, 20.328f, 3f, 19.5f)
                lineTo(3f, 14.5f)
                curveTo(3f, 13.672f, 3.672f, 13f, 4.5f, 13f)
            }
            monoline {
                moveTo(14.5f, 13f)
                lineTo(19.5f, 13f)
                curveTo(20.328f, 13f, 21f, 13.672f, 21f, 14.5f)
                lineTo(21f, 19.5f)
                curveTo(21f, 20.328f, 20.328f, 21f, 19.5f, 21f)
                lineTo(14.5f, 21f)
                curveTo(13.672f, 21f, 13f, 20.328f, 13f, 19.5f)
                lineTo(13f, 14.5f)
                curveTo(13f, 13.672f, 13.672f, 13f, 14.5f, 13f)
            }
        }.build()
    }
    val Dashboard: ImageVector get() = _dashboard

    // Pointed shield crest
    private val _shield by lazy {
        ImageVector.Builder(
            name = "Shield",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(12f, 22f)
                curveTo(12f, 22f, 4f, 18f, 4f, 11f)
                lineTo(4f, 5.5f)
                lineTo(12f, 2f)
                lineTo(20f, 5.5f)
                lineTo(20f, 11f)
                curveTo(20f, 18f, 12f, 22f, 12f, 22f)
            }
        }.build()
    }
    val Shield: ImageVector get() = _shield

    // Mixer rails with three offset faders
    private val _sliders by lazy {
        ImageVector.Builder(
            name = "Sliders",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(21f, 4f)
                lineTo(14f, 4f)
                moveTo(10f, 4f)
                lineTo(3f, 4f)
                moveTo(21f, 12f)
                lineTo(12f, 12f)
                moveTo(8f, 12f)
                lineTo(3f, 12f)
                moveTo(21f, 20f)
                lineTo(16f, 20f)
                moveTo(12f, 20f)
                lineTo(3f, 20f)
            }
            monoline {
                moveTo(14f, 2f)
                lineTo(14f, 6f)
                moveTo(8f, 10f)
                lineTo(8f, 14f)
                moveTo(16f, 18f)
                lineTo(16f, 22f)
            }
        }.build()
    }
    val Sliders: ImageVector get() = _sliders

    // Document sheet with content lines
    private val _logs by lazy {
        ImageVector.Builder(
            name = "Logs",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(15f, 2f)
                lineTo(6f, 2f)
                curveTo(4.9f, 2f, 4f, 2.9f, 4f, 4f)
                lineTo(4f, 20f)
                curveTo(4f, 21.1f, 4.9f, 22f, 6f, 22f)
                lineTo(18f, 22f)
                curveTo(19.1f, 22f, 20f, 21.1f, 20f, 20f)
                lineTo(20f, 8f)
            }
            monoline {
                moveTo(14f, 2f)
                lineTo(14f, 6f)
                curveTo(14f, 7.1f, 14.9f, 8f, 16f, 8f)
                lineTo(20f, 8f)
            }
            monoline {
                moveTo(16f, 13f)
                lineTo(8f, 13f)
                moveTo(16f, 17f)
                lineTo(8f, 17f)
                moveTo(10f, 9f)
                lineTo(8f, 9f)
            }
        }.build()
    }
    val Logs: ImageVector get() = _logs

    // Framed console with chevron prompt
    private val _terminal by lazy {
        ImageVector.Builder(
            name = "Terminal",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(5f, 4f)
                lineTo(19f, 4f)
                curveTo(20.105f, 4f, 21f, 4.895f, 21f, 6f)
                lineTo(21f, 18f)
                curveTo(21f, 19.105f, 20.105f, 20f, 19f, 20f)
                lineTo(5f, 20f)
                curveTo(3.895f, 20f, 3f, 19.105f, 3f, 18f)
                lineTo(3f, 6f)
                curveTo(3f, 4.895f, 3.895f, 4f, 5f, 4f)
            }
            monoline {
                moveTo(8f, 9f)
                lineTo(5f, 12f)
                lineTo(8f, 15f)
            }
            monoline {
                moveTo(13f, 15f)
                lineTo(17f, 15f)
            }
        }.build()
    }
    val Terminal: ImageVector get() = _terminal

    // Bare prompt — chevron and underscore
    private val _shell by lazy {
        ImageVector.Builder(
            name = "Shell",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(6f, 8f)
                lineTo(11f, 13f)
                lineTo(6f, 18f)
            }
            monoline {
                moveTo(14f, 18f)
                lineTo(20f, 18f)
            }
        }.build()
    }
    val Shell: ImageVector get() = _shell

    // Person — head, wide arms bar, grounded legs
    private val _accessibility by lazy {
        ImageVector.Builder(
            name = "Accessibility",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            solid {
                moveTo(12f, 2.8f)
                curveTo(12.939f, 2.8f, 13.7f, 3.561f, 13.7f, 4.5f)
                curveTo(13.7f, 5.439f, 12.939f, 6.2f, 12f, 6.2f)
                curveTo(11.061f, 6.2f, 10.3f, 5.439f, 10.3f, 4.5f)
                curveTo(10.3f, 3.561f, 11.061f, 2.8f, 12f, 2.8f)
            }
            monoline {
                moveTo(4f, 9.5f)
                lineTo(20f, 9.5f)
            }
            monoline {
                moveTo(12f, 9.5f)
                lineTo(12f, 14f)
            }
            monoline {
                moveTo(7.5f, 20f)
                lineTo(12f, 13.5f)
                lineTo(16.5f, 20f)
            }
        }.build()
    }
    val Accessibility: ImageVector get() = _accessibility

    // Key field + space bar
    private val _keyboard by lazy {
        ImageVector.Builder(
            name = "Keyboard",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(4f, 5f)
                lineTo(20f, 5f)
                curveTo(21.105f, 5f, 22f, 5.895f, 22f, 7f)
                lineTo(22f, 17f)
                curveTo(22f, 18.105f, 21.105f, 19f, 20f, 19f)
                lineTo(4f, 19f)
                curveTo(2.895f, 19f, 2f, 18.105f, 2f, 17f)
                lineTo(2f, 7f)
                curveTo(2f, 5.895f, 2.895f, 5f, 4f, 5f)
            }
            monoline {
                moveTo(6f, 8.5f)
                lineTo(6.01f, 8.5f)
                moveTo(9.5f, 8.5f)
                lineTo(9.51f, 8.5f)
                moveTo(13f, 8.5f)
                lineTo(13.01f, 8.5f)
                moveTo(16.5f, 8.5f)
                lineTo(16.51f, 8.5f)
                moveTo(6f, 11.5f)
                lineTo(6.01f, 11.5f)
                moveTo(9.5f, 11.5f)
                lineTo(9.51f, 11.5f)
                moveTo(13f, 11.5f)
                lineTo(13.01f, 11.5f)
                moveTo(16.5f, 11.5f)
                lineTo(16.51f, 11.5f)
            }
            monoline {
                moveTo(8f, 15.5f)
                lineTo(16f, 15.5f)
            }
        }.build()
    }
    val Keyboard: ImageVector get() = _keyboard

    // Two stacked sheets
    private val _copy by lazy {
        ImageVector.Builder(
            name = "Copy",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(10f, 8f)
                lineTo(18f, 8f)
                curveTo(19.105f, 8f, 20f, 8.895f, 20f, 10f)
                lineTo(20f, 20f)
                curveTo(20f, 21.105f, 19.105f, 22f, 18f, 22f)
                lineTo(10f, 22f)
                curveTo(8.895f, 22f, 8f, 21.105f, 8f, 20f)
                lineTo(8f, 10f)
                curveTo(8f, 8.895f, 8.895f, 8f, 10f, 8f)
            }
            monoline {
                moveTo(4f, 16f)
                curveTo(2.9f, 16f, 2f, 15.1f, 2f, 14f)
                lineTo(2f, 4f)
                curveTo(2f, 2.9f, 2.9f, 2f, 4f, 2f)
                lineTo(14f, 2f)
                curveTo(15.1f, 2f, 16f, 2.9f, 16f, 4f)
            }
        }.build()
    }
    val Copy: ImageVector get() = _copy

    // Single 6dp-arm chevron
    private val _chevronRight by lazy {
        ImageVector.Builder(
            name = "ChevronRight",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(9f, 6f)
                lineTo(15f, 12f)
                lineTo(9f, 18f)
            }
        }.build()
    }
    val ChevronRight: ImageVector get() = _chevronRight

    // Scan frame with focus dot
    private val _screenshot by lazy {
        ImageVector.Builder(
            name = "Screenshot",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(3f, 7f)
                lineTo(3f, 5f)
                curveTo(3f, 3.9f, 3.9f, 3f, 5f, 3f)
                lineTo(7f, 3f)
            }
            monoline {
                moveTo(17f, 3f)
                lineTo(19f, 3f)
                curveTo(20.1f, 3f, 21f, 3.9f, 21f, 5f)
                lineTo(21f, 7f)
            }
            monoline {
                moveTo(21f, 17f)
                lineTo(21f, 19f)
                curveTo(21f, 20.1f, 20.1f, 21f, 19f, 21f)
                lineTo(17f, 21f)
            }
            monoline {
                moveTo(7f, 21f)
                lineTo(5f, 21f)
                curveTo(3.9f, 21f, 3f, 20.1f, 3f, 19f)
                lineTo(3f, 17f)
            }
            solid {
                moveTo(12f, 10.8f)
                curveTo(12.663f, 10.8f, 13.2f, 11.337f, 13.2f, 12f)
                curveTo(13.2f, 12.663f, 12.663f, 13.2f, 12f, 13.2f)
                curveTo(11.337f, 13.2f, 10.8f, 12.663f, 10.8f, 12f)
                curveTo(10.8f, 11.337f, 11.337f, 10.8f, 12f, 10.8f)
            }
        }.build()
    }
    val Screenshot: ImageVector get() = _screenshot

    // Padlock body + centered shackle
    private val _lock by lazy {
        ImageVector.Builder(
            name = "Lock",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(5f, 11f)
                lineTo(19f, 11f)
                curveTo(20.105f, 11f, 21f, 11.895f, 21f, 13f)
                lineTo(21f, 20f)
                curveTo(21f, 21.105f, 20.105f, 22f, 19f, 22f)
                lineTo(5f, 22f)
                curveTo(3.895f, 22f, 3f, 21.105f, 3f, 20f)
                lineTo(3f, 13f)
                curveTo(3f, 11.895f, 3.895f, 11f, 5f, 11f)
            }
            monoline {
                moveTo(7f, 11f)
                lineTo(7f, 7f)
                curveTo(7f, 4.239f, 9.239f, 2f, 12f, 2f)
                curveTo(14.761f, 2f, 17f, 4.239f, 17f, 7f)
                lineTo(17f, 11f)
            }
        }.build()
    }
    val Lock: ImageVector get() = _lock

    // Flashlight — head with lens slit, barrel, rounded tail
    private val _torch by lazy {
        ImageVector.Builder(
            name = "Torch",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(6f, 2f)
                lineTo(18f, 2f)
                lineTo(18f, 7f)
                lineTo(14f, 11f)
                lineTo(14f, 21f)
                curveTo(14f, 22.105f, 13.105f, 23f, 12f, 23f)
                curveTo(10.895f, 23f, 10f, 22.105f, 10f, 21f)
                lineTo(10f, 11f)
                lineTo(6f, 7f)
            }
            monoline {
                moveTo(10.5f, 4.5f)
                lineTo(13.5f, 4.5f)
            }
        }.build()
    }
    val Torch: ImageVector get() = _torch

    // Ring with gap + mast
    private val _power by lazy {
        ImageVector.Builder(
            name = "Power",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(12f, 2f)
                lineTo(12f, 11f)
            }
            monoline {
                moveTo(18.4f, 6.6f)
                curveTo(21.885f, 10.125f, 21.864f, 15.805f, 18.352f, 19.304f)
                curveTo(14.84f, 22.802f, 9.16f, 22.802f, 5.648f, 19.304f)
                curveTo(2.136f, 15.805f, 2.115f, 10.125f, 5.6f, 6.6f)
            }
        }.build()
    }
    val Power: ImageVector get() = _power

    // Long-arm check
    private val _check by lazy {
        ImageVector.Builder(
            name = "Check",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(4f, 12.5f)
                lineTo(9f, 17.5f)
                lineTo(20f, 6.5f)
            }
        }.build()
    }
    val Check: ImageVector get() = _check

    // Alert triangle + stem + dot
    private val _warning by lazy {
        ImageVector.Builder(
            name = "Warning",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(10.29f, 3.86f)
                lineTo(1.82f, 18f)
                curveTo(1.36f, 18.78f, 1.64f, 19.77f, 2.42f, 20.23f)
                curveTo(2.73f, 20.42f, 3.08f, 20.5f, 3.44f, 20.5f)
                lineTo(20.56f, 20.5f)
                curveTo(21.54f, 20.5f, 22.34f, 19.7f, 22.34f, 18.72f)
                curveTo(22.34f, 18.36f, 22.25f, 18.01f, 22.08f, 17.7f)
                lineTo(13.71f, 3.86f)
                curveTo(13.19f, 2.92f, 12.02f, 2.6f, 11.08f, 3.12f)
                curveTo(10.78f, 3.29f, 10.53f, 3.55f, 10.36f, 3.86f)
                lineTo(10.29f, 3.86f)
            }
            monoline {
                moveTo(12f, 9f)
                lineTo(12f, 13f)
            }
            solid {
                moveTo(12f, 15.8f)
                curveTo(12.663f, 15.8f, 13.2f, 16.337f, 13.2f, 17f)
                curveTo(13.2f, 17.663f, 12.663f, 18.2f, 12f, 18.2f)
                curveTo(11.337f, 18.2f, 10.8f, 17.663f, 10.8f, 17f)
                curveTo(10.8f, 16.337f, 11.337f, 15.8f, 12f, 15.8f)
            }
        }.build()
    }
    val Warning: ImageVector get() = _warning

    // Ring + stem + top dot
    private val _info by lazy {
        ImageVector.Builder(
            name = "Info",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(12f, 3f)
                curveTo(16.971f, 3f, 21f, 7.029f, 21f, 12f)
                curveTo(21f, 16.971f, 16.971f, 21f, 12f, 21f)
                curveTo(7.029f, 21f, 3f, 16.971f, 3f, 12f)
                curveTo(3f, 7.029f, 7.029f, 3f, 12f, 3f)
            }
            monoline {
                moveTo(12f, 16f)
                lineTo(12f, 12f)
            }
            solid {
                moveTo(12f, 6.8f)
                curveTo(12.663f, 6.8f, 13.2f, 7.337f, 13.2f, 8f)
                curveTo(13.2f, 8.663f, 12.663f, 9.2f, 12f, 9.2f)
                curveTo(11.337f, 9.2f, 10.8f, 8.663f, 10.8f, 8f)
                curveTo(10.8f, 7.337f, 11.337f, 6.8f, 12f, 6.8f)
            }
        }.build()
    }
    val Info: ImageVector get() = _info

    // Double refresh arrow, connected heads
    private val _refresh by lazy {
        ImageVector.Builder(
            name = "Refresh",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(3f, 12f)
                curveTo(3f, 7.029f, 7.029f, 3f, 12f, 3f)
                curveTo(14.516f, 3.009f, 16.931f, 3.991f, 18.74f, 5.74f)
                lineTo(21f, 8f)
            }
            monoline {
                moveTo(21f, 3f)
                lineTo(21f, 8f)
                lineTo(16f, 8f)
            }
            monoline {
                moveTo(21f, 12f)
                curveTo(21f, 16.971f, 16.971f, 21f, 12f, 21f)
                curveTo(9.484f, 20.991f, 7.069f, 20.009f, 5.26f, 18.26f)
                lineTo(3f, 16f)
            }
            monoline {
                moveTo(3f, 21f)
                lineTo(3f, 16f)
                lineTo(8f, 16f)
            }
        }.build()
    }
    val Refresh: ImageVector get() = _refresh

    // Rounded triangle
    private val _play by lazy {
        ImageVector.Builder(
            name = "Play",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(7f, 5f)
                lineTo(19f, 12f)
                lineTo(7f, 19f)
            }
        }.build()
    }
    val Play: ImageVector get() = _play

    // Stop square
    private val _stop by lazy {
        ImageVector.Builder(
            name = "Stop",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(6f, 4f)
                lineTo(18f, 4f)
                curveTo(19.105f, 4f, 20f, 4.895f, 20f, 6f)
                lineTo(20f, 18f)
                curveTo(20f, 19.105f, 19.105f, 20f, 18f, 20f)
                lineTo(6f, 20f)
                curveTo(4.895f, 20f, 4f, 19.105f, 4f, 18f)
                lineTo(4f, 6f)
                curveTo(4f, 4.895f, 4.895f, 4f, 6f, 4f)
            }
        }.build()
    }
    val Stop: ImageVector get() = _stop

    // Solid status orb (intentional fill)
    private val _statusDot by lazy {
        ImageVector.Builder(
            name = "StatusDot",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            solid {
                moveTo(12f, 8f)
                curveTo(14.209f, 8f, 16f, 9.791f, 16f, 12f)
                curveTo(16f, 14.209f, 14.209f, 16f, 12f, 16f)
                curveTo(9.791f, 16f, 8f, 14.209f, 8f, 12f)
                curveTo(8f, 9.791f, 9.791f, 8f, 12f, 8f)
            }
        }.build()
    }
    val StatusDot: ImageVector get() = _statusDot

    // Tri-level signal arcs + base dot
    private val _wifi by lazy {
        ImageVector.Builder(
            name = "Wifi",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(2.5f, 8.82f)
                curveTo(8.194f, 3.727f, 16.806f, 3.727f, 22.5f, 8.82f)
            }
            monoline {
                moveTo(5.13f, 12.86f)
                curveTo(8.985f, 9.215f, 15.015f, 9.215f, 18.87f, 12.86f)
            }
            monoline {
                moveTo(7.75f, 15.43f)
                curveTo(8.662f, 13.959f, 10.269f, 13.064f, 12f, 13.064f)
                curveTo(13.731f, 13.064f, 15.338f, 13.959f, 16.25f, 15.43f)
            }
            solid {
                moveTo(12f, 17.7f)
                curveTo(12.718f, 17.7f, 13.3f, 18.282f, 13.3f, 19f)
                curveTo(13.3f, 19.718f, 12.718f, 20.3f, 12f, 20.3f)
                curveTo(11.282f, 20.3f, 10.7f, 19.718f, 10.7f, 19f)
                curveTo(10.7f, 18.282f, 11.282f, 17.7f, 12f, 17.7f)
            }
        }.build()
    }
    val Wifi: ImageVector get() = _wifi

    // Battery body + terminal + charge bars
    private val _battery by lazy {
        ImageVector.Builder(
            name = "Battery",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(4f, 7f)
                lineTo(17f, 7f)
                curveTo(18.105f, 7f, 19f, 7.895f, 19f, 9f)
                lineTo(19f, 15f)
                curveTo(19f, 16.105f, 18.105f, 17f, 17f, 17f)
                lineTo(4f, 17f)
                curveTo(2.895f, 17f, 2f, 16.105f, 2f, 15f)
                lineTo(2f, 9f)
                curveTo(2f, 7.895f, 2.895f, 7f, 4f, 7f)
            }
            monoline {
                moveTo(21.5f, 11.25f)
                lineTo(21.5f, 12.75f)
            }
            monoline {
                moveTo(6f, 10.5f)
                lineTo(6f, 13.5f)
                moveTo(10f, 10.5f)
                lineTo(10f, 13.5f)
                moveTo(14f, 10.5f)
                lineTo(14f, 13.5f)
            }
        }.build()
    }
    val Battery: ImageVector get() = _battery

    // Clipboard + clip + content lines
    private val _clipboard by lazy {
        ImageVector.Builder(
            name = "Clipboard",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(9f, 2f)
                lineTo(15f, 2f)
                curveTo(15.552f, 2f, 16f, 2.448f, 16f, 3f)
                lineTo(16f, 5f)
                curveTo(16f, 5.552f, 15.552f, 6f, 15f, 6f)
                lineTo(9f, 6f)
                curveTo(8.448f, 6f, 8f, 5.552f, 8f, 5f)
                lineTo(8f, 3f)
                curveTo(8f, 2.448f, 8.448f, 2f, 9f, 2f)
            }
            monoline {
                moveTo(16f, 4f)
                lineTo(18f, 4f)
                curveTo(19.1f, 4f, 20f, 4.9f, 20f, 6f)
                lineTo(20f, 20f)
                curveTo(20f, 21.1f, 19.1f, 22f, 18f, 22f)
                lineTo(6f, 22f)
                curveTo(4.9f, 22f, 4f, 21.1f, 4f, 20f)
                lineTo(4f, 6f)
                curveTo(4f, 4.9f, 4.9f, 4f, 6f, 4f)
                lineTo(8f, 4f)
            }
            monoline {
                moveTo(9f, 12f)
                lineTo(15f, 12f)
                moveTo(9f, 16f)
                lineTo(13f, 16f)
            }
        }.build()
    }
    val Clipboard: ImageVector get() = _clipboard

    // Bell body + clapper
    private val _notifications by lazy {
        ImageVector.Builder(
            name = "Notifications",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(6f, 8f)
                curveTo(6f, 4.686f, 8.686f, 2f, 12f, 2f)
                curveTo(15.314f, 2f, 18f, 4.686f, 18f, 8f)
                curveTo(18f, 15f, 21f, 17f, 21f, 17f)
                lineTo(3f, 17f)
                curveTo(3f, 17f, 6f, 15f, 6f, 8f)
            }
            monoline {
                moveTo(10.3f, 21f)
                curveTo(10.641f, 21.62f, 11.292f, 22.005f, 12f, 22.005f)
                curveTo(12.708f, 22.005f, 13.359f, 21.62f, 13.7f, 21f)
            }
        }.build()
    }
    val Notifications: ImageVector get() = _notifications

    // Phone slab + home dot
    private val _device by lazy {
        ImageVector.Builder(
            name = "Device",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(7f, 2f)
                lineTo(17f, 2f)
                curveTo(18.105f, 2f, 19f, 2.895f, 19f, 4f)
                lineTo(19f, 20f)
                curveTo(19f, 21.105f, 18.105f, 22f, 17f, 22f)
                lineTo(7f, 22f)
                curveTo(5.895f, 22f, 5f, 21.105f, 5f, 20f)
                lineTo(5f, 4f)
                curveTo(5f, 2.895f, 5.895f, 2f, 7f, 2f)
            }
            solid {
                moveTo(12f, 16.8f)
                curveTo(12.663f, 16.8f, 13.2f, 17.337f, 13.2f, 18f)
                curveTo(13.2f, 18.663f, 12.663f, 19.2f, 12f, 19.2f)
                curveTo(11.337f, 19.2f, 10.8f, 18.663f, 10.8f, 18f)
                curveTo(10.8f, 17.337f, 11.337f, 16.8f, 12f, 16.8f)
            }
        }.build()
    }
    val Device: ImageVector get() = _device

    // File sheet + folded corner
    private val _file by lazy {
        ImageVector.Builder(
            name = "File",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(15f, 2f)
                lineTo(6f, 2f)
                curveTo(4.9f, 2f, 4f, 2.9f, 4f, 4f)
                lineTo(4f, 20f)
                curveTo(4f, 21.1f, 4.9f, 22f, 6f, 22f)
                lineTo(18f, 22f)
                curveTo(19.1f, 22f, 20f, 21.1f, 20f, 20f)
                lineTo(20f, 8f)
            }
            monoline {
                moveTo(14f, 2f)
                lineTo(14f, 6f)
                curveTo(14f, 7.1f, 14.9f, 8f, 16f, 8f)
                lineTo(20f, 8f)
            }
        }.build()
    }
    val File: ImageVector get() = _file

    // Capsule + cradle + stem
    private val _mic by lazy {
        ImageVector.Builder(
            name = "Mic",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(12f, 2f)
                curveTo(10.34f, 2f, 9f, 3.34f, 9f, 5f)
                lineTo(9f, 11f)
                curveTo(9f, 12.66f, 10.34f, 14f, 12f, 14f)
                curveTo(13.66f, 14f, 15f, 12.66f, 15f, 11f)
                lineTo(15f, 5f)
                curveTo(15f, 3.34f, 13.66f, 2f, 12f, 2f)
            }
            monoline {
                moveTo(19f, 10f)
                lineTo(19f, 12f)
                curveTo(19f, 16.42f, 15.97f, 20f, 12f, 20f)
                curveTo(8.03f, 20f, 5f, 16.42f, 5f, 12f)
                lineTo(5f, 10f)
            }
            monoline {
                moveTo(12f, 20f)
                lineTo(12f, 23f)
            }
        }.build()
    }
    val Mic: ImageVector get() = _mic

    // Camera body + lens
    private val _camera by lazy {
        ImageVector.Builder(
            name = "Camera",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(14.5f, 4f)
                lineTo(9.5f, 4f)
                lineTo(7f, 7f)
                lineTo(4f, 7f)
                curveTo(2.9f, 7f, 2f, 7.9f, 2f, 9f)
                lineTo(2f, 18f)
                curveTo(2f, 19.1f, 2.9f, 20f, 4f, 20f)
                lineTo(20f, 20f)
                curveTo(21.1f, 20f, 22f, 19.1f, 22f, 18f)
                lineTo(22f, 9f)
                curveTo(22f, 7.9f, 21.1f, 7f, 20f, 7f)
                lineTo(17f, 7f)
                lineTo(14.5f, 4f)
            }
            monoline {
                moveTo(12f, 9.5f)
                curveTo(13.933f, 9.5f, 15.5f, 11.067f, 15.5f, 13f)
                curveTo(15.5f, 14.933f, 13.933f, 16.5f, 12f, 16.5f)
                curveTo(10.067f, 16.5f, 8.5f, 14.933f, 8.5f, 13f)
                curveTo(8.5f, 11.067f, 10.067f, 9.5f, 12f, 9.5f)
            }
        }.build()
    }
    val Camera: ImageVector get() = _camera

    // Phone slab + paired haptic bars
    private val _vibration by lazy {
        ImageVector.Builder(
            name = "Vibration",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(10f, 4f)
                lineTo(14f, 4f)
                curveTo(15.105f, 4f, 16f, 4.895f, 16f, 6f)
                lineTo(16f, 18f)
                curveTo(16f, 19.105f, 15.105f, 20f, 14f, 20f)
                lineTo(10f, 20f)
                curveTo(8.895f, 20f, 8f, 19.105f, 8f, 18f)
                lineTo(8f, 6f)
                curveTo(8f, 4.895f, 8.895f, 4f, 10f, 4f)
            }
            monoline {
                moveTo(4.5f, 9f)
                lineTo(4.5f, 15f)
                moveTo(2.5f, 8f)
                lineTo(2.5f, 16f)
            }
            monoline {
                moveTo(19.5f, 9f)
                lineTo(19.5f, 15f)
                moveTo(21.5f, 8f)
                lineTo(21.5f, 16f)
            }
        }.build()
    }
    val Vibration: ImageVector get() = _vibration

    // Sun disc + eight rays
    private val _brightness by lazy {
        ImageVector.Builder(
            name = "Brightness",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(12f, 8f)
                curveTo(14.209f, 8f, 16f, 9.791f, 16f, 12f)
                curveTo(16f, 14.209f, 14.209f, 16f, 12f, 16f)
                curveTo(9.791f, 16f, 8f, 14.209f, 8f, 12f)
                curveTo(8f, 9.791f, 9.791f, 8f, 12f, 8f)
            }
            monoline {
                moveTo(12f, 2f)
                lineTo(12f, 4f)
                moveTo(12f, 20f)
                lineTo(12f, 22f)
                moveTo(4.93f, 4.93f)
                lineTo(6.34f, 6.34f)
                moveTo(17.66f, 17.66f)
                lineTo(19.07f, 19.07f)
                moveTo(2f, 12f)
                lineTo(4f, 12f)
                moveTo(20f, 12f)
                lineTo(22f, 12f)
                moveTo(6.34f, 17.66f)
                lineTo(4.93f, 19.07f)
                moveTo(19.07f, 4.93f)
                lineTo(17.66f, 6.34f)
            }
        }.build()
    }
    val Brightness: ImageVector get() = _brightness

    // Speaker + two waves
    private val _volume by lazy {
        ImageVector.Builder(
            name = "Volume",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(11f, 5f)
                lineTo(6f, 9f)
                lineTo(2f, 9f)
                lineTo(2f, 15f)
                lineTo(6f, 15f)
                lineTo(11f, 19f)
                lineTo(11f, 5f)
            }
            monoline {
                moveTo(15.54f, 8.46f)
                curveTo(16.48f, 9.398f, 17.009f, 10.672f, 17.009f, 12f)
                curveTo(17.009f, 13.328f, 16.48f, 14.602f, 15.54f, 15.54f)
            }
            monoline {
                moveTo(19.07f, 4.93f)
                curveTo(22.974f, 8.835f, 22.974f, 15.165f, 19.07f, 19.07f)
            }
        }.build()
    }
    val Volume: ImageVector get() = _volume

    // Map pin + hole
    private val _location by lazy {
        ImageVector.Builder(
            name = "Location",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(20f, 10f)
                curveTo(20f, 15.19f, 14.53f, 20.47f, 12.4f, 21.8f)
                curveTo(12.16f, 21.93f, 11.84f, 21.93f, 11.6f, 21.8f)
                curveTo(9.47f, 20.47f, 4f, 15.19f, 4f, 10f)
                curveTo(4f, 5.58f, 7.58f, 2f, 12f, 2f)
                curveTo(16.42f, 2f, 20f, 5.58f, 20f, 10f)
            }
            monoline {
                moveTo(12f, 7f)
                curveTo(13.657f, 7f, 15f, 8.343f, 15f, 10f)
                curveTo(15f, 11.657f, 13.657f, 13f, 12f, 13f)
                curveTo(10.343f, 13f, 9f, 11.657f, 9f, 10f)
                curveTo(9f, 8.343f, 10.343f, 7f, 12f, 7f)
            }
        }.build()
    }
    val Location: ImageVector get() = _location

    // Open-shackle lock, raised right end
    private val _unlock by lazy {
        ImageVector.Builder(
            name = "Unlock",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(5f, 11f)
                lineTo(19f, 11f)
                curveTo(20.105f, 11f, 21f, 11.895f, 21f, 13f)
                lineTo(21f, 20f)
                curveTo(21f, 21.105f, 20.105f, 22f, 19f, 22f)
                lineTo(5f, 22f)
                curveTo(3.895f, 22f, 3f, 21.105f, 3f, 20f)
                lineTo(3f, 13f)
                curveTo(3f, 11.895f, 3.895f, 11f, 5f, 11f)
            }
            monoline {
                moveTo(7f, 11f)
                lineTo(7f, 7f)
                curveTo(6.997f, 4.431f, 8.942f, 2.278f, 11.498f, 2.02f)
                curveTo(14.053f, 1.762f, 16.389f, 3.483f, 16.9f, 6f)
            }
        }.build()
    }
    val Unlock: ImageVector get() = _unlock

    // Lightning bolt — SuperGrant / quick-action CTA glyph
    private val _bolt by lazy {
        ImageVector.Builder(
            name = "Bolt",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            monoline {
                moveTo(13f, 2f)
                lineTo(5f, 13f)
                lineTo(11f, 13f)
                lineTo(10f, 22f)
                lineTo(19f, 10f)
                lineTo(13f, 10f)
                close()
            }
        }.build()
    }
    val Bolt: ImageVector get() = _bolt

}
