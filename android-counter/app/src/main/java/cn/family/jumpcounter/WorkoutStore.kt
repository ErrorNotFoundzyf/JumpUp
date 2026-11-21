package cn.family.jumpcounter

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

internal fun WorkoutPlan.json() = JSONObject().put("mode", mode.name).put("durationSec", durationSec).put("target", target).put("sets", sets).put("restSec", restSec)
internal fun JSONObject.integer(key: String, min: Int, max: Int): Int {
    val value = getLong(key); require(value in min.toLong()..max.toLong()) { "$key 超出范围" }; return value.toInt()
}
internal fun JSONObject.duration(key: String): Long = getLong(key).also { require(it in 0..31_536_000_000L) { "$key 无效" } }
internal fun planFrom(j: JSONObject) = WorkoutPlan(WorkoutMode.valueOf(j.getString("mode")), j.integer("durationSec",10,3600),j.integer("target",1,100000),j.integer("sets",1,99),j.integer("restSec",0,1800))
internal fun RoundRecord.json(): JSONObject = JSONObject().put("index", index).put("rawCount",rawCount).put("elapsedMs",elapsedMs)
    .put("completed",completed).put("correctedCount",correctedCount ?: JSONObject.NULL).put("unrecognizedMs",unrecognizedMs).put("endReason",endReason)
internal fun roundFrom(j: JSONObject) = RoundRecord(j.integer("index",1,99),j.integer("rawCount",0,1_000_000),j.duration("elapsedMs"),j.getBoolean("completed"),
    if(j.isNull("correctedCount")) null else j.integer("correctedCount",0,1_000_000),j.duration("unrecognizedMs"),j.optString("endReason"))
internal fun roundsFrom(a: JSONArray): List<RoundRecord> {
    require(a.length()<=99); val rows = (0 until a.length()).map { roundFrom(a.getJSONObject(it)) }
    require(rows.map { it.index }.distinct().size == rows.size && rows.zipWithNext().all { it.second.index > it.first.index }) { "组号无效" }
    return rows
}
internal fun WorkoutRecord.json(): JSONObject = JSONObject().put("id",id).put("plan",plan.json()).put("startedAt",startedAt).put("endedAt",endedAt)
    .put("status",status).put("rounds",JSONArray(rounds.map { it.json() })).put("restMs",restMs).put("pauseMs",pauseMs).put("algorithm",algorithm)
    .put("source",source).put("note",note).put("manualCount",manualCount ?: JSONObject.NULL).put("manualElapsedMs",manualElapsedMs ?: JSONObject.NULL)
internal fun recordFrom(j: JSONObject): WorkoutRecord {
    val plan=planFrom(j.getJSONObject("plan")); val rounds=roundsFrom(j.getJSONArray("rounds")); val id=j.getString("id")
    require(id.length in 1..100 && id.matches(Regex("[a-zA-Z0-9_-]+"))) { "记录标识无效" }
    val status=j.getString("status"); require(status in listOf("COMPLETE","EARLY","INTERRUPTED"))
    val source=j.optString("source","AUTO");require(source in listOf("AUTO","MANUAL"))
    val note=j.optString("note","");require(note.length<=200)
    val manualCount=if(j.isNull("manualCount"))null else j.integer("manualCount",0,1_000_000)
    val manualElapsed=if(j.isNull("manualElapsedMs"))null else j.duration("manualElapsedMs")
    if(source=="MANUAL")require(rounds.isEmpty()&&manualCount!=null&&status=="COMPLETE")
    else {require(manualCount==null&&manualElapsed==null);require(rounds.all { it.index <= plan.roundCount });if(status=="COMPLETE")require(rounds.size==plan.roundCount && rounds.all { it.completed })}
    return WorkoutRecord(id,plan,j.getLong("startedAt"),j.getLong("endedAt"),status,rounds,j.duration("restMs"),j.duration("pauseMs"),
        if(source=="MANUAL")"manual" else j.optString("algorithm","unknown").take(100),source,note,manualCount,manualElapsed)
}
internal fun WorkoutProgress.json() = JSONObject().put("id",id).put("plan",plan.json()).put("startedAt",startedAt).put("phase",phase.name)
    .put("resumePhase",resumePhase.name).put("roundIndex",roundIndex).put("count",count).put("elapsedMs",elapsedMs).put("restRemainingMs",restRemainingMs)
    .put("rounds",JSONArray(rounds.map { it.json() })).put("restMs",restMs).put("pauseMs",pauseMs).put("unrecognizedMs",unrecognizedMs).put("pauseReason",pauseReason)
internal fun progressFrom(j: JSONObject) = WorkoutProgress(j.getString("id"),planFrom(j.getJSONObject("plan")),j.getLong("startedAt"),Phase.valueOf(j.getString("phase")),
    Phase.valueOf(j.getString("resumePhase")),j.integer("roundIndex",1,99),j.integer("count",0,1_000_000),j.duration("elapsedMs"),j.duration("restRemainingMs"),
    roundsFrom(j.getJSONArray("rounds")),j.duration("restMs"),j.duration("pauseMs"),j.duration("unrecognizedMs"),j.optString("pauseReason"))

data class BackupPreview(val records: List<WorkoutRecord>, val settings: Map<String,Int>)

