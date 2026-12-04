package app.mewseum

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

internal data class MimiFrame(
    val position: Float,
    val pose: MimiPose = MimiPose.Sit,
    val facesStart: Boolean = false,
    val lift: Float = 0f,
)

internal enum class MimiClip(vararg val poses: Pair<MimiPose, Long>) {
    Purr(MimiPose.Purr to 590L, MimiPose.Blink to 100L),
    Pounce(MimiPose.Crouch to 100L, MimiPose.Jump to 110L, MimiPose.Pounce to 150L, MimiPose.Land to 130L),
    Drop(MimiPose.Dangle to 125L, MimiPose.Land to 135L, MimiPose.Sit to 90L),
    WalkStop(MimiPose.Land to 105L),
    ChaseStop(MimiPose.Skid to 140L, MimiPose.Land to 95L),
    Scratch(MimiPose.Skid to 130L, MimiPose.Scratch to 130L, MimiPose.Alert to 110L,
        MimiPose.Scratch to 130L, MimiPose.Alert to 100L),
    Wake(MimiPose.Wake to 320L, MimiPose.Alert to 130L),
    Groom(MimiPose.Groom1 to 160L, MimiPose.Groom2 to 160L, MimiPose.Groom1 to 160L,
        MimiPose.Groom2 to 160L, MimiPose.Groom1 to 130L),
    Yawn(MimiPose.Yawn1 to 160L, MimiPose.Yawn2 to 430L, MimiPose.Yawn1 to 170L),
    Nudge(MimiPose.Alert to 400L, MimiPose.LookRight to 280L),
    Scroll(MimiPose.Run1 to 70L, MimiPose.Run2 to 70L, MimiPose.Run3 to 70L,
        MimiPose.Run4 to 70L, MimiPose.Run1 to 70L, MimiPose.Run2 to 70L, MimiPose.Skid to 140L),
    ImportHop(MimiPose.Jump to 120L, MimiPose.Land to 120L, MimiPose.Parcel to 420L),
    // A shake of the phone: startled, flops onto her back, delighted, then rights herself.
    Tumble(MimiPose.Alert to 240L, MimiPose.PetalPlay to 2000L, MimiPose.Wake to 300L, MimiPose.Alert to 120L),
    // Crouch, spring (the paws meet the petal 390ms in), clap it, hold it, roll over and bat it, sniff it, let it go.
    PetalCatch(MimiPose.PetalCrouch to 170L, MimiPose.PetalLeap to 220L, MimiPose.PetalClap to 260L,
        MimiPose.PetalHold to 700L, MimiPose.PetalPlay to 1400L, MimiPose.PetalSniff to 800L, MimiPose.PetalLeave to 900L),
}

// Positions use tab slots so a layout direction or width change cannot move an input target.
internal class MimiMotion(initialTab: Int, private val lastSlot: Int) {
    var frame by mutableStateOf(MimiFrame(initialTab.toFloat()))
        private set

    val wake = Channel<Unit>(Channel.CONFLATED)
    private var tab = initialTab
    private var target = initialTab.toFloat()
    private var position = target
    private var velocity = 0f
    private var stride = 0f
    private var facesStart = false
    private var chase = false
    private var arrived = true
    private var held = false
    private var lift = 0f
    private var dropHeight = 0f
    private var parcel = false
    private var watching = false
    private var lookingUp = false
    private var lastMs: Long? = null
    private var idleMs: Long? = null
    private var startedMs: Long? = null
    private var clip: MimiClip? = null

    fun select(index: Int) {
        if (index == tab) return
        tab = index
        chase = false
        target = index.toFloat()
        arrived = abs(position - target) <= .005f
        interrupt()
        if (arrived) play(MimiClip.WalkStop)
    }

    fun lookForSearch(active: Boolean) {
        if (active == watching) return
        watching = active
        interrupt()
    }

    /** Where she stands, in tab slots. */
    val slot: Float get() = position

    val holding: Boolean get() = held

