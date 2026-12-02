package com.omni.plugin.miron.model

enum class MemoryType(val wireName: String, val label: String) {
    WORKING("working", "Working"),
    SEMANTIC("semantic", "Semantic"),
    EPISODIC("episodic", "Episodic"),
    PROCEDURAL("procedural", "Procedural");

    companion object {
        fun fromWire(raw: String): MemoryType {
            return values().firstOrNull { it.wireName.equals(raw.trim(), ignoreCase = true) } ?: SEMANTIC
        }
    }
}

data class MironMemoryItem(
    val id: String,
    val type: MemoryType,
    val title: String,
    val content: String = "",
    val stepsJson: String = "[]",
    val tags: List<String> = emptyList(),
    val importance: Int = 5,
    val pinned: Boolean = false,
    val useCount: Int = 0,
    val worthinessReason: String = "",
    val expiresAtMs: Long? = null,
    val lastUsedAtMs: Long = System.currentTimeMillis(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class MemoryCatalogEntry(
    val id: String,
    val type: MemoryType,
    val title: String,
    val tags: List<String> = emptyList(),
    val useCount: Int = 0,
    val createdAtIso: String = ""
)

data class MironSessionSummary(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val rollingSummary: String = "",
    val completedActions: List<String> = emptyList(),
    val openLoops: List<String> = emptyList(),
    val turnCount: Int = 0
)

data class MironBootContext(
    val working: List<MironMemoryItem> = emptyList(),
    val semantic: List<MironMemoryItem> = emptyList(),
    val proceduralCatalog: List<MemoryCatalogEntry> = emptyList(),
    val episodicCatalog: List<MemoryCatalogEntry> = emptyList(),
    val recentSessions: List<MironSessionSummary> = emptyList()
)