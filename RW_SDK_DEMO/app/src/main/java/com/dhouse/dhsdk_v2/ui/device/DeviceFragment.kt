package com.dhouse.dhsdk_v2.ui.device

import android.content.Intent
import android.app.TimePickerDialog
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.NumberPicker
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.dhouse.dhsdk_v2.R
import com.dhouse.dhsdk_v2.databinding.FragmentDeviceBinding
import com.dhouse.dhsdk_v2.databinding.DialogCustomNumberBinding
import com.dhouse.dhsdk_v2.databinding.DialogCustomTextBinding
import com.dhouse.dhsdk_v2.demo.*
import com.dhouse.dhsdk_v2.XXApplication
import com.dhouse.dhsdk_v2.ui.ScanActivity
import com.dhouse.dhsdk_v2.ui.adapter.DeviceSettingAdapter
import com.example.blesdk.DHBleSdk
import com.example.blesdk.bean.function.*
import com.example.blesdk.callback.OnFileTransferCallback
import com.example.blesdk.callback.data.*
import com.example.blesdk.blering.HealthMonitorType
import com.example.blesdk.callback.status.CustomStatusCallback
import com.example.blesdk.utils.Constants
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.File

class DeviceFragment : Fragment() {
    private var _binding: FragmentDeviceBinding? = null
    private val binding get() = _binding!!
    private var removeObserver: (() -> Unit)? = null
    private val adapter = DeviceSettingAdapter(::handleSetting) { item, checked ->
        if (item.id == "factory_mode") setFactoryMode(checked)
    }
    private val settingValues = mutableMapOf<String, String>()
    private var pendingSensorRawAction: Int? = null
    private var sensorRawType = DemoSensorRawType.PPG
    private var sensorHistoryCallback: SensorHistoryRawCallback? = null
    private var sensorHistoryLoadingDialog: AlertDialog? = null
    private var customNumberDialog: BottomSheetDialog? = null
    private var customTextDialog: BottomSheetDialog? = null
    private var firmwareSettingDialog: AlertDialog? = null
    private var btNameCallback: BtNameCallback? = null

