package cn.family.jumpcounter

import java.util.UUID

enum class WorkoutMode { TIMED, COUNTED }

data class WorkoutPlan(
    val mode: WorkoutMode = WorkoutMode.TIMED,
    val durationSec: Int = 60,
    val target: Int = 200,
    val sets: Int = 3,
    val restSec: Int = 30
) {
    init {
        require(durationSec in 10..3600 && target in 1..100000 && sets in 1..99 && restSec in 0..1800)
    }
    val roundCount: Int get() = if (mode == WorkoutMode.TIMED) 1 else sets
    val totalTarget: Int get() = target * roundCount
    val title: String get() = if (mode == WorkoutMode.TIMED) "计时跳" else "计数分组"
    val description: String get() = if (mode == WorkoutMode.TIMED) "${durationSec} 秒 · 到点结束" else "每组 $target 次 × $sets 组，共 $totalTarget 次"
}

data class RoundRecord(
    val index: Int, val rawCount: Int, val elapsedMs: Long, val completed: Boolean,
    val correctedCount: Int? = null, val unrecognizedMs: Long = 0,
    val endReason: String = ""
) { val count: Int get() = correctedCount ?: rawCount }

data class WorkoutRecord(
    val id: String, val plan: WorkoutPlan, val startedAt: Long,
    val endedAt: Long, val status: String, val rounds: List<RoundRecord>,
    val restMs: Long = 0, val pauseMs: Long = 0,
    val algorithm: String = "app-v1-2026-11-18",
    val source: String = "AUTO", val note: String = "",
    val manualCount: Int? = null, val manualElapsedMs: Long? = null
) {
    val isManual: Boolean get() = source == "MANUAL"
    val count: Int get() = if(isManual) manualCount ?: 0 else rounds.sumOf { it.count }
    val elapsedMs: Long get() = if(isManual) manualElapsedMs ?: 0 else rounds.sumOf { it.elapsedMs }
    val completedSets: Int get() = if(isManual) 0 else rounds.count { it.completed }
}

enum class Phase { IDLE, WAITING, COUNTDOWN, WORK, ENDING, REST, PAUSED, DONE }
data class VoiceCue(val key: String, val number: Int = 0)

data class WorkoutProgress(
    val id: String, val plan: WorkoutPlan, val startedAt: Long,
    val phase: Phase, val resumePhase: Phase, val roundIndex: Int,
    val count: Int, val elapsedMs: Long, val restRemainingMs: Long,
    val rounds: List<RoundRecord>, val restMs: Long, val pauseMs: Long,
    val unrecognizedMs: Long, val pauseReason: String
)

/** Deterministic UI-thread state machine. All time arguments are elapsedRealtime milliseconds. */
class WorkoutController {
    var phase = Phase.IDLE; private set
    var resumePhase = Phase.WORK; private set
    var plan = WorkoutPlan(); private set
    var id = ""; private set
    var startedAt = 0L; private set
    var roundIndex = 1; private set
    var count = 0; private set
    var activeFrom = Long.MAX_VALUE; private set
    var activeUntil = Long.MIN_VALUE; private set
    var pauseReason = ""; private set
    val rounds = mutableListOf<RoundRecord>()
    val cues = mutableListOf<VoiceCue>()
    private var workMs = 0L
    private var workFrom = 0L
    private var deadline = 0L
    private var restLeft = 0L
    private var restFrom = 0L
    private var restTotal = 0L
    private var pauseTotal = 0L
    private var pausedFrom = 0L
    private var unseenMs = 0L
    private var lastObservation = 0L
    private var lastDigit = -1
    private var tenSpoken = false
    private var restCountdownBroken = false
    private var closingReason = ""

    val totalCount: Int get() = rounds.sumOf { it.rawCount } + count
    val busy: Boolean get() = phase !in listOf(Phase.IDLE, Phase.DONE)

    fun start(value: WorkoutPlan, now: Long, wallTime: Long = System.currentTimeMillis()) {
        plan = value; id = UUID.randomUUID().toString(); startedAt = wallTime
        roundIndex = 1; count = 0; workMs = 0; restLeft = 0; restTotal = 0; pauseTotal = 0; unseenMs = 0
        rounds.clear(); cues.clear(); tenSpoken = false; pauseReason = ""
        waitForPose(); cues += VoiceCue("position")
    }

    private fun waitForPose() {
        phase = Phase.WAITING; lastDigit = -1
        activeFrom = Long.MAX_VALUE; activeUntil = Long.MIN_VALUE
    }

