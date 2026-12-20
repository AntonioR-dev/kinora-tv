package it.homecinema.tv.ui.profile

import android.graphics.BlurMaskFilter
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.cos
import kotlin.math.sin

// The 12 avatar glyphs, drawn in a 100 x 100 box (the colored disc is the whole box).
// Shapes and numbers come from the approved mockup renderer (docs/reference/mockups/src/avatars.swift).

private val White = Color(0xFFFFFFFF)
private val Ink = Color(0xE01C1C1E)
private val Pupil = Color(0xFF1C1C1E)
private val Blush = Color(0x73FF5C7A)
private val Nose = Color(0xFFFF5C7A)
private val Amber = Color(0xFFFFB020)
private val Red = Color(0xFFFF453A)
private val PenguinBlack = Color(0xFF232326)

/** [tint] is the disc's dark stop; [shade] is white mixed 22% with it. */
private class Tones(val tint: Color, val shade: Color)

private fun tonesOf(colors: AvatarColors): Tones {
    fun mix(shift: Int): Int = (255 + (((colors.bottom shr shift) and 255) - 255) * 0.22f).toInt()
    return Tones(tint = rgb(colors.bottom), shade = Color(mix(16), mix(8), mix(0)))
}

internal fun rgb(value: Int): Color = Color(0xFF000000 or value.toLong())

/** Draws [id] filling this scope (which must be square); an unknown id draws nothing. */
internal fun DrawScope.drawAvatarGlyph(id: String, colors: AvatarColors) {
    val t = tonesOf(colors)
    scale(size.minDimension / 100f, pivot = Offset.Zero) {
        when (id) {
            "popcorn" -> popcorn(t)
            "clapper" -> clapper(t)
            "reel" -> reel(t)
            "cat" -> cat(t)
            "fox" -> fox(t)
            "owl" -> owl(t)
            "panda" -> panda()
            "penguin" -> penguin()
            "bear" -> bear(t)
            "robot" -> robot(t)
            "alien" -> alien()
            "rocket" -> rocket(t)
        }
    }
}

/** A blurred software copy of the glyph's silhouette, drawn under it as its soft shadow. */
internal fun glyphShadow(glyph: android.graphics.Bitmap, blurPx: Float): Pair<android.graphics.Bitmap, Offset> {
    val paint = android.graphics.Paint().apply { maskFilter = BlurMaskFilter(blurPx.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL) }
    val offset = IntArray(2)
    val alpha = glyph.extractAlpha(paint, offset)
    return alpha to Offset(offset[0].toFloat(), offset[1].toFloat())
}

private fun shape(build: Path.() -> Unit): Path = Path().apply(build)

private fun polygon(vararg points: Float): Path = shape {
    moveTo(points[0], points[1])
    for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
    close()
}

private fun DrawScope.fill(path: Path, color: Color) = drawPath(path, color)

private fun DrawScope.line(path: Path, color: Color, width: Float, cap: StrokeCap = StrokeCap.Round) =
    drawPath(path, color, style = Stroke(width, cap = cap, join = StrokeJoin.Round))

private fun DrawScope.oval(cx: Float, cy: Float, rx: Float, ry: Float, color: Color) =
    drawOval(color, Offset(cx - rx, cy - ry), Size(2 * rx, 2 * ry))

private fun DrawScope.disc(cx: Float, cy: Float, r: Float, color: Color) = oval(cx, cy, r, r, color)

private fun DrawScope.box(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Color) {
    val r = minOf(radius, w / 2, h / 2)
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(r, r))
}

/** Draws [body] and its reflection around the vertical middle. */
private inline fun DrawScope.mirror(body: DrawScope.() -> Unit) {
    body()
    scale(-1f, 1f, pivot = Offset(50f, 50f)) { body() }
}

private fun DrawScope.eye(x: Float, y: Float, rx: Float, ry: Float) {
    oval(x, y, rx, ry, Ink)
    disc(x + rx * 0.32f, y - ry * 0.35f, rx * 0.34f, White)
}

/** Two-lobed mouth under a nose. */
private fun DrawScope.smile(x: Float, y: Float, w: Float, d: Float) = line(
    shape {
        moveTo(x - w, y)
        quadraticTo(x - w / 2, y + d, x, y - 0.5f)
        quadraticTo(x + w / 2, y + d, x + w, y)
    },
    Ink, 2f,
)