    private val sensorRawControlCallback = object : SensorRawControlCallback {
        override fun onResult(data: Int?) {
            if (!isAdded) return
            val status = getString(when (data) {
                1 -> R.string.demo_sensor_stop_sent
                Constants.ERROR_NOT_WORN -> R.string.demo_measurement_not_worn
                else -> R.string.demo_sensor_collection_complete
            })
            Log.i("RWSDK", "sensor collection stopped: type=${sensorRawType.name}, reason=$data")
            updateSettingValue(sensorRawType.settingId, status)
        }

        override fun onSuccess() {
            val action = pendingSensorRawAction
            pendingSensorRawAction = null
            if (!isAdded || action == null) return
            val started = action == SENSOR_RAW_START
            updateSettingValue(
                sensorRawType.settingId,
                getString(if (started) R.string.demo_sensor_collecting else R.string.demo_sensor_stop_sent)
            )
            toast(getString(if (started) sensorRawType.startedRes else R.string.demo_sensor_stop_sent))
        }

        override fun onFail(errorCode: Int) {
            pendingSensorRawAction = null
            if (!isAdded) return
            toast(getString(R.string.demo_setting_failed, errorCode))
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDeviceBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.settingList.layoutManager = LinearLayoutManager(requireContext())
        binding.settingList.adapter = adapter
        binding.settingList.isNestedScrollingEnabled = false
        binding.searchDevice.setOnClickListener { handleDeviceBindingAction() }
        binding.reconnectDevice.setOnClickListener { DemoStateStore.reconnect() }
        binding.disconnectDevice.setOnClickListener { DemoStateStore.disconnect() }
        binding.refreshDeviceInfo.setOnClickListener { DemoStateStore.refreshDeviceInfo() }
        binding.readRssi.setOnClickListener {
            DHBleSdk.readRssi(object : com.example.blesdk.callback.RssiCallback {
                override fun onRssiRead(rssi: Int) {
                    if (_binding != null && isAdded) toast("RSSI: $rssi dBm")
                }
                override fun onRssiFailed(errorCode: Int) {
                    if (_binding != null && isAdded) toast(getString(R.string.demo_rssi_failed, errorCode))
                }
            })
        }
        DHBleSdk.subscribeData(sensorRawControlCallback)
        removeObserver = DemoStateStore.observe(::render)
    }

    override fun onDestroyView() {
        btNameCallback?.let(DHBleSdk::dispose)
        btNameCallback = null
        firmwareSettingDialog?.dismiss()
        firmwareSettingDialog = null
        customNumberDialog?.dismiss()
        customNumberDialog = null
        customTextDialog?.dismiss()
        customTextDialog = null
        DHBleSdk.dispose(sensorRawControlCallback)
        sensorHistoryCallback?.let(DHBleSdk::dispose)
        sensorHistoryCallback = null
        pendingSensorRawAction = null
        sensorHistoryLoadingDialog?.dismiss()
        sensorHistoryLoadingDialog = null
        removeObserver?.invoke()
        removeObserver = null
        _binding = null
        super.onDestroyView()
    }

    private fun render(state: DemoUiState) {
        if (_binding == null) return
        if (!state.ready) {
            settingValues.remove("ppg_sample_rate")
            settingValues.remove("customer_model")
            settingValues.remove("device_body_color")
            settingValues.remove("vibration_switch")
            settingValues.remove("vibration_duration")
            settingValues.remove("device_size")
            settingValues.remove("factory_mode")
            settingValues.remove("bt_name")
            settingValues.remove("custom_text_display")
            btNameCallback?.let(DHBleSdk::dispose)
            btNameCallback = null
        }
        val device = state.device
        binding.deviceName.text = device?.bleName?.takeIf { it.isNotBlank() }
            ?: device?.bleDeviceId?.takeIf { it.isNotBlank() }
            ?: getString(R.string.demo_unbound_device)
        binding.deviceAddress.text = device?.bleMac?.takeIf { it.isNotBlank() } ?: "--"
        binding.connectionState.text = state.connectionMessage
        val charging = state.chargingStatus?.let { status ->
            batteryChargingStatusRes(status)?.let { getString(it) }
                ?: getString(R.string.demo_battery_status_unknown, status)
        }
        binding.powerValue.text = listOfNotNull(state.battery?.let { "$it%" }, charging)
            .joinToString(" · ").ifEmpty { "--" }
        binding.modelValue.text = state.deviceModel ?: "--"
        binding.firmwareValue.text = state.firmwareVersion ?: "--"
        val formRes = deviceFormRes(state.deviceForm)
        binding.firmwareFormRow.visibility = if (formRes != null) View.VISIBLE else View.GONE
        binding.firmwareFormValue.text = formRes?.let { getString(it) }.orEmpty()
        val colorRes = deviceBodyColorRes(state.deviceBodyColor)
        binding.firmwareColorRow.visibility = if (colorRes != null) View.VISIBLE else View.GONE
        binding.firmwareColorValue.text = colorRes?.let { getString(it) }.orEmpty()
        val customerModel = customerModelForDisplay(state.customerModel,
            state.supportMenu?.isSupportCustomerModel == true)
        binding.firmwareCustomerRow.visibility = if (customerModel != null) View.VISIBLE else View.GONE
        binding.firmwareCustomerValue.text = customerModel.orEmpty()
        binding.reconnectDevice.visibility = if (device != null && !state.connected) View.VISIBLE else View.GONE
        binding.reconnectDevice.isEnabled = !state.connecting
        binding.disconnectDevice.visibility = if (device != null && state.connected) View.VISIBLE else View.GONE
        binding.refreshDeviceInfo.isEnabled = state.ready
        binding.readRssi.isEnabled = state.ready
        binding.searchDevice.text = getString(if (device == null) R.string.demo_search_device else R.string.demo_unbind_device)
        val settings = buildDeviceSettings(requireContext(), state.supportMenu).map { item ->
            if (item.id == "composite_measurement") {
                item.copy(valueText = state.compositeMeasurementText ?: item.valueText)
            } else if (item.id == "count_control") {
                item.copy(valueText = state.countArmed?.let(::countControlStateText)
                    ?: getString(R.string.demo_count_control_unknown))
            } else if (item.id == "device_size") {
                item.copy(valueText = settingValues[item.id]
                    ?: state.deviceSize.takeIf { it in 0..255 }?.let(::deviceSizeText) ?: item.valueText)
            } else if (item.id == "factory_mode") {
                item.copy(switchChecked = settingValues[item.id] == getString(R.string.demo_enabled),
                    switchEnabled = state.ready)
            } else settingValues[item.id]?.let { item.copy(valueText = it) } ?: item
        }
        adapter.submit(settings)
        binding.emptySettings.visibility = if (settings.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun handleDeviceBindingAction() {
        if (DemoStateStore.state.device == null) {
            XXApplication.instance.isEnterScanUIPage = true
            startActivity(Intent(requireContext(), ScanActivity::class.java))
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.demo_unbind_device)
            .setMessage(R.string.demo_unbind_message)
            .setNegativeButton(R.string.demo_cancel, null)
            .setPositiveButton(R.string.demo_unbind_device) { _, _ -> DemoStateStore.forgetDevice() }
            .show()
    }

    private fun handleSetting(item: DemoSettingItem) {
        if (item.id == "ota") {
            showOtaIntegrationInfo()
            return
        }
        if (!DemoStateStore.state.ready) {
            toast(getString(R.string.demo_connect_first))
            return
        }
        when (item.id) {
            "composite_measurement" -> choose(getString(R.string.demo_composite_measurement), arrayOf(
                getString(R.string.demo_composite_start), getString(R.string.demo_composite_stop)
            )) { index ->
                if (index == 0) {
                    if (DemoStateStore.state.activeMeasurement != null || DemoStateStore.state.compositeMeasurementRunning) {
                        toast(getString(R.string.demo_composite_busy))
                    } else DemoStateStore.startCompositeMeasurement()
                } else DemoStateStore.stopCompositeMeasurement()
            }
            "alarm" -> showAlarmActions()
            "screen_sleep" -> editTimeRange(getString(R.string.demo_screen_sleep), 20, 0, 8, 0) { enabled, sh, sm, eh, em ->
                val callback = object : BrightTimeCallback {
                    override fun onResult(data: BrightScreenTimeBean?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, if (enabled) timeRangeText(sh, sm, eh, em) else getString(R.string.demo_disabled))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setRingBrightScreenSleepTime(BrightScreenTimeBean().apply {
                    isOpen = enabled
                    startHour = sh
                    startMin = sm
                    endHour = eh
                    endMin = em
                })
            }
            "bright_duration" -> showNumberPicker(getString(R.string.demo_bright_duration), 0, 30, 10, "s") { seconds ->
                val callback = object : BrightTimeCallback {
                    override fun onResult(data: BrightScreenTimeBean?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, getString(R.string.demo_seconds_value, seconds))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setBrightScreenTimeJL(BrightScreenTimeBean().apply { timeSecond = seconds })
            }
            "screen_control" -> showScreenControlActions(item.id)
            "custom_number_display" -> showCustomNumberInput(item.id)
            "custom_text_display" -> showCustomTextInput(item.id)
            "ppg_sample_rate", "customer_model" -> showFirmwareSetting(item.id)
            "device_body_color" -> showDeviceBodyColor()
            "vibration_switch" -> showVibrationSwitch()
            "vibration_duration" -> showVibrationDuration()
            "device_size" -> showDeviceSize()
            "bt_name" -> showDeviceNameInput(item.id)
            "raise_to_wake" -> editTimeRange(getString(R.string.demo_raise_to_wake), 8, 0, 20, 0) { enabled, sh, sm, eh, em ->
                val callback = object : BrightCallback {
                    override fun onResult(data: BrightScreenBean?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, if (enabled) timeRangeText(sh, sm, eh, em) else getString(R.string.demo_disabled))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setRaiseBrightScreenJL(BrightScreenBean().apply {
                    isOpen = enabled
                    startHour = sh
                    startMin = sm
                    endHour = eh
                    endMin = em
                })
            }
            "find" -> {
                DHBleSdk.controlFindDeviceJL()
                toast(getString(R.string.demo_find_sent))
            }
            "take_photo" -> choose(getString(R.string.demo_camera_control), arrayOf(getString(R.string.demo_enter_camera_mode), getString(R.string.demo_exit_camera_mode))) { index ->
                val enterMode = index == 0
                val callback = object : TakePhotoCallback {
                    override fun onResult(data: Int?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, getString(if (enterMode) R.string.demo_camera_mode_active else R.string.demo_camera_mode_exited))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.controlTakePhotoJL(if (enterMode) 1 else 0)
            }
            "video" -> {
                val labels = arrayOf(getString(R.string.demo_off), getString(R.string.demo_video), "Book", "Music")
                choose(getString(R.string.demo_video_mode), labels) { index ->
                val callback = object : VideoHidCallback {
                    override fun onResult(data: VideoHidBean?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, labels[index])
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setVideoHidJL(VideoHidBean().apply { hidOpen = index })
                }
            }
            "led" -> choose(getString(R.string.demo_led_brightness), arrayOf(getString(R.string.demo_off), getString(R.string.demo_brightness_level, 1), getString(R.string.demo_brightness_level, 2), getString(R.string.demo_brightness_level, 3))) { index ->
                val callback = object : BrightLedLevelCallback {
                    override fun onResult(data: BrightScreenLedBean?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, if (index == 0) getString(R.string.demo_disabled) else getString(R.string.demo_brightness_level, index))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setRingLedLevel(BrightScreenLedBean().apply {
                    isOpen = index > 0
                    lcdLevel = index.coerceAtLeast(1)
                })
            }
            "time_format" -> {
                val labels = arrayOf(getString(R.string.demo_24_hour_format), getString(R.string.demo_12_hour_format))
                choose(getString(R.string.demo_time_format), labels) { index ->
                    val callback = object : CustomStatusCallback {
                        override fun onSuccess() = settingSuccess(this, item.id, labels[index])
                        override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                    }
                    DHBleSdk.ringSetTimeformat(index, callback)
                }
            }
            "wear" -> choose(getString(R.string.demo_wear_position), arrayOf(getString(R.string.demo_left_hand), getString(R.string.demo_right_hand))) { index ->
                val callback = object : WearHandCallback {
                    override fun onResult(data: FactoryInBean?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, getString(if (index == 1) R.string.demo_right_hand else R.string.demo_left_hand))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setRingWearHand(index == 1)
            }
            "count_reminder" -> choose(getString(R.string.demo_count_reminder), arrayOf(getString(R.string.demo_off), getString(R.string.demo_minutes_value, 30), getString(R.string.demo_minutes_value, 60), getString(R.string.demo_minutes_value, 90), getString(R.string.demo_minutes_value, 120))) { index ->
                val values = intArrayOf(0, 30, 60, 90, 120)
                val callback = object : CountReminderIntervalCallback {
                    override fun onResult(data: Int?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, if (values[index] == 0) getString(R.string.demo_disabled) else getString(R.string.demo_minutes_value, values[index]))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setCountReminderInterval(values[index])
            }
            "fall_detect" -> choose(getString(R.string.demo_fall_alert), onOffLabels()) { index ->
                val callback = object : FallDetectCallback {
                    override fun onResult(data: Int?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, getString(if (index == 1) R.string.demo_enabled else R.string.demo_disabled))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.setFallDetect(index == 1, callback)
            }
            "sedentary" -> editSedentary(item.id)
            "drink_reminder" -> editDrinkRemind(item.id)
            "device_challenge" -> runDeviceChallenge(item.id)
            "hr_alert" -> editHeartRateAlert(item.id)
            "bo_alert" -> editBloodOxygenAlert(item.id)
            "vibration_count" -> editVibration(item.id)
            "vibration_control" -> showVibrationControl()
            "alarm_vibration" -> showNumberPicker(getString(R.string.demo_alarm_vibration_count), 0, 6, 2, getString(R.string.demo_count_value, 1).replace("1", "").trim()) { count ->
                val callback = object : AlarmVibrationDurationCallback {
                    override fun onResult(data: Int?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, getString(R.string.demo_count_value, count))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setAlarmVibrationDuration(count)
            }
            "vibration_interval" -> showValuePicker(getString(R.string.demo_vibration_interval), (100..1000 step 100).toList(), 500, "ms") { interval ->
                val callback = object : VibrationIntervalCallback {
                    override fun onResult(data: Int?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, "${interval}ms")
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setVibrationInterval(interval)
            }
            "count_control" -> showCountControl()
            "remember_switch" -> choose(getString(R.string.demo_tasbeeh_switch), onOffLabels()) { index ->
                val callback = object : MuslimCountSwitchCallback {
                    override fun onResult(data: Int?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, getString(if (index == 1) R.string.demo_enabled else R.string.demo_disabled))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.deviceRememberSwitch(index)
            }
            "muslim_time_mode" -> choose(
                getString(R.string.demo_tasbeeh_time_display),
                arrayOf(getString(R.string.demo_tasbeeh_time_always), getString(R.string.demo_tasbeeh_time_never), getString(R.string.demo_tasbeeh_time_after_sleep))
            ) { index ->
                val mode = index + 1
                val callback = object : MuslimTimeDisplayModeCallback {
                    override fun onResult(data: Int?) = Unit
                    override fun onSuccess() = settingSuccess(this, item.id, getString(R.string.demo_mode_value, mode))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setMuslimTimeDisplayModeJL(mode)
            }
            "password" -> {
                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.demo_restore_default_password)
                    .setMessage(R.string.demo_restore_default_password_message)
                    .setNegativeButton(R.string.demo_cancel, null)
                    .setPositiveButton(R.string.demo_modify) { _, _ -> resetPassword() }
                    .show()
            }
            "sensor_raw_ppg" -> showSensorRawActions(DemoSensorRawType.PPG)
            "sensor_raw_rri" -> showSensorRawActions(DemoSensorRawType.RRI)
            "power" -> showPowerActions()
            "monitor_hr", "monitor_bo", "monitor_hrv", "monitor_pressure",
            "monitor_bp", "monitor_sugar", "monitor_temp", "monitor_ppg" -> {
                choose(getString(R.string.demo_interval_title, item.title), arrayOf(getString(R.string.demo_off), getString(R.string.demo_every_minutes, 30), getString(R.string.demo_every_minutes, 60))) { index ->
                    setMonitor(item.id, index)
                }
            }
        }
    }

    private fun showScreenControlActions(settingId: String) {
        choose(
            getString(R.string.demo_screen_control),
            arrayOf(
                getString(R.string.demo_screen_on_now),
                getString(R.string.demo_screen_off_now),
                getString(R.string.demo_get_screen_status)
            )
        ) { action ->
            when (action) {
                0 -> setScreenOn(true, settingId)
                1 -> setScreenOn(false, settingId)
                2 -> getScreenStatus(settingId)
            }
        }
    }

    private fun setScreenOn(isOn: Boolean, settingId: String) {
        val callback = object : ScreenStatusCallback {
            override fun onResult(data: Boolean?) = Unit

            override fun onSuccess() {
                DHBleSdk.dispose(this)
                if (!isAdded) return
                val value = getString(if (isOn) R.string.demo_screen_is_on else R.string.demo_screen_is_off)
                updateSettingValue(settingId, value)
                toast(getString(R.string.demo_setting_success))
            }

            override fun onFail(errorCode: Int) {
                DHBleSdk.dispose(this)
                if (isAdded) toast(getString(R.string.demo_setting_failed, errorCode))
            }
        }
        DHBleSdk.subscribeData(callback)
        DHBleSdk.setScreenOn(isOn)
    }

    private fun getScreenStatus(settingId: String) {
        val callback = object : ScreenStatusCallback {
            override fun onResult(data: Boolean?) {
                DHBleSdk.dispose(this)
                if (!isAdded) return
                val value = getString(if (data == true) R.string.demo_screen_is_on else R.string.demo_screen_is_off)
                updateSettingValue(settingId, value)
                toast(value)
            }

            override fun onSuccess() = Unit

            override fun onFail(errorCode: Int) {
                DHBleSdk.dispose(this)
                if (isAdded) toast(getString(R.string.demo_setting_failed, errorCode))
            }
        }
        DHBleSdk.subscribeData(callback)
        DHBleSdk.getScreenOn()
    }

    private fun showSensorRawActions(type: DemoSensorRawType) {
        choose(
            getString(type.titleRes),
            arrayOf(
                getString(type.startRes),
                getString(type.stopRes),
                getString(type.getHistoryRes)
            )
        ) { action ->
            when (action) {
                0 -> controlSensorRaw(type, SENSOR_RAW_START)
                1 -> controlSensorRaw(type, SENSOR_RAW_STOP)
                2 -> getSensorRawHistory(type)
            }
        }
    }

    private fun controlSensorRaw(type: DemoSensorRawType, action: Int) {
        if (pendingSensorRawAction != null) return
        sensorRawType = type
        pendingSensorRawAction = action
        if (action == SENSOR_RAW_STOP) {
            updateSettingValue(type.settingId, getString(R.string.demo_sensor_stopping))
        }
        DHBleSdk.ringControlSensorRaw(action, type.sensorBitmap)
    }

    private fun getSensorRawHistory(type: DemoSensorRawType) {
        if (sensorHistoryCallback != null) return
        val callback = object : SensorHistoryRawCallback {
            override fun onResult(data: List<SensorHistoryRawBean>?) {
                // 历史数据在设备返回结束包后一次性通过 onResult 返回，收到即表示读取完成。
                finishSensorHistory(this, type, data.orEmpty())
            }

            override fun onSuccess() {
                // 当前历史读取流程以 onResult 作为完成回调；保留空实现兼容接口定义。
            }

            override fun onFail(errorCode: Int) {
                finishSensorHistory(this, type, null)
                if (isAdded) toast(getString(R.string.demo_setting_failed, errorCode))
            }
        }
        sensorHistoryCallback = callback
        sensorHistoryLoadingDialog = AlertDialog.Builder(requireContext())
            .setTitle(type.historyTitleRes)
            .setMessage(R.string.demo_reading_history)
            .setCancelable(false)
            .create()
            .also { it.show() }
        DHBleSdk.subscribeData(callback)
        DHBleSdk.ringGetHistorySensorRaw()
    }

    private fun finishSensorHistory(callback: SensorHistoryRawCallback, type: DemoSensorRawType, records: List<SensorHistoryRawBean>?) {
        DHBleSdk.dispose(callback)
        if (sensorHistoryCallback === callback) sensorHistoryCallback = null
        sensorHistoryLoadingDialog?.dismiss()
        sensorHistoryLoadingDialog = null
        if (!isAdded || records == null) return

        Log.i("RWSDK", "sensor history type=${type.name}, records=$records")
        val displayed = type.displayRecords(records)
        val sampleCount = displayed.sumOf(::sensorHistorySampleCount)
        updateSettingValue(
            type.settingId,
            getString(R.string.demo_ppg_history_summary, displayed.size, sampleCount)
        )
        val message = if (displayed.isEmpty()) {
            getString(type.emptyRes)
        } else if (type == DemoSensorRawType.RRI) {
            displayed.joinToString("\n\n") { record ->
                val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                    .format(java.util.Date(record.timestamp * 1000))
                "$time · #${record.sequence} · ${record.rriDataList.size} RRI\n${rriHistoryValues(record)} ms"
            }
        } else {
            getString(R.string.demo_ppg_history_result, displayed.size, sampleCount)
        }
        AlertDialog.Builder(requireContext())
            .setTitle(type.historyTitleRes)
            .setMessage(message)
            .setPositiveButton(R.string.demo_confirm, null)
            .show()
    }

    private fun updateSettingValue(settingId: String, value: String) {
        settingValues[settingId] = value
        if (_binding != null) render(DemoStateStore.state)
    }

    private fun showOtaIntegrationInfo() {
        // 固件包从 assets/ota 动态列出; 公开 Demo 不带该目录, 列表为空时仅提示, 不展示任何内置包名
        val packages = try {
            requireContext().assets.list("ota")?.sorted() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        if (packages.isEmpty()) {
            toast(getString(R.string.demo_ota_no_packages))
            return
        }
        choose(getString(R.string.demo_ota_select_package), packages.toTypedArray()) { index ->
            startOtaUpgrade(packages[index])
        }
    }

    /** 从 assets 拷出固件包并发起 OTA；进度与结果经 OnFileTransferCallback 回传。 */
    private fun startOtaUpgrade(assetName: String) {
        val cacheFile = File(requireContext().cacheDir, "ota_$assetName")
        try {
            requireContext().assets.open("ota/$assetName").use { input ->
                cacheFile.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (e: Exception) {
            toast(getString(R.string.demo_ota_copy_failed, e.message ?: ""))
            return
        }
        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.demo_ota_demo_title)
            .setMessage(getString(R.string.demo_ota_progress, assetName, 0))
            .setCancelable(false)
            .show()
        DHBleSdk.ringOtaWithFileData(cacheFile.absolutePath, object : OnFileTransferCallback {
            override fun onProgress(pro: Float) {
                dialog.setMessage(getString(R.string.demo_ota_progress, assetName, (pro * 100).toInt()))
            }

            override fun onFinish() {
                dialog.dismiss()
                toast(getString(R.string.demo_ota_success))
            }

            override fun onFail(code: Int) {
                dialog.dismiss()
                toast(getString(R.string.demo_ota_failed, Integer.toHexString(code)))
            }
        })
    }

    private fun showAlarmActions() {
        choose(getString(R.string.demo_alarm_management), arrayOf(getString(R.string.demo_set_alarm), getString(R.string.demo_get_all_alarms), getString(R.string.demo_delete_all_alarms))) { index ->
            when (index) {
                0 -> editAlarm()
                1 -> getAllAlarms()
                2 -> confirmDeleteAllAlarms()
            }
        }
    }

    private fun editAlarm() {
        TimePickerDialog(requireContext(), { _, hour, minute ->
            val repeatLabels = arrayOf(getString(R.string.demo_once), getString(R.string.demo_every_day), getString(R.string.demo_weekdays), getString(R.string.demo_weekends))
            choose(getString(R.string.demo_repeat_schedule), repeatLabels) { repeatIndex ->
                val repeat = IntArray(7)
                when (repeatIndex) {
                    1 -> repeat.fill(1)
                    2 -> (1..5).forEach { repeat[it] = 1 }
                    3 -> { repeat[0] = 1; repeat[6] = 1 }
                }
                val callback = object : AlarmCallback {
                    override fun onResult(data: List<AlarmRemainderBean?>?) = Unit
                    override fun onSuccess() = settingSuccess(
                        this,
                        "alarm",
                        String.format("%02d:%02d · %s", hour, minute, repeatLabels[repeatIndex])
                    )
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                val alarm = AlarmRemainderBean().apply {
                    alarmTag = ""
                    repeatModel = repeat
                    startHour = hour
                    startMin = minute
                    isOpen = true
                    alarmId = 0
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setAlarmRemindJL(listOf(alarm))
            }
        }, 7, 0, true).show()
    }

    private fun getAllAlarms() {
        val callback = object : AlarmCallback {
            override fun onResult(data: List<AlarmRemainderBean?>?) {
                Log.e(
                    "RWSDK",
                    "AlarmCallback.onResult BLE_KEY_ALARM read response: dataNull=${data == null}, size=${data?.size ?: 0}, empty=${data.isNullOrEmpty()}, data=$data"
                )
                DHBleSdk.dispose(this)
                if (!isAdded) return
                val alarms = data.orEmpty().filterNotNull()
                val message = if (alarms.isEmpty()) {
                    getString(R.string.demo_no_alarms)
                } else {
                    alarms.mapIndexed { index, alarm ->
                        val time = String.format("%02d:%02d", alarm.startHour, alarm.startMin)
                        getString(R.string.demo_alarm_item, index + 1, time, getString(if (alarm.isOpen) R.string.demo_on else R.string.demo_off), alarmRepeatText(alarm.repeatModel))
                    }.joinToString("\n")
                }
                AlertDialog.Builder(requireContext())
                    .setTitle(getString(R.string.demo_all_alarms, alarms.size))
                    .setMessage(message)
                    .setPositiveButton(R.string.demo_confirm, null)
                    .show()
            }

            override fun onSuccess() {
                Log.e("RWSDK", "AlarmCallback.onSuccess BLE_KEY_ALARM read ACK received; waiting for onResult data response")
            }

            override fun onFail(errorCode: Int) {
                Log.e("RWSDK", "AlarmCallback.onFail BLE_KEY_ALARM read failed: errorCode=$errorCode")
                settingFail(this, errorCode)
            }
        }
        Log.e("RWSDK", "BLE_KEY_ALARM read request: subscribe AlarmCallback and call getAlarmRemindJL()")
        DHBleSdk.subscribeData(callback)
        DHBleSdk.getAlarmRemindJL()
    }

    private fun confirmDeleteAllAlarms() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.demo_delete_all_alarms)
            .setMessage(R.string.demo_delete_all_alarms_message)
            .setNegativeButton(R.string.demo_cancel, null)
            .setPositiveButton(R.string.demo_delete) { _, _ -> deleteAllAlarms() }
            .show()
    }

    private fun deleteAllAlarms() {
        val callback = object : AlarmCallback {
            override fun onResult(data: List<AlarmRemainderBean?>?) = Unit
            override fun onSuccess() = settingSuccess(this, "alarm", getString(R.string.demo_no_alarms))
            override fun onFail(errorCode: Int) = settingFail(this, errorCode)
        }
        DHBleSdk.subscribeData(callback)
        DHBleSdk.deleteAllAlarmRemindJL()
    }

    private fun alarmRepeatText(repeatModel: IntArray?): String {
        val repeat = repeatModel ?: return getString(R.string.demo_once)
        val weekdayNames = resources.getStringArray(R.array.demo_weekday_names)
        val enabledDays = mutableListOf<String>()
        repeat.forEachIndexed { index, enabled ->
            if (enabled == 1) weekdayNames.getOrNull(index)?.let(enabledDays::add)
        }
        return when (enabledDays.size) {
            0 -> getString(R.string.demo_once)
            7 -> getString(R.string.demo_every_day)
            else -> enabledDays.joinToString(", ")
        }
    }

    private fun editTimeRange(
        title: String,
        defaultStartHour: Int,
        defaultStartMinute: Int,
        defaultEndHour: Int,
        defaultEndMinute: Int,
        action: (Boolean, Int, Int, Int, Int) -> Unit
    ) {
        choose(getString(R.string.demo_switch_title, title), onOffLabels()) { enabledIndex ->
            if (enabledIndex == 0) {
                action(false, defaultStartHour, defaultStartMinute, defaultEndHour, defaultEndMinute)
                return@choose
            }
            TimePickerDialog(requireContext(), { _, startHour, startMinute ->
                TimePickerDialog(requireContext(), { _, endHour, endMinute ->
                    action(true, startHour, startMinute, endHour, endMinute)
                }, defaultEndHour, defaultEndMinute, true).apply { setTitle(getString(R.string.demo_select_end_time)) }.show()
            }, defaultStartHour, defaultStartMinute, true).apply { setTitle(getString(R.string.demo_select_start_time)) }.show()
        }
    }

    private fun editHeartRateAlert(settingId: String) {
        choose(getString(R.string.demo_hr_alert), onOffLabels()) { enabled ->
            if (enabled == 0) {
                sendHeartRateAlert(settingId, 0, 160, 0xff)
                return@choose
            }
            showNumberPicker(getString(R.string.demo_heart_rate_upper), 100, 220, 160, "bpm") { upper ->
                val lowerValues = listOf(0xff) + (40..100 step 5).toList()
                showValuePicker(getString(R.string.demo_heart_rate_lower), lowerValues, 0xff, "bpm", getString(R.string.demo_not_set)) { lower ->
                    sendHeartRateAlert(settingId, 1, upper, lower)
                }
            }
        }
    }

    private fun sendHeartRateAlert(settingId: String, enabled: Int, upper: Int, lower: Int) {
        val callback = object : HrReminderCallback {
            override fun onResult(data: HrReminderBean?) = Unit
            override fun onSuccess() = settingSuccess(
                this,
                settingId,
                if (enabled == 0) getString(R.string.demo_disabled) else "${lower.takeIf { it != 0xff } ?: "--"}–$upper bpm"
            )
            override fun onFail(errorCode: Int) = settingFail(this, errorCode)
        }
        DHBleSdk.subscribeData(callback)
        DHBleSdk.deviceSetHrAlertCmd(enabled, upper, lower)
    }

    private fun editBloodOxygenAlert(settingId: String) {
        choose(getString(R.string.demo_bo_alert), onOffLabels()) { enabled ->
            if (enabled == 0) {
                sendBloodOxygenAlert(settingId, 0, 94)
            } else {
                showNumberPicker(getString(R.string.demo_blood_oxygen_lower), 70, 100, 94, "%") { value ->
                    sendBloodOxygenAlert(settingId, 1, value)
                }
            }
        }
    }

    private fun sendBloodOxygenAlert(settingId: String, enabled: Int, value: Int) {
        val callback = object : BoReminderCallback {
            override fun onResult(data: BoReminderBean?) = Unit
            override fun onSuccess() = settingSuccess(this, settingId, if (enabled == 0) getString(R.string.demo_disabled) else getString(R.string.demo_below_percent, value))
            override fun onFail(errorCode: Int) = settingFail(this, errorCode)
        }
        DHBleSdk.subscribeData(callback)
        DHBleSdk.deviceSetBoAlertCmd(enabled, value)
    }

    private fun showCustomNumberInput(settingId: String) {
        customNumberDialog?.dismiss()
        val form = DialogCustomNumberBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext())
        customNumberDialog = dialog
        form.numberInput.setText((settingValues[settingId]?.toIntOrNull() ?: 627).toString())
        form.cancel.setOnClickListener { dialog.dismiss() }
        form.confirm.setOnClickListener {
            val number = (form.numberInput.text.toString().toIntOrNull() ?: 0).coerceIn(0, 9999)
            dialog.dismiss()
            DHBleSdk.showCustomNumber(number, object : CustomStatusCallback {
                override fun onSuccess() {
                    Log.e("RWSDK", "showCustomNumber success number=$number")
                    if (_binding == null || !isAdded) return
                    updateSettingValue(settingId, number.toString())
                    toast(getString(R.string.demo_setting_success))
                }

                override fun onFail(errorCode: Int) {
                    Log.e("RWSDK", "showCustomNumber failed number=$number errorCode=$errorCode")
                    if (_binding == null || !isAdded) return
                    toast(getString(R.string.demo_setting_failed, errorCode))
                }
            })
        }
        dialog.setContentView(form.root)
        dialog.setOnDismissListener {
            if (customNumberDialog === dialog) customNumberDialog = null
        }
        dialog.show()
    }

    private fun showCustomTextInput(settingId: String) {
        customTextDialog?.dismiss()
        val mac = DemoStateStore.state.device?.bleMac
        val form = DialogCustomTextBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext())
        customTextDialog = dialog
        form.textInput.setText("A627")
        form.durationInput.setText("5")
        form.cancel.setOnClickListener { dialog.dismiss() }
        form.confirm.setOnClickListener {
            val text = form.textInput.text.toString()
            if (text.isEmpty()) {
                form.textInput.error = getString(R.string.demo_custom_text_hint)
                return@setOnClickListener
            }
            val duration = (form.durationInput.text.toString().toIntOrNull() ?: 5).coerceIn(1, 255)
            if (!isCurrentDeviceTarget(mac) || DemoStateStore.state.supportMenu?.isSupportCustomTextDisplay != true) {
                dialog.dismiss()
                return@setOnClickListener
            }
            dialog.dismiss()
            DHBleSdk.showCustomText(text, duration, object : CustomStatusCallback {
                override fun onSuccess() {
                    Log.e("RWSDK", "showCustomText success text=$text durationSeconds=$duration")
                    if (!isCurrentDeviceTarget(mac)) return
                    updateSettingValue(settingId, "$text · ${getString(R.string.demo_seconds_value, duration)}")
                    toast(getString(R.string.demo_setting_success))
                }

                override fun onFail(errorCode: Int) {
                    Log.e("RWSDK", "showCustomText failed text=$text durationSeconds=$duration errorCode=$errorCode")
                    if (isCurrentDeviceTarget(mac)) toast(getString(R.string.demo_setting_failed, errorCode))
                }
            })
        }
        dialog.setContentView(form.root)
        dialog.setOnDismissListener {
            if (customTextDialog === dialog) customTextDialog = null
        }
        dialog.show()
    }

    private fun showDeviceNameInput(settingId: String) {
        if (btNameCallback != null) return
        val mac = DemoStateStore.state.device?.bleMac
        val input = EditText(requireContext()).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            setHint(R.string.demo_device_name_hint)
            setText(settingValues[settingId].orEmpty())
            selectAll()
        }
        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.demo_device_name)
            .setView(input)
            .setNegativeButton(R.string.demo_cancel, null)
            .setPositiveButton(R.string.demo_confirm, null)
            .create()
        firmwareSettingDialog = dialog
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isEmpty() || name.toByteArray(Charsets.UTF_8).size > 24) {
                    input.error = getString(R.string.demo_device_name_invalid)
                    return@setOnClickListener
                }
                if (!isCurrentDeviceTarget(mac) || btNameCallback != null) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val callback = object : BtNameCallback {
                    override fun onResult(data: BtNameBean?) = Unit

                    override fun onSuccess() {
                        DHBleSdk.dispose(this)
                        if (btNameCallback !== this) return
                        btNameCallback = null
                        Log.e("RWSDK", "setRingBtName success name=$name")
                        if (!isCurrentDeviceTarget(mac)) return
                        updateSettingValue(settingId, name)
                        toast(getString(R.string.demo_setting_success))
                    }

                    override fun onFail(errorCode: Int) {
                        DHBleSdk.dispose(this)
                        if (btNameCallback !== this) return
                        btNameCallback = null
                        Log.e("RWSDK", "setRingBtName failed errorCode=$errorCode")
                        if (isCurrentDeviceTarget(mac)) toast(getString(R.string.demo_setting_failed, errorCode))
                    }
                }
                btNameCallback = callback
                DHBleSdk.subscribeData(callback)
                Log.e("RWSDK", "setRingBtName request name=$name")
                DHBleSdk.setRingBtName(BtNameBean().apply { btName = name })
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showVibrationDuration() {
        val id = "vibration_duration"
        val mac = DemoStateStore.state.device?.bleMac ?: return
        fun available() = isCurrentDeviceTarget(mac) && DemoStateStore.state.supportMenu?.isSupportVibrationDuration == true
        fun read() {
            DHBleSdk.getVibrationDuration(object : VibrationDurationCallback {
                override fun onSuccess() = Unit
                override fun onResult(data: Int?) {
                    if (available() && data != null) firmwareSettingResult(id, mac, "$data ms")
                }
                override fun onFail(errorCode: Int) = firmwareSettingFailed(id, mac, errorCode)
            })
        }
        choose(getString(R.string.demo_vibration_duration), arrayOf(
            getString(R.string.demo_setting_read), getString(R.string.demo_setting_write))) { action ->
            if (!available()) return@choose
            if (action == 0) { read(); return@choose }
            val input = EditText(requireContext()).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                isSingleLine = true
                setHint(R.string.demo_vibration_duration_range)
            }
            val dialog = AlertDialog.Builder(requireContext())
                .setTitle(R.string.demo_vibration_duration).setView(input)
                .setNegativeButton(R.string.demo_cancel, null)
                .setPositiveButton(R.string.demo_confirm, null).create()
            firmwareSettingDialog = dialog
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    if (!available()) { dialog.dismiss(); return@setOnClickListener }
                    val ms = input.text.toString().toIntOrNull()
                    if (ms == null || ms !in 100..1000) {
                        input.error = getString(R.string.demo_vibration_duration_range)
                        return@setOnClickListener
                    }
                    dialog.dismiss()
                    DHBleSdk.setVibrationDuration(ms, object : CustomStatusCallback {
                        override fun onSuccess() {
                            if (!available()) return
                            settingValues.remove(id)
                            render(DemoStateStore.state)
                            read()
                        }
                        override fun onFail(errorCode: Int) = firmwareSettingFailed(id, mac, errorCode)
                    })
                }
            }
            dialog.show()
        }
    }

    private fun showVibrationSwitch() {
        val mac = DemoStateStore.state.device?.bleMac
        choose(getString(R.string.demo_vibration_switch), arrayOf(
            getString(R.string.demo_setting_read),
            getString(R.string.demo_enabled),
            getString(R.string.demo_disabled)
        )) { index ->
            if (!isCurrentDeviceTarget(mac)) return@choose
            if (index == 0) {
                Log.e("RWSDK", "getVibrationSwitch request")
                DHBleSdk.getVibrationSwitch(object : VibrationSwitchCallback {
                    override fun onSuccess() = Unit
                    override fun onResult(data: Boolean?) {
                        Log.e("RWSDK", "getVibrationSwitch result=$data")
                        if (data != null) updateVibrationSwitchValue(mac, data)
                    }
                    override fun onFail(errorCode: Int) =
                        firmwareSettingFailed("vibration_switch", mac, errorCode)
                })
            } else {
                val enabled = index == 1
                Log.e("RWSDK", "setVibrationSwitch request enabled=$enabled")
                DHBleSdk.setVibrationSwitch(enabled, object : CustomStatusCallback {
                    override fun onSuccess() {
                        Log.e("RWSDK", "setVibrationSwitch success enabled=$enabled")
                        updateVibrationSwitchValue(mac, enabled)
                    }
                    override fun onFail(errorCode: Int) =
                        firmwareSettingFailed("vibration_switch", mac, errorCode)
                })
            }
        }
    }

    private fun updateVibrationSwitchValue(mac: String?, enabled: Boolean) {
        if (!isCurrentDeviceTarget(mac)) return
        updateSettingValue("vibration_switch", getString(
            if (enabled) R.string.demo_enabled else R.string.demo_disabled))
    }

    private fun deviceSizeText(size: Int): String = getString(
        if (size == 0) R.string.demo_device_size_unset else R.string.demo_device_size_value, size)

    private fun showDeviceSize() {
        val mac = DemoStateStore.state.device?.bleMac
        choose(getString(R.string.demo_device_size), arrayOf(
            getString(R.string.demo_setting_read), getString(R.string.demo_setting_write))) { action ->
            if (!isCurrentDeviceTarget(mac)) return@choose
            if (action == 0) {
                DHBleSdk.getDeviceSize(object : DeviceSizeCallback {
                    override fun onSuccess() = Unit
                    override fun onResult(data: Int?) {
                        Log.e("RWSDK", "getDeviceSize result=$data")
                        if (isCurrentDeviceTarget(mac) && data != null) {
                            updateSettingValue("device_size", deviceSizeText(data))
                        }
                    }
                    override fun onFail(errorCode: Int) = firmwareSettingFailed("device_size", mac, errorCode)
                })
            } else {
                val input = EditText(requireContext()).apply {
                    inputType = InputType.TYPE_CLASS_NUMBER
                    isSingleLine = true
                    setHint(R.string.demo_device_size_hint)
                }
                val dialog = AlertDialog.Builder(requireContext())
                    .setTitle(R.string.demo_device_size).setView(input)
                    .setNegativeButton(R.string.demo_cancel, null)
                    .setPositiveButton(R.string.demo_confirm, null).create()
                firmwareSettingDialog = dialog
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val size = input.text.toString().toIntOrNull()
                        if (size == null) {
                            input.error = getString(R.string.demo_device_size_hint)
                            return@setOnClickListener
                        }
                        if (!isCurrentDeviceTarget(mac)) { dialog.dismiss(); return@setOnClickListener }
                        val normalized = size.coerceIn(0, 255)
                        Log.e("RWSDK", "setDeviceSize request size=$normalized")
                        DHBleSdk.setDeviceSize(normalized, object : CustomStatusCallback {
                            override fun onSuccess() {
                                if (isCurrentDeviceTarget(mac)) updateSettingValue("device_size", deviceSizeText(normalized))
                            }
                            override fun onFail(errorCode: Int) = firmwareSettingFailed("device_size", mac, errorCode)
                        })
                        dialog.dismiss()
                    }
                }
                dialog.show()
            }
        }
    }

    private fun showDeviceBodyColor() {
        val mac = DemoStateStore.state.device?.bleMac
        val colors = (0..5).map { getString(requireNotNull(deviceBodyColorRes(it))) }
        val labels = listOf(getString(R.string.demo_setting_read)) + colors
        choose(getString(R.string.demo_device_body_color), labels.toTypedArray()) { index ->
            if (!isCurrentDeviceTarget(mac)) return@choose
            if (index == 0) {
                Log.e("RWSDK", "getDeviceBodyColor request")
                DHBleSdk.getDeviceBodyColor(object : DeviceBodyColorCallback {
                    override fun onSuccess() = Unit
                    override fun onResult(data: Int?) {
                        Log.e("RWSDK", "getDeviceBodyColor result=$data")
                        if (!isCurrentDeviceTarget(mac)) return
                        val nameRes = data?.let(::deviceBodyColorRes) ?: return
                        updateSettingValue("device_body_color", getString(nameRes))
                    }
                    override fun onFail(errorCode: Int) =
                        firmwareSettingFailed("device_body_color", mac, errorCode)
                })
            } else {
                val color = index - 1
                Log.e("RWSDK", "setDeviceBodyColor request color=$color")
                DHBleSdk.setDeviceBodyColor(color, object : CustomStatusCallback {
                    override fun onSuccess() {
                        Log.e("RWSDK", "setDeviceBodyColor success color=$color")
                        if (isCurrentDeviceTarget(mac)) updateSettingValue("device_body_color", colors[color])
                    }
                    override fun onFail(errorCode: Int) =
                        firmwareSettingFailed("device_body_color", mac, errorCode)
                })
            }
        }
    }

    private fun showFirmwareSetting(settingId: String) {
        val sampleRate = settingId == "ppg_sample_rate"
        val title = if (sampleRate) R.string.demo_ppg_sample_rate else R.string.demo_customer_model
        val mac = DemoStateStore.state.device?.bleMac
        firmwareSettingDialog = AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setItems(arrayOf(getString(R.string.demo_setting_read), getString(R.string.demo_setting_write))) { _, action ->
                if (!isCurrentDeviceTarget(mac)) return@setItems
                if (action == 0) readFirmwareSetting(settingId, mac)
                else editFirmwareSetting(settingId, mac)
            }
            .show()
    }

    private fun editFirmwareSetting(settingId: String, mac: String?) {
        val sampleRate = settingId == "ppg_sample_rate"
        val input = EditText(requireContext()).apply {
            inputType = if (sampleRate) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED else InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            setHint(if (sampleRate) R.string.demo_ppg_sample_rate_hint else R.string.demo_customer_model_hint)
            if (sampleRate) setText("100")
            selectAll()
        }
        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(if (sampleRate) R.string.demo_ppg_sample_rate else R.string.demo_customer_model)
            .setView(input)
            .setNegativeButton(R.string.demo_cancel, null)
            .setPositiveButton(R.string.demo_confirm, null)
            .create()
        firmwareSettingDialog = dialog
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString()
                val rate = value.toIntOrNull()
                if (sampleRate && rate == null) {
                    input.error = getString(R.string.demo_ppg_sample_rate_invalid)
                    return@setOnClickListener
                }
                if (!isCurrentDeviceTarget(mac)) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                Log.e("RWSDK", "$settingId set request value=$value")
                val callback = object : CustomStatusCallback {
                    override fun onSuccess() {
                        Log.e("RWSDK", "$settingId set success value=$value")
                        if (!isCurrentDeviceTarget(mac)) return
                        toast(getString(R.string.demo_setting_success))
                        readFirmwareSetting(settingId, mac)
                    }
                    override fun onFail(errorCode: Int) = firmwareSettingFailed(settingId, mac, errorCode)
                }
                if (sampleRate) DHBleSdk.setPpgSampleRate(requireNotNull(rate), callback)
                else DHBleSdk.setCustomerModel(value, callback)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun readFirmwareSetting(settingId: String, mac: String?) {
        Log.e("RWSDK", "$settingId get request")
        if (settingId == "ppg_sample_rate") {
            DHBleSdk.getPpgSampleRate(object : PpgSampleRateCallback {
                override fun onSuccess() = Unit
                override fun onResult(data: Int?) {
                    if (data != null) firmwareSettingResult(settingId, mac, "$data Hz")
                }
                override fun onFail(errorCode: Int) = firmwareSettingFailed(settingId, mac, errorCode)
            })
        } else {
            DHBleSdk.getCustomerModel(object : CustomerModelCallback {
                override fun onSuccess() = Unit
                override fun onResult(data: String?) {
                    if (data != null) firmwareSettingResult(settingId, mac, data)
                }
                override fun onFail(errorCode: Int) = firmwareSettingFailed(settingId, mac, errorCode)
            })
        }
    }

    private fun firmwareSettingResult(settingId: String, mac: String?, value: String) {
        Log.e("RWSDK", "$settingId get result=$value")
        if (!isCurrentDeviceTarget(mac)) return
        val display = value.ifEmpty { getString(R.string.demo_setting_empty_value) }
        updateSettingValue(settingId, display)
        toast(display)
    }

    private fun firmwareSettingFailed(settingId: String, mac: String?, errorCode: Int) {
        Log.e("RWSDK", "$settingId failed errorCode=$errorCode")
        if (isCurrentDeviceTarget(mac)) toast(getString(R.string.demo_setting_failed, errorCode))
    }

    private fun countControlStateText(armed: Boolean) = getString(
        if (armed) R.string.demo_count_control_armed else R.string.demo_count_control_disarmed)

    private fun showCountControl() {
        choose(getString(R.string.demo_count_control), arrayOf(
            getString(R.string.demo_count_control_get),
            getString(R.string.demo_count_control_arm),
            getString(R.string.demo_count_control_disarm)
        )) { index ->
            if (index == 0) {
                getCountControl()
            } else {
                val armed = index == 1
                val mac = DemoStateStore.state.device?.bleMac
                Log.e("RWSDK", "setCountControl request armed=$armed")
                DHBleSdk.setCountControl(armed, object : CustomStatusCallback {
                    override fun onSuccess() {
                        Log.e("RWSDK", "setCountControl success armed=$armed")
                        if (!isCurrentDeviceTarget(mac)) return
                        toast(getString(R.string.demo_setting_success))
                        // 设置结果返回后查询实际状态；主动推送也会独立更新此item。
                        getCountControl()
                    }

                    override fun onFail(errorCode: Int) {
                        Log.e("RWSDK", "setCountControl failed errorCode=$errorCode")
                        if (isCurrentDeviceTarget(mac)) toast(getString(R.string.demo_setting_failed, errorCode))
                    }
                })
            }
        }
    }

    private fun isCurrentDeviceTarget(mac: String?) = _binding != null && isAdded &&
        DemoStateStore.state.ready && DemoStateStore.state.device?.bleMac == mac

    private fun getCountControl() {
        val mac = DemoStateStore.state.device?.bleMac
        Log.e("RWSDK", "getCountControl request")
        DHBleSdk.getCountControl(object : CountControlCallback {
            override fun onResult(data: Boolean?) {
                Log.e("RWSDK", "getCountControl result armed=$data")
                if (data == null || !isCurrentDeviceTarget(mac)) return
                DemoStateStore.updateCountControlState(data)
                toast(countControlStateText(data))
            }

            override fun onSuccess() = Unit

            override fun onFail(errorCode: Int) {
                Log.e("RWSDK", "getCountControl failed errorCode=$errorCode")
                if (isCurrentDeviceTarget(mac)) toast(getString(R.string.demo_setting_failed, errorCode))
            }
        })
    }

    private fun showVibrationControl() {
        val labels = arrayOf(getString(R.string.demo_vibration_once),
            getString(R.string.demo_vibration_continuous), getString(R.string.demo_vibration_loop),
            getString(R.string.demo_vibration_stop))
        choose(getString(R.string.demo_vibration_control), labels) { index ->
            val parameters = when (index) {
                0 -> intArrayOf(3, 2, 0, 0, 0)
                1 -> intArrayOf(255, 2, 0, 0, 0)
                2 -> intArrayOf(255, 2, 3, 2, 10)
                else -> intArrayOf(255, 0, 0, 0, 0)
            }
            DHBleSdk.controlVibration(parameters[0], parameters[1], parameters[2],
                parameters[3], parameters[4], object : CustomStatusCallback {
                    override fun onSuccess() {
                        if (_binding != null && isAdded) toast(getString(R.string.demo_setting_success))
                    }
                    override fun onFail(errorCode: Int) {
                        if (_binding != null && isAdded) toast(getString(R.string.demo_setting_failed, errorCode))
                    }
                })
        }
    }

    private fun editVibration(settingId: String) {
        choose(getString(R.string.demo_vibration_strength), arrayOf(getString(R.string.demo_off), getString(R.string.demo_low), getString(R.string.demo_medium), getString(R.string.demo_high))) { level ->
            showNumberPicker(getString(R.string.demo_vibration_count), 0, 6, 2, getString(R.string.demo_count_value, 1).replace("1", "").trim()) { count ->
                val callback = object : VibrationCountCallback {
                    override fun onResult(data: BrightVibrationBean?) = Unit
                    override fun onSuccess() = settingSuccess(this, settingId, getString(R.string.demo_level_count_value, level, count))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                }
                DHBleSdk.subscribeData(callback)
                DHBleSdk.setVibrationCount(level, count)
            }
        }
    }

    private fun setMonitor(id: String, selected: Int) {
        val type = when (id) {
            "monitor_hr" -> HealthMonitorType.HEART_RATE
            "monitor_bo" -> HealthMonitorType.BLOOD_OXYGEN
            "monitor_hrv" -> HealthMonitorType.HRV
            "monitor_pressure" -> HealthMonitorType.STRESS
            "monitor_bp" -> HealthMonitorType.BLOOD_PRESSURE
            "monitor_sugar" -> HealthMonitorType.BLOOD_SUGAR
            "monitor_temp" -> HealthMonitorType.BODY_TEMPERATURE
            "monitor_ppg" -> HealthMonitorType.PPG
            else -> return
        }
        val interval = if (selected == 1) 30 else 60
        val valueText = if (selected == 0) getString(R.string.demo_disabled) else getString(R.string.demo_every_minutes, interval)
        DHBleSdk.setHealthMonitor(type, HealthMonitorBean().apply {
            isOpen = selected > 0
            remindDuration = interval
            startHour = 0
            startMin = 0
            endHour = 23
            endMin = 59
        }, object : ReminderSettingCallback {
            override fun onResult(data: DrinkReminderBean?) = Unit
            override fun onSuccess() { settingSuccess(this, id, valueText) }
            override fun onFail(errorCode: Int) { settingFail(this, errorCode) }
        })
    }

    private fun resetPassword() {
        DHBleSdk.modifyDevicePwd("0000", object : CustomStatusCallback {
            override fun onSuccess() { toast(getString(R.string.demo_password_restored)) }
            override fun onFail(errorCode: Int) { toast(getString(R.string.demo_modify_failed, errorCode)) }
        })
    }

    private fun setFactoryMode(enabled: Boolean) {
        val mac = DemoStateStore.state.device?.bleMac
        if (!isCurrentDeviceTarget(mac)) {
            if (_binding != null) render(DemoStateStore.state)
            return
        }
        val callback = object : FactoryInCallback {
            override fun onResult(data: FactoryInBean?) = Unit
            override fun onSuccess() {
                DHBleSdk.dispose(this)
                if (isCurrentDeviceTarget(mac)) {
                    updateSettingValue("factory_mode", getString(
                        if (enabled) R.string.demo_enabled else R.string.demo_disabled))
                    toast(getString(R.string.demo_setting_success))
                }
            }
            override fun onFail(errorCode: Int) {
                DHBleSdk.dispose(this)
                if (isCurrentDeviceTarget(mac)) {
                    toast(getString(R.string.demo_setting_failed, errorCode))
                    render(DemoStateStore.state)
                }
            }
        }
        DHBleSdk.subscribeData(callback)
        DHBleSdk.setRingFactory(if (enabled) 1 else 0)
    }

    private fun showPowerActions() {
        val menu = DemoStateStore.state.supportMenu ?: return
        val labels = mutableListOf<String>()
        val values = mutableListOf<Int>()
        if (menu.isPowerOff) { labels += getString(R.string.demo_power_off); values += Constants.CONTROL_DEVICE_POWER_OFF }
        if (menu.isRestart) { labels += getString(R.string.demo_restart); values += Constants.CONTROL_DEVICE_RESTART }
        if (menu.isRecovery) { labels += getString(R.string.demo_factory_reset); values += Constants.CONTROL_DEVICE_RECOVERY }
        choose(getString(R.string.demo_device_management), labels.toTypedArray()) { index ->
            AlertDialog.Builder(requireContext())
                .setTitle(labels[index])
                .setMessage(R.string.demo_confirm_operation)
                .setNegativeButton(R.string.demo_cancel, null)
                .setPositiveButton(R.string.demo_confirm) { _, _ -> DHBleSdk.setPowerOffJL(values[index]) }
                .show()
        }
    }

    private fun choose(title: String, labels: Array<String>, action: (Int) -> Unit) =
        choose(title, labels, -1, action)

    private fun choose(title: String, labels: Array<String>, presetIndex: Int, action: (Int) -> Unit) {
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setSingleChoiceItems(labels, presetIndex.takeIf { it >= 0 } ?: 0) { dialog, which ->
                dialog.dismiss()
                action(which)
            }
            .show()
    }

    private fun showNumberPicker(
        title: String,
        min: Int,
        max: Int,
        initial: Int,
        suffix: String,
        action: (Int) -> Unit
    ) {
        showValuePicker(title, (min..max).toList(), initial, suffix, null, action)
    }

    private fun showValuePicker(
        title: String,
        values: List<Int>,
        initial: Int,
        suffix: String,
        specialFirstLabel: String? = null,
        action: (Int) -> Unit
    ) {
        if (values.isEmpty()) return
        val picker = NumberPicker(requireContext()).apply {
            minValue = 0
            maxValue = values.lastIndex
            displayedValues = values.mapIndexed { index, value ->
                if (index == 0 && specialFirstLabel != null) specialFirstLabel else "$value $suffix"
            }.toTypedArray()
            this.value = values.indexOf(initial).takeIf { it >= 0 } ?: 0
            wrapSelectorWheel = false
        }
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setView(picker)
            .setNegativeButton(R.string.demo_cancel, null)
            .setPositiveButton(R.string.demo_confirm) { _, _ -> action(values[picker.value]) }
            .show()
    }

    private fun timeRangeText(startHour: Int, startMinute: Int, endHour: Int, endMinute: Int): String {
        return String.format("%02d:%02d～%02d:%02d", startHour, startMinute, endHour, endMinute)
    }

    private fun settingSuccess(callback: Any, settingId: String? = null, valueText: String? = null) {
        toast(getString(R.string.demo_setting_success))
        if (callback is com.example.blesdk.blering.BaseDataCallback<*>) DHBleSdk.dispose(callback)
        if (settingId != null && valueText != null) {
            settingValues[settingId] = valueText
            render(DemoStateStore.state)
        }
    }

    private fun settingFail(callback: Any, errorCode: Int) {
        toast(getString(R.string.demo_setting_failed, errorCode))
        if (callback is com.example.blesdk.blering.BaseDataCallback<*>) DHBleSdk.dispose(callback)
    }

    /** 久坐提醒: 先查当前配置,再依次编辑间隔与时段(开关+起止时间)。单槽回调,无需 dispose */
    private fun editSedentary(settingId: String) {
        DHBleSdk.getSedentaryRemind(object : ReminderSettingCallback {
            override fun onSuccess() = Unit
            override fun onFail(errorCode: Int) = Unit
            override fun onResult(data: DrinkReminderBean?) {
                if (!isAdded) return
                chooseIntervalThenTimeRange(settingId, data?.remindDuration ?: 60,
                    data?.startHour ?: 9, data?.startMin ?: 0,
                    data?.endHour ?: 18, data?.endMin ?: 0,
                    getString(R.string.demo_sedentary), getString(R.string.demo_sedentary_interval),
                    intArrayOf(5, 15, 30, 45, 60, 90, 120)) { bean, cb ->
                    DHBleSdk.setSedentaryRemind(bean, cb)
                }
            }
        })
    }

    /** 喝水提醒: 先查当前配置,再依次编辑间隔与时段(开关+起止时间)。单槽回调,无需 dispose */
    private fun editDrinkRemind(settingId: String) {
        DHBleSdk.getDrinkRemind(object : ReminderSettingCallback {
            override fun onSuccess() = Unit
            override fun onFail(errorCode: Int) = Unit
            override fun onResult(data: DrinkReminderBean?) {
                if (!isAdded) return
                chooseIntervalThenTimeRange(settingId, data?.remindDuration ?: 30,
                    data?.startHour ?: 8, data?.startMin ?: 0,
                    data?.endHour ?: 22, data?.endMin ?: 0,
                    getString(R.string.demo_drink_reminder), getString(R.string.demo_drink_reminder_interval),
                    intArrayOf(15, 30, 45, 60, 90, 120)) { bean, cb ->
                    DHBleSdk.setDrinkRemind(bean, cb)
                }
            }
        })
    }

    private fun chooseIntervalThenTimeRange(
        settingId: String, duration: Int, sH: Int, sM: Int, eH: Int, eM: Int,
        title: String, intervalTitle: String, intervals: IntArray,
        send: (DrinkReminderBean, ReminderSettingCallback) -> Unit
    ) {
        val labels = intervals.map { getString(R.string.demo_minutes_value, it) }.toTypedArray()
        // 回读值不在档位中时回落到 60 分钟
        val presetIndex = intervals.indexOf(duration).takeIf { it >= 0 } ?: intervals.indexOf(60)
        choose(intervalTitle, labels, presetIndex) { intervalIndex ->
            val interval = intervals[intervalIndex]
            editTimeRange(title, sH, sM, eH, eM) { enabled, sh, sm, eh, em ->
                send(DrinkReminderBean().apply {
                    isOpen = enabled
                    startHour = sh
                    startMin = sm
                    endHour = eh
                    endMin = em
                    remindDuration = interval
                }, object : ReminderSettingCallback {
                    override fun onResult(data: DrinkReminderBean?) = Unit
                    override fun onSuccess() = settingSuccess(this, settingId,
                        if (enabled) "${timeRangeText(sh, sm, eh, em)} / ${getString(R.string.demo_minutes_value, interval)}" else getString(R.string.demo_disabled))
                    override fun onFail(errorCode: Int) = settingFail(this, errorCode)
                })
            }
        }
    }

    /** 设备身份认证: 发送challenge(hex字符串输入),展示设备返回的HMAC response(hex输出)。challenge为固定值,调试时手动修改。 */
    private fun runDeviceChallenge(settingId: String) {
        val challengeHex = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
        val callback = object : DeviceChallengeCallback {
            override fun onSuccess() = Unit
            override fun onFail(errorCode: Int) {
                if (!isAdded) return
                settingFail(this, errorCode)
            }
            override fun onResult(data: String?) {
                if (!isAdded) return
                val responseHex = data ?: "-"
                settingValues[settingId] = responseHex.take(16) + "…"
                render(DemoStateStore.state)
                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.demo_device_challenge)
                    .setMessage("challenge:\n$challengeHex\n\nresponse:\n$responseHex")
                    .setPositiveButton(R.string.demo_confirm, null)
                    .show()
            }
        }
        DHBleSdk.deviceChallenge(challengeHex, callback)
    }

    private fun toast(message: String) {
        if (isAdded) Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
    }

    private fun onOffLabels() = arrayOf(getString(R.string.demo_off), getString(R.string.demo_on))

    companion object {
        private const val SENSOR_RAW_START = 1
        private const val SENSOR_RAW_STOP = 2
    }
}
