package com.focusflow.app.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.focusflow.app.data.db.AppDatabase
import com.focusflow.app.data.repository.DeviceRepository
import com.focusflow.app.data.repository.HealthRepository
import com.focusflow.app.data.repository.StudyRepository
import com.focusflow.app.data.repository.TimerRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 本地数据导出（JSON）与清空；不联网、不要求注册账号 */
class DataExporter(
    private val context: Context,
    private val database: AppDatabase,
    private val healthRepository: HealthRepository,
    private val studyRepository: StudyRepository,
    private val timerRepository: TimerRepository,
    private val deviceRepository: DeviceRepository
) {
    suspend fun exportJson(): String {
        val root = JSONObject()
        root.put("app", "心迹 PULSE")
        root.put("exportedAt", System.currentTimeMillis())
        root.put("note", "压力与专注度均为算法估算值，非医疗诊断。")

        val hr = JSONArray()
        for (s in healthRepository.allHr()) {
            hr.put(
                JSONObject().apply {
                    put("timestamp", s.timestamp)
                    put("bpm", s.bpm)
                    put("rrIntervalsMs", s.rrIntervalsMs ?: JSONObject.NULL)
                    put("contactDetected", s.contactDetected ?: JSONObject.NULL)
                    put("sessionId", s.sessionId ?: JSONObject.NULL)
                }
            )
        }
        root.put("heartRateSamples", hr)

        val metrics = JSONArray()
        for (m in healthRepository.allMetrics()) {
            metrics.put(
                JSONObject().apply {
                    put("timestamp", m.timestamp)
                    put("sessionId", m.sessionId ?: JSONObject.NULL)
                    put("stressScore", m.stressScore ?: JSONObject.NULL)
                    put("stressConfidence", m.stressConfidence.toDouble())
                    put("focusScore", m.focusScore ?: JSONObject.NULL)
                    put("focusConfidence", m.focusConfidence.toDouble())
                    put("hrvRmssd", m.hrvRmssd ?: JSONObject.NULL)
                }
            )
        }
        root.put("metricSamples", metrics)

        val sessions = JSONArray()
        for (s in studyRepository.getAllSessions()) {
            sessions.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("startedAt", s.startedAt)
                    put("endedAt", s.endedAt ?: JSONObject.NULL)
                    put("activeDurationMs", s.activeDurationMs)
                    put("avgHr", s.avgHr ?: JSONObject.NULL)
                    put("minHr", s.minHr ?: JSONObject.NULL)
                    put("maxHr", s.maxHr ?: JSONObject.NULL)
                    put("avgStress", s.avgStress ?: JSONObject.NULL)
                    put("avgFocus", s.avgFocus ?: JSONObject.NULL)
                    put("dataValidity", s.dataValidity.toDouble())
                    put("selfFeedback", s.selfFeedback ?: JSONObject.NULL)
                    put("feedbackNote", s.feedbackNote ?: JSONObject.NULL)
                    put("status", s.status)
                }
            )
        }
        root.put("studySessions", sessions)

        val timerRecords = JSONArray()
        for (r in timerRepository.getAllTimerRecords()) {
            timerRecords.put(
                JSONObject().apply {
                    put("type", r.type)
                    put("label", r.label)
                    put("targetDurationMs", r.targetDurationMs ?: JSONObject.NULL)
                    put("elapsedMs", r.elapsedMs)
                    put("startedAt", r.startedAt)
                    put("endedAt", r.endedAt ?: JSONObject.NULL)
                    put("completed", r.completed)
                }
            )
        }
        root.put("timerRecords", timerRecords)

        val dates = JSONArray()
        for (d in timerRepository.getDates()) {
            dates.put(
                JSONObject().apply {
                    put("title", d.title)
                    put("targetEpochDay", d.targetEpochDay)
                    put("note", d.note ?: JSONObject.NULL)
                }
            )
        }
        root.put("importantDates", dates)

        val devices = JSONArray()
        for (d in deviceRepository.getAll()) {
            devices.put(
                JSONObject().apply {
                    put("address", d.address)
                    put("name", d.name)
                    put("adapterId", d.adapterId)
                    put("lastConnectedAt", d.lastConnectedAt)
                    put("supportsHrv", d.supportsHrv)
                }
            )
        }
        root.put("devices", devices)

        return root.toString(2)
    }

    /** 写入系统下载目录（Android 10+ 走 MediaStore，无需存储权限），返回可展示的保存位置说明 */
    suspend fun exportToFile(): String? {
        val json = exportJson()
        val fileName = "kaishiba_backup_${System.currentTimeMillis()}.json"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                ) ?: return null
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
                "已导出到「下载」目录：$fileName"
            } else {
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                val file = File(dir, fileName)
                file.writeText(json, Charsets.UTF_8)
                "已导出到：${file.absolutePath}"
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun clearAllData() {
        healthRepository.clearAll()
        studyRepository.clearAll()
        timerRepository.clearTimerRecords()
        timerRepository.clearDates()
        deviceRepository.clear()
        database.calibrationDao().clear()
        database.studyEventDao().clear()
    }
}
