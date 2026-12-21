package com.focusflow.app.algorithms

import com.focusflow.app.data.prefs.UserPreferences
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/**
 * v6 规范层标注样本：
 *  - features 为 [LabeledModels.FeatureSchema] 按固定顺序生成的特征向量（12 或 13 维）；
 *  - stressLabel ∈ {0,1}（压力/非压力实验条件或主观二分类标签）；
 *  - focusLabel ∈ [0,100]（SART/PVT 操作定义分数或自评专注）；
 *  - 无标注字段以 null 保存，训练时只使用对应标签非空的样本。
 */
data class LabeledSample(
    val timestamp: Long,
    val features: List<Double>,
    val stressLabel: Int? = null,
    val focusLabel: Float? = null,
    val participantId: String = "local"
)

/** 模型与标注样本的纯文本编解码（无第三方依赖，便于单测与 DataStore 持久化） */
object SpecModelCodec {

    private const val MODEL_HEADER = "spec-models-v1"
    private const val SAMPLE_HEADER = "labeled-samples-v1"

    fun encode(models: SpecModels?): String {
        if (models == null || (models.stress == null && models.focus == null)) return ""
        val lines = ArrayList<String>(3)
        lines.add(MODEL_HEADER)
        models.stress?.let { m ->
            lines.add(
                listOf(
                    "S",
                    m.standardizationMean.joinToString(",") { fmt(it) },
                    m.standardizationScale.joinToString(",") { fmt(it) },
                    m.coefficients.joinToString(",") { fmt(it) },
                    fmt(m.lambda),
                    fmt(m.plattSlope),
                    fmt(m.plattIntercept)
                ).joinToString("|")
            )
        }
        models.focus?.let { m ->
            lines.add(
                listOf(
                    "F",
                    m.standardizationMean.joinToString(",") { fmt(it) },
                    m.standardizationScale.joinToString(",") { fmt(it) },
                    m.coefficients.joinToString(",") { fmt(it) },
                    fmt(m.interceptValue),
                    fmt(m.lambda),
                    fmt(m.calibrationSlope),
                    fmt(m.calibrationIntercept)
                ).joinToString("|")
            )
        }
        return lines.joinToString("\n")
    }

