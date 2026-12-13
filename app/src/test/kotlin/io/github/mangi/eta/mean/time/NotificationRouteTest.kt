package io.github.mangi.eta.mean.time

import android.app.Application
import android.content.Intent
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.engine.EngineOptions
import io.github.mangi.eta.mean.engine.Lane
import io.github.mangi.eta.mean.engine.Limits
import io.github.mangi.eta.mean.engine.ModelCatalog
import io.github.mangi.eta.mean.engine.PrivateModel
import io.github.mangi.eta.mean.engine.Wire
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationRouteTest {
    @Test fun tapSelectsTheExactReceiptOnlyOnce() {
        val id = UUID.randomUUID().toString()
        val run = UUID.randomUUID().toString()
        val tap = Intent(MeanNotice.OPEN).putExtra(MeanNotice.TASK, id).putExtra(MeanNotice.RUN, run)
        assertEquals("$id:$run", MeanTime.consumeTarget(tap))
        assertNull(MeanTime.consumeTarget(tap))
        assertNull(MeanTime.consumeTarget(Intent(MeanNotice.OPEN).putExtra(MeanNotice.TASK, "../../paper")))
        assertNull(MeanTime.consumeTarget(Intent(MeanNotice.ALARM).putExtra(MeanNotice.TASK, id)))
        assertNull(MeanTime.consumeTarget(Intent(MeanNotice.OPEN).putExtra(MeanNotice.TASK, id).putExtra(MeanNotice.RUN, "wrong")))
        assertNull(MeanTime.consumeTarget(Intent(MeanNotice.OPEN).putExtra(MeanNotice.TASK, "-".repeat(36))))
    }

    @Test fun recognizingReminderWordsIsNotCreationConsent() = runBlocking {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val paper = Paper(text = "明天早上八点提醒我去拿快递。")
        val before = MeanTime.entries.value
        val result = MeanTime.submit(app, paper.text, paper)
        assertEquals(true, result?.contains("尚未创建"))
        assertEquals(before, MeanTime.entries.value)
    }

    @Test fun providerAndBudgetChangesRequireFreshConsent() {
        val mock = PrivateModel("abc", "https://model.example/v1", "model", "fake", Wire.CHAT)
        val config = EngineOptions(routes = mapOf(Lane.TIMED to mock.id))
        val catalog = ModelCatalog(listOf(mock.provider()), mock.id)
        val approved = requireNotNull(MeanTime.identity(config, catalog)).second
        assertEquals(approved, MeanTime.identity(config, catalog)?.second)
        assertNotEquals(approved, MeanTime.identity(config.copy(limits = Limits(request = 2.0)), catalog)?.second)
        assertNotEquals(approved, MeanTime.identity(config.copy(contextBudget = config.contextBudget + 100), catalog)?.second)
        assertNotEquals(approved, MeanTime.identity(config.copy(effort = "high"), catalog)?.second)
        assertNotEquals(approved, MeanTime.identity(config, ModelCatalog(listOf(mock.copy(url = "https://other.example/v1").provider()), mock.id))?.second)
        assertNull(MeanTime.identity(config, ModelCatalog(emptyList(), null)))
    }
}