    /** Standing still on the bar with nothing queued, so something small can catch her attention. */
    val settled: Boolean get() = !held && clip == null && arrived && abs(target - position) <= .005f

    /** Settled and not already dozing: a sleeping cat does not leap for a petal. */
    val calm: Boolean get() = settled && !parcel && !watching && !lookingUp &&
        (idleMs?.let { (lastMs ?: it) - it < 8_000 } ?: true)

    fun face(start: Boolean) {
        facesStart = start
    }

    fun lookUp(active: Boolean) {
        if (active == lookingUp) return
        lookingUp = active
        interrupt()
    }

    /** Walk, not chase, to a slot. */
    fun goTo(slot: Float) {
        target = slot.coerceIn(0f, lastSlot.toFloat())
        chase = false
        arrived = abs(position - target) <= .005f
        interrupt()
    }

    /** Wander back to her own tab after a detour. */
    fun home() = goTo(tab.toFloat())

    fun carry(active: Boolean) {
        if (active == parcel) return
        parcel = active
        if (active) play(MimiClip.ImportHop) else interrupt()
    }

    fun chase(slot: Float) {
        val destination = slot.coerceIn(0f, lastSlot.toFloat())
        if (abs(destination - target) < .002f) return
        target = destination
        chase = true
        arrived = false
        interrupt()
    }

    fun finishChase() {
        // Keep the final finger position as the destination and finish the running stride there.
        idleMs = null
        wake.trySend(Unit)
    }

    fun pickUp() {
        held = true
        chase = false
        velocity = 0f
        lift = 22f
        target = position
        interrupt()
    }

    fun dropAt(slot: Float, fell: Boolean = false) {
        target = slot.coerceIn(0f, lastSlot.toFloat())
        drop(fell)
    }

    // A fall has already reached the ledge, so it lands on impact instead of hopping down from where it was held.
    fun drop(fell: Boolean = false) {
        if (!held) return
        held = false
        position = target
        arrived = true
        dropHeight = if (fell) 0f else lift
        play(MimiClip.Drop)
    }

    fun play(action: MimiClip) {
        clip = action
        startedMs = null
        idleMs = null
        wake.trySend(Unit)
    }

    fun still(index: Int = tab) {
        tab = index
        target = index.toFloat()
        position = target
        velocity = 0f
        held = false
        chase = false
        arrived = true
        lift = 0f
        lastMs = null
        interrupt()
        frame = MimiFrame(target)
    }

    fun resume() {
        lastMs = null
        idleMs = null
    }

    private fun interrupt() {
        clip = null
        startedMs = null
        idleMs = null
        wake.trySend(Unit)
    }

