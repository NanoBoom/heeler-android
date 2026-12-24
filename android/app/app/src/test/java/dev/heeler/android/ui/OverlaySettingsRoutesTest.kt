package dev.heeler.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlaySettingsRoutesTest {
    @Test
    fun settingsRouteIsDecoupledRoot() {
        assertEquals("settings", SettingsRoutes.ROOT)
        assertEquals("settings/language", SettingsRoutes.LANGUAGE)
    }

    @Test
    fun overlayRoutesMatchNavigationContracts() {
        assertEquals("overlays", OverlayRoutes.LIST)
        assertEquals("addOverlay", OverlayRoutes.ADD)
        assertEquals("overlay/net-1?start=false", OverlayRoutes.detail("net-1"))
        assertEquals("overlay/net-1?start=true", OverlayRoutes.detail("net-1", startSignIn = true))
        assertEquals("editOverlay/net-1", OverlayRoutes.edit("net-1"))
    }
}
