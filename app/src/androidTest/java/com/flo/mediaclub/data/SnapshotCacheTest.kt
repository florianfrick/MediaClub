package com.flo.mediaclub.data

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SnapshotCacheTest {
    @Test
    fun shared_prefs_cache_round_trips_scopes_by_owner_and_clears() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cache = SharedPrefsSnapshotCache(context)
        cache.clear()
        try {
            cache.write("owner-a", "library:club-1", """{"club":{"id":"club-1"}}""")
            cache.write("owner-b", "library:club-1", """{"other":true}""")
            assertEquals("""{"club":{"id":"club-1"}}""", cache.read("owner-a", "library:club-1"))
            assertEquals("""{"other":true}""", cache.read("owner-b", "library:club-1"))
            assertNull(cache.read("owner-a", "library:club-2"))

            val reopened = SharedPrefsSnapshotCache(context)
            assertEquals("""{"other":true}""", reopened.read("owner-b", "library:club-1"))

            reopened.remove("owner-a", "library:club-1")
            assertNull(cache.read("owner-a", "library:club-1"))
            assertEquals("""{"other":true}""", cache.read("owner-b", "library:club-1"))

            reopened.clear()
            assertNull(cache.read("owner-b", "library:club-1"))
        } finally {
            cache.clear()
        }
    }
}
