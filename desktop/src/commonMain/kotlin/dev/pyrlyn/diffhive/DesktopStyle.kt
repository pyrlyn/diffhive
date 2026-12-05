package dev.pyrlyn.diffhive

enum class DesktopHost {
    MACOS, WINDOWS, LINUX, OTHER;

    companion object {
        fun fromOsName(name: String): DesktopHost {
            val normalized = name.lowercase()
            return when {
                normalized == "darwin" || normalized.startsWith("mac") -> MACOS
                normalized.startsWith("win") -> WINDOWS
                normalized.startsWith("linux") -> LINUX
                else -> OTHER
            }
        }
    }
}

/** Semantic tokens, not a claim that Compose controls are native OS widgets. */
data class WorkspaceStyle(
    val canvas: Long,
    val panel: Long,
    val rail: Long,
    val text: Long,
    val muted: Long,
    val border: Long,
    val accent: Long,
    val selected: Long,
    val corner: Int,
    val edge: Int,
    val gap: Int,
) {
    companion object {
        fun forHost(host: DesktopHost): WorkspaceStyle = when (host) {
            DesktopHost.MACOS -> WorkspaceStyle(
                0xFFF2F3F7, 0xFFFFFFFF, 0xFFF6F7FA, 0xFF172033, 0xFF586174,
                0xFFDDE1E8, 0xFF2F6BFF, 0xFFE7EEFF, 14, 12, 8,
            )
            DesktopHost.WINDOWS -> WorkspaceStyle(
                0xFFF3F3F3, 0xFFFFFFFF, 0xFFF8F8F8, 0xFF1B1B1B, 0xFF505050,
                0xFFD1D1D1, 0xFF005FB8, 0xFFE5F0FA, 6, 8, 6,
            )
            DesktopHost.LINUX, DesktopHost.OTHER -> WorkspaceStyle(
                0xFFF1F2F3, 0xFFFFFFFF, 0xFFF7F8F9, 0xFF22252A, 0xFF555C65,
                0xFFD0D4D9, 0xFF245EA6, 0xFFE4EDF7, 8, 8, 6,
            )
        }
    }
}

enum class WorkbenchLayout {
    FULL, COMPACT, FOCUSED;

    companion object {
        fun forWidth(widthDp: Int): WorkbenchLayout = when {
            widthDp >= 1120 -> FULL
            widthDp >= 760 -> COMPACT
            else -> FOCUSED
        }
    }
}

/** Never requires a bundled proprietary font; a null result uses the platform resolver. */
fun preferredUiFont(host: DesktopHost, installed: Collection<String>): String? {
    val candidates = when (host) {
        DesktopHost.MACOS -> listOf("SF Pro Text", "SF Pro")
        DesktopHost.WINDOWS -> listOf("Segoe UI Variable Text", "Segoe UI Variable", "Segoe UI")
        DesktopHost.LINUX -> listOf("Cantarell") // GNOME if available, otherwise fontconfig / OS default
        DesktopHost.OTHER -> emptyList()
    }
    return candidates.firstNotNullOfOrNull { candidate -> installed.firstOrNull { it.equals(candidate, ignoreCase = true) } }
}
