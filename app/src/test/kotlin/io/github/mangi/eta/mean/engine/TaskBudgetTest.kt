package io.github.mangi.eta.mean.engine

import org.junit.Assert.*
import org.junit.Test

class TaskBudgetTest {
    @Test fun longPlansDoNotPromoteUnattendedRequestsOrAuthorizeTools() {
        val request = MeanRequest("run", "协作", toolsConfirmed = true)
        val plan = EngineOptions(taskBudget = TaskBudget.LONG)
        assertEquals(5_400_000L, plan.timeoutFor(request))
        assertTrue(request.mayUseTools)
        assertFalse(request.copy(fromDesktop = true).mayUseTools)
        assertFalse(request.copy(automatic = true).mayUseTools)
        assertFalse(request.copy(scheduled = true).mayUseTools)
        assertEquals(300_000L, plan.timeoutFor(request.copy(fromDesktop = true)))
        assertEquals(300_000L, plan.timeoutFor(request.copy(scheduled = true)))
        assertEquals(45_000L, plan.timeoutFor(request.copy(automatic = true)))
        assertTrue(plan.taskBudget.rounds > EngineOptions().taskBudget.rounds)
        assertTrue(plan.taskBudget.calls > EngineOptions().taskBudget.calls)
    }
}