    fun elapsed(now: Long): Long = workMs + if (phase == Phase.WORK) (minOf(now, activeUntil) - workFrom).coerceAtLeast(0) else 0
    fun remaining(now: Long): Long = (plan.durationSec * 1000L - elapsed(now)).coerceAtLeast(0)
    fun restRemaining(now: Long): Long = if (phase == Phase.REST) (deadline - now).coerceAtLeast(0) else restLeft
    fun preparationRemaining(now: Long): Long = if (phase == Phase.COUNTDOWN) (deadline - now).coerceAtLeast(0) else 0

    fun tick(now: Long, ready: Boolean) {
        when (phase) {
            Phase.WAITING -> if (ready) {
                phase = Phase.COUNTDOWN; deadline = now + 3000; digit(3)
            }
            Phase.COUNTDOWN -> {
                if (!ready) { cues.clear(); cues += VoiceCue("cancel"); waitForPose() }
                else if (now >= deadline) beginWork(now)
                else digit(((deadline - now + 999) / 1000).toInt())
            }
            Phase.WORK -> if (plan.mode == WorkoutMode.TIMED) {
                val left = remaining(now)
                if (left == 0L) {
                    freezeWork(activeUntil); phase = Phase.ENDING; closingReason = "TIME_REACHED"
                    cues += VoiceCue("time_end")
                } else {
                    val sec = ((left + 999) / 1000).toInt()
                    if (sec == 10 && !tenSpoken && plan.durationSec > 10) cues += VoiceCue("ten")
                    if (sec <= 10) tenSpoken = true
                    if (sec in 1..3) digit(sec)
                }
            }
            Phase.REST -> {
                val left = restRemaining(now)
                if (lastDigit in 1..3 && !ready && !restCountdownBroken) {
                    restCountdownBroken = true; cues.clear(); cues += VoiceCue("cancel")
                }
                if (left == 0L) {
                    restTotal += (minOf(now, deadline) - restFrom).coerceAtLeast(0); restLeft = 0
                    if (ready && !restCountdownBroken) beginWork(now)
                    else { waitForPose(); cues += VoiceCue("position") }
                } else if (ready && !restCountdownBroken) {
                    val sec = ((left + 999) / 1000).toInt()
                    if (sec in 1..3) digit(sec)
                } else if (!ready && left <= 3000) restCountdownBroken = true
            }
            else -> Unit
        }
    }

    private fun digit(n: Int) { if (n != lastDigit) { lastDigit = n; cues += VoiceCue("digit", n) } }

    private fun beginWork(now: Long) {
        val timeBudget=(plan.durationSec * 1000L - workMs).coerceAtLeast(0)
        phase = Phase.WORK; workFrom = now; lastObservation = now; activeFrom = now
        activeUntil = if (plan.mode == WorkoutMode.TIMED) now + timeBudget else Long.MAX_VALUE
        lastDigit = -1; cues += VoiceCue("start")
    }

    fun acceptsFrame(at: Long): Boolean = at >= activeFrom && at < activeUntil && phase in listOf(Phase.WORK, Phase.PAUSED, Phase.ENDING)

    fun observe(at: Long, reliable: Boolean) {
        if (phase != Phase.WORK) return
        if (!reliable) unseenMs += (at - lastObservation).coerceIn(0, 1000)
        lastObservation = maxOf(at, lastObservation)
    }

    fun updateCount(value: Int, now: Long) {
        count = maxOf(count, value)
        if (phase == Phase.WORK && plan.mode == WorkoutMode.COUNTED && count >= plan.target) {
            freezeWork(now); activeUntil = now; phase = Phase.ENDING; closingReason = "TARGET_REACHED"
        }
    }

    private fun freezeWork(now: Long) {
        if (phase == Phase.WORK) workMs += (minOf(now, activeUntil) - workFrom).coerceAtLeast(0)
    }

    /** Called after the analysis-thread barrier has settled frames before the cutoff. */
    fun completeRound(now: Long) {
        check(phase == Phase.ENDING)
        rounds += RoundRecord(roundIndex, count, workMs, true, unrecognizedMs = unseenMs, endReason = closingReason)
        count = 0; workMs = 0; unseenMs = 0
        activeFrom = Long.MAX_VALUE; activeUntil = Long.MIN_VALUE
        if (roundIndex >= plan.roundCount) {
            phase = Phase.DONE
            if (closingReason != "TIME_REACHED") cues += VoiceCue("complete")
        } else {
            roundIndex++; restLeft = plan.restSec * 1000L
            phase = Phase.REST; deadline = now + restLeft; restFrom = now
            lastDigit = -1; restCountdownBroken = false
            cues += if (restLeft > 0) VoiceCue("rest", plan.restSec) else VoiceCue("next")
        }
    }