    fun decode(raw: String): SpecModels? {
        if (raw.isBlank()) return null
        val lines = raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || lines[0] != MODEL_HEADER) return null
        var stress: LabeledModels.BinaryLogisticModel? = null
        var focus: LabeledModels.RidgeScoreModel? = null
        for (i in 1 until lines.size) {
            val parts = lines[i].split('|')
            if (parts.isEmpty()) continue
            runCatching {
                when (parts[0]) {
                    "S" -> {
                        if (parts.size < 7) return@runCatching
                        val mean = parseDoubles(parts[1]) ?: return@runCatching
                        val scale = parseDoubles(parts[2]) ?: return@runCatching
                        val beta = parseDoubles(parts[3]) ?: return@runCatching
                        val lambda = parts[4].toDoubleOrNull() ?: return@runCatching
                        val a = parts[5].toDoubleOrNull() ?: 1.0
                        val b = parts[6].toDoubleOrNull() ?: 0.0
                        stress = LabeledModels.BinaryLogisticModel.restore(mean, scale, beta, lambda, a, b)
                    }
                    "F" -> {
                        if (parts.size < 8) return@runCatching
                        val mean = parseDoubles(parts[1]) ?: return@runCatching
                        val scale = parseDoubles(parts[2]) ?: return@runCatching
                        val beta = parseDoubles(parts[3]) ?: return@runCatching
                        val intercept = parts[4].toDoubleOrNull() ?: return@runCatching
                        val lambda = parts[5].toDoubleOrNull() ?: return@runCatching
                        val a = parts[6].toDoubleOrNull() ?: 1.0
                        val b = parts[7].toDoubleOrNull() ?: 0.0
                        focus = LabeledModels.RidgeScoreModel.restore(mean, scale, beta, intercept, lambda, a, b)
                    }
                }
            }
        }
        if (stress == null && focus == null) return null
        return SpecModels(stress = stress, focus = focus)
    }

    fun encodeSamples(samples: List<LabeledSample>): String {
        if (samples.isEmpty()) return ""
        val sb = StringBuilder(64 + samples.size * 96)
        sb.append(SAMPLE_HEADER)
        for (s in samples) {
            sb.append('\n')
            appendSampleLine(sb, s)
        }
        return sb.toString()
    }

    /**
     * 增量追加一条标注样本到已有编码字符串，避免每次 addSample 解码并重编码全部样本：
     *  - 正常编码格式直接在尾部追加；超过 maxSamples 时截断最旧的数据行；
     *  - 原始字符串为空或格式异常时回退到「解码 + 重编码」修复。
     */
    fun appendSampleRaw(raw: String, sample: LabeledSample, maxSamples: Int = 5000): String {
        if (maxSamples <= 0) return ""
        val headerPrefix = "$SAMPLE_HEADER\n"
        if (raw == SAMPLE_HEADER) {
            val sb = StringBuilder(SAMPLE_HEADER.length + 96)
            sb.append(headerPrefix)
            appendSampleLine(sb, sample)
            return sb.toString()
        }
        if (!raw.startsWith(headerPrefix) || raw.endsWith("\n")) {
            val existing = decodeSamples(raw)
            val merged = (existing + sample).takeLast(maxSamples)
            return encodeSamples(merged)
        }
        // 数据行数 = 换行符数量（首行 header 后每行一个分隔符，encodeSamples 不产生尾随换行）
        var dataLines = 0
        var scan = 0
        while (true) {
            val idx = raw.indexOf('\n', scan)
            if (idx < 0) break
            dataLines++
            scan = idx + 1
        }
        val sb = StringBuilder(raw.length + 96)
        sb.append(headerPrefix)
        val dropOldest = if (dataLines >= maxSamples) dataLines - (maxSamples - 1) else 0
        if (dropOldest > 0) {
            var newlineSeen = 0
            var start = raw.length
            var pos = 0
            while (pos < raw.length) {
                val idx = raw.indexOf('\n', pos)
                if (idx < 0) break
                newlineSeen++
                if (newlineSeen == dropOldest + 1) {
                    start = idx + 1
                    break
                }
                pos = idx + 1
            }
            if (start < raw.length) {
                sb.append(raw, start, raw.length).append('\n')
            }
        } else {
            sb.append(raw, headerPrefix.length, raw.length).append('\n')
        }
        appendSampleLine(sb, sample)
        return sb.toString()
    }

    private fun appendSampleLine(sb: StringBuilder, s: LabeledSample) {
        sb.append(s.timestamp).append('|')
        sb.append(s.participantId.replace('|', '_')).append('|')
        sb.append(s.stressLabel?.toString() ?: "-").append('|')
        sb.append(s.focusLabel?.let { fmt(it.toDouble()) } ?: "-").append('|')
        val features = s.features
        for (i in features.indices) {
            if (i > 0) sb.append(',')
            sb.append(fmt(features[i]))
        }
    }

    fun decodeSamples(raw: String): List<LabeledSample> {
        if (raw.isBlank()) return emptyList()
        val lines = raw.split('\n')
        if (lines.isEmpty() || lines[0].trim() != SAMPLE_HEADER) return emptyList()
        val out = ArrayList<LabeledSample>(lines.size - 1)
        for (i in 1 until lines.size) {
            val line = lines[i].trim()
            if (line.isEmpty()) continue
            val parts = line.split('|')
            if (parts.size < 5) continue
            val ts = parts[0].toLongOrNull() ?: continue
            val pid = parts[1].ifBlank { "local" }
            val stress = parts[2].toIntOrNull()?.takeIf { it == 0 || it == 1 }
            val focus = parts[3].toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 100f)
            val features = parseDoubles(parts[4]) ?: continue
            if (features.isEmpty()) continue
            out.add(LabeledSample(ts, features, stress, focus, pid))
        }
        return out
    }

    private fun fmt(v: Double): String =
        if (!v.isFinite()) "0" else String.format(Locale.US, "%.8g", v)

    private fun parseDoubles(csv: String): List<Double>? {
        if (csv.isBlank()) return null
        val parts = csv.split(',')
        val out = ArrayList<Double>(parts.size)
        for (p in parts) {
            val v = p.trim().toDoubleOrNull() ?: return null
            if (!v.isFinite()) return null
            out.add(v)
        }
        return out
    }
}

/**
 * 模型训练入口：只接受真实标注样本，不做特征插补、不编造系数。
 *  - 压力二分类：带 L2 的逻辑回归（IRLS）；样本充足时在留出子集上拟合 Platt 校准；
 *  - 专注回归：岭回归，截断 0..100；样本充足时在留出子集上拟合线性校准；
 *  - 任一标签样本不足时对应模型保持 null（引擎据此输出不可用，而不是伪造分数）。
 */
object SpecModelTrainer {

    const val MIN_STRESS_SAMPLES = 10
    const val MIN_FOCUS_SAMPLES = 6
    const val MIN_CLASS_SAMPLES = 3
    const val CALIBRATION_MIN_SAMPLES = 20

    data class Result(
        val models: SpecModels?,
        val stressSamples: Int,
        val focusSamples: Int,
        val message: String
    )

