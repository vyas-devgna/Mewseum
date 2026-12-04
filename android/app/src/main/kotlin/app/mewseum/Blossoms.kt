package app.mewseum

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.PI
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.DisposableEffect
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import java.time.LocalDate
import kotlin.random.Random

/** How long the vines take to climb the walls when the app opens. */
private const val GROW_MS = 18000f

/** A petal drifts down at a gentle 30dp a second, slow enough to watch and for Mimi to time a leap. */
private const val FALL_DP = 30f

/** The one petal colour, sampled from the sprite so the petal Mimi catches is the same pink as the one that fell. */
private val blossomTints = listOf(Color(0xfffca4a9))

internal class Leaf(val at: Offset, val turn: Float, val length: Float, val appear: Float, val dark: Boolean)
internal class Blossom(
    val base: Offset, val at: Offset, val size: Float, val tint: Color, val appear: Float, val turn: Float, val bud: Boolean,
)

/** One climbing vine: a stem that grows along a screen edge, with leaves and blossoms that open as it passes. */
internal class Vine(val stem: Path, val measure: PathMeasure, val leaves: List<Leaf>, val blossoms: List<Blossom>)

internal class Petal(
    val bornMs: Long, val x0: Float, val y0: Float, val fall: Float, val sway: Float, val omega: Float,
    val phase: Float, val drift: Float, val spin: Float, val size: Float, val tint: Color,
) {
    /** Set once Mimi has planned to catch this petal; from that moment it is hers and stops being drawn on cue. */
    var caughtAtMs: Long? = null
    fun x(ms: Long): Float {
        val t = (ms - bornMs) / 1000f
        return x0 + drift * t + sway * sin(omega * t + phase)
    }
    fun y(ms: Long): Float = y0 + fall * (ms - bornMs) / 1000f
    fun turn(ms: Long): Float = spin * (ms - bornMs) / 1000f + 28f * sin(omega * (ms - bornMs) / 1000f + phase)
}

internal class RestingPetal(val x: Float, val y: Float, val sinceMs: Long, val tint: Color, val turn: Float)

/** A leaf let go by a vine, drifting down toward the bottom bar. */
internal class LeafDrop(
    val bornMs: Long, val x0: Float, val y0: Float, val fall: Float, val sway: Float, val omega: Float,
    val phase: Float, val drift: Float, val spin: Float, val length: Float, val dark: Boolean,
) {
    fun x(ms: Long): Float {
        val t = (ms - bornMs) / 1000f
        return x0 + drift * t + sway * sin(omega * t + phase)
    }
    fun y(ms: Long): Float = y0 + fall * (ms - bornMs) / 1000f
    fun turn(ms: Long): Float {
        val t = (ms - bornMs) / 1000f
        return spin * t + 40f * sin(omega * t + phase)
    }
}

/** A leaf lying on the top edge of the bottom bar. */
internal class FallenLeaf(val x: Float, val y: Float, val turn: Float, val length: Float, val dark: Boolean)

/** A fallen leaf thrown into the air by a shake: it flies up and out, then falls away. */
internal class Gust(
    val bornMs: Long, val x0: Float, val y0: Float, val vx: Float, val vy: Float, val gravity: Float,
    val spin: Float, val turn0: Float, val length: Float, val dark: Boolean,
) {
    fun x(ms: Long): Float = x0 + vx * (ms - bornMs) / 1000f
    fun y(ms: Long): Float {
        val t = (ms - bornMs) / 1000f
        return y0 + vy * t + .5f * gravity * t * t
    }
    fun turn(ms: Long): Float = turn0 + spin * (ms - bornMs) / 1000f
}

/** The top edge of the bottom bar in layer coordinates, where fallen leaves settle. */
internal class RestLine(val left: Float, val right: Float, val y: Float)

internal class PetalField {
    var nowMs by mutableLongStateOf(0L)
        private set
    val petals = mutableListOf<Petal>()
    val rests = mutableListOf<RestingPetal>()
    val drops = mutableListOf<LeafDrop>()
    val fallen = mutableListOf<FallenLeaf>()
    val gusts = mutableListOf<Gust>()
    private var nextLeaf = 0L
    private var growthStart = -1L
    private var nextSpawn = 0L
    private val random = Random(11)

