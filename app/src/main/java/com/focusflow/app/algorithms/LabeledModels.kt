package com.focusflow.app.algorithms

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * 算法 v6.0 规范层：带标注数据的压力 / 专注参考模型（纯 Kotlin，无第三方依赖）。
 *
 * 规范要求：
 *  - 压力：特征标准化 + L2 逻辑回归（IRLS），输出 100 × p_stress；
 *  - 专注：SART/PVT 行为标签 + 岭回归，输出截断到 [0, 100] 的「专注表现估计」；
 *  - 压力与专注必须分别训练，禁止 专注度 = 100 - 压力；
 *  - 系数必须由实际标注数据估计，严禁填入未经训练验证的“通用系数”。
 *    本文件只提供训练/推理工具；没有标注数据时，引擎不会调用它们伪造分数。
 */
object LabeledModels {

    /** L2 正则化逻辑回归（IRLS 牛顿法；截距不惩罚） */
    class BinaryLogisticModel private constructor(
        private val mean: DoubleArray,
        private val scale: DoubleArray,
        private val beta: DoubleArray,
        val lambda: Double,
        private val plattA: Double = 1.0,
        private val plattB: Double = 0.0
    ) {
        val coefficients: List<Double> get() = beta.toList()
        val standardizationMean: List<Double> get() = mean.toList()
        val standardizationScale: List<Double> get() = scale.toList()
        val plattSlope: Double get() = plattA
        val plattIntercept: Double get() = plattB
        /** 训练时使用的特征维度（与 [FeatureSchema] 对应） */
        val featureDimension: Int get() = mean.size

        /** 输出属于正类（压力状态）的概率 0..1（含可选的 Platt 校准） */
        fun predictProba(features: DoubleArray): Double {
            require(features.size == mean.size) { "特征维度不匹配：期望 ${mean.size}，实际 ${features.size}" }
            var z = beta[0]
            for (j in mean.indices) {
                val x = if (scale[j] > 0.0) (features[j] - mean[j]) / scale[j] else 0.0
                z += beta[j + 1] * x
            }
            val p = sigmoid(z)
            if (plattA == 1.0 && plattB == 0.0) return p
            val logit = ln(if (p <= 0.0) 1e-12 else if (p >= 1.0) 1.0 - 1e-12 else p / (1.0 - p))
            return sigmoid(plattA * logit + plattB)
        }

        /** 压力分数 0..100 = 100 × p_stress */
        fun predictScore(features: DoubleArray): Float =
            (100.0 * predictProba(features)).toFloat().coerceIn(0f, 100f)

        /** 在独立校准集上应用 Platt 校准（a,b 由留出数据拟合） */
        fun withPlatt(a: Double, b: Double): BinaryLogisticModel {
            require(a > 0.0 && a.isFinite() && b.isFinite()) { "Platt 校准参数无效" }
            return BinaryLogisticModel(mean.copyOf(), scale.copyOf(), beta.copyOf(), lambda, a, b)
        }

        /** 用留出校准集拟合 Platt 校准（只允许在校准集上调用，避免训练集泄漏） */
        fun fitPlatt(
            x: List<DoubleArray>,
            y: List<Int>,
            maxIter: Int = 50
        ): BinaryLogisticModel {
            require(x.isNotEmpty() && x.size == y.size) { "校准样本无效" }
            val base = DoubleArray(x.size) { predictProba(x[it]).coerceIn(1e-6, 1.0 - 1e-6) }
            val logits = DoubleArray(x.size) { ln(base[it] / (1.0 - base[it])) }
            var a = 1.0
            var b = 0.0
            var bestLoss = plattLoss(logits, y, a, b)
            var step = 1.0
            for (iter in 0 until maxIter) {
                var ga = 0.0
                var gb = 0.0
                for (i in logits.indices) {
                    val p = sigmoid(a * logits[i] + b)
                    val d = p - y[i]
                    ga += d * logits[i]
                    gb += d
                }
                ga /= logits.size
                gb /= logits.size
                // 小样本留出集容易完全可分，向恒等校准 (a=1, b=0) 施加轻微先验，避免分数饱和到 0/100
                ga += 2.0 * PLATT_PRIOR * (a - 1.0)
                gb += 2.0 * PLATT_PRIOR * b
                var improved = false
                for (tryStep in 0 until 12) {
                    val na = (a - step * ga).coerceIn(0.1, 3.0)
                    val nb = (b - step * gb).coerceIn(-3.0, 3.0)
                    val loss = plattLoss(logits, y, na, nb)
                    if (loss < bestLoss) {
                        a = na
                        b = nb
                        bestLoss = loss
                        improved = true
                        break
                    }
                    step *= 0.5
                }
                if (!improved) break
                step = 1.0
            }
            return withPlatt(a, b)
        }

        private fun plattLoss(logits: DoubleArray, y: List<Int>, a: Double, b: Double): Double {
            var loss = 0.0
            for (i in logits.indices) {
                val p = sigmoid(a * logits[i] + b).coerceIn(1e-12, 1.0 - 1e-12)
                loss += if (y[i] == 1) -ln(p) else -ln(1.0 - p)
            }
            return loss / logits.size + PLATT_PRIOR * ((a - 1.0) * (a - 1.0) + b * b)
        }

        companion object {
            /** Platt 校准先验强度：越小越贴近留出集，越大越保守接近未校准 */
            private const val PLATT_PRIOR = 0.08

            /** 从持久化参数恢复模型 */
            fun restore(
                mean: List<Double>,
                scale: List<Double>,
                beta: List<Double>,
                lambda: Double,
                plattA: Double = 1.0,
                plattB: Double = 0.0
            ): BinaryLogisticModel {
                require(mean.isNotEmpty() && mean.size == scale.size) { "标准化参数维度不一致" }
                require(beta.size == mean.size + 1) { "系数维度与特征不匹配" }
                return BinaryLogisticModel(
                    mean.toDoubleArray(),
                    scale.toDoubleArray(),
                    beta.toDoubleArray(),
                    lambda,
                    plattA,
                    plattB
                )
            }

            /**
             * @param x 每行一个样本特征
             * @param y 标签 0/1
             * @param lambda L2 正则系数（目标函数中 λ/(2M) Σβ_j²）
             * @param maxIter IRLS 最大迭代次数
             * @param tol 收敛阈值（系数最大变化量）
             */
            fun fit(
                x: List<DoubleArray>,
                y: List<Int>,
                lambda: Double = 1.0,
                maxIter: Int = 50,
                tol: Double = 1e-6
            ): BinaryLogisticModel {
                require(x.isNotEmpty()) { "训练样本不能为空" }
                require(x.size == y.size) { "特征与标签数量不一致" }
                val n = x.size
                val p = x[0].size
                require(p > 0) { "特征维度必须大于 0" }

                // 标准化参数
                val mean = DoubleArray(p)
                val scale = DoubleArray(p)
                for (j in 0 until p) {
                    var s = 0.0
                    for (i in 0 until n) s += x[i][j]
                    val m = s / n
                    mean[j] = m
                    var v = 0.0
                    for (i in 0 until n) {
                        val d = x[i][j] - m
                        v += d * d
                    }
                    val sd = sqrt(v / n)
                    scale[j] = if (sd > 1e-12) sd else 1.0
                }

                // 设计矩阵 [1, x'_1, ..., x'_p]
                val design = Array(n) { i ->
                    DoubleArray(p + 1).also { row ->
                        row[0] = 1.0
                        for (j in 0 until p) row[j + 1] = (x[i][j] - mean[j]) / scale[j]
                    }
                }

                val beta = DoubleArray(p + 1)
                // 初始截距取先验对数几率（经验标签比例，裁剪避免 0/1）
                val posRate = (y.sum().toDouble().coerceIn(0.5, n - 0.5)) / n
                beta[0] = kotlin.math.ln(posRate / (1.0 - posRate))

                for (iter in 0 until maxIter) {
                    val probs = DoubleArray(n) { i -> sigmoid(dot(design[i], beta)) }
                    // 梯度 g = X^T (p - y) / n + λ/n * β（不含截距）
                    val grad = DoubleArray(p + 1)
                    for (i in 0 until n) {
                        val r = probs[i] - y[i]
                        for (j in 0..p) grad[j] += design[i][j] * r
                    }
                    for (j in 0..p) grad[j] /= n
                    for (j in 1..p) grad[j] += lambda * beta[j] / n

                    // Hessian H = X^T W X / n + λ/n * I（不含截距）；利用对称性只算上三角，减少约一半乘法
                    val hess = Array(p + 1) { DoubleArray(p + 1) }
                    for (i in 0 until n) {
                        val w = probs[i] * (1.0 - probs[i])
                        val wi = w / n
                        val row = design[i]
                        for (a in 0..p) {
                            val da = row[a]
                            for (b in a..p) {
                                hess[a][b] += da * row[b] * wi
                            }
                        }
                    }
                    for (a in 0..p) {
                        for (b in a + 1..p) hess[b][a] = hess[a][b]
                    }
                    for (j in 1..p) hess[j][j] += lambda / n
                    // 微小阻尼保证数值稳定
                    for (j in 0..p) hess[j][j] += 1e-9

                    val delta = solveLinear(hess, grad, p + 1) ?: break
                    var maxChange = 0.0
                    for (j in 0..p) {
                        beta[j] -= delta[j]
                        if (abs(delta[j]) > maxChange) maxChange = abs(delta[j])
                    }
                    if (maxChange < tol) break
                }

                return BinaryLogisticModel(mean, scale, beta, lambda)
            }

            private fun dot(a: DoubleArray, b: DoubleArray): Double {
                var s = 0.0
                for (i in a.indices) s += a[i] * b[i]
                return s
            }
        }
    }

