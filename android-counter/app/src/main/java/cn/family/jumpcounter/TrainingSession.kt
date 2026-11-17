package cn.family.jumpcounter

/** All methods run on the UI thread. Clock values are monotonic milliseconds. */
class TrainingSession {
    enum class State { IDLE, PREPARING, RUNNING, PAUSED, DONE }
    enum class PreparationStage { POSITIONING, WAITING_FOR_POSE, COUNTDOWN }
    var state = State.IDLE; private set
    var preparationStage = PreparationStage.POSITIONING; private set
    var count = 0; private set
    var remaining = 60_000L; private set
    private var deadline = 0L
    private var positioningDeadline = 0L
    private var countdownDeadline: Long? = null
    var activeFrom = Long.MAX_VALUE; private set
    var activeUntil = Long.MIN_VALUE; private set

    fun start(now: Long, duration: Long) {
        count = 0; remaining = duration
        beginPreparation(now)
    }
    private fun beginPreparation(now: Long) {
        state = State.PREPARING
        preparationStage = PreparationStage.POSITIONING
        // Start/Continue must be clickable beside the phone, before the body is in frame.
        positioningDeadline = now + 5000
        countdownDeadline = null
        activeFrom = Long.MAX_VALUE; activeUntil = Long.MIN_VALUE
    }
    fun tick(now: Long, poseReady: Boolean): Boolean {
        if (state == State.PREPARING) {
            if (now < positioningDeadline) {
                preparationStage = PreparationStage.POSITIONING
                return false
            }
            if (!poseReady) {
                // No timeout: walking to the spot must not require another trip to the phone.
                preparationStage = PreparationStage.WAITING_FOR_POSE
                countdownDeadline = null
                return false
            }
            val until = countdownDeadline
            if (until == null) {
                preparationStage = PreparationStage.COUNTDOWN
                countdownDeadline = now + 3000
                return false
            }
            if (now < until) return false
            state = State.RUNNING; activeFrom = now; deadline = now + remaining; activeUntil = deadline
            return true
        }
        if (state == State.RUNNING) {
            remaining = (deadline - now).coerceAtLeast(0)
            if (remaining == 0L) state = State.DONE
        }
        return false
    }
    fun preparationRemaining(now: Long): Long = when (preparationStage) {
        PreparationStage.POSITIONING -> (positioningDeadline - now).coerceAtLeast(0)
        PreparationStage.COUNTDOWN -> ((countdownDeadline ?: now) - now).coerceAtLeast(0)
        PreparationStage.WAITING_FOR_POSE -> 0L
    }
    fun pause(now: Long) {
        if (state == State.RUNNING) {
            remaining = (deadline - now).coerceAtLeast(0)
            activeUntil = now.coerceAtMost(deadline)
            state = if (remaining == 0L) State.DONE else State.PAUSED
        } else if (state == State.PREPARING) {
            state = State.PAUSED
        }
    }
    fun resume(now: Long) {
        if (state != State.PAUSED) return
        beginPreparation(now)
    }
    fun acceptsFrame(capturedAt: Long): Boolean =
        // PAUSED admits only in-flight frames captured BEFORE the pause cutoff. The activity
        // seals the segment after the analysis-worker barrier; preparation never admits frames.
        state in listOf(State.RUNNING, State.PAUSED, State.DONE) && capturedAt >= activeFrom && capturedAt < activeUntil
    fun setCount(value: Int) { count = value }
    fun reset() { state = State.IDLE; count = 0; activeFrom = Long.MAX_VALUE; activeUntil = Long.MIN_VALUE }
}
