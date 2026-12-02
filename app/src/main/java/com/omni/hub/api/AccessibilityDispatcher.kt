package com.omni.hub.api

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

typealias AccessibilityListener = (event: AccessibilityEvent, service: AccessibilityService) -> Unit

object AccessibilityDispatcher {
    @Volatile
    private var activeService: AccessibilityService? = null
    @Volatile
    var lastEventTimestampMs: Long = 0L
        private set

    private val listeners = CopyOnWriteArrayList<AccessibilityListener>()

    fun setService(service: AccessibilityService?) {
        activeService = service
        if (service != null) {
            lastEventTimestampMs = System.currentTimeMillis()
        }
        OmniLogger.log("A11Y", if (service != null) "AccessibilityService attached to dispatcher" else "AccessibilityService detached")
    }

    /**
     * Deep probe inspection to verify whether the Accessibility Service is genuinely
     * running, connected via Binder, and capable of retrieving window tree dumps.
     * Avoids false positives from stale Settings.Secure SQLite entries after process death.
     */
    @JvmOverloads
    fun isServiceActive(context: Context? = null): Boolean {
        val s = activeService ?: return false
        return try {
            if (context != null) {
                val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                if (am == null || !am.isEnabled) return false
            }
            // 1. Probe service configuration
            val info = s.serviceInfo ?: return false
            if (info.eventTypes == 0) return false

            // 2. Deep IPC probe: verify Binder link to AccessibilityManagerService isn't severed
            // If the service is dead or in a zombie unbind state, accessing rootInActiveWindow throws IllegalStateException
            s.rootInActiveWindow
            true
        } catch (e: Exception) {
            OmniLogger.log("A11Y_WARN", "Accessibility deep probe failed (zombie service detected): ${e.message}")
            activeService = null
            false
        }
    }

    fun addListener(listener: AccessibilityListener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: AccessibilityListener) {
        listeners.remove(listener)
    }

    fun dispatchEvent(event: AccessibilityEvent, service: AccessibilityService) {
        lastEventTimestampMs = System.currentTimeMillis()
        if (activeService !== service) {
            activeService = service
        }
        // Protect main thread looper from self-originating scroll floods
        if (event.packageName == service.packageName &&
            event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            return
        }
        listeners.forEach { listener ->
            try {
                val t0 = System.currentTimeMillis()
                listener(event, service)
                val duration = System.currentTimeMillis() - t0
                if (duration > 1000) {
                    OmniLogger.log(
                        "A11Y_PERF",
                        "⚠️ Slow Accessibility Listener: ${duration}ms on Main Thread! (pkg=${event.packageName}, type=${event.eventType})"
                    )
                }
            } catch (e: Exception) {
                OmniLogger.log("A11Y_ERR", "Error dispatching accessibility event: ${e.message}")
            }
        }
    }

    fun getRootInActiveWindow(): AccessibilityNodeInfo? {
        return try {
            activeService?.rootInActiveWindow
        } catch (_: Exception) {
            null
        }
    }

    fun performGlobalAction(action: Int): Boolean {
        return activeService?.performGlobalAction(action) ?: false
    }

    fun openAccessibilitySettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private data class DistilledNode(
        val id: String,
        val rect: Rect,
        val role: String,
        val label: String,
        val editable: Boolean
    )

    private val lastDistilledNodes = ConcurrentHashMap<String, DistilledNode>()

    fun captureSimplifiedUiTreeJson(context: Context, maxNodes: Int = 95): String {
        val svc = activeService
        if (svc == null) {
            return JSONObject()
                .put("error", "Omni Accessibility Service is not enabled.")
                .put("needs_accessibility", true)
                .toString()
        }

        val root = try {
            svc.rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return JSONObject()
            .put("error", "No active window tree available.")
            .toString()

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)

        lastDistilledNodes.clear()
        val elements = JSONArray()
        var counter = 0
        val cap = maxNodes.coerceIn(10, 200)
        val fgPkg = root.packageName?.toString().orEmpty()

        fun classifyRole(cls: String, node: AccessibilityNodeInfo): String {
            val short = cls.substringAfterLast('.')
            return when {
                node.isEditable || short.contains("EditText", true) -> "Input"
                short.contains("Switch", true) || short.contains("Toggle", true) -> "Switch"
                node.isCheckable || short.contains("CheckBox", true) -> "Check"
                node.isClickable && short.contains("Image", true) -> "Icon"
                node.isClickable || short.contains("Button", true) -> "Button"
                node.isScrollable -> "Scroll"
                else -> "Text"
            }
        }

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || counter >= cap) return
            try {
                if (node.isVisibleToUser) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    val onScreen = rect.width() > 2 && rect.height() > 2 &&
                        rect.right > 0 && rect.bottom > 0 &&
                        rect.left < dm.widthPixels && rect.top < dm.heightPixels

                    val txt = node.text?.toString()?.trim().orEmpty()
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        node.hintText?.toString()?.trim().orEmpty()
                    } else ""
                    val resTail = node.viewIdResourceName?.substringAfterLast('/')?.trim().orEmpty()

