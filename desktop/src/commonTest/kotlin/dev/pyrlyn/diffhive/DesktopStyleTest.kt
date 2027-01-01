package dev.pyrlyn.diffhive

import kotlin.test.*

class DesktopStyleTest {
    @Test fun hostDetectionIsExplicit() {
        assertEquals(DesktopHost.MACOS, DesktopHost.fromOsName("Mac OS X"))
        assertEquals(DesktopHost.MACOS, DesktopHost.fromOsName("Darwin"))
        assertEquals(DesktopHost.WINDOWS, DesktopHost.fromOsName("Windows 11"))
        assertEquals(DesktopHost.LINUX, DesktopHost.fromOsName("Linux"))
        assertEquals(DesktopHost.OTHER, DesktopHost.fromOsName("FreeBSD"))
    }

    @Test fun profilesArePlatformAdaptive() {
        val mac = WorkspaceStyle.forHost(DesktopHost.MACOS)
        assertEquals(0xFF2F6BFFL, mac.accent)
        assertTrue(mac.corner > WorkspaceStyle.forHost(DesktopHost.WINDOWS).corner)
        assertNotEquals(mac, WorkspaceStyle.forHost(DesktopHost.LINUX))
        assertNotEquals(WorkspaceStyle.forHost(DesktopHost.WINDOWS), WorkspaceStyle.forHost(DesktopHost.LINUX))
    }

    @Test fun readableTextHasContrastOnEveryHost() {
        for (host in DesktopHost.entries) {
            val s = WorkspaceStyle.forHost(host)
            for (background in listOf(s.canvas, s.panel, s.rail, s.selected)) {
                for (foreground in listOf(s.text, s.muted)) {
                    assertTrue(contrast(foreground, background) >= 4.5)
                }
            }
        }
    }

    @Test fun fontSelectionNeverRequiresAnUnavailableFamily() {
        assertEquals("SF Pro Text", preferredUiFont(DesktopHost.MACOS, listOf("SF Pro Text", "Arial")))
        assertNull(preferredUiFont(DesktopHost.MACOS, listOf("Arial")))
        assertEquals("Segoe UI", preferredUiFont(DesktopHost.WINDOWS, listOf("Arial", "Segoe UI")))
        assertEquals("Segoe UI Variable Text", preferredUiFont(DesktopHost.WINDOWS, listOf("Segoe UI", "Segoe UI Variable Text")))
        assertNull(preferredUiFont(DesktopHost.WINDOWS, listOf("Arial")))
        assertEquals("Cantarell", preferredUiFont(DesktopHost.LINUX, listOf("Cantarell", "Noto Sans")))
        assertNull(preferredUiFont(DesktopHost.LINUX, listOf("Noto Sans", "DejaVu Sans")))
    }

    @Test fun widthBreakpointsAreDeterministic() {
        assertEquals(WorkbenchLayout.FOCUSED, WorkbenchLayout.forWidth(759))
        assertEquals(WorkbenchLayout.COMPACT, WorkbenchLayout.forWidth(760))
        assertEquals(WorkbenchLayout.COMPACT, WorkbenchLayout.forWidth(1119))
        assertEquals(WorkbenchLayout.FULL, WorkbenchLayout.forWidth(1120))
    }
}