/** Native SQLite, single transaction for imports and completed-session/checkpoint replacement. */
class WorkoutStore(context: Context,databaseName: String="jumpup.db",preferencesName: String="jumpup") : SQLiteOpenHelper(context,databaseName,null,3) {
    private val preferences=context.getSharedPreferences(preferencesName,Context.MODE_PRIVATE)
    init {
        if(preferencesName=="jumpup"&&!preferences.contains("migrated_test_settings")) {
            val legacy=context.getSharedPreferences("counter-test",Context.MODE_PRIVATE)
            val edit=preferences.edit().putBoolean("migrated_test_settings",true)
            if(legacy.contains("duration"))edit.putInt("duration",listOf(30,60,120,180)[legacy.getInt("duration",1).coerceIn(0,3)])
            if(legacy.contains("backend"))edit.putInt("cpu",legacy.getInt("backend",0).coerceIn(0,1))
            edit.apply()
        }
    }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE workouts(id TEXT PRIMARY KEY, ended_at INTEGER NOT NULL, count INTEGER NOT NULL, elapsed_ms INTEGER NOT NULL, data TEXT NOT NULL)")
        db.execSQL("CREATE INDEX workouts_date ON workouts(ended_at DESC)")
        db.execSQL("CREATE TABLE checkpoint(slot INTEGER PRIMARY KEY CHECK(slot=1), data TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase,oldVersion: Int,newVersion: Int) {
        require(oldVersion in 1..2 && newVersion==3) { "缺少数据库升级步骤 $oldVersion → $newVersion" }
        // Start the delivery version with empty training history on existing installations, too.
        db.delete("workouts",null,null)
        db.delete("checkpoint",null,null)
    }
    fun setting(key: String, default: Int): Int = preferences.getInt(key,default)
    fun setting(key: String, value: Int, persist: Boolean = true) { if(persist) preferences.edit().putInt(key,value).apply() }
    private fun writeRecord(db: SQLiteDatabase,r: WorkoutRecord) {
        val values=ContentValues().apply { put("id",r.id);put("ended_at",r.endedAt);put("count",r.count);put("elapsed_ms",r.elapsedMs);put("data",r.json().toString()) }
        check(db.insertWithOnConflict("workouts",null,values,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
    }
    fun save(r: WorkoutRecord,clearProgress: Boolean = true) {
        val db=writableDatabase;db.beginTransaction()
        try { writeRecord(db,r);if(clearProgress) db.delete("checkpoint","slot=1",null);db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
    fun records(): List<WorkoutRecord> = readableDatabase.query("workouts",arrayOf("data"),null,null,null,null,"ended_at DESC").use { c ->
        buildList { while(c.moveToNext()) add(recordFrom(JSONObject(c.getString(0)))) }
    }
    fun delete(id: String) { writableDatabase.delete("workouts","id=?",arrayOf(id)) }
    fun checkpoint(p: WorkoutProgress) {
        val values=ContentValues().apply { put("slot",1);put("data",p.json().toString()) }
        check(writableDatabase.insertWithOnConflict("checkpoint",null,values,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
    }
    fun progress(): WorkoutProgress? = readableDatabase.rawQuery("SELECT data FROM checkpoint WHERE slot=1",null).use { c -> if(c.moveToFirst()) progressFrom(JSONObject(c.getString(0))) else null }
    fun clearProgress() { writableDatabase.delete("checkpoint","slot=1",null) }
    fun backup(): String {
        val settings=JSONObject();for((key,range) in SETTING_RANGES){val value=setting(key,DEFAULTS.getValue(key));require(value in range);settings.put(key,value)}
        return JSONObject().put("format","jumpup-backup").put("version",2).put("createdAt",System.currentTimeMillis())
            .put("records",JSONArray(records().map { it.json() })).put("settings",settings).toString(2)
    }
    fun previewBackup(text: String): BackupPreview {
        require(text.length<=10_000_000) { "备份文件过大" };val j=JSONObject(text)
        require(j.getString("format")=="jumpup-backup"&&j.getInt("version") in 1..2) { "备份格式或版本不支持" }
        val a=j.getJSONArray("records");require(a.length()<=20000) { "记录过多" }
        val records=(0 until a.length()).map { recordFrom(a.getJSONObject(it)) };require(records.map { it.id }.distinct().size==records.size) { "备份内存在重复标识" }
        val settings=mutableMapOf<String,Int>();val values=j.optJSONObject("settings") ?: JSONObject()
        for((key,range) in SETTING_RANGES) if(values.has(key)) settings[key]=values.integer(key,range.first,range.last)
        return BackupPreview(records.filterNot { isLegacySample(it.id,it.algorithm) },settings)
    }
    /** Existing IDs stay unchanged: importing a stale backup cannot undo manual corrections. */
    fun importBackup(preview: BackupPreview): Int {
        val db=writableDatabase;var imported=0;db.beginTransaction()
        try {
            for(r in preview.records){val exists=db.rawQuery("SELECT 1 FROM workouts WHERE id=?",arrayOf(r.id)).use { it.moveToFirst() };if(!exists){writeRecord(db,r);imported++}}
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        val editor=preferences.edit();preview.settings.forEach { (key,value)->editor.putInt(key,value) };editor.apply();return imported
    }
    companion object {
        private fun isLegacySample(id: String, algorithm: String?) = id.startsWith("review-sample-") && algorithm=="review-sample"
        val DEFAULTS=mapOf("duration" to 60,"target" to 200,"sets" to 3,"rest" to 30,"report" to 0,"front" to 1,"cpu" to 0,"mode" to 0,"diagnostic" to 0)
        val SETTING_RANGES=mapOf("duration" to 10..3600,"target" to 1..100000,"sets" to 1..99,"rest" to 0..1800,"report" to 0..2,"front" to 0..1,"cpu" to 0..1,"mode" to 0..1,"diagnostic" to 0..1)
    }
}
