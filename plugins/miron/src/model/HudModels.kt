package com.omni.plugin.miron.model

data class HudCardItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val accentColor: String = "cyan",
    val htmlContent: String = "",
    val connectsTo: List<String> = emptyList(),
    val connectionLabel: String = "",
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