    /** 岭回归连续分数模型（输出截断到 [0, 100]） */
    class RidgeScoreModel private constructor(
        private val mean: DoubleArray,
        private val scale: DoubleArray,
        private val beta: DoubleArray,
        private val intercept: Double,
        val lambda: Double,
        private val calibA: Double = 1.0,
        private val calibB: Double = 0.0
    ) {
        val coefficients: List<Double> get() = beta.toList()
        val standardizationMean: List<Double> get() = mean.toList()
        val standardizationScale: List<Double> get() = scale.toList()
        val interceptValue: Double get() = intercept
        val calibrationSlope: Double get() = calibA
        val calibrationIntercept: Double get() = calibB
        /** 训练时使用的特征维度（与 [FeatureSchema] 对应） */
        val featureDimension: Int get() = mean.size

        fun predictScore(features: DoubleArray): Float {
            require(features.size == mean.size) { "特征维度不匹配：期望 ${mean.size}，实际 ${features.size}" }
            var yHat = intercept
            for (j in mean.indices) {
                val x = if (scale[j] > 0.0) (features[j] - mean[j]) / scale[j] else 0.0
                yHat += beta[j] * x
            }
            val raw = yHat.coerceIn(0.0, 100.0)
            val calibrated = if (calibA == 1.0 && calibB == 0.0) raw else calibA * raw + calibB
            return calibrated.coerceIn(0.0, 100.0).toFloat()
        }

        /** 连续分数线性校准 y = a·ŷ + b（由留出校准集拟合） */
        fun withLinearCalibration(a: Double, b: Double): RidgeScoreModel {
            require(a.isFinite() && b.isFinite()) { "线性校准参数无效" }
            return RidgeScoreModel(mean.copyOf(), scale.copyOf(), beta.copyOf(), intercept, lambda, a, b)
        }

        /** 用留出校准集拟合线性校准 y = a·ŷ + b */
        fun fitLinearCalibration(x: List<DoubleArray>, y: List<Double>): RidgeScoreModel {
            require(x.isNotEmpty() && x.size == y.size) { "校准样本无效" }
            // 用未校准的原始预测拟合，避免重复校准；模型实例在循环外构造一次
            val uncalibrated = RidgeScoreModel(mean, scale, beta, intercept, lambda)
            val preds = DoubleArray(x.size) { uncalibrated.predictScore(x[it]).toDouble() }
            var meanP = 0.0
            var meanY = 0.0
            for (i in preds.indices) {
                meanP += preds[i]
                meanY += y[i]
            }
            meanP /= preds.size
            meanY /= preds.size
            var num = 0.0
            var den = 0.0
            for (i in preds.indices) {
                val dp = preds[i] - meanP
                num += dp * (y[i] - meanY)
                den += dp * dp
            }
            val a = if (den > 1e-9) num / den else 1.0
            val b = meanY - a * meanP
            return withLinearCalibration(a, b)
        }

        companion object {
            /** 从持久化参数恢复模型 */
            fun restore(
                mean: List<Double>,
                scale: List<Double>,
                beta: List<Double>,
                intercept: Double,
                lambda: Double,
                calibA: Double = 1.0,
                calibB: Double = 0.0
            ): RidgeScoreModel {
                require(mean.isNotEmpty() && mean.size == scale.size) { "标准化参数维度不一致" }
                require(beta.size == mean.size) { "系数维度与特征不匹配" }
                return RidgeScoreModel(
                    mean.toDoubleArray(),
                    scale.toDoubleArray(),
                    beta.toDoubleArray(),
                    intercept,
                    lambda,
                    calibA,
                    calibB
                )
            }

            fun fit(
                x: List<DoubleArray>,
                y: List<Double>,
                lambda: Double = 1.0
            ): RidgeScoreModel {
                require(x.isNotEmpty()) { "训练样本不能为空" }
                require(x.size == y.size) { "特征与标签数量不一致" }
                val n = x.size
                val p = x[0].size
                require(p > 0) { "特征维度必须大于 0" }

                val mean = DoubleArray(p)
                val scale = DoubleArray(p)
                for (j in 0 until p) {
                    var s = 0.0
                    for (i in 0 until n) s += x[i][j]
                    val m = s / n
                    mean[j] = m
                    var v = 0.0
                    for (i in 0 until n) {
                        val d = x[i][j] - m
                        v += d * d
                    }
                    val sd = sqrt(v / n)
                    scale[j] = if (sd > 1e-12) sd else 1.0
                }
                val xs = Array(n) { i ->
                    DoubleArray(p) { j -> (x[i][j] - mean[j]) / scale[j] }
                }
                var yMean = 0.0
                for (v in y) yMean += v
                yMean /= n
                val yc = DoubleArray(n) { y[it] - yMean }

                // (X^T X + λ I) β = X^T y；对称矩阵只累加下/上三角后镜像
                val ata = Array(p) { DoubleArray(p) }
                val aty = DoubleArray(p)
                for (i in 0 until n) {
                    val row = xs[i]
                    for (a in 0 until p) {
                        val xa = row[a]
                        aty[a] += xa * yc[i]
                        for (b in a until p) ata[a][b] += xa * row[b]
                    }
                }
                for (a in 0 until p) {
                    for (b in a + 1 until p) ata[b][a] = ata[a][b]
                }
                for (j in 0 until p) ata[j][j] += lambda
                val beta = solveLinear(ata, aty, p) ?: DoubleArray(p)
                return RidgeScoreModel(mean, scale, beta, yMean, lambda)
            }
        }
    }

