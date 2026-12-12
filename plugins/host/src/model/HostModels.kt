package com.omni.plugin.host.model

data class NetworkEndpoint(
    val label: String,
    val ip: String,
    val interfaceName: String,
    val isHotspotLikely: Boolean = false
)

data class SharedTextItem(
    val id: String,
    val title: String = "",
    val text: String,
    val sender: String, // "Phone" or "Desktop"
    val createdAt: Long
)

data class SharedFileItem(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val uriString: String,
    val addedAt: Long
)

data class ReceivedFileItem(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val displayPath: String,
    val uriString: String?,
    val filePath: String?,
    val receivedAt: Long
)

data class ActiveTransfer(
    val fileName: String,
    val direction: String, // "Receiving" or "Sending"
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedBps: Long
)

data class HostUiState(
    val isRunning: Boolean = false,
    val port: Int = 7777,
    val passwordEnabled: Boolean = true,
    val password: String = "4829",
    val autoCopyIncomingText: Boolean = true,
    val endpoints: List<NetworkEndpoint> = emptyList(),
    val activeSessionsCount: Int = 0,
    val activeTransfer: ActiveTransfer? = null,
    val texts: List<SharedTextItem> = emptyList(),
    val sharedFiles: List<SharedFileItem> = emptyList(),
    val receivedFiles: List<ReceivedFileItem> = emptyList(),
    val statusError: String? = null,
    val screenMirrorActive: Boolean = false,
    val screenPasswordEnabled: Boolean = true,
    val screenPassword: String = "839214",
    val screenControlEnabled: Boolean = true,
    val screenFps: Int = 15,
    val screenQuality: Int = 65,
    val screenMaxWidth: Int = 720,
    val screenViewersCount: Int = 0,
    val screenActualFps: Int = 0,
    val accessibilityActive: Boolean = false,
    val keepScreenAwake: Boolean = true,
    val canDrawOverlays: Boolean = false
)