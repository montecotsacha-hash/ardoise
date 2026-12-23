package com.pronote.clay.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import com.pronote.clay.core.AverageCalculator
import com.pronote.clay.core.GradeTarget
import com.pronote.clay.domain.AverageSource
import com.pronote.clay.domain.AverageSummary
import com.pronote.clay.domain.Grade
import com.pronote.clay.domain.SchoolSnapshot
import com.pronote.clay.domain.TimetableLesson
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Les saveurs proposées par le lanceur. */
enum class WidgetKind { AVERAGE, CURVE, DUO, GRADE, NOTES, SUBJECTS, TARGET, TODAY }

/**
 * WidgetArt — hand-drawn art for the home-screen widgets.
 *
 * Widgets cannot host Compose, so every pixel is painted here: a frosted clay
 * card (gradient + top sheen + accent bloom + hairline), a big number in the
 * app's typography and a smooth average curve. Colors follow the app palette
 * (see `ui/theme/Color.kt`) in both light and dark.
 *
 * Everything is laid out from the actual pixel size, so the same renderer
 * looks right on a 2x1 cell and on a 4x2 one — and never overflows: type is
 * sized to fit, and details that would not fit are dropped, never clipped.
 */
object WidgetArt {

    /** Accent palette, kept in sync with `SubjectAccents` in the theme. */
    private val Accents = intArrayOf(
        0xFF9B7BE0.toInt(),
        0xFF6FC7B8.toInt(),
        0xFFE8C36B.toInt(),
        0xFFE59AC4.toInt(),
        0xFFE79A6B.toInt(),
        0xFF7FB3E8.toInt(),
    )

    /** Reference design width for the big number; larger widgets get type scaled down to it. */
    private const val SIZED_WIDTH = 220f

    /** Extra room reserved next to the number for the unit and the delta pill. */
    private const val NUMBER_GUTTER = 0.62f

    /** Palette d'une carte : couleurs d'encre, de fond et d'accent. */
    class Palette(
        val top: Int,
        val bottom: Int,
        val text: Int,
        val muted: Int,
        val accent: Int,
        val positive: Int,
        val negative: Int,
        val sheenAlpha: Float,
        val hairline: Int,
        val divider: Int,
        val weak: Int,
        /** True when the card is light enough to need dark ink. */
        val lightCard: Boolean,
    )

    private val Light = Palette(
        top = 0xFFFFFFFF.toInt(),
        bottom = 0xFFF1EBFB.toInt(),
        text = 0xFF2A2240.toInt(),
        muted = 0xFF6B5F87.toInt(),
        accent = 0xFF9B7BE0.toInt(),
        positive = 0xFF4E8C84.toInt(),
        negative = 0xFFC9645C.toInt(),
        sheenAlpha = 0.85f,
        hairline = 0x66FFFFFF,
        divider = 0x2E6B5F87,
        weak = 0x8C6B5F87.toInt(),
        lightCard = true,
    )

    private val Dark = Palette(
        top = 0xFF2E2842.toInt(),
        bottom = 0xFF191527.toInt(),
        text = 0xFFF0ECF9.toInt(),
        muted = 0xFFB0A6C6.toInt(),
        accent = 0xFFBBA3F0.toInt(),
        positive = 0xFF6FC7B8.toInt(),
        negative = 0xFFE09A94.toInt(),
        sheenAlpha = 0.10f,
        hairline = 0x2EFFFFFF,
        divider = 0x2EFFFFFF,
        weak = 0x8CB0A6C6.toInt(),
        lightCard = false,
    )