    fun train(
        samples: List<LabeledSample>,
        stressLambda: Double = 1.0,
        focusLambda: Double = 2.0
    ): Result {
        val stressRows = samples.filter { it.stressLabel != null && it.features.isNotEmpty() }
        val focusRows = samples.filter { it.focusLabel != null && it.features.isNotEmpty() }

        var stressModel: LabeledModels.BinaryLogisticModel? = null
        var focusModel: LabeledModels.RidgeScoreModel? = null
        val notes = ArrayList<String>(2)

        if (stressRows.size >= MIN_STRESS_SAMPLES) {
            val consistent = pickDominantDimension(stressRows)
            val dropped = stressRows.size - consistent.size
            val labels = consistent.map { it.stressLabel!! }
            val positives = labels.count { it == 1 }
            val negatives = labels.size - positives
            if (positives >= MIN_CLASS_SAMPLES && negatives >= MIN_CLASS_SAMPLES) {
                val x = consistent.map { it.features.toDoubleArray() }
                val y = labels
                val base = LabeledModels.BinaryLogisticModel.fit(x, y, stressLambda)
                stressModel = if (consistent.size >= CALIBRATION_MIN_SAMPLES) {
                    val split = stratifiedHoldout(y)
                    if (split != null) {
                        val (trainIdx, calIdx) = split
                        val subTrain = LabeledModels.BinaryLogisticModel.fit(
                            trainIdx.map { x[it] },
                            trainIdx.map { y[it] },
                            stressLambda
                        )
                        val cal = subTrain.fitPlatt(
                            calIdx.map { x[it] },
                            calIdx.map { y[it] }
                        )
                        base.withPlatt(cal.plattSlope, cal.plattIntercept)
                    } else {
                        base
                    }
                } else {
                    base
                }
                notes.add(
                    "压力模型：${consistent.size} 个样本（正 $positives / 负 $negatives）" +
                        if (dropped > 0) "，忽略 $dropped 条特征维度不一致样本" else ""
                )
            } else {
                notes.add("压力样本类别不足（需两类各 ≥$MIN_CLASS_SAMPLES），未训练")
            }
        } else if (stressRows.isNotEmpty()) {
            notes.add("压力标注不足（${stressRows.size}/$MIN_STRESS_SAMPLES），未训练")
        }

        if (focusRows.size >= MIN_FOCUS_SAMPLES) {
            val consistent = pickDominantDimension(focusRows)
            val dropped = focusRows.size - consistent.size
            val x = consistent.map { it.features.toDoubleArray() }
            val y = consistent.map { it.focusLabel!!.toDouble() }
            val base = LabeledModels.RidgeScoreModel.fit(x, y, focusLambda)
            focusModel = if (consistent.size >= CALIBRATION_MIN_SAMPLES) {
                val calIdx = consistent.indices.filter { it % 5 == 4 }
                val trainIdx = consistent.indices.filter { it % 5 != 4 }
                if (calIdx.size >= CALIBRATION_MIN_SAMPLES / 3 && trainIdx.size >= MIN_FOCUS_SAMPLES) {
                    val subTrain = LabeledModels.RidgeScoreModel.fit(
                        trainIdx.map { x[it] },
                        trainIdx.map { y[it] },
                        focusLambda
                    )
                    val cal = subTrain.fitLinearCalibration(
                        calIdx.map { x[it] },
                        calIdx.map { y[it] }
                    )
                    base.withLinearCalibration(cal.calibrationSlope, cal.calibrationIntercept)
                } else {
                    base
                }
            } else {
                base
            }
            notes.add(
                "专注模型：${consistent.size} 个样本" +
                    if (dropped > 0) "，忽略 $dropped 条特征维度不一致样本" else ""
            )
        } else if (focusRows.isNotEmpty()) {
            notes.add("专注标注不足（${focusRows.size}/$MIN_FOCUS_SAMPLES），未训练")
        }

        val models = if (stressModel != null || focusModel != null) {
            SpecModels(stress = stressModel, focus = focusModel)
        } else {
            null
        }
        val message = if (notes.isEmpty()) "没有可用的标注样本" else notes.joinToString("；")
        return Result(models, stressRows.size, focusRows.size, message)
    }

    /** 规范特征维度仅允许 11（无 5min SDNN）/ 12 / 13（+运动）；取样本数最多的维度，避免混维训练 */
    private fun pickDominantDimension(rows: List<LabeledSample>): List<LabeledSample> {
        val allowed = rows.filter {
            it.features.size in LabeledModels.FeatureSchema.SHORT_DIMENSION..LabeledModels.FeatureSchema.MOTION_DIMENSION &&
                it.features.all { v -> v.isFinite() }
        }
        if (allowed.isEmpty()) return emptyList()
        return allowed.groupBy { it.features.size }
            .maxByOrNull { it.value.size }
            ?.value
            ?: emptyList()
    }

