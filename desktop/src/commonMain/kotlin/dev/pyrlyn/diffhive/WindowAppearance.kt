package dev.pyrlyn.diffhive

/** Application preference only; this never changes the OS accessibility or compositor settings. */
enum class WindowMaterialPreference { SYSTEM, OPAQUE, TRANSLUCENT }

/** The host adapter must report an actual supported backdrop; theme names are not evidence. */
enum class BackdropSupport { AVAILABLE, UNAVAILABLE, UNKNOWN }

/** Unknown accessibility state must not permit transparency. */
enum class TransparencyAccessibility { ALLOW, REDUCE, UNKNOWN }

/** System preference is separate from capability and accessibility. */
enum class SystemWindowMaterial { OPAQUE, TRANSLUCENT, UNKNOWN }

/** Only chrome may be translucent. The workbench reader/content/diff surface stays opaque. */
enum class ResolvedChromeMaterial { OPAQUE, TRANSLUCENT }

enum class WindowMaterialReason {
    USER_OPAQUE,
    USER_REDUCES_TRANSPARENCY,
    ACCESSIBILITY_REDUCES_TRANSPARENCY,
    ACCESSIBILITY_UNKNOWN,
    BACKDROP_UNAVAILABLE,
    BACKDROP_UNKNOWN,
    SYSTEM_OPAQUE,
    SYSTEM_UNKNOWN,
    SYSTEM_TRANSLUCENT,
    USER_TRANSLUCENT,
}

data class WindowMaterialCapabilities(
    val backdrop: BackdropSupport = BackdropSupport.UNKNOWN,
    val accessibility: TransparencyAccessibility = TransparencyAccessibility.UNKNOWN,
    val system: SystemWindowMaterial = SystemWindowMaterial.UNKNOWN,
)

data class WindowMaterialDecision(
    val chrome: ResolvedChromeMaterial,
    val reason: WindowMaterialReason,
)

/**
 * Unknown/unsupported hosts and reduced-transparency accessibility always
 * fall back to opaque chrome. Renderer failure must report unavailable and
 * re-resolve this pure policy rather than pretend a material is active.
 */
fun resolveWindowMaterial(
    preference: WindowMaterialPreference,
    capabilities: WindowMaterialCapabilities,
    userReducesTransparency: Boolean = false,
): WindowMaterialDecision {
    fun opaque(reason: WindowMaterialReason) = WindowMaterialDecision(ResolvedChromeMaterial.OPAQUE, reason)
    fun translucent(reason: WindowMaterialReason) =
        WindowMaterialDecision(ResolvedChromeMaterial.TRANSLUCENT, reason)

    if (preference == WindowMaterialPreference.OPAQUE) return opaque(WindowMaterialReason.USER_OPAQUE)
    if (userReducesTransparency) return opaque(WindowMaterialReason.USER_REDUCES_TRANSPARENCY)
    when (capabilities.accessibility) {
        TransparencyAccessibility.REDUCE -> return opaque(WindowMaterialReason.ACCESSIBILITY_REDUCES_TRANSPARENCY)
        TransparencyAccessibility.UNKNOWN -> return opaque(WindowMaterialReason.ACCESSIBILITY_UNKNOWN)
        TransparencyAccessibility.ALLOW -> Unit
    }
    when (capabilities.backdrop) {
        BackdropSupport.UNAVAILABLE -> return opaque(WindowMaterialReason.BACKDROP_UNAVAILABLE)
        BackdropSupport.UNKNOWN -> return opaque(WindowMaterialReason.BACKDROP_UNKNOWN)
        BackdropSupport.AVAILABLE -> Unit
    }
    if (preference == WindowMaterialPreference.TRANSLUCENT) return translucent(WindowMaterialReason.USER_TRANSLUCENT)
    return when (capabilities.system) {
        SystemWindowMaterial.OPAQUE -> opaque(WindowMaterialReason.SYSTEM_OPAQUE)
        SystemWindowMaterial.UNKNOWN -> opaque(WindowMaterialReason.SYSTEM_UNKNOWN)
        SystemWindowMaterial.TRANSLUCENT -> translucent(WindowMaterialReason.SYSTEM_TRANSLUCENT)
    }
}
