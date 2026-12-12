package com.dhouse.dhsdk_v2.ui.Recording

import java.util.concurrent.Executors
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.dhouse.dhsdk_v2.databinding.ActivityAudioPlayBinding
import java.io.File

/** Local playback of raw Opus recordings. */
class AudioPlayActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILE_PATH = "extra_file_path"
        private const val TAG = "AudioPlayActivity"
    }

    private val binding by lazy { ActivityAudioPlayBinding.inflate(layoutInflater) }
    private var audioFile: File? = null
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var token = 0L
    private var playing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Audio Play"

        val path = intent.getStringExtra(EXTRA_FILE_PATH).orEmpty()
        audioFile = File(path).takeIf { it.exists() && it.isFile }
        binding.fileName.text = "File: ${audioFile?.name ?: "-"}"
        if (audioFile == null) {
            binding.status.text = "Status: file not found"
            binding.playAudio.isEnabled = false
        }

        binding.playAudio.setOnClickListener { togglePlayAudio() }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        stopPlayAudio()
        worker.shutdown()
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        // 页面不可见即停止播放，避免后台持续占用音频焦点
        stopPlayAudio()
    }

    private fun togglePlayAudio() {
        if (playing) { stopPlayAudio(); return }
        val file = audioFile ?: return
        val session = ++token
        playing = true
        binding.playAudio.text = "停止"
        binding.status.text = "播放原声"
        worker.execute {
            val error = runCatching { RawOpusPlayer.play(file) { token == session } }.exceptionOrNull()
            runOnUiThread {
                if (session != token) return@runOnUiThread
                stopPlayAudio()
                if (error != null) {
                    Log.e(TAG, "Playback failed", error)
                    Toast.makeText(this, "播放失败：${error.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun stopPlayAudio() {
        token++
        playing = false
        binding.playAudio.text = "播放原声"
        binding.status.text = "就绪"
    }
}
