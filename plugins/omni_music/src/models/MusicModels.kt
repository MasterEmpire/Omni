package com.omni.plugin.music.models

import android.os.SystemClock
import androidx.compose.ui.graphics.Color
import java.io.File
import java.io.FileOutputStream

enum class RecorderState(val label: String, val color: Color) {
    IDLE("TAPE STANDBY", Color(0xFF8B949E)),
    DECLINED("STREAMING ONLY (TAPE OFF)", Color(0xFF8B949E)),
    ARMED_LISTENING("TAPE ARMED (AUTO-SAVES FROM 0:00)", Color(0xFF1DB954)),
    RECORDING("CAPTURING CLEAN STREAM", Color(0xFFF85149)),
    WAITING_CLEAN_START("MID-TRACK / SEEKED (NEXT 0:00 SAVES)", Color(0xFFBC8CFF)),
    ALREADY_EXISTS("ALREADY SAVED IN VAULT", Color(0xFF388BFD)),
    INTERRUPTED_DISCARDED("TAKE DISCARDED", Color(0xFFD29922))
}

data class TrackItem(
    val id: String,
    val title: String,
    val artist: String,
    val durationText: String = "",
    val thumbnailUrl: String = ""
)

data class HistoryEntry(
    val id: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String,
    val playedAtMs: Long,
    val durationSeconds: Int,
    val dataUsedKb: Long,
    val dataSavedKb: Long
)

data class VaultTrack(
    val file: File,
    val name: String,
    val title: String,
    val artist: String,
    val sizeBytes: Long,
    val modifiedAt: Long,
    val durationMs: Long = 0L,
    val coverBytes: ByteArray? = null
)

data class ActiveRecordingTake(
    val trackId: String,
    val trackTitle: String,
    val artistName: String,
    val expectedDurationMs: Long,
    val tempFile: File,
    val outputStream: FileOutputStream,
    val startedAtMs: Long = SystemClock.elapsedRealtime()
)

data class TranscodeJob(
    val tempPcmFile: File,
    val vaultDir: File,
    val artist: String,
    val title: String,
    val trackId: String,
    val recordedDurationMs: Long,
    val targetLengthMs: Long
)

data class DiscardInfo(
    val title: String,
    val reason: String,
    val timestamp: Long = System.currentTimeMillis()
)

data class SavingInfo(
    val title: String,
    val artist: String,
    val isTranscoding: Boolean = true
)
enum class AppMode(val label: String) {
    MUSIC("Music"),
    VIDEO("Home / Video")
}