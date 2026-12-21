package com.focusflow.app.data.repository

import com.focusflow.app.algorithms.LabeledSample
import com.focusflow.app.algorithms.SpecModelCodec
import com.focusflow.app.algorithms.SpecModelTrainer
import com.focusflow.app.algorithms.SpecModels
import com.focusflow.app.data.prefs.UserPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 规范模型与标注样本的内存快照（供 UI 响应式观察，无需反复解码 DataStore 字符串） */
data class SpecModelSnapshot(
    val models: SpecModels? = null,
    val samples: List<LabeledSample> = emptyList()
)

/**
 * 规范模型 / 标注样本仓库（V6.3 轻量化）：
 *  - 内存缓存：首次加载后不再每次 addSample 都读取并解码整份 JSON 样本；
 *  - 合并/防抖写入：短时间内的多条样本合并为一次 DataStore 写入，降低 IO 开销；
 *  - 写前校验版本号，写入失败保留脏标记，不丢数据；
 *  - 对外 suspend API 与原 SpecModelRepository 完全兼容（current/loadModels/loadSamples/saveModels/addSample/clearSamples/clearAll/trainAndSave）。
 */
class CachedSpecModelRepository(private val preferences: UserPreferences) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val writeMutex = Mutex()

    private var loaded = false
    private var models: SpecModels? = null
    private val samples = ArrayList<LabeledSample>()
    private var samplesDirty = false
    private var samplesVersion = 0L
    private var debounceJob: Job? = null

    private val _state = MutableStateFlow(SpecModelSnapshot())
    val state: StateFlow<SpecModelSnapshot> = _state.asStateFlow()

    init {
        scope.launch { runCatching { ensureLoaded() } }
    }

    private suspend fun ensureLoadedLocked() {
        if (loaded) return
        val prefs = preferences.current()
        models = runCatching { SpecModelCodec.decode(prefs.specModelsRaw) }.getOrNull()
        samples.clear()
        samples.addAll(
            runCatching { SpecModelCodec.decodeSamples(prefs.labeledSamplesRaw) }
                .getOrDefault(emptyList())
        )
        loaded = true
        publishLocked()
    }

    private suspend fun ensureLoaded() {
        mutex.withLock { ensureLoadedLocked() }
    }

    private fun publishLocked() {
        _state.value = SpecModelSnapshot(models = models, samples = samples.toList())
    }

    suspend fun current(): Pair<SpecModels?, List<LabeledSample>> = mutex.withLock {
        ensureLoadedLocked()
        models to samples.toList()
    }

    suspend fun loadModels(): SpecModels? = mutex.withLock {
        ensureLoadedLocked()
        models
    }

    suspend fun loadSamples(): List<LabeledSample> = mutex.withLock {
        ensureLoadedLocked()
        samples.toList()
    }

    suspend fun saveModels(newModels: SpecModels?) {
        val raw = SpecModelCodec.encode(newModels)
        mutex.withLock {
            ensureLoadedLocked()
            models = newModels
            publishLocked()
        }
        writeMutex.withLock {
            preferences.setSpecModelsRaw(raw)
        }
    }

    suspend fun addSample(sample: LabeledSample, maxSamples: Int = 5000) {
        mutex.withLock {
            ensureLoadedLocked()
            samples.add(sample)
            if (maxSamples <= 0) {
                samples.clear()
            } else if (samples.size > maxSamples) {
                samples.subList(0, samples.size - maxSamples).clear()
            }
            samplesVersion++
            samplesDirty = true
            publishLocked()
            scheduleFlushLocked()
        }
    }

    private fun scheduleFlushLocked() {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(FLUSH_DEBOUNCE_MS)
            flushSamples()
        }
    }

    private suspend fun flushSamples() {
        writeMutex.withLock {
            val snapshot: Pair<Long, String>? = mutex.withLock<Pair<Long, String>?> {
                if (!samplesDirty) {
                    null
                } else {
                    samplesVersion to SpecModelCodec.encodeSamples(samples)
                }
            }
            if (snapshot == null) return@withLock
            val (version, raw) = snapshot
            val ok = runCatching { preferences.setLabeledSamplesRaw(raw) }.isSuccess
            if (ok) {
                mutex.withLock {
                    if (samplesVersion == version) samplesDirty = false
                }
            }
        }
    }

    /** 立即落盘尚未写入的样本（可用于生命周期退出前兜底，正常调用无需显式触发） */
    suspend fun flush() {
        debounceJob?.cancel()
        flushSamples()
    }

    suspend fun clearSamples() {
        debounceJob?.cancel()
        writeMutex.withLock {
            mutex.withLock {
                ensureLoadedLocked()
                samples.clear()
                samplesVersion++
                samplesDirty = false
                publishLocked()
            }
            preferences.setLabeledSamplesRaw("")
        }
    }

    suspend fun clearAll() {
        debounceJob?.cancel()
        writeMutex.withLock {
            mutex.withLock {
                ensureLoadedLocked()
                samples.clear()
                models = null
                samplesVersion++
                samplesDirty = false
                publishLocked()
            }
            preferences.setSpecState(modelsRaw = "", samplesRaw = "")
        }
    }

    suspend fun trainAndSave(
        stressLambda: Double = 1.0,
        focusLambda: Double = 2.0
    ): SpecModelTrainer.Result {
        val snapshot = mutex.withLock {
            ensureLoadedLocked()
            samples.toList()
        }
        val result = SpecModelTrainer.train(snapshot, stressLambda, focusLambda)
        if (result.models != null) {
            debounceJob?.cancel()
            writeMutex.withLock {
                val payload: Triple<String, String?, Long> = mutex.withLock {
                    ensureLoadedLocked()
                    models = result.models
                    publishLocked()
                    Triple(
                        SpecModelCodec.encode(result.models),
                        if (samplesDirty) SpecModelCodec.encodeSamples(samples) else null,
                        samplesVersion
                    )
                }
                val (modelsRaw, samplesRaw, version) = payload
                val ok = runCatching {
                    preferences.setSpecState(modelsRaw = modelsRaw, samplesRaw = samplesRaw)
                }.isSuccess
                if (ok && samplesRaw != null) {
                    mutex.withLock {
                        if (samplesVersion == version) samplesDirty = false
                    }
                }
            }
        }
        return result
    }

    companion object {
        /** 合并写入防抖窗口：多条样本在窗口内合并为一次 DataStore 写入 */
        private const val FLUSH_DEBOUNCE_MS = 500L
    }
}
