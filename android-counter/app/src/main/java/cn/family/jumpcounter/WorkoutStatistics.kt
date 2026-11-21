package cn.family.jumpcounter

data class TimedBest(val durationSec: Int, val record: WorkoutRecord) {
    val count: Int get() = record.count
}

/** Derived from saved local records; edits, deletion and imports never leave a stale counter. */
data class WorkoutStatistics(val totalCount: Long, val timedBests: List<TimedBest>) {
    companion object {
        fun from(records: List<WorkoutRecord>): WorkoutStatistics {
            val best = mutableMapOf<Int, WorkoutRecord>()
            var total = 0L
            for (record in records) {
                total += record.count.toLong()
                if (record.isManual || record.plan.mode != WorkoutMode.TIMED || record.status != "COMPLETE" ||
                    record.rounds.size != 1 || !record.rounds.single().completed ||
                    record.elapsedMs < record.plan.durationSec * 1000L) continue
                val seconds = record.plan.durationSec
                val previous = best[seconds]
                if (previous == null || record.count > previous.count ||
                    record.count == previous.count && record.endedAt > previous.endedAt) best[seconds] = record
            }
            return WorkoutStatistics(total, best.toSortedMap().map { (seconds, record) -> TimedBest(seconds, record) })
        }
    }
}
