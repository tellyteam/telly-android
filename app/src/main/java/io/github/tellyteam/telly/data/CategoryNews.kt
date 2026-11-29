package io.github.tellyteam.telly.data

import io.github.tellyteam.telly.data.store.CategorySeen

/**
 * What's new in each film or series category since the user last looked. Each category keeps one
 * number: the newest provider time (`added` for films, `last_modified` for series, epoch seconds)
 * it held when last looked at. A title is new if the provider added it after that. Provider
 * times only, so a TV's clock can't upset it. Kept free of Android so it's unit-tested.
 */
object CategoryNews {
    /** A category that turned up after the first look: shown with a dot, not a count of everything in it. */
    const val APPEARED = -1L

    /** The newest time among [items] (0 when none has one). */
    fun <T> newest(items: List<T>, added: (T) -> Long): Long = items.maxOfOrNull(added)?.coerceAtLeast(0) ?: 0

    /** Whether something added at [added] is new against [seen] (null: never looked; [APPEARED]: new category). */
    fun isNew(added: Long, seen: Long?): Boolean = seen != null && seen >= 0 && added > seen

    /** How many of [items] are new against [seen]. */
    fun <T> count(items: List<T>, added: (T) -> Long, seen: Long?): Int =
        if (seen == null || seen < 0) 0 else items.count { added(it) > seen }

    /**
     * [seen] with every category in [groups] it doesn't know yet. The first time ([seen] empty),
     * each is marked seen as it stands, so day one shows no counts; after that, a category the
     * provider adds is marked [APPEARED].
     */
    fun <T> baseline(groups: List<Pair<String, List<T>>>, added: (T) -> Long, seen: Map<String, Long>): Map<String, Long> {
        val first = seen.isEmpty()
        val missing = groups.filter { it.first !in seen }
        if (missing.isEmpty()) return seen
        return seen + missing.associate { (name, items) -> name to if (first) newest(items, added) else APPEARED }
    }

    /** [seen] after [baseline], with Recently added's own set the first time too. */
    fun <T> baselined(seen: CategorySeen, groups: List<Pair<String, List<T>>>, added: (T) -> Long) = seen.copy(
        seen = baseline(groups, added, seen.seen),
        recent = if (seen.recent > 0) seen.recent else groups.maxOfOrNull { newest(it.second, added) } ?: 0,
    )

    /**
     * What "looked at" saves for a category: the newest it holds, never less than before (a
     * provider can drop its newest title).
     */
    fun <T> looked(items: List<T>, added: (T) -> Long, before: Long?): Long = maxOf(newest(items, added), before ?: 0)

    /** The newest [limit] of [items] that have a time, newest first; the same title once. */
    fun <T> recent(items: Sequence<T>, added: (T) -> Long, key: (T) -> String, limit: Int): List<T> =
        items.filter { added(it) > 0 }.distinctBy(key).sortedByDescending(added).take(limit).toList()
}