    /**
     * SART/PVT 专注表现标签操作定义：
     * C = No-Go 误按数 / No-Go 试次数；O = Go 遗漏数 / Go 试次数；
     * R = SD(RT_correct) / mean(RT_correct)；qC/qO/qR 为训练集 95 分位；
     * y_focus = 100 × clip(1 - 0.6C' - 0.2O' - 0.2R', 0, 1)，C'=min(C/qC,1) 等。
     */
    object FocusLabel {
        fun score(
            noGoFalseAlarms: Int,
            noGoTrials: Int,
            goOmissions: Int,
            goTrials: Int,
            rtSdMs: Double,
            rtMeanMs: Double,
            qC: Double,
            qO: Double,
            qR: Double
        ): Double? {
            if (noGoTrials <= 0 || goTrials <= 0) return null
            if (!qC.isFinite() || !qO.isFinite() || !qR.isFinite()) return null
            if (qC < 0.0 || qO < 0.0 || qR < 0.0) return null
            if (!(rtMeanMs > 0.0) || !rtSdMs.isFinite() || rtSdMs < 0.0) return null
            val c = noGoFalseAlarms.toDouble() / noGoTrials
            val o = goOmissions.toDouble() / goTrials
            val r = rtSdMs / rtMeanMs
            // 规范 §7.3：某个 95 分位数为 0 时，对应归一化项固定为 0
            val cp = if (qC > 0.0) (c / qC).coerceIn(0.0, 1.0) else 0.0
            val op = if (qO > 0.0) (o / qO).coerceIn(0.0, 1.0) else 0.0
            val rp = if (qR > 0.0) (r / qR).coerceIn(0.0, 1.0) else 0.0
            val raw = (1.0 - 0.6 * cp - 0.2 * op - 0.2 * rp).coerceIn(0.0, 1.0)
            return 100.0 * raw
        }
    }

