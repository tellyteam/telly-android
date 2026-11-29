package io.github.tellyteam.telly.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryNewsTest {
    private data class T(val id: String, val added: Long)
    private val added = { t: T -> t.added }
    private val cinema = "Cinema" to listOf(T("a", 100), T("b", 300), T("c", 0))
    private val dramas = "Dramas" to listOf(T("d", 50))

    @Test
    fun `the first look marks everything seen as it stands, so day one shows no counts`() {
        val seen = CategoryNews.baseline(listOf(cinema, dramas), added, emptyMap())
        assertEquals(mapOf("Cinema" to 300L, "Dramas" to 50L), seen)
        assertEquals(0, CategoryNews.count(cinema.second, added, seen["Cinema"]))
    }

    @Test
    fun `a category the provider adds later gets a dot, not a count of everything in it`() {
        val seen = CategoryNews.baseline(listOf(cinema, dramas, "Christmas" to listOf(T("x", 900))), added, mapOf("Cinema" to 300L, "Dramas" to 50L))
        assertEquals(CategoryNews.APPEARED, seen["Christmas"])
        assertEquals(0, CategoryNews.count(listOf(T("x", 900)), added, seen["Christmas"]))
        assertFalse(CategoryNews.isNew(900, seen["Christmas"]))
    }

    @Test
    fun `counts titles added after the last look, by provider time`() {
        val items = cinema.second + T("e", 301) + T("f", 400)
        assertEquals(2, CategoryNews.count(items, added, 300))
        assertTrue(CategoryNews.isNew(301, 300))
        assertFalse(CategoryNews.isNew(300, 300))
        assertFalse(CategoryNews.isNew(500, null))
    }

    @Test
    fun `looking saves the newest held, never going backwards when a provider drops a title`() {
        assertEquals(400, CategoryNews.looked(listOf(T("a", 400)), added, 300))
        assertEquals(300, CategoryNews.looked(listOf(T("a", 100)), added, 300))
        assertEquals(100, CategoryNews.looked(listOf(T("a", 100)), added, CategoryNews.APPEARED))
    }

    @Test
    fun `recently added is newest first, each title once, untimed ones left out`() {
        val all = sequenceOf(T("a", 1), T("b", 5), T("a", 1), T("c", 0), T("d", 3))
        assertEquals(listOf("b", "d", "a"), CategoryNews.recent(all, added, { it.id }, 10).map { it.id })
        assertEquals(listOf("b"), CategoryNews.recent(all, added, { it.id }, 1).map { it.id })
    }
}