private class Kernel(val x: Float, val y: Float, val r: Float, val color: Color)

private fun DrawScope.popcorn(t: Tones) {
    val cream = Color(0xFFFFF1C2)
    val butter = Color(0xFFFFD66B)
    listOf(
        Kernel(33f, 41f, 8.5f, butter), Kernel(67f, 41f, 8.5f, butter), Kernel(40f, 32f, 9f, cream),
        Kernel(60f, 31f, 9f, butter), Kernel(50f, 24f, 9f, cream), Kernel(50f, 36f, 10f, White),
        Kernel(41f, 43f, 8f, White), Kernel(59f, 43f, 8f, cream),
    ).forEach { k ->
        // Each kernel: three round lobes with a thin warm outline.
        val lobes = listOf(
            Offset(k.x - k.r * 0.42f, k.y + k.r * 0.2f),
            Offset(k.x + k.r * 0.42f, k.y + k.r * 0.2f),
            Offset(k.x, k.y - k.r * 0.38f),
        )
        lobes.forEach { disc(it.x, it.y, k.r * 0.62f + 1.1f, Color(0xBFC98A1B)) }
        lobes.forEach { disc(it.x, it.y, k.r * 0.62f, k.color) }
    }
    val bucket = polygon(27f, 46f, 73f, 46f, 65.5f, 80f, 34.5f, 80f)
    fill(bucket, White)
    clipPath(bucket) {
        fill(polygon(32f, 46f, 39.5f, 46f, 42.5f, 80f, 37.8f, 80f), t.tint)
        fill(polygon(46f, 46f, 54f, 46f, 53f, 80f, 47f, 80f), t.tint)
        fill(polygon(60.5f, 46f, 68f, 46f, 62.2f, 80f, 57.5f, 80f), t.tint)
    }
    box(25f, 45f, 50f, 6f, 3f, White)
    box(27f, 50.5f, 46f, 1.6f, 0.8f, Color(0x24000000))
}

private fun DrawScope.clapper(t: Tones) {
    box(23f, 43f, 54f, 36f, 5f, White)
    box(23f, 43f, 54f, 11f, 0f, Ink)
    clipRect(23f, 43f, 77f, 54f) {
        for (i in 0 until 4) {
            val x = 27f + i * 15f
            fill(polygon(x, 43f, x + 7, 43f, x + 1, 54f, x - 6, 54f), White)
        }
    }
    // The top bar, open.
    translate(24f, 42f) {
        rotate(-15f, pivot = Offset.Zero) {
            val bar = shape { addRoundRect(RoundRect(-1f, -11.5f, 54f, 0f, CornerRadius(3f, 3f))) }
            fill(bar, Ink)
            clipPath(bar) {
                for (i in 0 until 4) {
                    val x = 4f + i * 15f
                    fill(polygon(x, -12f, x + 7, -12f, x + 13, 0f, x + 6, 0f), White)
                }
            }
        }
    }
    disc(26.5f, 43f, 3f, t.shade)
    disc(26.5f, 43f, 1.2f, Ink)
    val play = polygon(44f, 59.5f, 59f, 66.5f, 44f, 73.5f)
    fill(play, t.tint)
    line(play, t.tint, 2.5f)
}

private fun DrawScope.reel(t: Tones) {
    line(shape { moveTo(48f, 76f); cubicTo(62f, 80f, 70f, 64f, 83f, 70f) }, t.shade, 9f, StrokeCap.Butt)
    for (s in floatArrayOf(0.25f, 0.5f, 0.75f)) {
        val u = 1 - s
        val x = u * u * u * 48 + 3 * u * u * s * 62 + 3 * u * s * s * 70 + s * s * s * 83
        val y = u * u * u * 76 + 3 * u * u * s * 80 + 3 * u * s * s * 64 + s * s * s * 70
        box(x - 1.6f, y - 1.6f, 3.2f, 3.2f, 0.8f, t.tint)
    }
    disc(48f, 47f, 31f, White)
    for (i in 0 until 5) {
        val a = (i * 2 * Math.PI / 5 - Math.PI / 2).toFloat()
        disc(48 + 17.5f * cos(a), 47 + 17.5f * sin(a), 8.6f, t.tint)
    }
    disc(48f, 47f, 6f, t.shade)
    disc(48f, 47f, 2.6f, Ink)
}

