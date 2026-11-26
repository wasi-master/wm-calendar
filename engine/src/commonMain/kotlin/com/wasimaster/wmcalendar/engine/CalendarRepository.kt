package com.wasimaster.wmcalendar.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/** A change that can be taken back, as one step. */
data class UndoToken(val group: Long, val label: String)

/** One entry of an event's history. */
data class HistoryEntry(
    val at: Instant,
    val actor: String,
    val op: String,
    val before: Item?,
    val after: Item?,
    val group: Long,
    val undone: Boolean,
)

/**
 * Everything the screens read and change. The UI holds no other way to the store, so every
 * change passes through one place that journals it and can take it back.
 */
interface CalendarRepository {
    val accounts: StateFlow<List<Account>>
    val collections: StateFlow<List<Collection>>

    /** Bumps on every committed change, for anything that must redraw. */
    val changes: StateFlow<Long>

    /** The occurrences touching [range], seen from [zone], from visible calendars. */
    fun instances(range: DayRange, zone: TimeZone): Flow<List<Instance>>

    /** Counts and colours per day, cheaper than [instances] for a year at a time. */
    fun digests(range: DayRange, zone: TimeZone): Flow<List<DayDigest>>

    suspend fun item(id: Long): Item?

    /** A series' master and its changed occurrences. */
    suspend fun series(masterId: Long): Pair<Item, List<Item>>?

    suspend fun collection(id: Long): Collection?

    /** A new one-off or series. */
    suspend fun create(item: Item, actor: String = "you"): Pair<Long, UndoToken>

    /** Plans a change to [occurrence] of [masterId] so the caller can show what it will do. */
    suspend fun previewEdit(masterId: Long, occurrence: LocalDateTime, edited: Item, scope: EditScope): EditPreview

    suspend fun edit(masterId: Long, occurrence: LocalDateTime, edited: Item, scope: EditScope, actor: String = "you"): UndoToken

    suspend fun previewDelete(masterId: Long, occurrence: LocalDateTime, scope: EditScope): EditPreview

    suspend fun delete(masterId: Long, occurrence: LocalDateTime, scope: EditScope, actor: String = "you"): UndoToken

    /** Copies an event into [collectionId] (or its own calendar) as a new one. */
    suspend fun duplicate(masterId: Long, collectionId: Long? = null, actor: String = "you"): Pair<Long, UndoToken>

    /** Moves a whole event and its series to another calendar. */
    suspend fun move(masterId: Long, collectionId: Long, actor: String = "you"): UndoToken

    suspend fun undo(token: UndoToken): UndoToken?

    /** The most recent change still undoable, for an "Undo last change" item. */
    suspend fun lastUndoable(): UndoToken?

    suspend fun history(uid: String): List<HistoryEntry>

    fun search(query: String, zone: TimeZone, limit: Int = 200): Flow<List<Instance>>

    suspend fun saveCollection(collection: Collection, actor: String = "you"): Long

    suspend fun deleteCollection(id: Long, actor: String = "you"): UndoToken

    suspend fun setVisible(id: Long, visible: Boolean)
}
