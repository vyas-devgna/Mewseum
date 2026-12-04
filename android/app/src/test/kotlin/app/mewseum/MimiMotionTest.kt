package app.mewseum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MimiMotionTest {
    @Test fun dragFinishesAtTheFingerThenTabChangeRetargets() {
        val mimi = MimiMotion(0, 3)
        mimi.tick(0, night = false)
        mimi.chase(1.75f)
        val poses = (16L..160L step 16).map { time -> mimi.tick(time, false); mimi.frame.pose }
        mimi.finishChase()
        (176L..1500L step 16).forEach { mimi.tick(it, false) }
        assertTrue(poses.toSet().size > 1)
        assertEquals(1.75f, mimi.frame.position, .01f)
        mimi.select(3)
        (1512L..2600L step 16).forEach { mimi.tick(it, false) }
        assertEquals(3f, mimi.frame.position, .01f)
    }

    @Test fun liftAndDropDoesNotSpringBackToTheSelectedTab() {
        val mimi = MimiMotion(0, 3)
        mimi.tick(0, false)
        mimi.pickUp()
        mimi.tick(16, false)
        assertEquals(MimiPose.Dangle, mimi.frame.pose)
        assertTrue(mimi.frame.lift > 0)
        mimi.dropAt(2.25f)
        (32L..600L step 16).forEach { mimi.tick(it, false) }
        assertEquals(2.25f, mimi.frame.position, .01f)
        assertEquals(0f, mimi.frame.lift, .01f)
    }

    @Test fun sleepingAndReducedMotionHaveStaticFrames() {
        val mimi = MimiMotion(1, 3)
        assertTrue(mimi.tick(0, false) > 1000)
        mimi.tick(15_000, false)
        assertEquals(MimiPose.Sleep2, mimi.frame.pose)
        mimi.still()
        assertEquals(MimiFrame(1f), mimi.frame)
    }
}