private fun DrawScope.cat(t: Tones) {
    mirror {
        fill(
            shape {
                moveTo(23f, 52f); lineTo(24.5f, 23f); quadraticTo(25.5f, 19f, 29f, 21.5f); lineTo(46f, 36f); close()
            },
            White,
        )
        fill(polygon(27.5f, 44f, 28.5f, 27f, 40f, 37f), Blush)
    }
    oval(50f, 56f, 30f, 25f, White)
    box(41.3f, 31.5f, 3.4f, 7f, 1.7f, t.shade)
    box(48.3f, 31.5f, 3.4f, 9.5f, 1.7f, t.shade)
    box(55.3f, 31.5f, 3.4f, 7f, 1.7f, t.shade)
    eye(38.5f, 53f, 4.4f, 5.8f)
    eye(61.5f, 53f, 4.4f, 5.8f)
    fill(
        shape {
            moveTo(46.3f, 61f); quadraticTo(50f, 59.5f, 53.7f, 61f); quadraticTo(50f, 69f, 46.3f, 61f); close()
        },
        Nose,
    )
    smile(50f, 67.5f, 6.5f, 5f)
    mirror {
        line(shape { moveTo(29f, 63f); lineTo(14f, 60f) }, White, 1.8f)
        line(shape { moveTo(29f, 68f); lineTo(15f, 70f) }, White, 1.8f)
        oval(30f, 64.5f, 4.5f, 3f, Blush)
    }
}

private fun DrawScope.fox(t: Tones) {
    mirror {
        val ear = shape {
            moveTo(20f, 52f); quadraticTo(17f, 28f, 21f, 16f); quadraticTo(36f, 22f, 46f, 37f); close()
        }
        fill(ear, t.shade)
        clipPath(ear) { fill(polygon(10f, 8f, 40f, 8f, 38f, 23f, 16f, 29f), Ink) }
        fill(
            shape {
                moveTo(24f, 41f); quadraticTo(22.5f, 32f, 23.5f, 26.5f); quadraticTo(32f, 28.5f, 37.5f, 36f); close()
            },
            Color(0x381C1C1E),
        )
    }
    val head = shape {
        moveTo(50f, 31f)
        cubicTo(68f, 31f, 77f, 40f, 80f, 50f)
        lineTo(85f, 61f)
        cubicTo(72f, 63f, 60f, 84f, 50f, 84f)
        cubicTo(40f, 84f, 28f, 63f, 15f, 61f)
        lineTo(20f, 50f)
        cubicTo(23f, 40f, 32f, 31f, 50f, 31f)
        close()
    }
    fill(head, t.shade)
    clipPath(head) {
        fill(
            shape {
                moveTo(5f, 60f)
                cubicTo(25f, 46f, 43f, 50f, 50f, 63f)
                cubicTo(57f, 50f, 75f, 46f, 95f, 60f)
                lineTo(95f, 95f)
                lineTo(5f, 95f)
                close()
            },
            White,
        )
    }
    mirror { line(shape { moveTo(32f, 52f); quadraticTo(37f, 45.5f, 42f, 52f) }, Ink, 2.8f) }
    oval(50f, 76f, 6f, 4.6f, Ink)
    disc(52f, 74.4f, 1.3f, White)
    mirror { oval(29f, 63f, 4.6f, 3f, Blush) }
}

