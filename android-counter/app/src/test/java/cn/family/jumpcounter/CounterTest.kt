package cn.family.jumpcounter

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class CounterTest {
    private fun wave(c: JumpCounter, fps: Int, jumps: Int, frequency: Double, start: Long = 0): Long {
        val duration = (jumps * 1000 / frequency).toLong()
        var t = 0L
        while (t <= duration) {
            // Hip image position rises (smaller Y) at the top of each jump.
            val y = 0.60 - 0.025 * (1 - cos(2 * PI * frequency * t / 1000))
            c.update(start + t, y, 0.22, true)
            t += (1000 / fps)
        }
        return start + duration
    }
    @Test fun countsDifferentCadences() {
        for (hz in listOf(1.5, 2.0, 3.0)) for (fps in listOf(20, 30)) {
            val c = JumpCounter(); wave(c, fps, 20, hz)
            assertTrue("$hz Hz / $fps fps: ${c.count}", c.count in 19..20)
        }
    }
    @Test fun thresholdsScaleWithCameraDistance() {
        for (scale in listOf(.08, .16, .32)) {
            val c = JumpCounter()
            for (t in 0L..10000L step 33) {
                val y = .6 - scale * .11 * (1 - cos(2 * PI * 2 * t / 1000))
                c.update(t, y, scale, true)
            }
            assertTrue("torso=$scale: ${c.count}", c.count in 19..20)
        }
    }
    @Test fun stillnessAndSmallNoiseDoNotCount() {
        val c = JumpCounter()
        for (t in 0L..10000L step 33) c.update(t, .6 + .001 * sin(t.toDouble()), .22, true)
        assertEquals(0, c.count)
    }
    @Test fun missingPoseCannotCompleteCycle() {
        val c = JumpCounter()
        c.update(0, .6, .22, true); c.update(50, .56, .22, true)
        c.update(100, .6, .22, false); c.update(150, .6, .22, true)
        assertEquals(0, c.count)
    }
    @Test fun pauseBreaksPartialCycleAndKeepsCount() {
        val c = JumpCounter(); val end = wave(c, 30, 10, 2.0)
        val before = c.count; c.breakCycle()
        c.update(end + 5000, .6, .22, true)
        assertEquals(before, c.count)
        wave(c, 30, 10, 2.0, end + 5100)
        assertTrue(c.count in (before + 9)..(before + 10))
    }
    @Test fun gapsAndOutOfOrderSamplesAreNotGuessed() {
        val c = JumpCounter()
        c.update(100, .6, .22, true); c.update(133, .55, .22, true)
        c.update(50, .6, .22, true); c.update(800, .6, .22, true)
        assertEquals(0, c.count)
    }
    @Test fun sessionPauseResumePreservesTimeAndRejectsOldFrames() {
        val s = TrainingSession(); s.start(0, 60000)
        assertFalse(s.tick(5000, true)); assertTrue(s.tick(8000, true))
        s.setCount(48); s.pause(33000)
        assertEquals(35000, s.remaining); assertFalse(s.acceptsFrame(33001))
        // Continue is tapped beside the phone, with no full body in view.
        s.resume(100000); assertFalse(s.acceptsFrame(100001))
        assertFalse(s.tick(105000, false)); assertFalse(s.tick(110000, true))
        assertTrue(s.tick(113000, true))
        assertEquals(48, s.count); assertEquals(35000, s.remaining)
        assertFalse(s.acceptsFrame(32999)); assertTrue(s.acceptsFrame(113000))
        s.tick(148000, true); assertEquals(TrainingSession.State.DONE, s.state)
        assertFalse(s.acceptsFrame(148000))
    }
    @Test fun exactBoundaryIsNotCounted() {
        val s = TrainingSession(); s.start(0, 1000); s.tick(5000, true); s.tick(8000, true)
        assertTrue(s.acceptsFrame(8999)); assertFalse(s.acceptsFrame(9000))
    }
    @Test fun startBesidePhoneWaitsForBodyWithoutConsumingTrainingTime() {
        val s = TrainingSession(); s.start(0, 60000)
        for (now in 0L..30000L step 1000) {
            assertFalse(s.tick(now, false))
            assertEquals(TrainingSession.State.PREPARING, s.state)
            assertEquals(60000L, s.remaining)
            assertEquals(0, s.count)
            assertFalse(s.acceptsFrame(now))
        }
        assertEquals(TrainingSession.PreparationStage.WAITING_FOR_POSE, s.preparationStage)
        assertFalse(s.tick(31000, true))
        assertEquals(TrainingSession.PreparationStage.COUNTDOWN, s.preparationStage)
        assertFalse(s.tick(33999, true))
        assertTrue(s.tick(34000, true))
        assertEquals(60000L, s.remaining)
        assertEquals(34000L, s.activeFrom)
    }
    @Test fun evenReadyUserGetsWalkingTimeAndFullCountdown() {
        val s = TrainingSession(); s.start(1000, 30000)
        assertFalse(s.tick(1000, true))
        assertEquals(TrainingSession.PreparationStage.POSITIONING, s.preparationStage)
        assertEquals(5000L, s.preparationRemaining(1000))
        assertFalse(s.tick(5999, true))
        assertFalse(s.tick(6000, true))
        assertEquals(3000L, s.preparationRemaining(6000))
        assertFalse(s.tick(8999, true))
        assertTrue(s.tick(9000, true))
    }
    @Test fun losingPoseDuringCountdownWaitsThenRestartsCountdown() {
        val s = TrainingSession(); s.start(0, 30000)
        s.tick(5000, true)
        assertFalse(s.tick(7000, false))
        assertEquals(TrainingSession.PreparationStage.WAITING_FOR_POSE, s.preparationStage)
        assertFalse(s.tick(9000, true))
        assertFalse(s.tick(11999, true))
        assertFalse(s.acceptsFrame(11999))
        assertTrue(s.tick(12000, true))
        assertEquals(30000L, s.remaining)
    }
    @Test fun missingPoseAtStartDeadlineNeverStartsBlindly() {
        val s = TrainingSession(); s.start(0, 30000)
        s.tick(5000, true)
        assertFalse(s.tick(8000, false))
        assertEquals(TrainingSession.State.PREPARING, s.state)
        assertFalse(s.acceptsFrame(8000))
        assertFalse(s.tick(9000, true))
        assertTrue(s.tick(12000, true))
    }
    @Test fun manuallyPausedPreparationDoesNotRestartOnPoseDetection() {
        val s = TrainingSession(); s.start(0, 30000)
        s.tick(5000, false); s.pause(6000)
        assertEquals(TrainingSession.State.PAUSED, s.state)
        assertFalse(s.tick(50000, true))
        assertEquals(TrainingSession.State.PAUSED, s.state)
        s.resume(51000)
        assertFalse(s.tick(56000, true)); assertTrue(s.tick(59000, true))
        assertEquals(30000L, s.remaining)
    }
}