    /**
     * Renders one widget card into a bitmap (transparent corners).
     *
     * @param historyValues the same series the in-app chart plots. The caller
     *   passes it so the widget and the app can never disagree; when null the
     *   snapshot's own history (or one rebuilt from its grades) is used.
     */
    fun render(
        kind: WidgetKind,
        widthPx: Int,
        heightPx: Int,
        density: Float,
        dark: Boolean,
        snapshot: SchoolSnapshot?,
        average: AverageSummary?,
        historyValues: List<Double>? = null,
        /** Cours du jour, déjà filtrés par l'appelant (widget « Aujourd'hui »). */
        todayLessons: List<TimetableLesson> = emptyList(),
        /** Palette explicite : le téléphone l'impose, le thème de l'app décide. */
        palette: Palette? = null,
    ): Bitmap {
        val w = max(widthPx, 48)
        val h = max(heightPx, 48)
        val d = max(density, 1f)
        val palette = palette ?: if (dark) Dark else Light

        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val card = RectF(d, d, w - d, h - d)
        val radius = min(min(w, h) * 0.30f, 26f * d)

        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(card, radius, radius, Path.Direction.CW) })

        // Frosted clay card: gradient, accent bloom, top sheen.
        canvas.drawRoundRect(
            card, radius, radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, card.top, 0f, card.bottom,
                    palette.top, palette.bottom, Shader.TileMode.CLAMP,
                )
            },
        )
        canvas.drawRect(
            card,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    w * 0.88f, h * 0.02f, max(w, h) * 0.85f,
                    withAlpha(palette.accent, 0.28f), Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            },
        )
        canvas.drawRect(
            RectF(card.left, card.top, card.right, card.top + h * 0.45f),
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, card.top, 0f, card.top + h * 0.45f,
                    withAlpha(Color.WHITE, palette.sheenAlpha),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            },
        )

        val content = RectF(
            card.left + 14f * d, card.top + 13f * d,
            card.right - 14f * d, card.bottom - 13f * d,
        )
        val values = (historyValues ?: historyFrom(snapshot)).map { it.toFloat() }

        when (kind) {
            WidgetKind.AVERAGE -> drawAverage(canvas, content, d, palette, snapshot, average)
            WidgetKind.CURVE -> drawCurve(canvas, content, d, palette, values)
            WidgetKind.DUO -> drawDuo(canvas, content, d, palette, snapshot, average, values)
            WidgetKind.GRADE -> drawGrade(canvas, content, d, palette, snapshot)
            WidgetKind.NOTES -> drawNotes(canvas, content, d, palette, snapshot)
            WidgetKind.SUBJECTS -> drawSubjects(canvas, content, d, palette, snapshot)
            WidgetKind.TARGET -> drawTarget(canvas, content, d, palette, snapshot, average)
            WidgetKind.TODAY -> drawToday(canvas, content, d, palette, todayLessons)
        }

        // Hairline following the rounded edge — the glass contour.
        canvas.drawRoundRect(
            card.left + 0.5f, card.top + 0.5f, card.right - 0.5f, card.bottom - 0.5f,
            radius, radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(1f, d * 0.7f)
                color = palette.hairline
            },
        )
        canvas.restore()
        return bitmap
    }

    /**
     * The evolution series shown by the widget: prefer the snapshot's saved
     * history, otherwise rebuild the same monthly series the repository
     * computes so a fresh install still gets a curve.
     */
    private fun historyFrom(snapshot: SchoolSnapshot?): List<Double> {
        if (snapshot == null) return emptyList()
        if (snapshot.history.size >= 2) return snapshot.history.map { it.value }
        val rebuilt = rebuildHistoryFromGrades(snapshot.grades, snapshot.generalAverage?.value)
        if (rebuilt.size >= 2) return rebuilt
        return snapshot.history.map { it.value }
    }

    /** Fallback series used when the snapshot carries no history at all. */
    private fun rebuildHistoryFromGrades(
        grades: List<Grade>,
        current: Double?,
    ): List<Double> {
        val sorted = grades
            .filter { it.countsTowardAverage && it.maxValue > 0.0 }
            .sortedBy { it.date }
        if (sorted.isEmpty()) return emptyList()

        val points = mutableListOf<Double>()
        val running = mutableListOf<Pair<Double, Double>>()
        var lastBucket: String? = null
        for (grade in sorted) {
            running.add(AverageCalculator.normalizeGrade(grade) to grade.coefficient)
            val bucket = grade.date.take(7)
            val value = AverageCalculator.weightedMean(running)
            if (bucket != lastBucket && value != null) {
                points.add(value)
                lastBucket = bucket
            }
        }
        current?.let { points.add(it) }
        return points
    }

    // ---- layouts ----------------------------------------------------------

    /**
     * Sizes the big value so the number, its unit and the delta pill all fit
     * in one line. Returns the chosen text size in px and the pill text to
     * draw (null when there is simply no room for it).
     */
    private fun sized(
        c: RectF, d: Float, text: String, unit: String, pill: String?,
        maxSizeDp: Float, minSizeDp: Float,
    ): Pair<Float, String?> {
        var size = min((c.height() - 4f * d) / 1.18f, maxSizeDp * d)
            .coerceAtLeast(minSizeDp * d)
        val probe = numberPaint(size, Color.BLACK, d)
        val unitPaint = textPaint(size * 0.36f, Color.BLACK, family = "sans-serif-medium")
        val total = probe.measureText(text) + 5f * d + unitPaint.measureText(unit)
        val allowed = c.width() * SIZED_WIDTH / (SIZED_WIDTH + NUMBER_GUTTER)
        if (total > allowed) {
            size = max((size * allowed / total), minSizeDp * d)
        }
        val fits = pill != null && pillPaintFor(size, d).measureText(pill) +
            16f * d + size * 0.4f <= c.width() * 0.5f
        return size to if (fits) pill else null
    }

    private fun pillPaintFor(sizePx: Float, d: Float): Paint =
        textPaint(min(sizePx * 0.36f, 12f * d), Color.BLACK, family = "sans-serif-medium", spacing = 0.04f)

    private fun drawAverage(
        canvas: Canvas, c: RectF, d: Float, p: Palette,
        snapshot: SchoolSnapshot?, average: AverageSummary?,
    ) {
        if (snapshot == null || average == null) {
            drawEmpty(canvas, c, d, p, "Synchronise ton espace élève")
            return
        }
        val eyebrowH = drawEyebrowIfRoom(canvas, c, d, p, "MOYENNE GÉNÉRALE")
        val (size, pill) = sized(
            c, d, average.display, "/20",
            pill = average.deltaDisplay,
            maxSizeDp = 46f, minSizeDp = 22f,
        )
        val gap = 5f * d
        val numberTop = c.top + eyebrowH + gap
        val ink = inkColor(p)
        val numberWidth = drawValue(
            canvas, c.left, numberTop, average.display, "/20", size, d, p, ink,
        )
        pill?.let {
            drawDeltaPill(
                canvas, c, numberTop + size * 0.34f, c.left + numberWidth + 6f * d,
                it, pillColor(average, p), d, size,
            )
        }

        // Identity line only when the widget is tall enough to breathe.
        if (c.height() > 120f * d) {
            val sub = bodyPaint(11f * d, p)
            val line = "${snapshot.student.className} • ${snapshot.student.schoolName}"
            drawTextTop(canvas, fit(line, sub, c.width()), c.left, c.bottom - height(sub), sub)
        }
    }

    private fun drawCurve(
        canvas: Canvas, c: RectF, d: Float, p: Palette,
        values: List<Float>,
    ) {
        // On very short widgets the title would crush the curve: skip it.
        val eyebrowH = if (c.height() > 74f * d) {
            drawEyebrow(canvas, c.left, c.top, "ÉVOLUTION", d, p)
        } else 0f
        val curve = RectF(c.left, c.top + eyebrowH + 2f * d, c.right, c.bottom)
        if (values.size >= 2) {
            drawSparkline(canvas, curve, values, d, p)
        } else {
            // Empty state: no data yet, still a finished-looking card.
            val hint = bodyPaint(11f * d, p)
            drawTextTop(
                canvas, fit("Pas encore d'historique", hint, c.width()),
                c.left, curve.top + 2f * d, hint,
            )
            drawFlatLine(canvas, curve, d, p)
        }
    }

    private fun drawDuo(
        canvas: Canvas, c: RectF, d: Float, p: Palette,
        snapshot: SchoolSnapshot?, average: AverageSummary?, values: List<Float>,
    ) {
        // Too short to stack both blocks without crushing them: the curve wins.
        if (snapshot == null || average == null || c.height() < 40f * d) {
            drawCurve(canvas, c, d, p, values)
            return
        }
        val eyebrowH = if (c.height() > 110f * d) {
            drawEyebrow(canvas, c.left, c.top, "MOYENNE GÉNÉRALE", d, p)
        } else 0f

        // The curve keeps a fixed share of the card; the number lives above.
        val curveH = (c.height() * 0.42f).coerceAtMost(56f * d)
        val headBottom = c.bottom - curveH - 6f * d
        val head = RectF(c.left, c.top + eyebrowH, c.right, headBottom)
        val (size, pill) = sized(
            head, d, average.display, "/20",
            pill = average.deltaDisplay,
            maxSizeDp = 42f, minSizeDp = 18f,
        )
        val numberTop = head.top + 2f * d
        val numberWidth = drawValue(
            canvas, c.left, numberTop, average.display, "/20", size, d, p, inkColor(p),
        )
        pill?.let {
            drawDeltaPill(
                canvas, c, numberTop + size * 0.34f, c.left + numberWidth + 6f * d,
                it, pillColor(average, p), d, size,
            )
        }

        val curve = RectF(c.left, headBottom + 6f * d, c.right, c.bottom)
        if (values.size >= 2) {
            drawSparkline(canvas, curve, values, d, p)
        } else {
            drawFlatLine(canvas, curve, d, p)
        }
    }

    private fun drawGrade(
        canvas: Canvas, c: RectF, d: Float, p: Palette, snapshot: SchoolSnapshot?,
    ) {
        // Même ordre que la liste de l'app : la note la plus récente d'abord.
        val latest = WidgetData.latestGrade(snapshot)
        if (snapshot == null || latest == null) {
            drawEmpty(canvas, c, d, p, "La prochaine note s'affichera ici")
            return
        }
        val subject = snapshot.subjects.find { it.id == latest.subjectId }
        val accent = accentFor(subject?.colorIndex ?: 0)
        val showEyebrow = c.height() > 110f * d
        val eyebrowH = if (showEyebrow) {
            drawEyebrow(canvas, c.left, c.top, "DERNIÈRE NOTE", d, p)
        } else 0f

        // Row 1: subject with its palette dot. On short widgets this doubles
        // as the header (the eyebrow is dropped, the date moves under the value).
        val nameSize = if (c.height() < 130f * d) 12.5f * d else 13f * d
        val name = textPaint(nameSize, p.muted, family = "sans-serif-medium")
        val rowTop = c.top + eyebrowH + 5f * d
        canvas.drawCircle(
            c.left + 4f * d, rowTop + height(name) * 0.40f, 4f * d,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent },
        )
        drawTextTop(
            canvas, fit(subject?.name ?: "Matière", name, c.width() - 14f * d),
            c.left + 14f * d, rowTop, name,
        )

        // La note se taille dans la place qui reste entre l'en-tête et le pied :
        // dimensionnée sur toute la hauteur de la carte, elle débordait et
        // était rognée sur un widget bas (la note semblait ne pas s'afficher).
        val sub = bodyPaint(11f * d, p)
        val dateLine = formatDate(latest.date)
        val titleLine = WidgetData.gradeTitle(latest, subject)
        // Le titre (« DS n°4 ») tient dès la taille par défaut : sans lui, le
        // widget ne montrait que la matière et semblait afficher une autre note
        // que la ligne « DS n°4 » de l'app.
        val showTitle = titleLine != null && c.height() > 100f * d
        val footerHeight = height(sub) * (if (showTitle) 2.1f else 1f)
        val gradeTop = rowTop + height(name) + 4f * d
        val valueRect = RectF(
            c.left, gradeTop, c.right,
            max(gradeTop, c.bottom - footerHeight - 2f * d),
        )
        // Même texte que la liste de l'app (« 15,5 » et « /20 »).
        val (value, unit) = WidgetData.gradeTexts(latest)
        val (size, _) = sized(
            valueRect, d, value, unit, pill = null,
            maxSizeDp = 44f, minSizeDp = 10f,
        )
        drawValue(canvas, c.left, gradeTop, value, unit, size, d, p, inkColor(p))

        // Date first — it is the one fact that never wraps — then the title.
        if (showTitle) {
            drawTextTop(canvas, fit(titleLine!!, sub, c.width()), c.left, c.bottom - height(sub) * 2.1f, sub)
            drawTextTop(canvas, fit(dateLine, sub, c.width()), c.left, c.bottom - height(sub) * 0.95f, sub)
        } else {
            drawTextTop(canvas, fit(dateLine, sub, c.width()), c.left, c.bottom - height(sub), sub)
        }
    }

    private fun drawEmpty(
        canvas: Canvas, c: RectF, d: Float, p: Palette, hint: String,
    ) {
        val eyebrowH = drawEyebrowIfRoom(canvas, c, d, p, "ARDOISE")
        val gap = 6f * d
        val size = min((c.height() - eyebrowH - gap - 20f * d) / 1.18f, 44f * d).coerceAtLeast(16f * d)
        drawTextTop(canvas, "—", c.left, c.top + eyebrowH + gap, numberPaint(size, p.weak, d))
        val hintTop = c.top + eyebrowH + gap + size * 1.18f + 2f * d
        val hintPaint = bodyPaint(11f * d, p)
        if (hintTop + height(hintPaint) <= c.bottom + 2f * d) {
            drawTextTop(canvas, fit(hint, hintPaint, c.width()), c.left, hintTop, hintPaint)
        }
    }

    // ---- primitives -------------------------------------------------------

    /** Eyebrow label, but only when the card is tall enough to spare the line. */
    private fun drawEyebrowIfRoom(
        canvas: Canvas, c: RectF, d: Float, p: Palette, text: String,
    ): Float = if (c.height() > 74f * d) drawEyebrow(canvas, c.left, c.top, text, d, p) else 0f

    private fun drawEyebrow(
        canvas: Canvas, x: Float, top: Float, text: String, d: Float, p: Palette,
    ): Float {
        val paint = textPaint(10f * d, p.muted, family = "sans-serif-medium", spacing = 0.16f)
        drawTextTop(canvas, text, x, top, paint)
        return height(paint)
    }

    /** Draws `value` + small unit; returns the total width drawn. */
    private fun drawValue(
        canvas: Canvas, x: Float, top: Float, value: String, unit: String,
        sizePx: Float, d: Float, p: Palette, color: Int,
    ): Float {
        val paint = numberPaint(sizePx, color, d)
        val baseline = top - paint.ascent()
        canvas.drawText(value, x, baseline, paint)
        val width = paint.measureText(value)

        val unitPaint = textPaint(sizePx * 0.36f, p.muted, family = "sans-serif-medium")
        val unitWidth = unitPaint.measureText(unit)
        canvas.drawText(unit, x + width + 5f * d, baseline - sizePx * 0.10f, unitPaint)
        return width + 5f * d + unitWidth
    }

    private fun drawDeltaPill(
        canvas: Canvas, c: RectF, centerY: Float, minLeft: Float,
        text: String, tone: Int, d: Float, numberSize: Float,
    ) {
        val paint = pillPaintFor(numberSize, d)
        paint.color = tone
        val padX = 8f * d
        val padY = 4.5f * d
        val textWidth = paint.measureText(text)
        val pillWidth = textWidth + padX * 2
        val pillHeight = height(paint) + padY * 2
        val right = c.right
        val left = right - pillWidth
        if (left < minLeft) return // not enough room: the number wins

        val rect = RectF(left, centerY - pillHeight / 2f, right, centerY + pillHeight / 2f)
        canvas.drawRoundRect(
            rect, pillHeight / 2f, pillHeight / 2f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(tone, 0.16f) },
        )
        val baseline = rect.top + padY - paint.ascent()
        canvas.drawText(text, rect.left + padX, baseline, paint)
    }

    private fun drawSparkline(
        canvas: Canvas, rect: RectF, values: List<Float>, d: Float, p: Palette,
    ) {
        if (rect.width() <= 0f || rect.height() <= 0f) return
        val stroke = max(2f, 2.5f * d)
        val padY = stroke * 1.6f
        val top = rect.top + padY
        val bottom = rect.bottom - padY - 2f * d
        if (bottom <= top) return

        // Smooth min/max window (same spirit as the app chart).
        var min = values.min()
        var max = values.max()
        if (max - min < 0.8f) {
            val mid = (max + min) / 2f
            min = mid - 0.4f
            max = mid + 0.4f
        } else {
            min -= 0.3f
            max += 0.3f
        }
        val span = max - min

        val stepX = rect.width() / (values.size - 1)
        val pts = values.mapIndexed { i, v ->
            Pair(rect.left + i * stepX, bottom - (v - min) / span * (bottom - top))
        }

        val curve = Path().apply {
            moveTo(pts.first().first, pts.first().second)
            for (i in 0 until pts.size - 1) {
                val p0 = pts[maxOf(i - 1, 0)]
                val p1 = pts[i]
                val p2 = pts[i + 1]
                val p3 = pts[minOf(i + 2, pts.size - 1)]
                cubicTo(
                    p1.first + (p2.first - p0.first) / 6f,
                    p1.second + (p2.second - p0.second) / 6f,
                    p2.first - (p3.first - p1.first) / 6f,
                    p2.second - (p3.second - p1.second) / 6f,
                    p2.first, p2.second,
                )
            }
        }

        // Area under the curve.
        val area = Path(curve).apply {
            lineTo(pts.last().first, rect.bottom)
            lineTo(pts.first().first, rect.bottom)
            close()
        }
        canvas.drawPath(
            area,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, top, 0f, rect.bottom,
                    withAlpha(p.accent, 0.34f), withAlpha(p.accent, 0f),
                    Shader.TileMode.CLAMP,
                )
            },
        )
        canvas.drawPath(
            curve,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = p.accent
            },
        )

        // Glowing endpoint.
        val end = pts.last()
        canvas.drawCircle(
            end.first, end.second, 9f * d,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    end.first, end.second, 9f * d,
                    withAlpha(p.accent, 0.40f), Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            },
        )
        canvas.drawCircle(
            end.first, end.second, stroke * 1.5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.accent },
        )
    }

    private fun drawFlatLine(canvas: Canvas, rect: RectF, d: Float, p: Palette) {
        if (rect.width() <= 0f || rect.height() <= 0f) return
        val y = rect.top + rect.height() * 0.70f
        canvas.drawPath(
            Path().apply {
                moveTo(rect.left, y)
                lineTo(rect.right, y)
            },
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(2f, 2f * d)
                strokeCap = Paint.Cap.ROUND
                color = p.weak
                pathEffect = android.graphics.DashPathEffect(floatArrayOf(9f * d, 9f * d), 0f)
            },
        )
    }


    /**
     * Palette adaptée au téléphone : couleurs Material You quand l'utilisateur
     * les a activées et qu'Android 12+ les fournit, palette Clay sinon.
     *
     * Android 14+ n'expose plus la palette dynamique par `system_accent1_*` /
     * `system_neutral1_*` (qui restent des gris/violets fixes) mais par des
     * rôles sémantiques (`system_surface_*`, `system_primary_*`, `system_tertiary_*`,
     * `system_error_*`, `system_on_surface_*`). Les lire est la seule façon de
     * suivre réellement le fond d'écran ; Android 12–13 garde les palettes
     * tonales, avec les rôles Material correspondants (accent1_600 en clair,
     * accent1_200 en sombre…).
     */
    fun paletteFor(context: Context, dark: Boolean, dynamic: Boolean): Palette {
        val base = if (dark) Dark else Light
        if (!dynamic || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return base

        fun system(id: Int, fallback: Int): Int =
            runCatching { context.getColor(id) }.getOrDefault(fallback)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val text = system(
                if (dark) android.R.color.system_on_surface_dark else android.R.color.system_on_surface_light,
                base.text,
            )
            val muted = system(
                if (dark) android.R.color.system_on_surface_variant_dark else android.R.color.system_on_surface_variant_light,
                base.muted,
            )
            val outline = system(
                if (dark) android.R.color.system_outline_variant_dark else android.R.color.system_outline_variant_light,
                base.hairline,
            )
            return Palette(
                top = system(
                    if (dark) android.R.color.system_surface_container_low_dark else android.R.color.system_surface_container_low_light,
                    base.top,
                ),
                bottom = system(
                    if (dark) android.R.color.system_surface_dark else android.R.color.system_surface_container_light,
                    base.bottom,
                ),
                text = text,
                muted = muted,
                accent = system(
                    if (dark) android.R.color.system_primary_dark else android.R.color.system_primary_light,
                    base.accent,
                ),
                positive = system(
                    if (dark) android.R.color.system_tertiary_dark else android.R.color.system_tertiary_light,
                    base.positive,
                ),
                negative = system(
                    if (dark) android.R.color.system_error_dark else android.R.color.system_error_light,
                    base.negative,
                ),
                sheenAlpha = if (dark) 0.10f else 0.55f,
                hairline = withAlpha(outline, 0.8f),
                divider = withAlpha(muted, 0.25f),
                weak = withAlpha(muted, 0.55f),
                lightCard = !dark,
            )
        }

        val text = system(
            if (dark) android.R.color.system_neutral1_50 else android.R.color.system_neutral1_900,
            base.text,
        )
        val muted = system(
            if (dark) android.R.color.system_neutral2_200 else android.R.color.system_neutral2_700,
            base.muted,
        )
        return Palette(
            top = system(
                if (dark) android.R.color.system_neutral1_800 else android.R.color.system_neutral1_50,
                base.top,
            ),
            bottom = system(
                if (dark) android.R.color.system_neutral1_900 else android.R.color.system_neutral1_100,
                base.bottom,
            ),
            text = text,
            muted = muted,
            accent = system(
                if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600,
                base.accent,
            ),
            positive = system(
                if (dark) android.R.color.system_accent3_300 else android.R.color.system_accent3_600,
                base.positive,
            ),
            negative = system(
                if (dark) android.R.color.system_accent2_300 else android.R.color.system_accent2_600,
                base.negative,
            ),
            sheenAlpha = if (dark) 0.10f else 0.55f,
            hairline = if (dark) 0x2EFFFFFF else 0x66000000,
            divider = withAlpha(muted, 0.25f),
            weak = withAlpha(muted, 0.55f),
            lightCard = !dark,
        )
    }

    /**
     * Emploi du temps du jour : l'heure, la matière, la salle.
     *
     * Les cours annulés restent visibles mais barrés d'un « annulé » : les
     * faire disparaître ferait croire à un trou dans la journée.
     */
    private fun drawToday(
        canvas: Canvas, c: RectF, d: Float, p: Palette, lessons: List<TimetableLesson>,
    ) {
        if (lessons.isEmpty()) {
            drawEmpty(canvas, c, d, p, "Rien de prévu aujourd'hui")
            return
        }
        val eyebrowH = drawEyebrowIfRoom(canvas, c, d, p, "AUJOURD'HUI")
        val shown = lessons.take(4)
        // Les rangées se partagent la hauteur restante, comme les notes : un
        // plafond fixe poussait la quatrième hors de la carte.
        val rowH = (c.height() - eyebrowH - 4f * d) / shown.size
        val namePaint = textPaint(
            min(rowH * 0.42f, 12f * d), p.text, family = "sans-serif-medium",
        )
        val timePaint = textPaint(min(rowH * 0.34f, 10f * d), p.accent, family = "sans-serif-medium")
        val detailPaint = textPaint(min(rowH * 0.26f, 9f * d), p.muted)
        val gutter = timePaint.measureText("00:00") + 9f * d
        shown.forEachIndexed { index, lesson ->
            val top = c.top + eyebrowH + 2f * d + rowH * index
            drawTextTop(canvas, clockOf(lesson.startIso), c.left, top + rowH * 0.12f, timePaint)
            val nameX = c.left + gutter
            val name = if (lesson.cancelled) "${lesson.subjectName} · annulé" else lesson.subjectName
            drawTextTop(
                canvas,
                fit(name, namePaint, c.right - nameX),
                nameX, top + rowH * 0.10f, namePaint,
            )
            val detail = listOfNotNull(
                lesson.room?.takeIf { it.isNotBlank() },
                lesson.teacher?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (detail.isNotBlank()) {
                drawTextTop(
                    canvas,
                    fit(detail, detailPaint, c.width() * 0.66f),
                    nameX, top + rowH * 0.52f, detailPaint,
                )
            }
        }
    }

    /** « 2026-11-28T08:00:00 » -> « 08:00 » ; vide si l'heure manque. */
    private fun clockOf(startIso: String): String =
        if (startIso.length >= 16) startIso.substring(11, 16) else ""

    /** Jusqu'à trois notes récentes : la matière à gauche, la note à droite. */
    private fun drawNotes(
        canvas: Canvas, c: RectF, d: Float, p: Palette, snapshot: SchoolSnapshot?,
    ) {
        val grades = WidgetData.gradesByDateDescending(snapshot)
        if (snapshot == null || grades.isEmpty()) {
            drawEmpty(canvas, c, d, p, "La prochaine note s'affichera ici")
            return
        }
        val eyebrowH = drawEyebrowIfRoom(canvas, c, d, p, "DERNIÈRES NOTES")
        val rows = grades.take(3)
        // Les rangées se partagent la hauteur disponible : avec un plafond
        // fixe, la troisième note sortait de la carte et n'était pas dessinée.
        val rowH = (c.height() - eyebrowH - 4f * d) / rows.size
        val dense = rowH >= 26f * d
        val nameSize = if (dense) 11.5f * d else min(rowH * 0.46f, 11.5f * d)
        val namePaint = textPaint(nameSize, p.text, family = "sans-serif-medium")
        val detailPaint = textPaint(min(rowH * 0.28f, 9f * d), p.muted)
        val valuePaint = numberPaint(min(rowH * 0.52f, 17f * d), inkColor(p), d)
        val gutter = 11f * d
        rows.forEachIndexed { index, grade ->
            val top = c.top + eyebrowH + 2f * d + rowH * index
            val subject = snapshot.subjects.firstOrNull { it.id == grade.subjectId }
            val accent = accentFor(subject?.colorIndex ?: 0)
            // Même en-tête que la ligne de l'app : le titre du devoir
            // (« DS n°4 »), la matière seulement quand le titre manque.
            val title = WidgetData.gradeTitle(grade, subject) ?: subject?.name ?: "Note"
            val valueWidth = valuePaint.measureText(AverageCalculator.formatGrade(grade.value, grade.maxValue))
            val textWidth = (c.width() - valueWidth - gutter - 8f * d).coerceAtLeast(1f)
            val titleTop = top + if (dense) rowH * 0.10f else (rowH - height(namePaint)) / 2f
            canvas.drawCircle(
                c.left + 3f * d, titleTop + height(namePaint) * 0.42f, 3f * d,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent },
            )
            drawTextTop(
                canvas, fit(title, namePaint, textWidth),
                c.left + gutter, titleTop, namePaint,
            )
            if (dense) {
                val secondary = listOfNotNull(
                    subject?.name?.takeIf { !it.equals(title, ignoreCase = true) },
                    formatDate(grade.date).takeIf { grade.date.isNotBlank() },
                ).joinToString(" · ")
                if (secondary.isNotBlank()) {
                    drawTextTop(
                        canvas, fit(secondary, detailPaint, textWidth),
                        c.left + gutter, top + rowH * 0.56f, detailPaint,
                    )
                }
            }
            val value = AverageCalculator.formatGrade(grade.value, grade.maxValue)
            drawTextTop(
                canvas, value, c.right - valueWidth,
                top + if (dense) rowH * 0.06f else (rowH - height(valuePaint)) / 2f, valuePaint,
            )
        }
    }

    /** Trois matières et leur moyenne, comme la liste « Matières » de l'app. */
    private fun drawSubjects(
        canvas: Canvas, c: RectF, d: Float, p: Palette, snapshot: SchoolSnapshot?,
    ) {
        // Mêmes valeurs que l'app : moyenne officielle ou recalculée depuis les
        // notes, dans l'ordre des matières. Lire les seules moyennes stockées
        // omettait les matières sans moyenne Pronote et changeait l'ordre.
        val shown = WidgetData.subjectLines(snapshot).take(3)
        if (snapshot == null || shown.isEmpty()) {
            drawEmpty(canvas, c, d, p, "Tes moyennes par matière")
            return
        }
        val eyebrowH = drawEyebrowIfRoom(canvas, c, d, p, "MOYENNES PAR MATIÈRE")
        val rowH = (c.height() - eyebrowH - 4f * d) / shown.size
        val namePaint = textPaint(11.5f * d, p.text, family = "sans-serif-medium")
        val valuePaint = numberPaint(min(rowH * 0.58f, 17f * d), inkColor(p), d)
        shown.forEachIndexed { index, line ->
            val top = c.top + eyebrowH + 2f * d + rowH * index
            canvas.drawCircle(
                c.left + 3f * d, top + rowH * 0.40f, 3.2f * d,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentFor(line.subject.colorIndex) },
            )
            val value = line.display
            drawTextTop(
                canvas, fit(line.subject.name, namePaint, c.width() - valuePaint.measureText(value) - 18f * d),
                c.left + 11f * d, top + rowH * 0.18f, namePaint,
            )
            drawTextTop(canvas, value, c.right - valuePaint.measureText(value), top + rowH * 0.05f, valuePaint)
        }
    }

    /** Objectif de moyenne : la note qu'il reste à obtenir au prochain contrôle. */
    private fun drawTarget(
        canvas: Canvas, c: RectF, d: Float, p: Palette,
        snapshot: SchoolSnapshot?, average: AverageSummary?,
    ) {
        if (snapshot == null || average == null) {
            drawEmpty(canvas, c, d, p, "Dis quelle moyenne tu vises")
            return
        }
        val weight = GradeTarget.weightOf(
            snapshot.grades.filter { it.countsTowardAverage }.map { it.coefficient },
        )
        if (weight <= 0.0) {
            drawEmpty(canvas, c, d, p, "Ajoute une note pour calculer")
            return
        }
        // Même cible par défaut que l'écran d'accueil : la plus proche de la moyenne.
        val target = listOf(10.0, 12.0, 14.0, 16.0, 18.0)
            .minByOrNull { kotlin.math.abs(it - average.value) } ?: 14.0
        val required = GradeTarget.required(average.value, weight, 1.0, target)
        val reached = required != null && GradeTarget.isAlreadyReached(required)
        val reachable = required != null && GradeTarget.isReachable(required)
        val text = when {
            required == null -> "—"
            reached -> "Atteint"
            !reachable -> "—"
            else -> AverageCalculator.formatAverage(required)
        }
        val eyebrowH = drawEyebrowIfRoom(
            canvas, c, d, p, "OBJECTIF " + AverageCalculator.formatAverage(target),
        )
        val unit = if (required != null && !reached && reachable) "/20" else ""
        val size = min((c.height() - eyebrowH) / 1.9f, 40f * d).coerceAtLeast(16f * d)
        drawValue(canvas, c.left, c.top + eyebrowH + 4f * d, text, unit, size, d, p, inkColor(p))
        if (c.height() > 96f * d) {
            val hint = bodyPaint(10.5f * d, p)
            drawTextTop(
                canvas, fit("au prochain contrôle", hint, c.width()),
                c.left, c.bottom - height(hint), hint,
            )
        }
    }

    // ---- text helpers -----------------------------------------------------

    private fun textPaint(
        sizePx: Float, color: Int, family: String = "sans-serif", spacing: Float = 0f,
    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx
        this.color = color
        typeface = Typeface.create(family, Typeface.NORMAL)
        letterSpacing = spacing
    }

    private fun numberPaint(sizePx: Float, color: Int, d: Float): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sizePx
            this.color = color
            typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            letterSpacing = -0.02f
        }

    private fun bodyPaint(sizePx: Float, p: Palette, bold: Boolean = false): Paint =
        textPaint(
            sizePx, p.muted,
            family = if (bold) "sans-serif-medium" else "sans-serif",
        )

    private fun height(paint: Paint): Float = paint.textSize * 1.24f

    private fun drawTextTop(canvas: Canvas, text: String, x: Float, top: Float, paint: Paint) {
        canvas.drawText(text, x, top - paint.ascent(), paint)
    }

    private fun fit(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        var candidate = text
        while (candidate.isNotEmpty() && paint.measureText(candidate + ellipsis) > maxWidth) {
            candidate = candidate.dropLast(1)
        }
        return if (candidate.isEmpty()) ellipsis else candidate + ellipsis
    }

    /**
     * Encre du grand nombre : la couleur de texte de la palette, pour que le
     * chiffre suive lui aussi le fond d'écran en Material You (et reste lisible
     * en clair comme en sombre).
     */
    private fun inkColor(p: Palette): Int = p.text

    private fun accentFor(index: Int): Int = Accents[Math.floorMod(index, Accents.size)]

    private fun pillText(average: AverageSummary): String = average.deltaDisplay
        ?: if (average.source == AverageSource.OFFICIAL) "OFFICIELLE" else "CALCULÉE"

    private fun pillColor(average: AverageSummary, p: Palette): Int = when {
        (average.delta ?: 0.0) > 0.0 -> p.positive
        (average.delta ?: 0.0) < 0.0 -> p.negative
        else -> p.accent
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24)

    private fun formatDate(iso: String): String = try {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso)
        if (parsed == null) iso else SimpleDateFormat("d MMM", Locale.FRENCH).format(parsed)
    } catch (_: Exception) {
        iso
    }
}