private fun DrawScope.owl(t: Tones) {
    mirror {
        fill(
            shape {
                moveTo(25f, 40f); quadraticTo(24f, 26f, 23f, 18f); quadraticTo(36f, 21f, 46f, 27f); close()
            },
            White,
        )
    }
    val body = shape {
        moveTo(50f, 23f)
        cubicTo(70f, 23f, 78f, 36f, 78f, 54f)
        cubicTo(78f, 73f, 66f, 83f, 50f, 83f)
        cubicTo(34f, 83f, 22f, 73f, 22f, 54f)
        cubicTo(22f, 36f, 30f, 23f, 50f, 23f)
        close()
    }
    fill(body, White)
    clipPath(body) { mirror { oval(19f, 68f, 12f, 19f, t.shade) } }
    mirror {
        disc(37.5f, 45f, 13.5f, t.shade)
        disc(38f, 45.5f, 8f, Ink)
        disc(40.8f, 42.6f, 2.8f, White)
    }
    fill(
        shape {
            moveTo(45f, 54f)
            quadraticTo(50f, 51.5f, 55f, 54f)
            quadraticTo(54f, 60f, 50f, 64f)
            quadraticTo(46f, 60f, 45f, 54f)
            close()
        },
        Amber,
    )
    for ((x, y) in listOf(43f to 68f, 57f to 68f, 50f to 74f)) {
        line(shape { moveTo(x - 4, y); quadraticTo(x, y + 5, x + 4, y) }, t.shade, 2.4f)
    }
}

private fun DrawScope.panda() {
    mirror { disc(26.5f, 32f, 12f, Ink) }
    oval(50f, 55f, 31f, 27.5f, White)
    mirror {
        rotate(40f, pivot = Offset(37.5f, 53f)) { oval(37.5f, 53f, 8f, 11.5f, Ink) }
        disc(39f, 51.5f, 3.6f, White)
        disc(39.6f, 52f, 2.1f, Pupil)
        disc(40.4f, 51.2f, 0.8f, White)
        oval(28.5f, 66f, 4.5f, 3f, Blush)
    }
    oval(50f, 64.5f, 5.4f, 3.8f, Ink)
    line(shape { moveTo(50f, 68f); lineTo(50f, 71f) }, Ink, 2f)
    smile(50f, 71.5f, 6f, 5f)
}

private fun DrawScope.penguin() {
    val body = shape {
        moveTo(50f, 20f)
        cubicTo(69f, 20f, 77f, 34f, 77f, 53f)
        cubicTo(77f, 73f, 67f, 84f, 50f, 84f)
        cubicTo(33f, 84f, 23f, 73f, 23f, 53f)
        cubicTo(23f, 34f, 31f, 20f, 50f, 20f)
        close()
    }
    mirror {
        fill(
            shape {
                moveTo(27f, 52f); quadraticTo(17f, 57f, 15f, 70f); quadraticTo(20f, 73f, 29f, 68f); close()
            },
            PenguinBlack,
        )
    }
    fill(body, PenguinBlack)
    line(body, Color(0x38FFFFFF), 1.2f)
    fill(
        shape {
            moveTo(50f, 41f)
            cubicTo(44f, 30f, 29f, 33f, 29f, 47f)
            cubicTo(29f, 66f, 32f, 80f, 50f, 80f)
            cubicTo(68f, 80f, 71f, 66f, 71f, 47f)
            cubicTo(71f, 33f, 56f, 30f, 50f, 41f)
            close()
        },
        White,
    )
    mirror {
        eye(40f, 48f, 3.8f, 4.8f)
        oval(35f, 58f, 4.5f, 3f, Blush)
    }
    fill(
        shape {
            moveTo(42f, 56f)
            quadraticTo(50f, 51f, 58f, 56f)
            quadraticTo(56f, 63f, 50f, 65f)
            quadraticTo(44f, 63f, 42f, 56f)
            close()
        },
        Amber,
    )
    line(shape { moveTo(43.5f, 57.5f); quadraticTo(50f, 60f, 56.5f, 57.5f) }, Color(0xFFC46A00), 1.4f)
}

private fun DrawScope.bear(t: Tones) {
    mirror {
        disc(27.5f, 33f, 12.5f, White)
        disc(28f, 33.5f, 6.5f, t.shade)
    }
    oval(50f, 55f, 30f, 28f, White)
    oval(50f, 67f, 15.5f, 12.5f, t.shade)
    eye(38f, 51f, 3.8f, 4.6f)
    eye(62f, 51f, 3.8f, 4.6f)
    oval(50f, 62f, 6.6f, 4.6f, Ink)
    disc(52.2f, 60.6f, 1.3f, White)
    line(shape { moveTo(50f, 66f); lineTo(50f, 70f) }, Ink, 2f)
    smile(50f, 70.5f, 5.5f, 4.5f)
    mirror { oval(28.5f, 62f, 4.8f, 3.2f, Blush) }
}

