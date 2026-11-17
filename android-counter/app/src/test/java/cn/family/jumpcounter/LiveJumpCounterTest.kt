package cn.family.jumpcounter

import cn.family.jumpcounter.counter.AlternatingJumpCounterV3
import cn.family.jumpcounter.counter.AlternatingJumpCounterV3.Frame
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToLong

class LiveJumpCounterTest {
    private fun sample(t: Long, offset: Long = 0, feet: Boolean = true): Frame {
        val w = cos(2 * PI * 3 * t / 1000)
        val leg = cos(PI * 3 * t / 1000)
        val body = .45 + .008 * w
        return Frame(t + offset, body, .2, true, body, body,
            .8 + .012 * w + .035 * leg, .8 + .012 * w - .035 * leg, feet)
    }

    @Test fun realAdapterPreservesValidatedCounterAcrossPauseResume() {
        val c = LiveJumpCounter()
        for (start in listOf(80_000L, 200_000L)) {
            c.beginSegment(start, start + 6001)
            for (i in 0..180) assertTrue(c.update(sample((i * 1000.0 / 30).roundToLong(), start)))
            c.closeWindow(start + 6001); c.finishSegment()
        }
        assertEquals(36, c.count)
        c.finishSegment(); assertEquals("Settlement is idempotent", 36, c.count)
    }

    @Test fun lateFramesBeforePauseAreAdmittedButPausedMotionAndOldSegmentsAreNot() {
        val c = LiveJumpCounter(); c.beginSegment(10_000, 20_000)
        c.update(sample(0, 10_000)); c.closeWindow(10_150)
        assertTrue(c.update(sample(100, 10_000))) // inference finished after pause
        assertFalse(c.update(sample(150, 10_000))) // exclusive pause boundary
        c.finishSegment(); assertEquals("Do not complete an unfinished rise", 0, c.count)
        assertFalse(c.update(sample(133, 10_000))) // sealed segment
        c.beginSegment(30_000, 40_000)
        assertFalse(c.update(sample(149, 10_000)))
        c.update(sample(0, 30_000)); c.finishSegment(); assertEquals(0, c.count)
    }

    @Test fun settlementIncludesConfirmedPendingCycleWithoutObservingFutureFrames() {
        val c = LiveJumpCounter(); c.beginSegment(0, 300)
        c.update(sample(0)); c.update(sample(50)); c.update(sample(100))
        c.update(sample(150)); c.update(sample(200)); c.update(sample(250))
        assertEquals("180ms evidence delay", 0, c.count)
        c.finishSegment(); assertEquals(1, c.count)
        assertFalse(c.update(sample(300))); assertEquals(1, c.count)
    }

    @Test fun confidenceOfAnklesIsIndependentFromBodyAndPreparationStillRequiresBoth() {
        val c = LiveJumpCounter(); c.beginSegment(0, 6001)
        for (i in 0..180) {
            val t = (i * 1000.0 / 30).roundToLong()
            c.update(sample(t, feet = t !in 2200..2799))
        }
        c.finishSegment(); assertEquals(18, c.count)
        val points = List(33) { PosePoint(.5f, .5f, true) }
        val pose = PoseFrame(0, points, 480, 640, .45, .2, true, false, 10)
        assertFalse(pose.reliable); assertTrue(pose.counterFrame().reliable())
        assertFalse(pose.counterFrame().feetReliable())
    }

    @Test fun startWaitAndDeadlineNeverCountPreparationOrAfterTimeMotion() {
        val s = TrainingSession(); val c = LiveJumpCounter(); s.start(0, 1000)
        assertFalse(s.acceptsFrame(7000)); s.tick(5000, true); s.tick(8000, true)
        c.beginSegment(s.activeFrom, s.activeUntil)
        assertFalse(c.update(sample(0, 7999)))
        assertFalse(c.update(sample(0, 9000)))
        s.pause(8500); c.closeWindow(s.activeUntil)
        assertTrue(s.acceptsFrame(8499)); assertFalse(s.acceptsFrame(8500))
        assertTrue(c.update(sample(0, 8499))); assertFalse(c.update(sample(0, 8500)))
        c.finishSegment(); assertEquals(0, c.count)
    }

    @Test fun fixedParametersSupportSynchronousAndAlternatingCadences() {
        for (fps in listOf(15, 20, 30)) for (hz in listOf(2.0, 3.0, 4.0)) for (alt in listOf(false, true)) {
            val c = AlternatingJumpCounterV3(false, false)
            for (i in 0..(18 / hz * fps).roundToLong()) {
                val t = (i * 1000.0 / fps).roundToLong()
                val w = cos(2 * PI * hz * t / 1000); val leg = cos(PI * hz * t / 1000)
                val b = .45 + .0025 * w // weak body cycle requires feet evidence
                c.update(Frame(t, b, .2, true, b, b,
                    .8 + .012 * w + if (alt) .035 * leg else 0.0,
                    .8 + .012 * w - if (alt) .035 * leg else 0.0))
            }
            c.flush(); assertEquals("$fps fps / $hz Hz / alternating=$alt", 18, c.count)
        }
    }

    @Test fun traceContainsUnambiguousEmptySegmentAndFullPrecisionSamples() {
        assertEquals(15, CounterTrace.HEADER.trim().split(',').size)
        val f = sample(33)
        val row = CounterTrace.sample(2, 0, f, 10, 0, 30.0, "initialize").trim().split(',')
        assertEquals(15, row.size); assertEquals("2", row[1])
        assertEquals(f.body(), row[3].toDouble(), 0.0)
        assertEquals(15, CounterTrace.marker("end", 2, 40, 0).trimEnd('\n').split(',').size)
    }
}