                    val label = when {
                        txt.isNotEmpty() -> txt
                        desc.isNotEmpty() -> desc
                        hint.isNotEmpty() -> hint
                        else -> resTail
                    }.take(90)

                    val interactive = node.isClickable || node.isLongClickable ||
                        node.isEditable || node.isCheckable || node.isScrollable

                    if (onScreen && (interactive || label.isNotEmpty())) {
                        // Skip redundant container wrappers with zero label unless scrollable
                        if (label.isNotEmpty() || node.isEditable || node.isCheckable || node.isScrollable) {
                            counter++
                            val id = "n$counter"
                            val cls = node.className?.toString().orEmpty()
                            val role = classifyRole(cls, node)

                            val actions = mutableListOf<String>()
                            if (node.isClickable) actions.add("click")
                            if (node.isLongClickable) actions.add("hold")
                            if (node.isEditable) actions.add("edit")
                            if (node.isScrollable) actions.add("scroll")
                            if (node.isCheckable) actions.add(if (node.isChecked) "checked" else "unchecked")

                            lastDistilledNodes[id] = DistilledNode(id, rect, role, label, node.isEditable)

                            elements.put(JSONObject().apply {
                                put("id", id)
                                put("role", role)
                                if (label.isNotEmpty()) put("label", label)
                                put("x", rect.centerX())
                                put("y", rect.centerY())
                                if (actions.isNotEmpty()) put("actions", actions.joinToString(","))
                            })
                        }
                    }
                }

                for (i in 0 until node.childCount) {
                    if (counter >= cap) break
                    walk(node.getChild(i))
                }
            } catch (_: Exception) {}
        }

        walk(root)

        return JSONObject().apply {
            put("foreground_package", fgPkg)
            put("screen_width", dm.widthPixels)
            put("screen_height", dm.heightPixels)
            put("element_count", elements.length())
            put("elements", elements)
        }.toString()
    }

    fun getNodeCenter(nodeId: String): Pair<Float, Float>? {
        val node = lastDistilledNodes[nodeId.trim()] ?: return null
        return Pair(node.rect.centerX().toFloat(), node.rect.centerY().toFloat())
    }

    fun dispatchTap(x: Float, y: Float, durationMs: Long = 70L): Boolean {
        val svc = activeService ?: return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(20L, 500L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return svc.dispatchGesture(gesture, null, null)
    }

    fun dispatchLongPress(x: Float, y: Float, durationMs: Long = 750L): Boolean {
        val svc = activeService ?: return false
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 0.5f, y + 0.5f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(450L, 4000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return svc.dispatchGesture(gesture, null, null)
    }

    fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 340L): Boolean {
        val svc = activeService ?: return false
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(80L, 4000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return svc.dispatchGesture(gesture, null, null)
    }

    fun dispatchDrawPath(points: List<Pair<Float, Float>>, durationMs: Long = 700L): Boolean {
        val svc = activeService ?: return false
        if (points.isEmpty()) return false
        if (points.size == 1) return dispatchTap(points[0].first, points[0].second)
        val path = Path().apply {
            moveTo(points[0].first, points[0].second)
            for (i in 1 until points.size) {
                lineTo(points[i].first, points[i].second)
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(100L, 8000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return svc.dispatchGesture(gesture, null, null)
    }

    fun typeTextIntoTarget(nodeId: String?, text: String, submit: Boolean = false): Boolean {
        val svc = activeService ?: return false
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return false

        var targetNode: AccessibilityNodeInfo? = null
        val spec = if (!nodeId.isNullOrBlank()) lastDistilledNodes[nodeId.trim()] else null

        if (spec != null) {
            fun findAtRect(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null) return null
                val r = Rect()
                node.getBoundsInScreen(r)
                if (node.isEditable && r.contains(spec.rect.centerX(), spec.rect.centerY())) {
                    return node
                }
                for (i in 0 until node.childCount) {
                    val found = findAtRect(node.getChild(i))
                    if (found != null) return found
                }
                return null
            }
            targetNode = findAtRect(root)
            if (targetNode == null) {
                dispatchTap(spec.rect.centerX().toFloat(), spec.rect.centerY().toFloat())
                Thread.sleep(180L)
            }
        }

        if (targetNode == null) {
            targetNode = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        }

        val finalTarget = targetNode ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = finalTarget.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (setOk && submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            finalTarget.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return setOk
    }
}