    /** 0 while the vines are still seedlings, 1 once they have reached their full height. */
    fun growth(): Float {
        if (growthStart < 0) return 1f
        val t = ((nowMs - growthStart) / GROW_MS).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    /** A shake throws every leaf lying on the bar into the air. */
    fun scatter(now: Long, d: Float) {
        for (leaf in fallen) {
            val side = if (random.nextBoolean()) 1f else -1f
            gusts += Gust(now, leaf.x, leaf.y, side * (90f + random.nextFloat() * 200f) * d,
                -(260f + random.nextFloat() * 320f) * d, 380f * d, (random.nextFloat() - .5f) * 600f,
                leaf.turn, leaf.length, leaf.dark)
        }
        fallen.clear()
    }

    fun advance(now: Long, vines: List<Vine>, width: Float, height: Float, d: Float, rest: RestLine? = null) {
        if (growthStart < 0) {
            growthStart = now
            nextSpawn = now + (GROW_MS * .3f).toLong()
        }
        nowMs = now
        if (now >= nextSpawn && petals.size < 6 && growth() >= .25f) {
            // Petals let go of a blossom that is well above Mimi, so there is a long drift to watch.
            val from = vines.flatMap { it.blossoms }.filter { it.at.y < height * .78f && !it.bud && it.appear <= growth() }.randomOrNull(random)
            if (from != null) {
                val inward = if (from.at.x < width / 2) 1f else -1f
                petals += Petal(now, from.at.x, from.at.y, FALL_DP * d, (10f + random.nextFloat() * 10f) * d,
                    1.1f + random.nextFloat() * .7f, random.nextFloat() * 6.28f,
                    inward * (3f + random.nextFloat() * 7f) * d, (random.nextFloat() - .5f) * 50f,
                    (6.5f + random.nextFloat() * 2.5f) * d, blossomTints[random.nextInt(blossomTints.size)])
            }
            nextSpawn = now + 3500 + random.nextInt(3000)
        }
        if (now >= nextLeaf && drops.size < 4 && growth() >= .3f) {
            val from = vines.flatMap { it.leaves }.filter { it.at.y < height * .7f && it.appear <= growth() }.randomOrNull(random)
            if (from != null) {
                val inward = if (from.at.x < width / 2) 1f else -1f
                drops += LeafDrop(now, from.at.x, from.at.y, (FALL_DP + 6f) * d, (8f + random.nextFloat() * 8f) * d,
                    1f + random.nextFloat() * .6f, random.nextFloat() * 6.28f, inward * (6f + random.nextFloat() * 10f) * d,
                    (random.nextFloat() - .5f) * 70f, from.length * .8f, from.dark)
            }
            nextLeaf = now + 4000 + random.nextInt(4000)
        }
        drops.removeAll { drop ->
            val x = drop.x(now)
            val y = drop.y(now)
            when {
                rest != null && y >= rest.y - 2f * d && x in (rest.left + 6f * d)..(rest.right - 6f * d) -> {
                    if (fallen.size >= 12) fallen.removeAt(0)
                    fallen += FallenLeaf(x, rest.y - 2f * d,
                        (random.nextFloat() - .5f) * 40f + if (random.nextBoolean()) 180f else 0f, drop.length, drop.dark)
                    true
                }
                y > height + 24f * d -> true
                else -> false
            }
        }
        gusts.removeAll { it.y(now) > height + 40f * d || now - it.bornMs > 6000 }
        petals.removeAll { it.y(now) > height + 24f * d }
        rests.removeAll { now - it.sinceMs > REST_MS }
    }

    companion object { const val REST_MS = 3600L }
}

private fun backOut(t: Float): Float {
    val c = t - 1f
    return 1f + 2.70158f * c * c * c + 1.70158f * c * c
}

private const val PHI = 1.618034f

private fun phi(power: Int) = PHI.pow(power)

/**
 * Today's thicket in one bottom corner. The date seeds every choice, so the garden is the same all day and new
 * tomorrow: which corner it grows from, how many stems, how tall. Stem spacing, stem heights, blossom sizes and the gaps
 * between blossoms all step by the golden ratio, so the tangle reads as grown rather than placed.
 */
internal fun buildVines(w: Float, h: Float, d: Float, day: Long = LocalDate.now().toEpochDay()): List<Vine> {
    val random = Random(day * 7919L + 13L)
    val left = random.nextBoolean()
    val stems = 4 + random.nextInt(2)
    // The tallest stem runs the whole edge to the top of the screen; each next one is a golden step shorter.
    val tallest = .90f + random.nextFloat() * .08f
    return List(stems) { i ->
        climb(w, h, d, left, offset = 3f * phi(i + 1), reach = tallest / phi(i), seed = (day * 31L + i).toInt())
    }
}

private fun climb(w: Float, h: Float, d: Float, left: Boolean, offset: Float, reach: Float, seed: Int): Vine {
    val bottom = true
    val random = Random(seed * 37L)
    val inward = if (left) 1f else -1f
    val anchor = if (left) (4f + offset) * d else w - (4f + offset) * d
    val rise = 38f * d
    val steps = max(2, (h * reach / rise).toInt())
    val stem = Path()
    var px = 0f
    var py = 0f
    for (i in 0..steps) {
        val y = if (bottom) h - i * rise else i * rise
        val x = anchor + inward * (6f * d + 6f * d * sin(i * 1.3f + seed))
        if (i == 0) stem.moveTo(x, y)
        else {
            val dy = y - py
            stem.cubicTo(px, py + dy * .45f, x, py + dy * .55f, x, y)
        }
        px = x
        py = y
    }
    val measure = PathMeasure().also { it.setPath(stem, false) }
    val length = measure.length
    val leaves = mutableListOf<Leaf>()
    var f = 8f * d / length
    var flip = 1f
    while (f < 1f) {
        val at = measure.getPosition(length * f)
        val tangent = measure.getTangent(length * f)
        val angle = atan2(tangent.y, tangent.x) * 180f / PI.toFloat()
        leaves += Leaf(at, angle + flip * (50f + random.nextFloat() * 30f), 10f * phi(random.nextInt(2)) * d, f, random.nextBoolean())
        flip = -flip
        f += (14f + random.nextFloat() * 8f) * d / length
    }
    val blossoms = mutableListOf<Blossom>()
    var b = 18f * d / length
    while (b < 1f) {
        val at = measure.getPosition(length * b)
        val tangent = measure.getTangent(length * b)
        var normal = Offset(-tangent.y, tangent.x)
        if (normal.x * inward < 0) normal = -normal
        // Mostly small blossoms, some medium, a few large: each size a golden step above the last.
        val roll = random.nextFloat()
        val bud = random.nextFloat() < .2f
        val size = 6.5f * phi(if (bud) 0 else if (roll < .5f) 0 else if (roll < .88f) 1 else 2) * d
        blossoms += Blossom(at, at + normal * size * PHI, size,
            blossomTints[random.nextInt(blossomTints.size)], b, random.nextFloat() * 72f, bud)
        // Close together near the ground and a golden step further apart the higher it climbs.
        val gap = (22f + 40f * b) * (.8f + random.nextFloat() * .4f)
        b += gap * d / length
    }
    return Vine(stem, measure, leaves, blossoms)
}

// One petal in unit space, base at the origin and tip at y = -1, with a small notch at the tip like a cherry blossom.
private val petalShape = Path().apply {
    moveTo(0f, 0f)
    cubicTo(.62f, -.1f, .7f, -.86f, .2f, -1f)
    quadraticTo(0f, -.86f, -.2f, -1f)
    cubicTo(-.7f, -.86f, -.62f, -.1f, 0f, 0f)
    close()
}

private val budShape = Path().apply {
    moveTo(0f, 0f)
    cubicTo(.5f, -.2f, .45f, -.9f, 0f, -1.25f)
    cubicTo(-.45f, -.9f, -.5f, -.2f, 0f, 0f)
    close()
}

/** Five notched petals, each with a pale heart and a deeper vein, round a honey centre ringed with stamens. */
private fun DrawScope.drawBlossom(at: Offset, size: Float, turn: Float, tint: Color, ink: Color, heart: Color) {
    val light = lerp(tint, Color.White, .55f)
    val vein = lerp(tint, Color(0xffc24a66), .45f)
    withTransform({
        translate(at.x, at.y)
        rotate(turn, Offset.Zero)
        scale(size, size, Offset.Zero)
    }) {
        for (petal in 0 until 5) {
            withTransform({ rotate(petal * 72f, Offset.Zero) }) {
                drawPath(petalShape, tint)
                withTransform({ scale(.58f, .58f, Offset.Zero) }) { drawPath(petalShape, light, alpha = .75f) }
                drawLine(vein.copy(alpha = .6f), Offset(0f, -.14f), Offset(0f, -.64f), .05f, StrokeCap.Round)
                drawPath(petalShape, ink.copy(alpha = .5f), style = Stroke(.08f))
            }
        }
        drawCircle(heart, .3f, Offset.Zero)
        for (dot in 0 until 5) {
            val angle = dot * 72f * PI.toFloat() / 180f
            drawCircle(Color(0xffb86a1b), .05f, Offset(cos(angle) * .17f, sin(angle) * .17f))
        }
        drawCircle(ink.copy(alpha = .4f), .3f, Offset.Zero, style = Stroke(.06f))
    }
}

/** A closed bud between blooms, so a stem never looks like a row of identical flowers. */
private fun DrawScope.drawBud(at: Offset, size: Float, turn: Float, tint: Color, ink: Color, leaf: Color) {
    withTransform({
        translate(at.x, at.y)
        rotate(turn, Offset.Zero)
        scale(size, size, Offset.Zero)
    }) {
        drawPath(budShape, tint)
        drawPath(budShape, ink.copy(alpha = .5f), style = Stroke(.1f))
        drawCircle(leaf, .24f, Offset(0f, -.04f))
    }
}

private fun DrawScope.drawLeaf(at: Offset, length: Float, turn: Float, color: Color) {
    val width = length * .46f
    rotate(turn, at) {
        val body = Path().apply {
            moveTo(at.x, at.y)
            cubicTo(at.x + length * .3f, at.y - width, at.x + length * .75f, at.y - width * .7f, at.x + length, at.y)
            cubicTo(at.x + length * .75f, at.y + width * .7f, at.x + length * .3f, at.y + width, at.x, at.y)
            close()
        }
        drawPath(body, color)
    }
}

private fun DrawScope.drawFallingPetal(at: Offset, size: Float, turn: Float, flutter: Float, tint: Color, ink: Color, alpha: Float) {
    withTransform({
        translate(at.x, at.y)
        rotate(turn, Offset.Zero)
        scale(flutter, 1f, Offset.Zero)
    }) {
        val body = Path().apply {
            moveTo(0f, size * .64f)
            cubicTo(size * .72f, size * .34f, size * .64f, -size * .5f, 0f, -size * .64f)
            cubicTo(-size * .64f, -size * .5f, -size * .72f, size * .34f, 0f, size * .64f)
            close()
        }
        drawPath(body, tint.copy(alpha = alpha))
        drawPath(body, ink.copy(alpha = alpha * .55f), style = Stroke(size * .12f))
        drawLine(ink.copy(alpha = alpha * .22f), Offset(0f, size * .46f), Offset(0f, -size * .3f), size * .08f)
    }
}

/** The vines, their blossoms and every petal in the air, drawn behind Mimi. It never takes a touch. */
@Composable
internal fun BlossomGarden(
    garden: PetalField, vines: List<Vine>, showVines: Boolean, showPetals: Boolean, modifier: Modifier = Modifier,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val ink = if (dark) Color(0xffe9c7a6) else Color(0xff6f3b25)
    val stemColor = if (dark) Color(0xff8aa06a) else Color(0xff7d9158)
    val leafLight = if (dark) Color(0xff93ad72) else Color(0xff9db56f)
    val leafDark = if (dark) Color(0xff6f8d57) else Color(0xff7c9a55)
    val heart = Color(0xffe8a33d)
    Canvas(modifier) {
        val d = density
        val now = garden.nowMs
        val growth = garden.growth()
        (if (showVines) vines else emptyList()).forEach { vine ->
            val stroke = Stroke(2.6f * d, cap = StrokeCap.Round)
            if (growth >= 1f) drawPath(vine.stem, stemColor, style = stroke)
            else {
                val partial = Path()
                vine.measure.getSegment(0f, vine.measure.length * growth, partial, true)
                drawPath(partial, stemColor, style = stroke)
            }
            vine.leaves.forEach { leaf ->
                if (growth < leaf.appear) return@forEach
                val s = backOut(((growth - leaf.appear) / .06f).coerceIn(0f, 1f))
                val width = leaf.length * .46f * s
                rotate(leaf.turn, leaf.at) {
                    val body = Path().apply {
                        moveTo(leaf.at.x, leaf.at.y)
                        cubicTo(leaf.at.x + leaf.length * .3f * s, leaf.at.y - width, leaf.at.x + leaf.length * .75f * s, leaf.at.y - width * .7f,
                            leaf.at.x + leaf.length * s, leaf.at.y)
                        cubicTo(leaf.at.x + leaf.length * .75f * s, leaf.at.y + width * .7f, leaf.at.x + leaf.length * .3f * s, leaf.at.y + width,
                            leaf.at.x, leaf.at.y)
                        close()
                    }
                    drawPath(body, if (leaf.dark) leafDark else leafLight)
                }
            }
            vine.blossoms.forEach { blossom ->
                if (growth < blossom.appear) return@forEach
                val open = backOut(((growth - blossom.appear) / .1f).coerceIn(0f, 1f))
                drawLine(stemColor, blossom.base, blossom.at, 1.7f * d, StrokeCap.Round)
                val breeze = 3.5f * sin(now / 1900f + blossom.appear * 9f)
                if (blossom.bud) drawBud(blossom.at, blossom.size * open, blossom.turn + breeze, blossom.tint, ink, leafDark)
                else drawBlossom(blossom.at, blossom.size * open, blossom.turn + breeze, blossom.tint, ink, heart)
            }
        }
        (if (showPetals) garden.petals.toList() else emptyList()).forEach { petal ->
            val caught = petal.caughtAtMs
            if (caught != null && now >= caught) return@forEach
            val age = (now - petal.bornMs) / 1000f
            val flutter = .3f + .7f * abs(cos(petal.omega * 1.7f * age + petal.phase))
            val alpha = (age / .7f).coerceIn(0f, 1f)
            drawFallingPetal(Offset(petal.x(now), petal.y(now)), petal.size, petal.turn(now), flutter, petal.tint, ink, alpha)
        }
        if (showPetals) {
            garden.drops.toList().forEach { drawLeaf(Offset(it.x(now), it.y(now)), it.length, it.turn(now), if (it.dark) leafDark else leafLight) }
            garden.fallen.toList().forEach { drawLeaf(Offset(it.x, it.y), it.length, it.turn, if (it.dark) leafDark else leafLight) }
            garden.gusts.toList().forEach { drawLeaf(Offset(it.x(now), it.y(now)), it.length, it.turn(now), if (it.dark) leafDark else leafLight) }
        }
        (if (showPetals) garden.rests.toList() else emptyList()).forEach { rest ->
            val t = ((now - rest.sinceMs) / PetalField.REST_MS.toFloat()).coerceIn(0f, 1f)
            drawFallingPetal(Offset(rest.x, rest.y), 7f * d, rest.turn, 1f, rest.tint, ink, 1f - t * t * t)
        }
    }
}

/** Where Mimi stands, in stage coordinates, for the planner. */
internal class StageGeometry(
    val railLeft: Float, val railTop: Float, val railWidth: Float, val petHeight: Float,
    val slots: Int, val rtl: Boolean, val d: Float,
)

/**
 * Plans one catch at a time. A petal's path is a plain function of time, so the planner can read where it will be
 * when it reaches her paws, send her to stand exactly there, have her look up as it nears, and start the leap so the
 * clap lands on it. After the play she leaves the petal on the ground and walks away from it.
 */
internal class PetalPlay {
    private enum class Phase { Idle, Walking, Watching, Catching }

