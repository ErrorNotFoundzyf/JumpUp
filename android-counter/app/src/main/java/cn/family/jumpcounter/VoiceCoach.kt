package cn.family.jumpcounter

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import java.util.ArrayDeque

/** Pre-recorded Mandarin only: no TTS engine, download, login, or network at runtime. */
class VoiceCoach(private val context: Context) : AutoCloseable {
    private val soundPool=SoundPool.Builder().setMaxStreams(1).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
    private val quick=mutableMapOf<String,Int>()
    private val loaded=mutableSetOf<Int>()
    private val queue=ArrayDeque<String>()
    private var player: MediaPlayer?=null
    private var stream=0
    private var generation=0
    private var quickUntil=0L
    private var countInPlaying=false
    private val beatsHandler=android.os.Handler(android.os.Looper.getMainLooper())
    private val beatToken=Any()
    var onError: ((String)->Unit)?=null
    val ready: Boolean get() = quick.size==7 && quick.values.all { it in loaded }
    init {
        soundPool.setOnLoadCompleteListener { _,id,status -> if(status==0) loaded.add(id) else onError?.invoke("开始语音加载失败，请重新打开应用") }
        for(name in listOf("n3","n2","n1","start","countin3","countin2","countin1")) context.assets.openFd("voice/$name.wav").use { quick[name]=soundPool.load(it,1) }
    }
    fun stop() { generation++;beatsHandler.removeCallbacksAndMessages(beatToken);queue.clear();player?.release();player=null;if(stream!=0) soundPool.stop(stream);stream=0;countInPlaying=false }
    fun cue(cue: VoiceCue,countIn: Boolean=false) {
        if(cue.key=="cancel") {stop();return}
        // A single PCM clip contains all beats, including “开始”. Frame callbacks and
        // UI-thread scheduling cannot stretch or shorten the intervals inside it.
        if(countIn && cue.key=="digit") {
            if(!countInPlaying) playCountIn(cue.number)
            return
        }
        if(cue.key=="start" && countInPlaying) {countInPlaying=false;return}
        val name=if(cue.key=="digit") "n${cue.number}" else cue.key
        stop()
        if(name in quick && quick.getValue(name) in loaded) { stream=soundPool.play(quick.getValue(name),1f,1f,1,0,1f);quickUntil=android.os.SystemClock.elapsedRealtime()+800;return }
        if(cue.key=="rest") enqueue(listOf("rest")+number(cue.number)+"seconds") else enqueue(listOf(name))
    }
    fun report(count: Int) { if(player==null && android.os.SystemClock.elapsedRealtime()>=quickUntil) enqueue(listOf("reported")+number(count)+"times") }
    fun result(count: Int) { enqueue(listOf("total")+number(count)+"times") }
    fun audition(onBeat: (Int)->Unit = {}) {
        if(!ready){onError?.invoke("语音还在准备，请稍后试听");return}
        playCountIn(3);val token=generation;val from=android.os.SystemClock.uptimeMillis()
        for((offset,_) in CountdownBeats.events)beatsHandler.postAtTime({
            if(token==generation)onBeat((offset/1000).toInt())
        },beatToken,from+offset)
    }
    private fun playCountIn(seconds: Int) {
        val n=seconds.coerceIn(1,3);stop()
        val id=quick.getValue("countin$n")
        if(id !in loaded){onError?.invoke("倒数语音尚未准备完成");return}
        stream=soundPool.play(id,1f,1f,1,0,1f)
        countInPlaying=stream!=0
        quickUntil=android.os.SystemClock.elapsedRealtime()+n*1000+800
        if(!countInPlaying)onError?.invoke("倒数播放失败，请重新开始训练")
    }
    private fun enqueue(names: List<String>) { queue.addAll(names);if(player==null) next() }
    private fun next() {
        if(queue.isEmpty()) return
        val name=queue.removeFirst();val token=generation
        try {
            val p=MediaPlayer();player=p
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            context.assets.openFd("voice/$name.wav").use { p.setDataSource(it.fileDescriptor,it.startOffset,it.length) }
            p.setOnCompletionListener { it.release();if(token==generation){player=null;next()} }
            p.setOnErrorListener { mp,_,_ -> mp.release();if(token==generation){player=null;queue.clear();onError?.invoke("语音播放失败，请检查媒体音量或重新打开应用")};true }
            p.prepare();p.start()
        } catch(_: Exception) { player?.release();player=null;queue.clear();onError?.invoke("语音播放失败，请检查媒体音量") }
    }
    private fun number(n: Int): List<String> {
        if(n<100) return listOf("n${n.coerceAtLeast(0)}")
        if(n in listOf(100,200,300,400,500,600,700,800,900,1000,2000,3000,4000,5000,6000,7000,8000,9000,10000))return listOf("n$n")
        val unit=when { n>=10000->10000;n>=1000->1000;else->100 }
        val head=if(unit==10000) number(n/unit)+"wan" else listOf("n${n/unit*unit}")
        val left=n%unit
        return if(left==0) head else head+(if(left<unit/10) listOf("zero") else emptyList())+number(left)
    }
    override fun close() {stop();soundPool.release()}
}
