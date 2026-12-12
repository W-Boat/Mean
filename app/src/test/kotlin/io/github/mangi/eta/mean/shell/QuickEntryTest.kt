package io.github.mangi.eta.mean.shell

import android.app.Application
import android.content.Intent
import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QuickEntryTest {
    @Test fun onlyExactShortcutActionsAreRecognized() {
        for (entry in QuickEntry.entries) assertEquals(entry, QuickEntry.fromAction(entry.action))
        for (other in listOf(null, Intent.ACTION_MAIN, Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE,
            "CHAT", "io.github.wboat.mean.shortcut.chat", "io.github.wboat.mean.shortcut.WRITE.extra")) {
            assertNull(QuickEntry.fromAction(other))
        }
    }

    @Test fun shortcutResourcesHaveThreeDistinctTargetsAndNoPayload() {
        val res = RuntimeEnvironment.getApplication().resources
        val ns = "http://schemas.android.com/apk/res/android"
        val labels = mutableListOf<String>()
        val targets = mutableListOf<QuickEntry>()
        val icons = mutableSetOf<Int>()
        res.getXml(R.xml.mean_shortcuts).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                when (xml.name) {
                    "shortcuts" -> Unit
                    "shortcut" -> {
                        labels += res.getString(xml.getAttributeResourceValue(ns, "shortcutShortLabel", 0))
                        val icon = xml.getAttributeResourceValue(ns, "icon", 0)
                        assertNotEquals(0, icon)
                        assertTrue(icons.add(icon))
                    }
                    "intent" -> {
                        assertEquals(BuildConfig.APPLICATION_ID, xml.getAttributeValue(ns, "targetPackage"))
                        assertEquals(MeanActivity::class.java.name, xml.getAttributeValue(ns, "targetClass"))
                        assertNull(xml.getAttributeValue(ns, "data"))
                        targets += requireNotNull(QuickEntry.fromAction(xml.getAttributeValue(ns, "action")))
                    }
                    else -> error("Unexpected shortcut element ${xml.name}")
                }
            }
        }
        assertEquals(listOf("对话", "写作", "任务"), labels)
        assertEquals(listOf(QuickEntry.CHAT, QuickEntry.WRITE, QuickEntry.TASKS), targets)
    }
}
