package io.github.mangi.eta.mean.shell

import io.github.mangi.eta.ui.navigation.AppRoute
import org.junit.Assert.assertEquals
import org.junit.Test

class EtaPreferencesTest {
    @Test fun onlyDeclaredSettingsCanBeDeepLinked() {
        for (route in EtaSection.entries) assertEquals(route.route, etaDestination(route.name))
        assertEquals(AppRoute.Settings, etaDestination("Home"))
        assertEquals(AppRoute.Settings, etaDestination(null))
        assertEquals(AppRoute.Settings, etaDestination("Terminal"))
    }
}
