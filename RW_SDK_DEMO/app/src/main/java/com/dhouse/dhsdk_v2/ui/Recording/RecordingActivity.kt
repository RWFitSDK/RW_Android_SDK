package com.dhouse.dhsdk_v2.ui.Recording

import android.app.AlertDialog
import android.content.Intent
import com.example.blesdk.bean.function.RecordDownloadResult
import com.example.blesdk.bean.function.RecordDownloadStatus
import com.example.blesdk.callback.data.RecordDownloadCallback
import com.example.blesdk.callback.data.RecordFirstFileInfoCallback
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.util.Log
import android.widget.ArrayAdapter
import kotlinx.coroutines.*
import com.example.blesdk.bean.function.RecordFirstFileInfoBean
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.dhouse.dhsdk_v2.databinding.ActivityRecordingBinding
import com.dhouse.dhsdk_v2.R
import com.example.blesdk.DHBleSdk
import com.example.blesdk.bean.function.RecordStatusBean
import com.example.blesdk.bean.function.RecordRealtimeDataBean
import com.example.blesdk.callback.data.RecordControlCallback
import com.example.blesdk.callback.data.RecordFormatCallback
import com.example.blesdk.callback.data.RecordStatusCallback
import com.example.blesdk.blering.DevicePushType
import com.example.blesdk.blering.OnDevicePushListener
import com.example.blesdk.blering.PushData
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingActivity : AppCompatActivity() {
    private val binding by lazy { ActivityRecordingBinding.inflate(layoutInflater) }
    private val localFiles = mutableListOf<File>()
    private lateinit var adapter: ArrayAdapter<String>
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var visible = false
    private var querying = false
    private var formatting = false
    private val headQuery = RecordingHeadQuery()
    private val remaining get() = headQuery.remaining
    private val firstItem get() = headQuery.firstItem
    private var run: RecordDownloadCallback? = null
    private var cancelling = false
    private var protectedId: Long? = null
    private var retry = false
    private var isRecording = false
    private var isRealtimeRecording = false
    private var realtimePackets = 0L
    private var realtimeBytes = 0L
    private var lastRealtimeSequence: Int? = null
    private val recordStatusCallback = object : RecordStatusCallback {
        override fun onSuccess() {
        }

        override fun onFail(errorCode: Int) {
            runOnUiThread {
                if (!visible) return@runOnUiThread
                binding.recordStatus.text = "查询设备状态失败 ($errorCode)"
                updateRecordButtons()
            }
        }

        override fun onResult(data: RecordStatusBean) {
            runOnUiThread {
                if (visible) updateRecordStatus(data)
            }
        }
    }

    private val devicePushListener = object : OnDevicePushListener {
        override fun onPush(data: PushData) {
            if (data.type == DevicePushType.RECORD_REALTIME_DATA) {
                val packet = data.value as? RecordRealtimeDataBean ?: return
                val size = packet.audioData.size
                runOnUiThread {
                    if (!visible) return@runOnUiThread
                    realtimePackets++
                    realtimeBytes += size
                    lastRealtimeSequence = packet.sequence
                    updateRealtimeStatus()
                }
                return // 高频音频只显示统计，不逐包打印或保存内容。
            }
            Log.e(
                "RWSDK",
                "OnDevicePushListener type=${data.type} value=${data.value} timestamp=${data.timestamp}"
            )
            val recordStatus = data.value as? RecordStatusBean
            if (data.type == DevicePushType.RECORD_STATUS && recordStatus != null) {
                Log.e("RWSDK", "BLE_KEY_RECORD_STATUS push=$recordStatus")
                runOnUiThread {
                    if (!visible) return@runOnUiThread
                    updateRecordStatus(recordStatus)
                    if (recordStatus.fileCount >= 0) {
                        headQuery.onCountPush(recordStatus.fileCount)
                        if (remaining == 0 && run == null) headQuery.clearFirst()
                        render()
                        if (remaining > 0 && firstItem == null && run == null && !headQuery.needsRefresh) refreshFirst()
                    }
                }
            }
        }
    }

    private val recordControlCallback = object : RecordControlCallback {
        override fun onSuccess() {
            queryRecordStatus()
        }

        override fun onFail(errorCode: Int) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                updateRecordButtons()
                toast("Record control failed $errorCode")
            }
        }

        override fun onResult(data: Int) {
            Log.e("RWSDK", "RecordControlCallback onResult $data")
            queryRecordStatus()
        }
    }

    private val realtimeControlCallback = object : RecordControlCallback {
        override fun onSuccess() { queryRecordStatus() }

        override fun onFail(errorCode: Int) { recordControlCallback.onFail(errorCode) }

        override fun onResult(data: Int) {
            Log.e("RWSDK", "recordRealtimeControl result status=$data")
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                isRecording = data == 1
                isRealtimeRecording = isRecording
                updateRecordButtons()
                queryRecordStatus()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Recording"

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf<String>())
        binding.fileList.adapter = adapter
        binding.recordControl.setOnClickListener {
            DHBleSdk.recordControl(!isRecording, recordControlCallback)
        }
        binding.recordRealtimeControl.setOnClickListener {
            val start = !isRecording
            if (start) {
                realtimePackets = 0
                realtimeBytes = 0
                lastRealtimeSequence = null
                updateRealtimeStatus()
            }
            binding.recordRealtimeControl.isEnabled = false
            Log.e("RWSDK", "recordRealtimeControl start=$start")
            DHBleSdk.recordRealtimeControl(start, realtimeControlCallback)
        }
        binding.recordFormat.setOnClickListener { confirmFormat() }
        binding.refreshRecording.setOnClickListener { queryRecordStatus(); refreshFirst() }
        binding.downloadRecording.setOnClickListener {
            if (run == null) startDownload()
            else if (!cancelling) {
                cancelling = true
                render()
                DHBleSdk.cancelRecordDownload()
            }
        }
        binding.fileList.setOnItemClickListener { _, _, position, _ ->
            localFiles.getOrNull(position)?.let { showLocalFileActions(it) }
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        DHBleSdk.addOnDevicePushListener(devicePushListener)
        refreshFileList()
        binding.transferProgress.progress = 0
        binding.transferStatus.text = "正在查询首文件"
        queryRecordStatus()
        refreshFirst()
    }

    override fun onStop() {
        visible = false
        DHBleSdk.removeOnDevicePushListener(devicePushListener)
        if (run != null) {
            retry = true
            run = null
            DHBleSdk.cancelRecordDownload()
        }
        protectedId = null
        cancelling = false
        scope.coroutineContext.cancelChildren()
        querying = false
        headQuery.leavePage()
        super.onStop()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun queryRecordStatus() {
        if (visible) DHBleSdk.getRecordStatus(recordStatusCallback)
    }

    private fun refreshFirst(afterDownload: Boolean = false) {
        if (!visible || run != null || querying || formatting) return
        querying = true
        render()
        scope.launch {
            try {
                val info = headQuery.first {
                    val result = CompletableDeferred<RecordFirstFileInfoBean>()
                    DHBleSdk.getRecordFirstFileInfo(object : RecordFirstFileInfoCallback {
                        override fun onSuccess() { result.completeExceptionally(IllegalStateException("未收到首文件信息")) }
                        override fun onResult(data: RecordFirstFileInfoBean) { result.complete(data) }
                        override fun onFail(errorCode: Int) { result.completeExceptionally(IllegalStateException("查询首文件失败 ($errorCode)")) }
                    })
                    result.await()
                }
                showFirst(info)
                if (info.fileCount == 0) retry = false
                binding.transferStatus.text = when {
                    remaining > 0 -> "等待下载"
                    afterDownload -> "下载完成"
                    else -> "暂无待下载录音"
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { headQuery.clearFirst(); binding.transferStatus.text = e.message }
            finally { if (isActive) { querying = false; render() } }
        }
    }

    private fun showFirst(info: RecordFirstFileInfoBean) {
        headQuery.show(info)
        render()
    }

    private fun startDownload() {
        if (run != null || querying || formatting || firstItem == null) return
        val task = object : RecordDownloadCallback {
            override fun onFileProgress(info: RecordFirstFileInfoBean, receivedBytes: Long) {
                if (run !== this) return
                val item = info.firstFile ?: return
                protectedId = item.fileId
                showFirst(info)
                val percent = if (item.fileSize > 0) (receivedBytes * 100 / item.fileSize).toInt() else 0
                binding.transferStatus.text = "当前录音：已下载 ${percent}%"
                binding.transferProgress.progress = percent
            }
            override fun onFileReady(info: RecordFirstFileInfoBean, localPath: File) {
                if (run !== this) return
                getSharedPreferences("recording-duration", MODE_PRIVATE).edit()
                    .putLong(localPath.name, info.firstFile!!.duration).apply()
                refreshFileList()
                binding.transferStatus.text = "当前录音已保存"
            }
            override fun onFinished(result: RecordDownloadResult) {
                if (run !== this) return
                run = null
                cancelling = false
                protectedId = null
                retry = result.status != RecordDownloadStatus.COMPLETED
                binding.transferProgress.progress = 0
                binding.transferStatus.text = when (result.status) {
                    RecordDownloadStatus.COMPLETED -> {
                        binding.transferStatus.text = "下载完成，正在刷新首文件"
                        headQuery.onDownloadCompleted { refreshFirst(afterDownload = true) }
                        return
                    }
                    RecordDownloadStatus.CANCELLED -> "已取消，可继续下载"
                    RecordDownloadStatus.FAILED -> when (result.errorCode) {
                        RecordDownloadResult.COUNT_CHANGED -> {
                            headQuery.clearFirst()
                            headQuery.requireRefresh()
                            "录音数量不一致，请点击刷新"
                        }
                        RecordDownloadResult.INVALID_LOCAL_FILE -> "本地文件校验失败，设备录音已保留，请删除本地文件后重试"
                        RecordDownloadResult.CRC_MISMATCH -> "录音 CRC 校验失败，设备录音已保留"
                        else -> "下载失败 (${result.errorCode})"
                    } + (result.failedFileInfo?.firstFile?.let { "（文件 ID: ${it.fileId}）" } ?: "")
                }
                render()
            }
        }
        run = task
        binding.transferStatus.text = "正在查询首文件"
        render()
        DHBleSdk.downloadAllRecordFiles(recordingDir(), task)
    }

    private fun render() {
        val item = firstItem
        binding.firstRecording.text = "设备待下载：" + (if (remaining < 0) "—" else "${remaining} 条") +
            (if (run != null && item != null) "（含当前录音）" else "") +
            (item?.let { "\nID: ${it.fileId}　${deviceTimeText(it.timestamp)}　${it.duration}s　${fileSizeText(it.fileSize)}" } ?: "")
        binding.refreshRecording.isEnabled = !querying && !formatting
        binding.downloadRecording.isEnabled = !cancelling && (run != null || (remaining > 0 && item != null && !querying && !formatting))
        binding.downloadRecording.text = when { cancelling -> "正在取消"; run != null -> "取消下载"; retry -> "继续下载"; else -> "下载文件" }
        binding.recordFormat.isEnabled = run == null && !formatting && !querying
    }

    private fun updateRecordStatus(data: RecordStatusBean) {
        isRecording = data.isRecording
        isRealtimeRecording = data.isRecording && data.isRealtime
        val statusText = if (data.isRecording && data.startTime > 0) {
            val timeText = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(data.startTime * 1000))
            "Record status: recording $timeText / ${data.duration}s"
        } else {
            if (data.isRecording) "Record status: recording" else "Record status: idle"
        }
        val mode = getString(if (isRealtimeRecording) R.string.recording_mode_realtime else R.string.recording_mode_file)
        binding.recordStatus.text = "$statusText\n$mode\nStorage: ${fileSizeText(data.remainingCapacity)} / ${fileSizeText(data.totalCapacity)}"
        updateRecordButtons()
    }

    private fun updateRecordButtons() {
        binding.recordControl.text = if (isRecording) "Stop Record" else "Start Record"
        binding.recordRealtimeControl.setText(if (isRealtimeRecording) R.string.recording_stop_realtime else R.string.recording_start_realtime)
        // 普通录音进行中不直接切换模式；先停止，再启动实时录音。
        binding.recordRealtimeControl.isEnabled = !isRecording || isRealtimeRecording
    }

    private fun updateRealtimeStatus() {
        binding.realtimeStatus.text = getString(R.string.recording_realtime_stats,
            realtimePackets, realtimeBytes, lastRealtimeSequence?.toString() ?: "--")
    }

    private fun refreshFileList() {
        localFiles.clear()
        localFiles.addAll(recordingDir().listFiles { f -> f.isFile && f.extension == "bin" }
            ?.sortedByDescending { it.lastModified() }.orEmpty())
        val prefs = getSharedPreferences("recording-duration", MODE_PRIVATE)
        adapter.clear()
        adapter.addAll(localFiles.map { f ->
            val duration = prefs.getLong(f.name, f.length() / 2000)
            "${deviceTimeText(f.lastModified() / 1000)}　${duration}s　${fileSizeText(f.length())}\n${f.name}"
        })
    }

    private fun showLocalFileActions(file: File) {
        AlertDialog.Builder(this)
            .setTitle(file.name)
            .setItems(if (protectedId != null && file.name.substringBefore("_").toLongOrNull() == protectedId) arrayOf("播放原声", "分享原始文件") else arrayOf("播放原声", "分享原始文件", "删除")) { _, which ->
                when (which) {
                    0 -> playLocalFile(file)
                    1 -> shareLocalFile(file)
                    2 -> confirmDeleteLocalFile(file)
                }
            }
            .show()
    }

    private fun playLocalFile(file: File) {
        startActivity(Intent(this, AudioPlayActivity::class.java).apply {
            putExtra(AudioPlayActivity.EXTRA_FILE_PATH, file.absolutePath)
        })
    }

    private fun recordingDir(): File {
        return File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Recording")
    }

    private fun deviceTimeText(timestamp: Long): String {
        if (timestamp <= 0) {
            return "-"
        }
        val unixTime = timestamp // SDK 已统一返回 Unix 秒时间戳。
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(unixTime * 1000))
    }

    private fun fileSizeText(size: Long): String {
        return when {
            size >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", size / 1024f / 1024f)
            size >= 1024L -> String.format(Locale.US, "%.1f KB", size / 1024f)
            else -> "${size}B"
        }
    }

    private fun fileUri(file: File): Uri {
        return FileProvider.getUriForFile(this, "${packageName}.provider", file)
    }

    private fun shareLocalFile(file: File) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, fileUri(file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share File"))
    }

    private fun confirmDeleteLocalFile(file: File) {
        AlertDialog.Builder(this)
            .setMessage("是否删除？")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (protectedId != null && file.name.substringBefore("_").toLongOrNull() == protectedId) return@setPositiveButton
                if (file.delete()) {
                    getSharedPreferences("recording-duration", MODE_PRIVATE).edit().remove(file.name).apply()
                    refreshFileList()
                    toast("Deleted: ${file.name}")
                } else {
                    toast("Delete failed")
                }
            }
            .show()
    }

    private fun confirmFormat() {
        AlertDialog.Builder(this)
            .setTitle("Confirm")
            .setMessage("Format will delete all recording files")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Format") { _, _ ->
                if (run != null || formatting) return@setPositiveButton
                formatting = true
                render()
                DHBleSdk.formatRecordStorage(object : RecordFormatCallback {
                    override fun onSuccess() = done(null)
                    override fun onResult(data: Int) = done(if (data == 0) null else data)
                    override fun onFail(errorCode: Int) = done(errorCode)
                    private fun done(error: Int?) = runOnUiThread {
                        formatting = false
                        if (!visible) return@runOnUiThread
                        if (error != null) toast("格式化失败 ($error)")
                        queryRecordStatus(); refreshFirst()
                    }
                })
            }
            .show()
    }

    private fun toast(text: String) {
        runOnUiThread {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        }
    }

}