    private var phase = Phase.Idle
    private var petal: Petal? = null
    private var stand = 0f
    private var direction = 1
    private var catchAt = 0L
    private var finishAt = 0L
    private var cooldown = 0L

    private fun slotOf(x: Float, g: StageGeometry): Float {
        var ratio = (x - g.railLeft) / g.railWidth
        if (g.rtl) ratio = 1f - ratio
        return ratio * g.slots - .5f
    }

    private fun xOf(slot: Float, g: StageGeometry): Float {
        var ratio = (slot + .5f) / g.slots
        if (g.rtl) ratio = 1f - ratio
        return g.railLeft + g.railWidth * ratio
    }

    fun abort(now: Long, motion: MimiMotion, garden: PetalField) {
        if (phase == Phase.Idle) return
        val planned = petal
        if (planned != null) {
            if (phase == Phase.Catching) garden.petals.remove(planned) else planned.caughtAtMs = null
        }
        motion.lookUp(false)
        petal = null
        phase = Phase.Idle
        cooldown = now + 5000
    }

    fun step(now: Long, free: Boolean, g: StageGeometry, garden: PetalField, motion: MimiMotion) {
        if (!free) return abort(now, motion, garden)
        when (phase) {
            Phase.Idle -> if (now >= cooldown && motion.calm) plan(now, g, garden, motion)
            Phase.Walking -> {
                val planned = petal ?: return abort(now, motion, garden)
                if (now > catchAt - CATCH_APEX_MS - 500) return abort(now, motion, garden)
                if (motion.settled) {
                    if (abs(motion.slot - stand) > .08f) return abort(now, motion, garden)
                    motion.face((direction > 0) == g.rtl)
                    motion.lookUp(true)
                    phase = Phase.Watching
                }
                if (planned.caughtAtMs == null) abort(now, motion, garden)
            }
            Phase.Watching -> {
                if (abs(motion.slot - stand) > .08f) return abort(now, motion, garden)
                if (now >= catchAt - CATCH_APEX_MS) {
                    if (now > catchAt - CATCH_APEX_MS + 160) return abort(now, motion, garden)
                    motion.lookUp(false)
                    motion.play(MimiClip.PetalCatch)
                    finishAt = now + MimiClip.PetalCatch.poses.sumOf { it.second }
                    phase = Phase.Catching
                }
            }
            Phase.Catching -> if (now >= finishAt) {
                val planned = petal
                if (planned != null) {
                    garden.petals.remove(planned)
                    val centre = xOf(motion.slot, g)
                    garden.rests += RestingPetal(centre + direction * 22f * g.d, g.railTop - 5f * g.d, now, planned.tint, 24f * direction)
                }
                // She has let it go: the petal stays where it fell and she wanders back to her own tab.
                motion.home()
                petal = null
                phase = Phase.Idle
                cooldown = now + 24_000
            }
        }
    }

