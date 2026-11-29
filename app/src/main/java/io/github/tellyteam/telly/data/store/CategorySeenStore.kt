package io.github.tellyteam.telly.data.store

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What the user last looked at on Films and Series (see [io.github.tellyteam.telly.data.CategoryNews]):
 * per category the newest provider time seen, the same for Recently added, and the entry the page
 * was last on. Per provider, kept on this device only: a household is several people.
 */
@Serializable
data class CategorySeen(
    /** Category name → newest provider time seen (epoch seconds), or CategoryNews.APPEARED. */
    val seen: Map<String, Long> = emptyMap(),
    /** Recently added's own, across every category (0 until first set). */
    val recent: Long = 0,
    /** The rail entry the page was last on (see CatalogScreen's entry keys). */
    val last: String? = null,
)

class CategorySeenStore(private val context: Context, scope: String? = null) {
    private var prefs = open(scope)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Map<CategoryKind, CategorySeen>> = _state

    fun use(scope: String?) {
        prefs = open(scope)
        _state.value = load()
    }

    private fun open(scope: String?) = context.getSharedPreferences(Scoped.name(NAME, scope), Context.MODE_PRIVATE)

    operator fun get(kind: CategoryKind): CategorySeen = _state.value[kind] ?: CategorySeen()

    fun update(kind: CategoryKind, change: (CategorySeen) -> CategorySeen) {
        val before = get(kind)
        val after = change(before)
        if (after == before) return
        _state.value = _state.value + (kind to after)
        prefs.edit().putString(kind.wire, json.encodeToString(CategorySeen.serializer(), after)).apply()
    }

    private fun load(): Map<CategoryKind, CategorySeen> = CategoryKind.entries.mapNotNull { kind ->
        prefs.getString(kind.wire, null)?.let { runCatching { kind to json.decodeFromString(CategorySeen.serializer(), it) }.getOrNull() }
    }.toMap()

    companion object {
        const val NAME = "category_seen"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
