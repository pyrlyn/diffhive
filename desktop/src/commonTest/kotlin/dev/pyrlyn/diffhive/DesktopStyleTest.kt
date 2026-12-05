package dev.pyrlyn.diffhive

import kotlin.math.pow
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
        fun luminance(color: Long): Double {
            fun channel(shift: Int): Double {
                val value = ((color shr shift) and 255).toDouble() / 255
                return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }
        for (host in DesktopHost.entries) {
            val s = WorkspaceStyle.forHost(host)
            for (background in listOf(s.canvas, s.panel, s.rail, s.selected)) {
                for (foreground in listOf(s.text, s.muted)) {
                    assertTrue((luminance(background) + 0.05) / (luminance(foreground) + 0.05) >= 4.5)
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
