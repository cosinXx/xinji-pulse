package com.focusflow.app.bluetooth

/**
 * Bluetooth SIG Heart Rate Measurement (0x2A37) 数据解析。
 *
 * Flags 字节位定义：
 *   bit0: 心率值格式 0=UINT8，1=UINT16
 *   bit1: 是否支持传感器接触检测
 *   bit2: 传感器是否检测到接触（bit1=1 时有效）
 *   bit3: 是否包含能量消耗字段（UINT16）
 *   bit4: 是否包含 RR 间期字段（每个 UINT16，单位 1/1024 秒）
 */
object HrMeasurementParser {

    data class Parsed(
        val bpm: Int,
        val rrIntervalsMs: List<Float>,
        val contactSupported: Boolean,
        val contactDetected: Boolean?
    )

    fun parse(data: ByteArray): Parsed? {
        if (data.isEmpty()) return null
        val flags = data[0].toInt() and 0xFF
        var index = 1

        val isUint16 = (flags and 0x01) != 0
        val bpm: Int
        if (isUint16) {
            if (data.size < index + 2) return null
            bpm = (data[index].toInt() and 0xFF) or ((data[index + 1].toInt() and 0xFF) shl 8)
            index += 2
        } else {
            if (data.size < index + 1) return null
            bpm = data[index].toInt() and 0xFF
            index += 1
        }
        if (bpm <= 0 || bpm > 250) return null

        val contactSupported = (flags and 0x02) != 0
        val contactDetected: Boolean? = if (contactSupported) (flags and 0x04) != 0 else null

        // 能量消耗字段（跳过）
        if ((flags and 0x08) != 0) {
            index += 2
        }

        val hasRr = (flags and 0x10) != 0
        val rr: List<Float> = if (!hasRr) {
            emptyList()
        } else {
            val list = ArrayList<Float>(2)
            while (index + 1 < data.size) {
                val raw = (data[index].toInt() and 0xFF) or ((data[index + 1].toInt() and 0xFF) shl 8)
                // 1/1024 秒 → 毫秒
                val ms = raw * 1000f / 1024f
                if (ms in 250f..2500f) list.add(ms)
                index += 2
            }
            if (list.isEmpty()) emptyList() else list
        }
        return Parsed(bpm, rr, contactSupported, contactDetected)
    }
}