    /**
     * 按类别分层抽取约 20% 留出校准集；保证训练集与校准集都同时包含两类。
     * 样本不足或无法分层时返回 null（跳过校准，不强行拟合）。
     */
    private fun stratifiedHoldout(y: List<Int>): Pair<List<Int>, List<Int>>? {
        val pos = y.indices.filter { y[it] == 1 }
        val neg = y.indices.filter { y[it] == 0 }
        if (pos.size < 2 || neg.size < 2) return null
        val calPos = (pos.size / 5).coerceAtLeast(1).coerceAtMost(pos.size - 1)
        val calNeg = (neg.size / 5).coerceAtLeast(1).coerceAtMost(neg.size - 1)
        val calSet = (pos.takeLast(calPos) + neg.takeLast(calNeg)).toSet()
        if (calSet.size < 6) return null
        val trainIdx = y.indices.filter { it !in calSet }
        if (trainIdx.size < MIN_STRESS_SAMPLES) return null
        return trainIdx to calSet.sorted()
    }
}

/**
 * 规范特征提取（供产品自动采样使用）：
 *  - 仅当 60s HRV 有效、ΔHR 就绪且相对唤醒 z 分数可用时输出特征，不做插补；
 *  - 用户跳过年龄/性别时使用中性默认值（25 岁 / 其他），避免自动模型完全无法启动；
 *    用户后续在个人资料中补全后，新样本会自动改用真实值。
 */
object SpecFeatureExtractor {
    const val DEFAULT_AGE = 25
    const val DEFAULT_GENDER = "other"

    fun extract(snapshot: AlgorithmSnapshot, profile: UserProfile): DoubleArray? {
        val short = snapshot.hrvSpec?.shortWindow ?: return null
        if (!short.valid) return null
        val five = snapshot.hrvSpec?.fiveMinute
        val includeSdnn = five?.valid == true && five.sdnnMs != null
        val act = snapshot.activation
        val deltaHr = snapshot.specModel?.deltaHrBpm
        return LabeledModels.FeatureSchema.build(
            hrMeanBpm = short.hrMeanBpm,
            deltaHrBpm = deltaHr,
            lnRmssd = short.lnRmssd,
            sdnnMs = if (includeSdnn) five!!.sdnnMs else null,
            pnn50Percent = short.pnn50Percent,
            sd1Ms = short.sd1Ms,
            sd2Ms = short.sd2Ms,
            zHr = act.zHr,
            zHrvDown = act.zHrvDown,
            age = profile.validAge ?: DEFAULT_AGE,
            gender = profile.gender.takeIf { it.isNotBlank() } ?: DEFAULT_GENDER,
            includeMotion = false,
            includeSdnn = includeSdnn
        )
    }
}

/** 标注样本与模型参数的本地存储入口（DataStore） */
class SpecModelRepository(private val preferences: UserPreferences) {

    /** 写操作串行化：自动采样与手动训练并发时避免丢失样本或覆盖新模型 */
    private val writeMutex = Mutex()

    suspend fun current(): Pair<SpecModels?, List<LabeledSample>> {
        val prefs = preferences.current()
        return SpecModelCodec.decode(prefs.specModelsRaw) to
            SpecModelCodec.decodeSamples(prefs.labeledSamplesRaw)
    }

    suspend fun loadModels(): SpecModels? =
        SpecModelCodec.decode(preferences.current().specModelsRaw)

    suspend fun loadSamples(): List<LabeledSample> =
        SpecModelCodec.decodeSamples(preferences.current().labeledSamplesRaw)

    suspend fun saveModels(models: SpecModels?) = writeMutex.withLock {
        preferences.setSpecModelsRaw(SpecModelCodec.encode(models))
    }

    suspend fun addSample(sample: LabeledSample, maxSamples: Int = 5000) = writeMutex.withLock {
        val raw = preferences.current().labeledSamplesRaw
        preferences.setLabeledSamplesRaw(SpecModelCodec.appendSampleRaw(raw, sample, maxSamples))
    }

    suspend fun clearSamples() = writeMutex.withLock {
        preferences.setLabeledSamplesRaw("")
    }

    suspend fun clearAll() = writeMutex.withLock {
        preferences.setLabeledSamplesRaw("")
        preferences.setSpecModelsRaw("")
    }

    suspend fun trainAndSave(
        stressLambda: Double = 1.0,
        focusLambda: Double = 2.0
    ): SpecModelTrainer.Result = writeMutex.withLock {
        val result = SpecModelTrainer.train(loadSamples(), stressLambda, focusLambda)
        if (result.models != null) {
            preferences.setSpecModelsRaw(SpecModelCodec.encode(result.models))
        }
        result
    }
}
