package com.getinfinitary.app.journeys

import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import com.getinfinitary.app.CardBody
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Diagnosis only (tmp branch): pages from Google's card to the plan card again and again; at a miss, tries one way back at a time. */
@RunWith(AndroidJUnit4::class)
class CardBodyDrawDiagnosis : TalkJourney() {
    @Test fun planBodyDrawsEveryTime() {
        launchJoined()
        val outcomes = mutableListOf<String>()
        var shapeOfRead = false
        val phaseMisses = mutableMapOf("unprimed" to 0, "primed" to 0)
        repeat(UNPRIMED + PRIMED) { round ->
            val primed = round >= UNPRIMED
            val phase = if (primed) "primed" else "unprimed"
            CardBody.diagnosisPrime = primed
            val google = home("google-question-card")
            showCard(google.getString("title"))
            val question = google.getString("question")
            val googleRead = soon(20_000) { device.hasObject(By.text(question)) || allWords().any { it.first == question } }
            log("round $round ($phase): google body ${if (googleRead) "read" else "MISSING"}")
            for (id in strings(google.getJSONArray("actions"))) runCatching { reveal(By.res("card-action-$id"), "the button for $id") }

            val plan = home("plan-careful-card")
            val first = strings(plan.getJSONArray("approaches"))[0]
            log("round $round ($phase): plan raised")
            showCard(plan.getString("title"))
            val start = SystemClock.uptimeMillis()
            val read = soon(10_000) { planRead(first) }
            log("round $round ($phase): plan body ${if (read) "read after ${SystemClock.uptimeMillis() - start} ms" else "MISSING after 10 s"}")
            if (read && !shapeOfRead) {
                shapeOfRead = true
                shape("round $round plan read")
            }
            if (!read) {
                phaseMisses[phase] = phaseMisses.getValue(phase) + 1
                shape("round $round plan missing")
                var revived: String? = null
                for (way in listOf("host-title", "host-child")) {
                    log("round $round: trying $way")
                    bodies().forEach { body -> instrumentation.runOnMainSync { poke(body, way) } }
                    if (soon(5_000) { planRead(first) }) { revived = way; break }
                    log("round $round: $way did not bring it back")
                }
                log("round $round: ${if (revived != null) "REVIVED by $revived" else "nothing revived it"}")
                if (revived != null) shape("round $round plan after $revived")
                outcomes += "round $round ($phase) plan missing, ${revived?.let { "revived by $it" } ?: "never revived"}"
            }

            val batch = home("batch-setup-card")
            showCard(batch.getString("title"))
            val rows = soon(10_000) { listOf("alpha-service", "beta-cli").all { project -> device.hasObject(By.clazz("android.widget.CheckBox").textStartsWith(project)) } }
            log("round $round ($phase): batch rows ${if (rows) "read" else "MISSING"}")
            if (!rows) {
                phaseMisses[phase] = phaseMisses.getValue(phase) + 1
                shape("round $round batch missing")
                bodies().forEach { body -> instrumentation.runOnMainSync { poke(body, "host-child") } }
                val back = soon(5_000) { listOf("alpha-service", "beta-cli").all { project -> device.hasObject(By.clazz("android.widget.CheckBox").textStartsWith(project)) } }
                log("round $round: batch rows ${if (back) "REVIVED by host-child" else "not revived by host-child"}")
                outcomes += "round $round ($phase) batch missing, ${if (back) "revived by host-child" else "never revived"}"
            }
        }
        log("misses by phase: $phaseMisses over $UNPRIMED unprimed and $PRIMED primed rounds")
        // Always fails, so the runner keeps this job's logcat.
        fail("Diagnosis done: misses by phase $phaseMisses ($UNPRIMED unprimed, $PRIMED primed rounds): $outcomes")
    }

    private fun planRead(words: String) = pageParts().any { it.words == words || it.words.startsWith("$words ") }

    private fun log(line: String) { Log.i(TAG, line) }

    /** Every card body the app's resumed windows hold. */
    private fun bodies(): List<CardBody> {
        val found = mutableListOf<CardBody>()
        fun collect(view: View) {
            if (view is CardBody) found += view
            if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
        }
        instrumentation.runOnMainSync {
            for (activity in ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) collect(activity.window.decorView)
        }
        return found
    }