    fun pause(now: Long, reason: String = "已手动暂停") {
        if (phase !in listOf(Phase.WAITING, Phase.COUNTDOWN, Phase.WORK, Phase.REST)) return
        if (phase == Phase.WORK && plan.mode == WorkoutMode.TIMED && remaining(now) == 0L) {
            freezeWork(activeUntil);phase = Phase.ENDING;closingReason = "TIME_REACHED";cues.clear();cues += VoiceCue("time_end");return
        }
        resumePhase = if (phase == Phase.REST) Phase.REST else Phase.WORK
        if (phase == Phase.WORK) { freezeWork(now); activeUntil = minOf(now, activeUntil) }
        else { activeFrom = Long.MAX_VALUE; activeUntil = Long.MIN_VALUE }
        if (phase == Phase.REST) {
            restLeft = restRemaining(now); restTotal += (minOf(now, deadline) - restFrom).coerceAtLeast(0)
        }
        phase = Phase.PAUSED; pausedFrom = now; pauseReason = reason
        cues.clear(); cues += VoiceCue(if (reason == "已手动暂停") "pause" else "system_pause")
    }

    fun resume(now: Long) {
        if (phase != Phase.PAUSED) return
        pauseTotal += (now - pausedFrom).coerceAtLeast(0); pauseReason = ""
        if (resumePhase == Phase.REST && restLeft <= 0L) {
            waitForPose()
        } else if (resumePhase == Phase.REST) {
            phase = Phase.REST; restFrom = now; deadline = now + restLeft
            lastDigit = -1; restCountdownBroken = false; cues += VoiceCue("rest_resume")
        } else if (plan.mode == WorkoutMode.COUNTED && count >= plan.target || plan.mode == WorkoutMode.TIMED && workMs >= plan.durationSec * 1000L) {
            phase = Phase.ENDING; closingReason = if(plan.mode == WorkoutMode.COUNTED) "TARGET_REACHED" else "TIME_REACHED"
        } else waitForPose()
    }

    fun extendRest(now: Long) {
        if (phase != Phase.REST) return
        deadline += 30000; lastDigit = -1; restCountdownBroken = false
        cues.clear(); cues += VoiceCue("rest_extend")
    }

    fun skipRest(now: Long) {
        if (phase != Phase.REST) return
        restTotal += (minOf(now, deadline) - restFrom).coerceAtLeast(0); restLeft = 0
        cues.clear(); cues += VoiceCue("cancel"); waitForPose()
    }

    fun finish(now: Long, interrupted: Boolean = false, wallTime: Long = System.currentTimeMillis()): WorkoutRecord {
        if (phase == Phase.WORK) freezeWork(now)
        if (phase == Phase.REST) restTotal += (minOf(now, deadline) - restFrom).coerceAtLeast(0)
        if (phase == Phase.PAUSED) pauseTotal += (now - pausedFrom).coerceAtLeast(0)
        val done = phase == Phase.DONE
        val saved = rounds.toMutableList()
        if (!done && (count > 0 || workMs > 0)) saved += RoundRecord(roundIndex, count, workMs, false, unrecognizedMs = unseenMs, endReason = if (interrupted) "SYSTEM" else "MANUAL")
        phase = Phase.DONE; activeUntil = now; cues.clear()
        return WorkoutRecord(id, plan, startedAt, wallTime, if (done) "COMPLETE" else if (interrupted) "INTERRUPTED" else "EARLY", saved, restTotal, pauseTotal)
    }

    fun snapshot(now: Long): WorkoutProgress = WorkoutProgress(id, plan, startedAt, phase, resumePhase, roundIndex, count,
        elapsed(now), restRemaining(now), rounds.toList(), restTotal + if (phase == Phase.REST) (minOf(now, deadline) - restFrom).coerceAtLeast(0) else 0,
        pauseTotal + if (phase == Phase.PAUSED) (now - pausedFrom).coerceAtLeast(0) else 0, unseenMs, pauseReason)

    fun restore(p: WorkoutProgress, now: Long) {
        id = p.id; plan = p.plan; startedAt = p.startedAt; roundIndex = p.roundIndex; count = p.count
        workMs = p.elapsedMs; restLeft = p.restRemainingMs; restTotal = p.restMs; pauseTotal = p.pauseMs; unseenMs = p.unrecognizedMs
        rounds.clear(); rounds += p.rounds
        resumePhase = if (p.phase == Phase.REST || p.phase == Phase.PAUSED && p.resumePhase == Phase.REST) Phase.REST else Phase.WORK
        phase = Phase.PAUSED; pausedFrom = now; pauseReason = "应用中断，已恢复最近保存进度"
        activeFrom = Long.MAX_VALUE; activeUntil = Long.MIN_VALUE; cues.clear()
    }
}