    /**
     * 规范 §7.1 输入特征固定顺序：
     * [HR, ΔHR, lnRMSSD, SDNN, pNN50, SD1, SD2, z_HR, z_HRV_down, 年龄, 性别哑变量(男, 女), (可选) 运动强度]
     *
     * - 前 12 维为基础维度（[CORE_DIMENSION]）；设备提供运动/加速度时追加第 13 维（[MOTION_DIMENSION]）；
     * - 任何必需项缺失（缺年龄、性别未知、缺 5min SDNN、缺 ΔHR 等）返回 null，不做插补；
     * - 特征列必须与模型训练时的维度一致，否则引擎不会调用模型。
     */
    object FeatureSchema {
        /**
         * 规范 §7.1 允许仅有 60s 窗口时不加入需要 5min 的 SDNN：
         * 11 维 = [HR, ΔHR, lnRMSSD, pNN50, SD1, SD2, z_HR, z_HRV_down, 年龄, 性别_男, 性别_女]
         */
        const val SHORT_DIMENSION = 11
        /** 12 维 = 60s 特征 + 5min SDNN */
        const val CORE_DIMENSION = 12
        /** 13 维 = 12 维 + 运动强度 */
        const val MOTION_DIMENSION = 13

        val names: List<String> = listOf(
            "HR", "ΔHR", "lnRMSSD", "SDNN", "pNN50", "SD1", "SD2",
            "z_HR", "z_HRV_down", "年龄", "性别_男", "性别_女", "运动强度"
        )