    // Return the next cel deadline. Zero asks for the next display frame during active motion.
    fun tick(now: Long, night: Boolean): Long {
        val elapsed = (lastMs?.let { now - it } ?: 16).coerceIn(0, 32) / 1000f
        lastMs = now
        if (held) {
            position = target
            frame = MimiFrame(position, MimiPose.Dangle, facesStart, lift)
            return 60_000
        }
        val remaining = target - position
        if (abs(remaining) > .005f) {
            val running = chase || abs(remaining) > .95f || abs(velocity) > 5f
            val topSpeed = if (running) 9.5f else 4.8f
            val direction = if (remaining < 0f) -1 else 1
            val brakingSpeed = sqrt(2 * 42f * abs(remaining))
            val wantVelocity = direction * minOf(topSpeed, brakingSpeed)
            velocity += (wantVelocity - velocity).coerceIn(-42f * elapsed, 42f * elapsed)
            val movement = velocity * elapsed
            stride += abs(movement)
            position = if (movement * direction > abs(remaining)) target
                else (position + movement).coerceIn(0f, lastSlot.toFloat())
            if (abs(velocity) > .3f) facesStart = velocity < 0
            val poses = if (running) runFrames else walkFrames
            val frameIndex = (stride / if (running) .13f else .105f).toInt() % poses.size
            frame = MimiFrame(position, poses[frameIndex], facesStart)
            return 0
        }
        if (!arrived) {
            arrived = true
            position = target
            velocity = 0f
            val atEdge = position <= .03f || position >= lastSlot - .03f
            play(if (!chase) MimiClip.WalkStop else if (atEdge) MimiClip.Scratch else MimiClip.ChaseStop)
            chase = false
        }
        val playing = clip
        if (playing != null) {
            val start = startedMs ?: now.also { startedMs = it }
            val age = now - start
            val sample = sample(playing.poses, age)
            if (sample != null) {
                val height = when (playing) {
                    MimiClip.Drop -> if (age < 125) dropHeight * (1f - age / 125f)
                        else 8f * sin(((age - 125) / 135f).coerceIn(0f, 1f) * Math.PI).toFloat()
                    MimiClip.Pounce -> if (age in 100..359) 18f * sin((age - 100) / 260.0 * Math.PI).toFloat() else 0f
                    MimiClip.ImportHop -> if (age < 120) 9f * sin(age / 120.0 * Math.PI).toFloat() else 0f
                    MimiClip.PetalCatch -> if (age in 170..609) 16f * sin((age - 170) / 440.0 * Math.PI).toFloat() else 0f
                    else -> 0f
                }
                frame = MimiFrame(position, sample.first, facesStart, height)
                return if (height > 0 || playing in flightClips && age < 360) 0 else sample.second
            }
            clip = null
            startedMs = null
            idleMs = now
        }
        if (parcel || watching || lookingUp) {
            val pose = if (parcel) MimiPose.Parcel else if (lookingUp) MimiPose.PetalLook else MimiPose.LookRight
            frame = MimiFrame(position, pose, facesStart)
            return 60_000
        }
        val idle = now - (idleMs ?: now.also { idleMs = it })
        val groom = if (night) 2_500L else 4_000L
        val yawn = if (night) 5_500L else 9_000L
        val sleep = if (night) 8_000L else 14_000L
        val ambient = when {
            idle >= sleep -> sample(sleepFrames, (idle - sleep) % 1700)!!
            idle >= yawn -> sample(MimiClip.Yawn.poses, idle - yawn)
                ?: idleFrame(idle - yawn, sleep - idle)
            idle >= groom -> sample(MimiClip.Groom.poses, idle - groom)
                ?: idleFrame(idle - groom, yawn - idle)
            else -> idleFrame(idle, groom - idle)
        }
        frame = MimiFrame(position, ambient.first, facesStart)
        return ambient.second
    }

    private fun idleFrame(age: Long, untilNext: Long): Pair<MimiPose, Long> {
        val next = sample(idleFrames, age % 6900)!!
        return next.first to minOf(next.second, untilNext)
    }

    private fun sample(frames: Array<out Pair<MimiPose, Long>>, at: Long): Pair<MimiPose, Long>? {
        var left = at
        for ((pose, length) in frames) {
            if (left < length) return pose to (length - left)
            left -= length
        }
        return null
    }

    private companion object {
        val flightClips = setOf(MimiClip.Drop, MimiClip.Pounce, MimiClip.ImportHop)
        val walkFrames = arrayOf(MimiPose.Walk1, MimiPose.Walk2, MimiPose.Walk3, MimiPose.Walk4)
        val runFrames = arrayOf(MimiPose.Run1, MimiPose.Run2, MimiPose.Run3, MimiPose.Run4)
        val sleepFrames = arrayOf(MimiPose.Sleep1 to 850L, MimiPose.Sleep2 to 850L)
        val idleFrames = arrayOf(MimiPose.Sit to 1715L, MimiPose.Blink to 95L, MimiPose.Sit to 1400L,
            MimiPose.Tail to 160L, MimiPose.Sit to 1100L, MimiPose.LookRight to 540L,
            MimiPose.Sit to 1100L, MimiPose.LookLeft to 300L, MimiPose.Sit to 490L)
    }
}
