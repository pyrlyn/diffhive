package dev.pyrlyn.diffhive

import java.util.prefs.Preferences

/**
 * Small app-owned layout/appearance record. Never contains repo data or
 * secrets. Writes happen only after explicit preference actions. No OS-wide
 * theme/accessibility preference is modified.
 */
internal class PreferenceStore(private val root: Preferences, private val nodePath: String) {
    fun read(): ReviewViewPreferences {
        val raw = if (root.nodeExists(nodePath)) root.node(nodePath).get(KEY, null) else null
        return ReviewViewPreferencesCodec.decode(raw)
    }

    fun write(preferences: ReviewViewPreferences) {
        val node = root.node(nodePath)
        node.put(KEY, ReviewViewPreferencesCodec.encode(preferences))
        node.flush()
    }

    companion object {
        private const val KEY = "workspace-view-preferences"
    }
}

internal object LocalPreferences {
    private const val NODE = "/dev/pyrlyn/diffhive"

    fun read(): ReviewViewPreferences = PreferenceStore(Preferences.userRoot(), NODE).read()

    fun write(preferences: ReviewViewPreferences) = PreferenceStore(Preferences.userRoot(), NODE).write(preferences)
}
