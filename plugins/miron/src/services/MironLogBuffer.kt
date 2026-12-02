package com.omni.plugin.miron.services

import com.omni.hub.api.HostBridge
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

object MironLogBuffer {
    private val entries = Collections.synchronizedList(mutableListOf<String>())
    private const val MAX_ENTRIES = 250
    private val fmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    fun log(bridge: HostBridge?, tag: String, message: String) {
        val ts = fmt.get()?.format(Date()) ?: ""
        val clean = if (message.length > 700) message.take(700) + "..." else message
        val line = "[$ts] [$tag] $clean"
        synchronized(entries) {
            entries.add(0, line)
            if (entries.size > MAX_ENTRIES) {
                entries.removeAt(entries.lastIndex)
            }
        }
        bridge?.log("MIRON_$tag", clean)
    }

    fun snapshot(): List<String> = synchronized(entries) { entries.toList() }

    fun asText(): String = synchronized(entries) { entries.joinToString("\n") }

    fun clear() {
        synchronized(entries) { entries.clear() }
    }
}