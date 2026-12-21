package com.focusflow.app.algorithms

import kotlin.math.sqrt

/**
 * 算法 v6.0 规范层：模型验证指标（规范 §9）。
 *
 * 注意：这里只提供指标计算，不替代按被试划分的验证流程；
 * 没有真实标注数据时，这些函数不会被用于生成任何默认准确率或模型系数。
 */
object ModelValidation {

    data class BinaryReport(
        val auROC: Double?,
        val auPRC: Double?,
        val brier: Double?,
        val n: Int,
        val positives: Int
    )

    data class RegressionReport(
        val mae: Double?,
        val rmse: Double?,
        val pearson: Double?,
        val n: Int
    )

    /** 压力二分类报告：分数为 0..100 时按概率 p = score / 100 计算 Brier */
    fun evaluateStress(labels: List<Int>, stressScores: List<Double>): BinaryReport? {
        if (labels.size != stressScores.size || labels.isEmpty()) return null
        if (labels.any { it != 0 && it != 1 }) return null
        val probs = stressScores.map { it / 100.0 }
        return BinaryReport(
            auROC = auroc(labels, stressScores),
            auPRC = auprc(labels, stressScores),
            brier = brier(labels, probs),
            n = labels.size,
            positives = labels.count { it == 1 }
        )
    }

    /** 连续分数 / 专注表现验证：MAE、RMSE 与 Pearson 相关 */
    fun evaluateScore(observed: List<Double>, predicted: List<Double>): RegressionReport? {
        if (observed.size != predicted.size || observed.isEmpty()) return null
        return RegressionReport(
            mae = mae(observed, predicted),
            rmse = rmse(observed, predicted),
            pearson = pearson(observed, predicted),
            n = observed.size
        )
    }

    /** AUROC（Mann–Whitney U，结值取平均秩）；单一类别时返回 null */
    fun auroc(labels: List<Int>, scores: List<Double>): Double? {
        if (labels.size != scores.size || labels.isEmpty()) return null
        if (labels.any { it != 0 && it != 1 }) return null
        val pos = labels.count { it == 1 }
        val neg = labels.size - pos
        if (pos == 0 || neg == 0) return null
        val order = scores.indices.sortedBy { scores[it] }
        val ranks = DoubleArray(order.size)
        var i = 0
        while (i < order.size) {
            var j = i
            while (j + 1 < order.size && scores[order[j + 1]] == scores[order[i]]) j++
            val avgRank = ((i + 1) + (j + 1)) / 2.0
            for (k in i..j) ranks[k] = avgRank
            i = j + 1
        }
        var rankSumPos = 0.0
        for (k in order.indices) {
            if (labels[order[k]] == 1) rankSumPos += ranks[k]
        }
        return (rankSumPos - pos.toDouble() * (pos + 1) / 2.0) / (pos.toDouble() * neg)
    }

    /** AUPRC（按分数降序的阶梯式平均精度，结值同分一组处理）；无正样本返回 null */
    fun auprc(labels: List<Int>, scores: List<Double>): Double? {
        if (labels.size != scores.size || labels.isEmpty()) return null
        if (labels.any { it != 0 && it != 1 }) return null
        val pos = labels.count { it == 1 }
        if (pos == 0) return null
        val order = scores.indices.sortedByDescending { scores[it] }
        var tp = 0.0
        var fp = 0.0
        var ap = 0.0
        var prevRecall = 0.0
        var i = 0
        while (i < order.size) {
            var j = i
            while (j + 1 < order.size && scores[order[j + 1]] == scores[order[i]]) j++
            for (k in i..j) {
                if (labels[order[k]] == 1) tp += 1.0 else fp += 1.0
            }
            val recall = tp / pos
            val precision = if (tp + fp > 0.0) tp / (tp + fp) else 0.0
            ap += (recall - prevRecall) * precision
            prevRecall = recall
            i = j + 1
        }
        return ap
    }

    /** Brier 分数：mean((p - y)^2)，要求 p ∈ [0,1] */
    fun brier(labels: List<Int>, probs: List<Double>): Double? {
        if (labels.size != probs.size || labels.isEmpty()) return null
        if (labels.any { it != 0 && it != 1 }) return null
        var sum = 0.0
        for (i in labels.indices) {
            val p = probs[i]
            if (!p.isFinite() || p < 0.0 || p > 1.0) return null
            val d = p - labels[i]
            sum += d * d
        }
        return sum / labels.size
    }

    fun mae(observed: List<Double>, predicted: List<Double>): Double? {
        if (observed.size != predicted.size || observed.isEmpty()) return null
        var sum = 0.0
        for (i in observed.indices) {
            val o = observed[i]
            val p = predicted[i]
            if (!o.isFinite() || !p.isFinite()) return null
            sum += kotlin.math.abs(o - p)
        }
        return sum / observed.size
    }

    fun rmse(observed: List<Double>, predicted: List<Double>): Double? {
        if (observed.size != predicted.size || observed.isEmpty()) return null
        var sum = 0.0
        for (i in observed.indices) {
            val o = observed[i]
            val p = predicted[i]
            if (!o.isFinite() || !p.isFinite()) return null
            val d = o - p
            sum += d * d
        }
        return sqrt(sum / observed.size)
    }

    /** Pearson 相关系数；样本方差为 0 时返回 null */
    fun pearson(x: List<Double>, y: List<Double>): Double? {
        if (x.size != y.size || x.isEmpty()) return null
        val n = x.size
        var mx = 0.0
        var my = 0.0
        for (i in 0 until n) {
            if (!x[i].isFinite() || !y[i].isFinite()) return null
            mx += x[i]
            my += y[i]
        }
        mx /= n
        my /= n
        var sxy = 0.0
        var sxx = 0.0
        var syy = 0.0
        for (i in 0 until n) {
            val dx = x[i] - mx
            val dy = y[i] - my
            sxy += dx * dy
            sxx += dx * dx
            syy += dy * dy
        }
        if (sxx <= 1e-12 || syy <= 1e-12) return null
        return sxy / sqrt(sxx * syy)
    }
}