private fun DrawScope.robot(t: Tones) {
    line(shape { moveTo(50f, 33f); lineTo(50f, 21f) }, White, 3.4f)
    disc(50f, 19f, 6f, Amber)
    disc(51.8f, 17.2f, 1.8f, White)
    mirror { box(15.5f, 47f, 8f, 19f, 3.5f, t.shade) }
    box(22f, 31f, 56f, 50f, 13f, White)
    box(27.5f, 38f, 45f, 24f, 9f, Ink)
    mirror {
        box(33.5f, 43.5f, 11.5f, 12.5f, 3.5f, Color(0xFF64D2FF))
        box(40.2f, 45.3f, 3f, 3f, 1f, White)
    }
    box(37f, 67.5f, 26f, 7.5f, 3.7f, t.shade)
    for (x in floatArrayOf(43.5f, 50f, 56.5f)) box(x - 0.9f, 68.5f, 1.8f, 5.5f, 0.9f, t.tint)
}

private fun DrawScope.alien() {
    mirror {
        line(shape { moveTo(37f, 28f); quadraticTo(30f, 24f, 29f, 16f) }, White, 2.8f)
        disc(28.5f, 15f, 4.5f, Color(0xFFB8FF6A))
    }
    fill(
        shape {
            moveTo(50f, 22f)
            cubicTo(70f, 22f, 82f, 33f, 82f, 49f)
            cubicTo(82f, 64f, 61f, 85f, 50f, 85f)
            cubicTo(39f, 85f, 18f, 64f, 18f, 49f)
            cubicTo(18f, 33f, 30f, 22f, 50f, 22f)
            close()
        },
        White,
    )
    mirror {
        rotate(38f, pivot = Offset(35.5f, 52f)) {
            fill(
                shape {
                    moveTo(22f, 52f)
                    cubicTo(26.5f, 39f, 44.5f, 42f, 49f, 52f)
                    cubicTo(44.5f, 63f, 26.5f, 63f, 22f, 52f)
                    close()
                },
                Ink,
            )
        }
        disc(38.5f, 48.5f, 3f, White)
        disc(34.5f, 53f, 1.3f, White)
    }
    line(shape { moveTo(44f, 71f); quadraticTo(50f, 77f, 56f, 71f) }, Ink, 2.2f)
}

private fun DrawScope.rocket(t: Tones) {
    rotate(40f, pivot = Offset(50f, 50f)) {
        fill(shape { moveTo(42f, 70f); quadraticTo(38f, 82f, 50f, 93f); quadraticTo(62f, 82f, 58f, 70f); close() }, Amber)
        fill(
            shape { moveTo(45.5f, 70f); quadraticTo(44f, 77f, 50f, 83f); quadraticTo(56f, 77f, 54.5f, 70f); close() },
            Color(0xFFFFE45C),
        )
        mirror { fill(shape { moveTo(39f, 50f); quadraticTo(25f, 58f, 25f, 75f); lineTo(40f, 68f); close() }, Red) }
        fill(
            shape {
                moveTo(50f, 11f)
                cubicTo(69f, 26f, 68f, 50f, 60.5f, 71f)
                lineTo(39.5f, 71f)
                cubicTo(32f, 50f, 31f, 26f, 50f, 11f)
                close()
            },
            White,
        )
        disc(50f, 40f, 10f, t.shade)
        disc(50f, 40f, 6.8f, t.tint)
        disc(52.6f, 37.4f, 2.2f, White)
        box(40f, 68f, 20f, 5f, 2f, t.shade)
        box(48.2f, 55f, 3.6f, 17f, 1.8f, Red)
    }
    // Stars.
    for ((x, y, r) in listOf(Triple(22f, 30f, 4.5f), Triple(76f, 70f, 3.5f), Triple(27f, 17f, 2.2f))) {
        fill(
            shape {
                moveTo(x, y - r)
                quadraticTo(x, y, x + r, y)
                quadraticTo(x, y, x, y + r)
                quadraticTo(x, y, x - r, y)
                quadraticTo(x, y, x, y - r)
                close()
            },
            White,
        )
    }
}
