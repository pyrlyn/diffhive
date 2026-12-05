package dev.pyrlyn.diffhive

import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.*

class LocalPreferencesTest {
    @Test fun appScopedRecordPersistsInIndependentStoreInstance() {
        val root = Preferences.userRoot()
        // A unique disposable test node, never the production preference path.
        val path = "/dev/pyrlyn/diffhive-test/${UUID.randomUUID()}"
        try {
            assertFalse(root.nodeExists(path))
            val store = PreferenceStore(root, path)
            assertEquals(ReviewViewPreferences(), store.read())
            assertFalse(root.nodeExists(path), "Read of absent record must not create a node")
            val expected = ReviewViewPreferences(ReviewViewMode.READER_ONLY, WindowMaterialPreference.TRANSLUCENT, true)
            store.write(expected)
            val independentReader = PreferenceStore(root, path)
            assertEquals(expected, independentReader.read())
        } finally {
            if (root.nodeExists(path)) root.node(path).removeNode()
            root.flush()
        }
    }
}
