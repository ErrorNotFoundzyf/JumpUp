package cn.family.jumpcounter

import org.junit.Assert.*
import org.junit.Test

class WorkoutStatisticsTest {
    private fun timed(id: String,seconds: Int,count: Int,endedAt: Long=1000)=WorkoutRecord(
        id,WorkoutPlan(durationSec=seconds),0,endedAt,"COMPLETE",listOf(RoundRecord(1,count,seconds*1000L,true)))

    @Test fun onlyUsedDurationsAppearAndEachKeepsItsOwnBest() {
        val stats=WorkoutStatistics.from(listOf(timed("one",60,180),timed("better",60,186),timed("three",180,528)))
        assertEquals(listOf(60,180),stats.timedBests.map {it.durationSec})
        assertEquals(listOf(186,528),stats.timedBests.map {it.count})
        assertEquals(894L,stats.totalCount)
    }

    @Test fun totalIncludesTimedGroupedPartialAndManualCounts() {
        val grouped=WorkoutRecord("groups",WorkoutPlan(WorkoutMode.COUNTED,target=100,sets=2),0,1000,"EARLY",
            listOf(RoundRecord(1,100,30000,true),RoundRecord(2,44,12000,false)))
        val manual=WorkoutRecord("manual",WorkoutPlan(),0,1000,"COMPLETE",emptyList(),source="MANUAL",manualCount=50)
        val short=timed("short",60,20).copy(status="EARLY",rounds=listOf(RoundRecord(1,20,5000,false)))
        val stats=WorkoutStatistics.from(listOf(timed("minute",60,180),grouped,manual,short))
        assertEquals(394L,stats.totalCount)
        assertEquals(listOf(180),stats.timedBests.map {it.count})
    }

    @Test fun unfinishedOrMislabelledSessionsCannotBecomeTimedBests() {
        val short=timed("short",60,999).copy(rounds=listOf(RoundRecord(1,999,5000,true)))
        val incomplete=timed("flag",60,888).copy(rounds=listOf(RoundRecord(1,888,60000,false)))
        val interrupted=timed("interrupted",60,777).copy(status="INTERRUPTED")
        val manual=timed("manual",60,666).copy(source="MANUAL",manualCount=666)
        assertTrue(WorkoutStatistics.from(listOf(short,incomplete,interrupted,manual)).timedBests.isEmpty())
    }

    @Test fun correctionCanChangeBothTheBestAndTheCumulativeCount() {
        val raw=timed("raw",60,200)
        val corrected=raw.copy(rounds=listOf(raw.rounds.single().copy(correctedCount=100)))
        val other=timed("other",60,180)
        val first=WorkoutStatistics.from(listOf(corrected,other))
        assertEquals(280L,first.totalCount);assertEquals("other",first.timedBests.single().record.id)
        val updated=corrected.copy(rounds=listOf(corrected.rounds.single().copy(correctedCount=210)))
        val second=WorkoutStatistics.from(listOf(updated,other))
        assertEquals(390L,second.totalCount);assertEquals(210,second.timedBests.single().count)
        assertEquals(200,updated.rounds.single().rawCount)
    }

    @Test fun deletingABestFallsBackAndDeletingEverythingRestoresTheEmptyState() {
        val first=timed("old",60,150);val second=timed("new",60,180)
        assertEquals(180,WorkoutStatistics.from(listOf(first,second)).timedBests.single().count)
        val deleted=WorkoutStatistics.from(listOf(first))
        assertEquals(150L,deleted.totalCount);assertEquals(150,deleted.timedBests.single().count)
        val empty=WorkoutStatistics.from(emptyList())
        assertEquals(0L,empty.totalCount);assertTrue(empty.timedBests.isEmpty())
    }

    @Test fun customDurationsRemainSeparateAndAreSortedNumerically() {
        val stats=WorkoutStatistics.from(listOf(timed("95",95,200),timed("75",75,160),timed("75b",75,170)))
        assertEquals(listOf(75,95),stats.timedBests.map {it.durationSec})
        assertEquals(listOf(170,200),stats.timedBests.map {it.count})
    }

    @Test fun equalCountsUseTheMostRecentRecord() {
        val stats=WorkoutStatistics.from(listOf(timed("recent",60,180,2000),timed("older",60,180,1000)))
        assertEquals("recent",stats.timedBests.single().record.id)
    }

    @Test fun longTermTotalDoesNotOverflowAnInt() {
        val records=(1..3000).map {index->WorkoutRecord("manual-$index",WorkoutPlan(),0,1000,"COMPLETE",emptyList(),source="MANUAL",manualCount=1_000_000)}
        val stats=WorkoutStatistics.from(records)
        assertEquals(3_000_000_000L,stats.totalCount);assertTrue(stats.timedBests.isEmpty())
    }

    @Test fun completedZeroCountStillDefinesAUsedDuration() {
        val stats=WorkoutStatistics.from(listOf(timed("zero",60,0)))
        assertEquals(listOf(60),stats.timedBests.map {it.durationSec})
        assertEquals(0,stats.timedBests.single().count)
    }
}
