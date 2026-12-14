package com.getinfinitary.app.journeys

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/** Diagnosis only (tmp branch): pages from Google's card to the plan card again and again, logging each body's birth. */
@RunWith(AndroidJUnit4::class)
class CardBodyDrawDiagnosis : TalkJourney() {
    @Test fun planBodyDrawsEveryTime() {
        launchJoined()
        val outcomes = mutableListOf<String>()
        repeat(ROUNDS) { round ->
            val google = home("google-question-card")
            showCard(google.getString("title"))
            val question = google.getString("question")
            val googleRead = soon(20_000) { device.hasObject(By.text(question)) || allWords().any { it.first == question } }
            log("round $round: google body ${if (googleRead) "read" else "MISSING"}")
            for (id in strings(google.getJSONArray("actions"))) runCatching { reveal(By.res("card-action-$id"), "the button for $id") }

            val plan = home("plan-careful-card")
            val first = strings(plan.getJSONArray("approaches"))[0]
            log("round $round: plan raised")
            showCard(plan.getString("title"))
            val start = SystemClock.uptimeMillis()
            val read = soon(20_000) { planRead(first) }
            log("round $round: plan body ${if (read) "read after ${SystemClock.uptimeMillis() - start} ms" else "MISSING after 20 s"}")
            if (!read) {
                diagnose("round $round plan")
                val later = soon(20_000) { planRead(first) }
                log("round $round: after 20 s more, plan body ${if (later) "read" else "still MISSING"}")
                if (!later) {
                    cardScroller()?.let { scroller ->
                        val box = scroller.visibleBounds
                        device.swipe(box.centerX(), box.centerY() + 60, box.centerX(), box.centerY() - 60, 20)
                        SystemClock.sleep(1_000)
                        device.swipe(box.centerX(), box.centerY() - 60, box.centerX(), box.centerY() + 120, 20)
                    }
                    val nudged = soon(10_000) { planRead(first) }
                    log("round $round: after a scroll, plan body ${if (nudged) "read" else "still MISSING"}")
                    diagnose("round $round plan after scroll")
                }
                outcomes += "round $round plan missing"
            }

            val batch = home("batch-setup-card")
            showCard(batch.getString("title"))
            val rows = soon(20_000) { listOf("alpha-service", "beta-cli").all { project -> device.hasObject(By.clazz("android.widget.CheckBox").textStartsWith(project)) } }
            log("round $round: batch rows ${if (rows) "read" else "MISSING"}")
            if (!rows) { diagnose("round $round batch"); outcomes += "round $round batch missing" }
        }
        // Always fails, so the runner keeps this job's logcat.
        fail("Diagnosis done: ${outcomes.size} misses in $ROUNDS rounds: $outcomes")
    }

    private fun planRead(words: String) = pageParts().any { it.words == words || it.words.startsWith("$words ") }

    private fun log(line: String) { Log.i(TAG, line) }

    private fun diagnose(where: String) {
        eachNode { node ->
            if (node.className?.toString() == "android.webkit.WebView") {
                val box = Rect().also(node::getBoundsInScreen)
                log("$where: WebView node children=${node.childCount} bounds=$box visible=${node.isVisibleToUser}")
            }
            true
        }
        log("$where: parts ${pageParts().joinToString(" ; ").take(3_000)}")
        val shot = instrumentation.uiAutomation.takeScreenshot() ?: return log("$where: no screenshot")
        val title = device.findObject(By.res("card-title"))?.visibleBounds
        val scroller = cardScroller()?.visibleBounds
        if (title != null && scroller != null) {
            val colors = HashSet<Int>()
            for (y in title.bottom + 4 until scroller.bottom step 2) for (x in scroller.left + 8 until scroller.right - 8 step 2) {
                if (x < shot.width && y < shot.height) colors += shot.getPixel(x, y)
            }
            log("$where: ${colors.size} colors under the title in the card ${scroller}")
        }
        val png = ByteArrayOutputStream().also { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val text = Base64.encodeToString(png, Base64.NO_WRAP)
        val chunks = text.chunked(3_000)
        chunks.forEachIndexed { index, chunk -> Log.i(TAG, "png $where ${index + 1}/${chunks.size} $chunk") }
    }

    private companion object {
        const val TAG = "BodyDiagnosis"
        const val ROUNDS = 12
    }
}