    private fun plan(now: Long, g: StageGeometry, garden: PetalField, motion: MimiMotion) {
        // Her paws are 14dp above the top of her box at the top of the leap.
        val yCatch = g.railTop - g.petHeight - 14f * g.d
        var best: Petal? = null
        var bestAt = Long.MAX_VALUE
        var bestStand = 0f
        var bestDirection = 1
        for (candidate in garden.petals) {
            if (candidate.caughtAtMs != null) continue
            val at = candidate.bornMs + ((yCatch - candidate.y0) / candidate.fall * 1000f).toLong()
            val lead = at - now
            if (lead < 4500 || lead > 14_000 || at >= bestAt) continue
            val catchX = candidate.x(at)
            for (side in intArrayOf(1, -1)) {
                val standX = catchX - side * 20f * g.d
                if (standX < g.railLeft + 28f * g.d || standX > g.railLeft + g.railWidth - 28f * g.d) continue
                best = candidate
                bestAt = at
                bestStand = standX
                bestDirection = side
                break
            }
        }
        val chosen = best ?: return
        petal = chosen
        catchAt = bestAt
        direction = bestDirection
        stand = slotOf(bestStand, g).coerceIn(0f, (g.slots - 1).toFloat())
        chosen.caughtAtMs = catchAt
        motion.goTo(stand)
        phase = Phase.Walking
    }

