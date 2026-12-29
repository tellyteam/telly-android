package io.github.tellyteam.telly.data.store

import io.github.tellyteam.telly.data.store.LastWatchedStore.Companion.MAX_LIVE
import io.github.tellyteam.telly.data.store.LastWatchedStore.Item
import io.github.tellyteam.telly.data.store.LastWatchedStore.LastWatched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LastWatchedTrimTest {
    private fun entry(size: Int, index: Int, live: Boolean = true) =
        LastWatched("Live TV", live, index, List(size) { Item("$it", "Channel $it", "All", null, "http://x/live/u/p/$it.ts") })

    @Test
    fun `a long live list keeps only the channels around the one watched`() {
        for (index in listOf(0, 50, 20_000, 39_950, 39_999)) {
            val trimmed = entry(40_000, index).trimmed()
            assertEquals(MAX_LIVE, trimmed.items.size)
            assertEquals("$index", trimmed.current.id)
        }
        // In the middle there are channels to change to either way.
        assertEquals(MAX_LIVE / 2, entry(40_000, 20_000).trimmed().index)
    }

    @Test
    fun `an index outside the list stays on its nearest channel`() {
        assertEquals("999", entry(1_000, 5_000).trimmed().current.id)
    }

    @Test
    fun `short lists and long seasons are left alone`() {
        entry(MAX_LIVE, 3).let { assertSame(it, it.trimmed()) }
        entry(1_000, 900, live = false).let { assertSame(it, it.trimmed()) }
    }
}
