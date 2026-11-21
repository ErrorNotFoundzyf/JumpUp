package cn.family.jumpcounter

/** Shared wall-clock offsets; speech file duration never determines the next beat. */
object CountdownBeats {
    val events=listOf(0L to "n3",1000L to "n2",2000L to "n1",3000L to "start")
}