    companion object {
        /** Milliseconds from the start of the catch clip to the top of the leap, when the paws meet the petal. */
        const val CATCH_APEX_MS = 390L
    }
}

/**
 * The living corners: vines that climb the screen edges and bloom, petals that drift loose, and the planner that sends
 * Mimi to catch one. It stays composed so the garden does not regrow when a detail screen opens and closes.
 */
internal class BlossomState {
    val garden = PetalField()
    val play = PetalPlay()

    /** Set from the accelerometer thread when the phone is shaken; the frame loop picks it up. */
    @Volatile var shaken = false
}

/**
 * Drawn twice from one state: the vines sit behind the screen so they never cover a control, and the petals drift in
 * front. Only the front layer runs the clock and the catch planner.
 */
@Composable
internal fun BlossomLayer(
    state: BlossomState, placement: MimiPlacement, front: Boolean, visible: Boolean, free: Boolean, quiet: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var animate by remember { mutableStateOf(false) }
    LifecycleResumeEffect(quiet) {
        animate = !quiet && ValueAnimator.areAnimatorsEnabled()
        onPauseOrDispose { animate = false }
    }
    val garden = state.garden
    val play = state.play
    val canCatch by rememberUpdatedState(free)
    val context = androidx.compose.ui.platform.LocalContext.current
    // Three hard jolts inside a second count as a shake.
    DisposableEffect(front, animate) {
        val manager = if (front && animate) context.getSystemService(SensorManager::class.java) else null
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (manager == null || sensor == null) return@DisposableEffect onDispose { }
        val listener = object : SensorEventListener {
            var strikes = 0
            var first = 0L
            var last = 0L
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                if (kotlin.math.sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH < 2.3f) return
                val at = event.timestamp / 1_000_000L
                if (at - last < 120) return
                last = at
                if (at - first > 900) { first = at; strikes = 0 }
                if (++strikes >= 3) { strikes = 0; state.shaken = true }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { manager.unregisterListener(listener) }
    }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    BoxWithConstraints(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val d = density.density
        val vines = remember(width, height, d) { buildVines(width, height, d) }
        val petHeight = with(density) { 52.dp.toPx() }
        LaunchedEffect(animate, visible, vines, rtl, origin) {
            if (!front || !animate || !visible || width <= 0f) return@LaunchedEffect
            var last = 0L
            var shown = 0L
            var tumbleCooldown = 0L
            try {
                while (true) {
                    val ms = withFrameNanos { it / 1_000_000 }
                    last = ms
                    // Thirty frames a second is plenty for drifting petals and spares the battery.
                    if (ms - shown < 30) continue
                    shown = ms
                    val rail = placement.rail
                    val line = rail?.let { RestLine(it.left - origin.x, it.left - origin.x + it.width, it.top - origin.y) }
                    garden.advance(ms, vines, width, height, d, line)
                    val ready = canCatch && rail != null && !placement.motion.holding
                    if (state.shaken) {
                        state.shaken = false
                        garden.scatter(ms, d)
                        if (ready && ms >= tumbleCooldown) {
                            play.abort(ms, placement.motion, garden)
                            placement.motion.play(MimiClip.Tumble)
                            tumbleCooldown = ms + 8000
                        }
                    }
                    val geometry = rail?.let {
                        StageGeometry(it.left - origin.x, it.top - origin.y, it.width, petHeight, 4, rtl, d)
                    }
                    if (geometry != null) play.step(ms, ready, geometry, garden, placement.motion)
                    else play.abort(ms, placement.motion, garden)
                }
            } finally {
                play.abort(last, placement.motion, garden)
            }
        }
        if (visible) BlossomGarden(garden, vines, showVines = !front, showPetals = front, Modifier.matchParentSize())
    }
}
