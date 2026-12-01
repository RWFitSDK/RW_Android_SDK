package com.dhouse.dhsdk_v2.demo

import com.dhouse.dhsdk_v2.R
import com.example.blesdk.bean.function.SensorHistoryRawBean
import com.example.blesdk.bean.function.SupportMenuBean

enum class DemoSensorRawType(
    val settingId: String,
    val sensorBitmap: Int,
    val titleRes: Int,
    val startRes: Int,
    val stopRes: Int,
    val getHistoryRes: Int,
    val startedRes: Int,
    val historyTitleRes: Int,
    val emptyRes: Int
) {
    PPG("sensor_raw_ppg", 2, R.string.demo_sensor_raw_ppg,
        R.string.demo_start_ppg, R.string.demo_stop_ppg, R.string.demo_get_ppg_history,
        R.string.demo_sensor_ppg_started, R.string.demo_ppg_history, R.string.demo_ppg_history_empty),
    RRI("sensor_raw_rri", 16, R.string.demo_sensor_raw_rri,
        R.string.demo_start_rri, R.string.demo_stop_rri, R.string.demo_get_rri_history,
        R.string.demo_sensor_rri_started, R.string.demo_rri_history, R.string.demo_rri_history_empty);

    fun isSupported(menu: SupportMenuBean?): Boolean = when (this) {
        PPG -> menu?.isSupportSensorRawPPG == true
        RRI -> menu?.isSupportSensorRawRRI == true
    }

    fun displayRecords(records: List<SensorHistoryRawBean>): List<SensorHistoryRawBean> =
        records.filter { if (this == RRI) it.type == 5 else it.type in 1..4 }
}

fun sensorHistorySampleCount(record: SensorHistoryRawBean): Int = when (record.type) {
    1 -> record.ppgDataList?.size ?: 0
    2 -> record.accDataList?.size ?: 0
    3 -> record.ppgRedDataList?.size ?: 0
    4 -> record.irDataList?.size ?: 0
    5 -> record.rriDataList?.size ?: 0
    else -> 0
}

fun rriHistoryValues(record: SensorHistoryRawBean): String =
    record.rriDataList.orEmpty().joinToString(", ", "[", "]")
