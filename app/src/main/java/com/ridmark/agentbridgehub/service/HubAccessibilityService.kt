package com.ridmark.agentbridgehub.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The hub's own accessibility service — the only way the agent can *see* and *touch* the phone
 * without shell tricks that break on Android 12+ (Ф2).
 *
 * It is deliberately thin: read the current window into a numbered list of nodes, then act on a
 * node by its number (tap / type / swipe / back). Numbers are valid only for the dump that
 * produced them — a screen change invalidates them, which is why every tool call that needs a
 * node takes the index from the dump the agent just read, and returns a readable error otherwise.
 *
 * The service is optional: if the person has not enabled it in Android settings, [available] is
 * false and every android.* tool answers with an honest instruction instead of pretending.
 */
class HubAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var instance: HubAccessibilityService? = null

        /** True when the person has enabled the service in system settings. */
        fun available(): Boolean = instance != null

        /** The live service, or `null` while it is off — the only door tools may use. */
        fun current(): HubAccessibilityService? = instance

        /** Smallest text a dump keeps; anything shorter is decoration, not a control. */
        private const val MAX_NODES = 500

        /** Last dump, in the same order the agent saw it. */
        private val lastNodes = CopyOnWriteArrayList<AccessibilityNodeInfo>()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        lastNodes.clear()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    /**
     * `android.ui.dump` — the active window as JSON.
     *
     * Each node carries `index`, `class`, `text`, `desc`, `package`, `bounds`, `clickable`,
     * `editable`, `scrollable` and `checked`. `index` is what the other android.* tools accept.
     */
    fun dump(): String {
        val root = rootInActiveWindow
            ?: return JSONObject().put("error", "no_active_window").toString()
        lastNodes.clear()
        val nodes = JSONArray()
        walk(root, nodes, 0)
        return JSONObject()
            .put("package", root.packageName?.toString() ?: "")
            .put("count", nodes.length())
            .put("nodes", nodes)
            .toString()
    }

    private fun walk(node: AccessibilityNodeInfo?, out: JSONArray, depth: Int) {
        if (node == null || out.length() >= MAX_NODES || depth > 40) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || node.isEditable) {
            lastNodes.add(node)
            out.put(
                JSONObject()
                    .put("index", lastNodes.size - 1)
                    .put("class", node.className?.toString()?.substringAfterLast('.') ?: "")
                    .put("text", text.take(200))
                    .put("desc", desc.take(200))
                    .put("package", node.packageName?.toString() ?: "")
                    .put("bounds", JSONArray(listOf(rect.left, rect.top, rect.right, rect.bottom)))
                    .put("clickable", node.isClickable)
                    .put("editable", node.isEditable)
                    .put("scrollable", node.isScrollable)
                    .put("checked", node.isChecked)
            )
        }
        for (i in 0 until node.childCount) {
            walk(node.getChild(i), out, depth + 1)
        }
    }

    /** Node [index] of the last dump, or `null` when the screen has moved on. */
    private fun nodeAt(index: Int): AccessibilityNodeInfo? =
        if (index in 0 until lastNodes.size) lastNodes[index] else null

    /** Tap node [index] of the last dump; falls back to a gesture at its centre. */
    fun tap(index: Int): String {
        val node = nodeAt(index) ?: return fail("stale_index", "нет узла $index — сделайте новый dump")
        val rect = Rect().also { node.getBoundsInScreen(it) }
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return ok(index, "нажато через ACTION_CLICK")
        }
        val parent = node.parent
        if (parent != null && parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return ok(index, "нажато через родителя")
        }
        return gesture(rect.centerX().toFloat(), rect.centerY().toFloat(), rect.centerX().toFloat(), rect.centerY().toFloat(), 60)
            .let { if (it) ok(index, "нажато жестом") else fail("gesture_failed", "жест не выполнен") }
    }

    /** Tap the first node whose visible text or description contains [needle]. */
    fun tapText(needle: String): String {
        val found = lastNodes.withIndex().firstOrNull { (_, node) ->
            (node.text?.toString()?.contains(needle, ignoreCase = true) == true) ||
                (node.contentDescription?.toString()?.contains(needle, ignoreCase = true) == true)
        } ?: return fail("not_found", "текст «$needle» не найден — сделайте новый dump")
        return tap(found.index)
    }

    /** Type [text] into node [index]: focus, then `ACTION_SET_TEXT` (replaces the existing value). */
    fun type(index: Int, text: String): String {
        val node = nodeAt(index) ?: return fail("stale_index", "нет узла $index — сделайте новый dump")
        if (!node.isEditable) return fail("not_editable", "узел $index не поле ввода")
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = android.os.Bundle()
        args.putCharSequence(
            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
            text
        )
        val done = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (done) ok(index, "текст введён (${text.length} симв.)")
        else fail("set_text_failed", "поле не приняло текст")
    }

    /** Swipe from one point to another; [durationMs] is clamped to 50…2000. */
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): String {
        val ms = durationMs.coerceIn(50, 2000)
        return if (gesture(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), ms))
            "{\"ok\":true,\"swiped\":[$x1,$y1,$x2,$y2]}"
        else fail("gesture_failed", "жест не выполнен")
    }

    /** Global «Назад». */
    fun back(): String =
        if (performGlobalAction(GLOBAL_ACTION_BACK)) "{\"ok\":true,\"back\":true}"
        else fail("back_failed", "система не приняла BACK")

    private fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val path = Path().apply {
            moveTo(x1, y1)
            if (x1 != x2 || y1 != y2) lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, ms.toLong())
        val description = GestureDescription.Builder().addStroke(stroke).build()
        val latch = java.util.concurrent.CountDownLatch(1)
        var ok = false
        val dispatched = dispatchGesture(
            description,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    ok = true
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    latch.countDown()
                }
            },
            null
        )
        if (!dispatched) return false
        latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
        return ok
    }

    private fun ok(index: Int, message: String): String =
        JSONObject().put("ok", true).put("index", index).put("message", message).toString()

    private fun fail(code: String, message: String): String =
        JSONObject().put("ok", false).put("error", code).put("message", message).toString()
}
