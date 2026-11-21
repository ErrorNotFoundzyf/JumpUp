package cn.family.jumpcounter

import org.junit.Assert.*
import org.junit.Test

class WorkoutControllerTest {
    @Test fun manualEntriesDoNotInventAlgorithmOrCompletedSets() {
        val r=WorkoutRecord("manual",WorkoutPlan(),0,0,"COMPLETE",emptyList(),source="MANUAL",algorithm="manual",manualCount=120,manualElapsedMs=60000)
        assertEquals(120,r.count);assertEquals(60000,r.elapsedMs);assertEquals(0,r.completedSets);assertTrue(r.isManual)
    }
    @Test fun unknownManualDurationRemainsDistinctFromZero() {
        val r=WorkoutRecord("manual",WorkoutPlan(),0,0,"COMPLETE",emptyList(),source="MANUAL",manualCount=120)
        assertNull(r.manualElapsedMs);assertEquals(0,r.elapsedMs);assertNotNull(r.copy(manualElapsedMs=0).manualElapsedMs)
    }
    @Test fun manualEditingKeepsTheRecordIdentity() {
        val r=WorkoutRecord("manual",WorkoutPlan(),0,0,"COMPLETE",emptyList(),source="MANUAL",manualCount=120)
        val edited=r.copy(manualCount=130,note="补记");assertEquals(r.id,edited.id);assertEquals(130,edited.count);assertEquals(120,r.count)
    }
    @Test fun auditionHasFixedThreeSecondSchedule() {
        assertEquals(listOf(0L,1000L,2000L,3000L),CountdownBeats.events.map {it.first})
        assertEquals(listOf("n3","n2","n1","start"),CountdownBeats.events.map {it.second})
    }
    private fun started(plan: WorkoutPlan=WorkoutPlan()):WorkoutController = WorkoutController().apply {
        start(plan,0,1_000_000);tick(0,true);tick(3000,true);assertEquals(Phase.WORK,phase);cues.clear()
    }
    @Test fun firstStartWaitsWithoutFixedPositioningDelay() {
        val w=WorkoutController();w.start(WorkoutPlan(),0);w.tick(0,true)
        assertEquals(Phase.COUNTDOWN,w.phase);assertEquals(3000,w.preparationRemaining(0));assertEquals(listOf(VoiceCue("position"),VoiceCue("digit",3)),w.cues)
        w.tick(3000,true);assertEquals(Phase.WORK,w.phase);assertEquals(60000,w.remaining(3000))
    }
    @Test fun waitingHasNoTimeoutAndNoCountingWindow() {
        val w=WorkoutController();w.start(WorkoutPlan(),0)
        w.tick(3600000,false);assertEquals(Phase.WAITING,w.phase);assertEquals(60000,w.remaining(3600000));assertFalse(w.acceptsFrame(3600000));assertEquals(0,w.count)
    }
    @Test fun spokenCountdownIsThreeTwoOneStartExactlyOnce() {
        val w=WorkoutController();w.start(WorkoutPlan(),0);w.cues.clear()
        for(t in 0L..3000L step 100)w.tick(t,true)
        assertEquals(listOf(VoiceCue("digit",3),VoiceCue("digit",2),VoiceCue("digit",1),VoiceCue("start")),w.cues)
    }
    @Test fun losingPoseCancelsAndRestartsFullCountdown() {
        val w=WorkoutController();w.start(WorkoutPlan(),0);w.tick(0,true);w.tick(2000,false)
        assertEquals(Phase.WAITING,w.phase);w.tick(9000,true);w.tick(11999,true);assertEquals(Phase.COUNTDOWN,w.phase);w.tick(12000,true);assertEquals(Phase.WORK,w.phase)
    }
    @Test fun timedRoundEndsOnDeadlineEvenWithoutPose() {
        val w=started(WorkoutPlan(durationSec=30));w.updateCount(71,5000);w.tick(32999,false);assertEquals(Phase.WORK,w.phase)
        w.tick(33000,false);assertEquals(Phase.ENDING,w.phase);assertEquals(30000,w.elapsed(999999));assertFalse(w.acceptsFrame(33000));assertTrue(w.acceptsFrame(32999))
        w.completeRound(33100);assertEquals(Phase.DONE,w.phase);assertEquals(71,w.totalCount)
    }
    @Test fun countedRoundHasNoDurationDeadline() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED,target=200));w.updateCount(199,5000);w.tick(3_600_000,false)
        assertEquals(Phase.WORK,w.phase);assertEquals(3_597_000,w.elapsed(3_600_000));w.updateCount(200,3_600_000);assertEquals(Phase.ENDING,w.phase)
    }
    @Test fun countedGoalAcceptsBatchCrossingAndPreservesActualCount() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED,target=200));w.updateCount(201,5000);w.completeRound(5100)
        assertEquals(201,w.rounds.single().rawCount);assertEquals(Phase.REST,w.phase);assertEquals(0,w.count);assertEquals(2,w.roundIndex)
    }
    @Test fun threeSetsHaveTwoRestsAndNoFinalRest() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED,target=1,sets=3,restSec=30));w.updateCount(1,4000);w.completeRound(4000)
        w.tick(34000,true);assertEquals(Phase.WORK,w.phase);w.updateCount(1,35000);w.completeRound(35000)
        w.tick(65000,true);w.updateCount(1,66000);w.completeRound(66000)
        assertEquals(Phase.DONE,w.phase);val r=w.finish(66000);assertEquals(3,r.count);assertEquals(60000,r.restMs);assertEquals(3,r.completedSets)
    }
    @Test fun restCountdownIsContainedInRestDuration() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED,target=1,restSec=30));w.updateCount(1,4000);w.completeRound(4000);w.cues.clear()
        w.tick(31000,true);w.tick(32000,true);w.tick(33000,true);w.tick(34000,true)
        assertEquals(Phase.WORK,w.phase);assertEquals(listOf(VoiceCue("digit",3),VoiceCue("digit",2),VoiceCue("digit",1),VoiceCue("start")),w.cues)
    }
    @Test fun zeroAndShortRestsDoNotAddThreeSeconds() {
        for(rest in 0..2){val w=started(WorkoutPlan(WorkoutMode.COUNTED,target=1,restSec=rest));w.updateCount(1,4000);w.completeRound(4000)
            w.tick(4000+rest*1000L,true);assertEquals(Phase.WORK,w.phase)}
    }
    @Test fun nextSetWaitsForPoseWhenRestEnds() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED,target=1,restSec=30));w.updateCount(1,4000);w.completeRound(4000)
        w.tick(34000,false);assertEquals(Phase.WAITING,w.phase);w.tick(60000,true);w.tick(63000,true);assertEquals(Phase.WORK,w.phase);assertEquals(0,w.elapsed(63000))
    }
    @Test fun interruptedRestCountdownMustRestartAfterRest() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED,target=1,restSec=30));w.updateCount(1,4000);w.completeRound(4000)
        w.tick(31000,true);w.tick(32000,false);w.tick(34000,true);assertEquals(Phase.WAITING,w.phase)
        w.tick(35000,true);w.tick(38000,true);assertEquals(Phase.WORK,w.phase)
    }
    @Test fun pausePreservesCountAndTimedRemaining() {
        val w=started();w.updateCount(48,28000);w.pause(28000);assertEquals(35000,w.remaining(90000));assertEquals(48,w.count)
        w.resume(100000);w.tick(100000,true);w.tick(103000,true);assertEquals(35000,w.remaining(103000));assertEquals(48,w.count);assertFalse(w.acceptsFrame(27999))
    }
    @Test fun countedPauseExcludesAwayAndPreparationTime() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED));w.updateCount(48,38000);w.pause(38000);w.resume(100000);w.tick(100000,true);w.tick(103000,true)
        assertEquals(35000,w.elapsed(103000));assertEquals(36000,w.elapsed(104000));assertEquals(48,w.count)
    }
    @Test fun pauseInRestResumesTheRemainingRest() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED,target=1,restSec=30));w.updateCount(1,4000);w.completeRound(4000);w.pause(14000)
        assertEquals(20000,w.restRemaining(90000));w.resume(100000);assertEquals(Phase.REST,w.phase);w.tick(120000,true);assertEquals(Phase.WORK,w.phase)
    }
    @Test fun restExtensionAndEarlyStartKeepWorkTimeSeparate() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED,target=1,restSec=30));w.updateCount(1,4000);w.completeRound(4000);w.extendRest(14000)
        assertEquals(50000,w.restRemaining(14000));w.skipRest(24000);assertEquals(Phase.WAITING,w.phase);w.tick(25000,true);w.tick(28000,true);assertEquals(0,w.elapsed(28000))
    }
    @Test fun earlyFinishSavesPartialRoundWithoutCompletingIt() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED));w.updateCount(44,13000);val r=w.finish(13000)
        assertEquals("EARLY",r.status);assertEquals(44,r.count);assertEquals(0,r.completedSets);assertEquals(10000,r.elapsedMs)
    }
    @Test fun snapshotRestoreIsPausedAndPreservesProgress() {
        val original=started(WorkoutPlan(WorkoutMode.COUNTED));original.updateCount(44,13000);val saved=original.snapshot(13000)
        val w=WorkoutController();w.restore(saved,100000);w.tick(200000,true);assertEquals(Phase.PAUSED,w.phase);assertEquals(44,w.count);assertEquals(10000,w.elapsed(200000))
        w.resume(201000);w.tick(201000,true);w.tick(204000,true);assertEquals(Phase.WORK,w.phase)
    }
    @Test fun timedExpiryCannotBecomeAnIndefinitePause() {
        val w=started(WorkoutPlan(durationSec=30));w.pause(33001);assertEquals(Phase.ENDING,w.phase);w.completeRound(33001);assertEquals(Phase.DONE,w.phase)
    }
    @Test fun inFlightCountCanCompleteTheGoalWhenResumeIsPressed() {
        val w=started(WorkoutPlan(WorkoutMode.COUNTED,target=10));w.updateCount(9,4000);w.pause(4100);w.updateCount(10,4200)
        assertEquals(Phase.PAUSED,w.phase);w.resume(10000);assertEquals(Phase.ENDING,w.phase)
    }
    @Test fun completedPendingTimedSnapshotDoesNotRestartExpiredWork() {
        val old=started(WorkoutPlan(durationSec=30));old.tick(33000,true);val saved=old.snapshot(33000)
        val w=WorkoutController();w.restore(saved,100000);w.resume(100000);assertEquals(Phase.ENDING,w.phase)
    }
    @Test fun correctionDoesNotOverwriteOriginalCount() {
        val row=RoundRecord(1,68,18000,true,32);assertEquals(68,row.rawCount);assertEquals(32,row.count)
    }
    @Test fun planExpressesTotalTargetWithoutTimeBudget() {
        val plan=WorkoutPlan(WorkoutMode.COUNTED,target=200,sets=3);assertEquals(600,plan.totalTarget);assertEquals(3,plan.roundCount)
    }
    @Test fun restoredEightSecondsNeverAnnouncesTenSeconds() {
        val old=started(WorkoutPlan(durationSec=30));val saved=old.snapshot(25000)
        val w=WorkoutController();w.restore(saved,100000);w.resume(100000);w.tick(100000,true);w.tick(103000,true);w.cues.clear();w.tick(103080,true)
        assertFalse(w.cues.any {it.key=="ten"});assertEquals(7920,w.remaining(103080))
    }
    @Test fun tenSecondRoundDoesNotInterruptStartWithTenSecondWarning() {
        val w=started(WorkoutPlan(durationSec=10));w.tick(3080,true);assertFalse(w.cues.any {it.key=="ten"})
    }
}