    private fun poke(body: CardBody, way: String) {
        when (way) {
            "host-dom" -> body.evaluateJavascript("document.body.setAttribute('data-ax-poke', String(Date.now()))", null)
            "invalidate" -> { body.invalidate(); body.requestLayout() }
            "content-changed" -> body.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            "pause-resume" -> { body.onPause(); body.post { body.onResume() } }
            "hide-show-a11y" -> {
                body.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                body.post { body.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO }
            }
            "visibility" -> { body.visibility = View.INVISIBLE; body.post { body.visibility = View.VISIBLE } }
            "host-title" -> body.evaluateJavascript("document.title = 'Card ' + Date.now()", null)
            "frame-title" -> body.evaluateJavascript("(function(){ var f = document.querySelector('iframe'); if (f) f.title = f.title === 'Card body' ? 'Card body ' : 'Card body'; })()", null)
            "host-child" -> body.evaluateJavascript("(function(){ var s = document.createElement('span'); s.textContent = 'x'; s.style.cssText = 'position:absolute;opacity:0'; document.body.appendChild(s); setTimeout(function(){ s.remove(); }, 500); })()", null)
            "clear-java-cache" -> { log("cleared: ${clearJavaCache(body)}"); body.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) }
        }
    }

    /** Empties the node cache Chromium keeps on the Java side, found by its type, as no public call does. */
    private fun clearJavaCache(body: CardBody): String {
        val provider = body.accessibilityNodeProvider ?: return "no provider"
        fun fieldsOf(of: Any): List<java.lang.reflect.Field> {
            val out = mutableListOf<java.lang.reflect.Field>()
            var type: Class<*>? = of.javaClass
            while (type != null && type != Any::class.java) { out += type.declaredFields; type = type.superclass }
            return out
        }
        val said = mutableListOf<String>()
        fun clearIn(holder: Any) {
            for (field in fieldsOf(holder)) {
                if (!android.util.SparseArray::class.java.isAssignableFrom(field.type)) continue
                runCatching {
                    field.isAccessible = true
                    val cache = field.get(holder) as? android.util.SparseArray<*> ?: return@runCatching
                    said += "${holder.javaClass.name}.${field.name} held ${cache.size()}"
                    cache.clear()
                }.onFailure { said += "failed on ${field.name}: $it" }
            }
        }
        clearIn(provider)
        for (field in fieldsOf(provider)) {
            runCatching { field.isAccessible = true; field.get(provider) }.getOrNull()?.let { if (it !is String && it !is Number && it !is Boolean) clearIn(it) }
        }
        return said.joinToString("; ").ifEmpty { "no cache found in ${provider.javaClass.name}" }
    }

    /** What Chromium's own provider holds in this process: nodes, nodes with words, the first words, and its top levels. */
    private fun providerSummary(body: CardBody): String {
        var summary = "unread"
        instrumentation.runOnMainSync {
            summary = runCatching {
                val provider = body.accessibilityNodeProvider ?: return@runCatching "no provider"
                val childId = AccessibilityNodeInfo::class.java.getDeclaredMethod("getChildId", Int::class.javaPrimitiveType)
                var nodes = 0
                val words = mutableListOf<String>()
                val shape = StringBuilder()
                fun walk(virtual: Int, depth: Int) {
                    if (nodes > 400 || depth > 40) return
                    val node = provider.createAccessibilityNodeInfo(virtual)
                    if (node == null) { shape.append("${"  ".repeat(depth)}<null $virtual>\n"); return }
                    nodes += 1
                    val said = node.text?.toString()?.takeIf { it.isNotBlank() } ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                    if (said != null) words += said.take(40)
                    if (depth < 6) shape.append("${"  ".repeat(depth)}${node.className?.toString()?.substringAfterLast('.')} v=$virtual kids=${node.childCount} ${said?.take(30) ?: ""}\n")
                    for (index in 0 until node.childCount) {
                        val id = childId.invoke(node, index) as Long
                        walk((id ushr 32).toInt(), depth + 1)
                    }
                }
                walk(AccessibilityNodeProvider.HOST_VIEW_ID, 0)
                "height=${body.height} nodes=$nodes worded=${words.size} first=${words.take(4)}\n$shape"
            }.getOrElse { "failed: $it" }
        }
        return summary
    }

    /** The WebView's subtree as UiAutomation reads it, and as Chromium's provider holds it. */
    private fun shape(where: String) {
        eachNode { node ->
            if (node.className?.toString() != "android.webkit.WebView") return@eachNode true
            val lines = mutableListOf<String>()
            fun walk(at: AccessibilityNodeInfo?, depth: Int) {
                if (at == null || depth > 8 || lines.size > 120) return
                val fresh = at.refresh()
                val box = Rect().also(at::getBoundsInScreen)
                val said = at.text?.toString()?.takeIf { it.isNotBlank() } ?: at.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                lines += "${"  ".repeat(depth)}${at.className?.toString()?.substringAfterLast('.')} kids=${at.childCount} fresh=$fresh visible=${at.isVisibleToUser} $box ${said?.take(30) ?: ""}"
                for (index in 0 until at.childCount) walk(at.getChild(index), depth + 1)
            }
            walk(node, 0)
            lines.chunked(30).forEachIndexed { index, chunk -> log("$where: uiautomation $index\n${chunk.joinToString("\n")}") }
            false
        }
        for (body in bodies()) providerSummary(body).lines().chunked(30).forEachIndexed { index, chunk -> log("$where: provider $index\n${chunk.joinToString("\n")}") }
    }

    private companion object {
        const val TAG = "BodyDiagnosis"
        const val UNPRIMED = 12
        const val PRIMED = 30
        val WAYS = listOf("host-title", "frame-title", "host-dom", "invalidate", "content-changed", "pause-resume", "hide-show-a11y", "visibility")
    }
}
