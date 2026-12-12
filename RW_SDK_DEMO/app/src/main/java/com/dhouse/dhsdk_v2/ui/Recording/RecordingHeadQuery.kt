package com.dhouse.dhsdk_v2.ui.Recording

import com.example.blesdk.bean.function.RecordFirstFileInfoBean
import com.example.blesdk.bean.function.RecordFileItemBean
import java.io.IOException

/** Page-local state, used on the main thread. Only pushes received during this query can supersede it. */
internal class RecordingHeadQuery {
    private var revision = 0L
    private var pushedCount = -1
    var needsRefresh = false
        private set
    var firstItem: RecordFileItemBean? = null
        private set
    var remaining = -1
        private set

    fun show(info: RecordFirstFileInfoBean) {
        remaining = info.fileCount
        firstItem = info.firstFile
    }

    fun clearFirst() { firstItem = null }
    fun leavePage() { clearFirst(); remaining = -1 }

    fun onDownloadCompleted(refresh: () -> Unit) {
        // A new count push may already have arrived after the batch saw an empty head.
        clearFirst()
        refresh()
    }

    fun requireRefresh() { needsRefresh = true }

    fun onCountPush(count: Int) {
        remaining = count
        pushedCount = count
        revision++
    }

    suspend fun first(query: suspend () -> RecordFirstFileInfoBean): RecordFirstFileInfoBean {
        val before = revision
        repeat(2) {
            val reply = query()
            if (before == revision || reply.fileCount == pushedCount) {
                needsRefresh = false
                return reply
            }
        }
        needsRefresh = true
        throw IOException("录音数量不一致，请点击刷新")
    }
}
