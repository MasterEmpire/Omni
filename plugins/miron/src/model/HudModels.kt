package com.omni.plugin.miron.model

enum class HudCardKind {
    NATIVE_A2UI,
    HOLO_WEB
}

data class HudCardItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val kind: HudCardKind,
    val accentColor: String = "cyan",
    val blocksJson: String = "[]",
    val htmlContent: String = "",
    val offsetX: Float = 24f,
    val offsetY: Float = 24f,
    val isExpanded: Boolean = false,
    val zOrder: Long = System.currentTimeMillis()
)

data class HudInteractionEvent(
    val cardId: String,
    val cardTitle: String,
    val actionId: String,
    val payloadJson: String = "{}"
)