        fun build(
            hrMeanBpm: Float?,
            deltaHrBpm: Float?,
            lnRmssd: Float?,
            sdnnMs: Float?,
            pnn50Percent: Float?,
            sd1Ms: Float?,
            sd2Ms: Float?,
            zHr: Float?,
            zHrvDown: Float?,
            age: Int?,
            gender: String?,
            motionIntensity: Float? = null,
            includeMotion: Boolean = false,
            includeSdnn: Boolean = true
        ): DoubleArray? {
            val required = buildList {
                add(hrMeanBpm)
                add(deltaHrBpm)
                add(lnRmssd)
                if (includeSdnn) add(sdnnMs)
                add(pnn50Percent)
                add(sd1Ms)
                add(sd2Ms)
                add(zHr)
                add(zHrvDown)
            }
            if (required.any { it == null || !it.isFinite() }) return null
            val validAge = age?.takeIf { it in 10..100 } ?: return null
            val dummies = genderDummies(gender) ?: return null
            val base = ArrayList<Double>(13)
            base.add(hrMeanBpm!!.toDouble())
            base.add(deltaHrBpm!!.toDouble())
            base.add(lnRmssd!!.toDouble())
            if (includeSdnn) base.add(sdnnMs!!.toDouble())
            base.add(pnn50Percent!!.toDouble())
            base.add(sd1Ms!!.toDouble())
            base.add(sd2Ms!!.toDouble())
            base.add(zHr!!.toDouble())
            base.add(zHrvDown!!.toDouble())
            base.add(validAge.toDouble())
            base.add(dummies.first)
            base.add(dummies.second)
            if (!includeMotion) return base.toDoubleArray()
            val motion = motionIntensity?.takeIf { it.isFinite() } ?: return null
            base.add(motion.toDouble())
            return base.toDoubleArray()
        }

        /** 性别哑变量（男 / 女）；其他/不便透露编码为 (0, 0)；未知或空返回 null */
        private fun genderDummies(gender: String?): Pair<Double, Double>? {
            val g = gender?.trim()?.lowercase().orEmpty()
            return when (g) {
                "male", "男", "m" -> 1.0 to 0.0
                "female", "女", "f" -> 0.0 to 1.0
                "other", "其他", "不便透露" -> 0.0 to 0.0
                else -> null
            }
        }
    }

    private fun sigmoid(x: Double): Double = when {
        x >= 0.0 -> 1.0 / (1.0 + exp(-x))
        else -> {
            val e = exp(x)
            e / (1.0 + e)
        }
    }

    /** 高斯消元（部分主元）；奇异返回 null */
    private fun solveLinear(a: Array<DoubleArray>, b: DoubleArray, n: Int): DoubleArray? {
        val m = Array(n) { a[it].copyOf() }
        val rhs = b.copyOf()
        for (col in 0 until n) {
            var pivot = col
            var best = abs(m[col][col])
            for (r in col + 1 until n) {
                val v = abs(m[r][col])
                if (v > best) {
                    best = v
                    pivot = r
                }
            }
            if (best < 1e-12) return null
            if (pivot != col) {
                val tmp = m[col]
                m[col] = m[pivot]
                m[pivot] = tmp
                val tr = rhs[col]
                rhs[col] = rhs[pivot]
                rhs[pivot] = tr
            }
            val diag = m[col][col]
            for (r in col + 1 until n) {
                val factor = m[r][col] / diag
                if (factor == 0.0) continue
                for (c in col until n) m[r][c] -= factor * m[col][c]
                rhs[r] -= factor * rhs[col]
            }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var sum = rhs[r]
            for (c in r + 1 until n) sum -= m[r][c] * x[c]
            x[r] = sum / m[r][r]
        }
        return x
    }
}
