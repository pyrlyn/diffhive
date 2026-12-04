package dev.pyrlyn.diffhive

import kotlin.test.*

class WindowAppearanceTest {
    private val available = WindowMaterialCapabilities(
        backdrop = BackdropSupport.AVAILABLE,
        accessibility = TransparencyAccessibility.ALLOW,
        system = SystemWindowMaterial.TRANSLUCENT,
    )

    @Test fun defaultNeverInventsHostSupport() {
        val decision = resolveWindowMaterial(WindowMaterialPreference.SYSTEM, WindowMaterialCapabilities())
        assertEquals(ResolvedChromeMaterial.OPAQUE, decision.chrome)
        assertEquals(WindowMaterialReason.ACCESSIBILITY_UNKNOWN, decision.reason)
    }

    @Test fun explicitOpaqueWinsEvenOnAvailableHost() {
        assertEquals(
            WindowMaterialDecision(ResolvedChromeMaterial.OPAQUE, WindowMaterialReason.USER_OPAQUE),
            resolveWindowMaterial(WindowMaterialPreference.OPAQUE, available),
        )
    }

    @Test fun accessibilityAndUnsupportedFallbackAlwaysWin() {
        for (preference in WindowMaterialPreference.entries) {
            for (state in listOf(TransparencyAccessibility.REDUCE, TransparencyAccessibility.UNKNOWN)) {
                assertEquals(ResolvedChromeMaterial.OPAQUE,
                    resolveWindowMaterial(preference, available.copy(accessibility = state)).chrome)
            }
            for (support in listOf(BackdropSupport.UNAVAILABLE, BackdropSupport.UNKNOWN)) {
                assertEquals(ResolvedChromeMaterial.OPAQUE,
                    resolveWindowMaterial(preference, available.copy(backdrop = support)).chrome)
            }
        }
        assertEquals(WindowMaterialReason.ACCESSIBILITY_REDUCES_TRANSPARENCY,
            resolveWindowMaterial(WindowMaterialPreference.TRANSLUCENT,
                available.copy(accessibility = TransparencyAccessibility.REDUCE)).reason)
        assertEquals(WindowMaterialReason.BACKDROP_UNAVAILABLE,
            resolveWindowMaterial(WindowMaterialPreference.TRANSLUCENT,
                available.copy(backdrop = BackdropSupport.UNAVAILABLE)).reason)
    }

    @Test fun systemAndExplicitTranslucentAreDistinct() {
        for (system in SystemWindowMaterial.entries) {
            val capabilities = available.copy(system = system)
            val systemDecision = resolveWindowMaterial(WindowMaterialPreference.SYSTEM, capabilities)
            assertEquals(if (system == SystemWindowMaterial.TRANSLUCENT) ResolvedChromeMaterial.TRANSLUCENT
                else ResolvedChromeMaterial.OPAQUE, systemDecision.chrome)
            assertEquals(WindowMaterialDecision(ResolvedChromeMaterial.TRANSLUCENT, WindowMaterialReason.USER_TRANSLUCENT),
                resolveWindowMaterial(WindowMaterialPreference.TRANSLUCENT, capabilities))
        }
    }

    @Test fun exhaustiveCapabilityMatrixOnlyEnablesSafeBackdrop() {
        for (preference in WindowMaterialPreference.entries)
            for (backdrop in BackdropSupport.entries)
                for (accessibility in TransparencyAccessibility.entries)
                    for (system in SystemWindowMaterial.entries) {
                        val capabilities = WindowMaterialCapabilities(backdrop, accessibility, system)
                        val expected = backdrop == BackdropSupport.AVAILABLE &&
                            accessibility == TransparencyAccessibility.ALLOW &&
                            (preference == WindowMaterialPreference.TRANSLUCENT ||
                                (preference == WindowMaterialPreference.SYSTEM && system == SystemWindowMaterial.TRANSLUCENT))
                        assertEquals(expected,
                            resolveWindowMaterial(preference, capabilities).chrome == ResolvedChromeMaterial.TRANSLUCENT,
                            "$preference / $backdrop / $accessibility / $system")
                    }
    }

    @Test fun codecMigratesV1V2AndRoundTripsEveryV3Combination() {
        assertEquals(ReviewViewPreferences(), ReviewViewPreferencesCodec.decode("v1:board-and-reader"))
        assertEquals(ReviewViewPreferences(ReviewViewMode.READER_ONLY),
            ReviewViewPreferencesCodec.decode("v1:reader-only"))
        assertEquals(ReviewViewPreferences(ReviewViewMode.READER_ONLY, WindowMaterialPreference.TRANSLUCENT),
            ReviewViewPreferencesCodec.decode("v2:reader-only:translucent"))
        for (mode in ReviewViewMode.entries) for (material in WindowMaterialPreference.entries) for (reduced in listOf(false, true)) {
            val expected = ReviewViewPreferences(mode, material, reduced)
            assertEquals(expected, ReviewViewPreferencesCodec.decode(ReviewViewPreferencesCodec.encode(expected)))
        }
        for (bad in listOf("v2:reader-only", "v2:unknown:translucent", "v2:reader-only:invalid",
            "v2:reader-only:translucent:extra", "v3:reader-only:translucent", "v3:reader-only:translucent:no")) {
            assertEquals(ReviewViewPreferences(), ReviewViewPreferencesCodec.decode(bad))
        }
    }

    @Test fun appReduceTransparencyIsIndependentAndAlwaysOpaque() {
        val state = demoWorkspace().changeWindowMaterial(WindowMaterialPreference.TRANSLUCENT)
        val changed = state.changeReducedTransparency(true)
        assertEquals(WindowMaterialPreference.TRANSLUCENT, changed.viewPreferences.windowMaterial)
        assertEquals(state.active, changed.active)
        assertEquals(WindowMaterialDecision(ResolvedChromeMaterial.OPAQUE, WindowMaterialReason.USER_REDUCES_TRANSPARENCY),
            resolveWindowMaterial(WindowMaterialPreference.TRANSLUCENT, available, userReducesTransparency = true))
    }

    @Test fun changingAppearanceDoesNotMutateReviewOrMode() {
        val state = demoWorkspace().selectFile(1).toggleViewed().toggleBoard()
        val changed = state.changeWindowMaterial(WindowMaterialPreference.TRANSLUCENT)
        assertEquals(state.activeFile, changed.activeFile)
        assertEquals(state.active, changed.active)
        assertEquals(state.viewed, changed.viewed)
        assertEquals(state.filter, changed.filter)
        assertEquals(state.boardVisible, changed.boardVisible)
        assertEquals(WindowMaterialPreference.TRANSLUCENT, changed.viewPreferences.windowMaterial)
        assertEquals(WindowMaterialPreference.TRANSLUCENT, changed.toggleBoard().viewPreferences.windowMaterial)
    }
}
