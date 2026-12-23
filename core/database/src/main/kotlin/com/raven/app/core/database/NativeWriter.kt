package com.raven.app.core.database

import androidx.annotation.Keep
import androidx.sqlite.db.SupportSQLiteProgram
import androidx.sqlite.db.SupportSQLiteStatement
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.ensureActive

internal enum class Change(val operation: Int, val columns: Int) {
    RestoreShelf(510, 9),
    RestoreSmart(511, 8),
    RestorePage(512, 11),
    RestoreTime(513, 12),
    RestoreImage(514, 8),
    RestoreSubscription(515, 10),
    RestoreFollow(516, 11),
    RestoreSavedSearch(517, 12),
    RestoreTerm(518, 3),
    RestorePlayback(519, 9),
    RestoreReader(520, 26),
    RestoreTranslation(521, 6),
    RestoreFavorite(522, 8),
    DownloadPriorities(523, 3),
    DownloadGroups(524, 3),
    SaveWatch(550, 11),
    DeleteWatch(551, 2),
    DeleteWatchSite(552, 1),
    DeleteAllWatch(553, 0),
    SaveReading(554, 14),
    PruneReading(555, 2),
    DeleteReading(556, 2),
    DeleteWork(557, 2),
    DeleteReadingSite(558, 1),
    DeleteAllReading(559, 0),
    SaveFavorite(560, 8),
    ToggleFavorite(561, 8),
    DeleteFavorite(562, 3),
    DeleteFavoriteSite(563, 1),
    SaveLike(564, 9),
    ToggleLike(565, 9),
    DeleteLike(566, 2),
    DeleteLikeSite(567, 1),
    SavePosition(568, 7),
    DeletePosition(569, 1),
    DeletePositionSite(570, 1),
    DeleteAllPositions(571, 0),
    SaveSearch(572, 5),
    DeleteSearch(573, 3),
    DeleteSearchSite(574, 1),
    DeleteAllSearches(575, 0),
    DeleteQuery(576, 2),
    ProjectDownload(577, 27),
    RegroupDownload(578, 27),
    MergeDownload(579, 27),
    PinDownload(580, 2),
    DownloadStatus(581, 6),
    DownloadProgress(582, 7),
    DownloadPriority(583, 3),
    DownloadGroup(584, 3),
    DownloadPath(585, 4),
    DeleteDownload(586, 1),
    DeleteDownloadMedia(587, 2),
    DeleteDownloadStatus(588, 1),
    SaveTags(589, 5),
    PruneTags(590, 1),
    DeleteSiteTags(591, 1),
    DeleteAllTags(592, 0),
    AppendEvents(593, 4),
    ExpireEvents(594, 2),
    PruneEvents(595, 2),
    PruneBlocks(596, 2),
    Unblock(597, 1),
    EnsureShelf(598, 9),
    LinkChapters(599, 904),
    SaveShelf(600, 9),
    DeleteShelf(601, 1),
    AddShelfItem(602, 12),
    ToggleShelfItem(603, 12),
    DeleteShelfItem(604, 3),
    TouchShelf(605, 2),
    ResetShelfCover(606, 4),
    CompleteShelfItem(607, 5),
    PositionShelfItem(608, 4),
    SaveSmart(609, 8),
    DeleteSmart(610, 1),
    SavePage(611, 11),
    DeletePage(612, 1),
    DeleteMediaPages(613, 2),
    SaveTime(614, 12),
    DeleteTime(615, 1),
    DeleteMediaTimes(616, 2),
    SaveImage(617, 8),
    DeleteImage(618, 1),
    DeleteAllImages(619, 0),
    MergeInbox(620, 9),
    PruneInbox(621, 1),
    SetRead(622, 2),
    ReadAll(623, 0),
    ReadKind(624, 1),
    ReadSource(625, 2),
    DeleteInbox(626, 1),
    DeleteSource(627, 2),
    DismissInbox(628, 6),
    ClearDismissals(629, 2),
    SaveSubscription(630, 10),
    DeleteSubscription(631, 3),
    LabelSubscription(632, 4),
    PositionSubscription(633, 4),
    DeleteSubscriptions(634, 1),
    UpdateSchedule(635, 6),
    SaveSavedSearch(636, 12),
    NameSearch(637, 2),
    CheckSearch(638, 2),
    RemoveSearch(639, 1),
    SaveFollow(640, 11),
    RemoveFollow(641, 2),
    AutoDownload(642, 3),
    MarkSeen(643, 3),
    SavePlayback(644, 9),
    DeletePlayback(645, 1),
    SaveReader(646, 26),
    DeleteReader(647, 2),
    SaveAnnotation(648, 14),
    DeleteAnnotation(649, 1),
    SaveSession(650, 7),
    RestoreWatch(651, 10),
    RestoreItem(652, 13),
    RestoreInbox(653, 9),
    RestoreSearch(654, 4),
    SaveTerm(655, 3),
    SaveTranslation(656, 6),
    ClearItems(657, 0),
    ClearShelves(658, 0),
    ClearSmart(659, 0),
    ClearPages(660, 0),
    ClearTimes(661, 0),
    ClearSubscriptions(662, 0),
    ClearSeries(663, 0),
    ClearSaved(664, 0),
    ClearInbox(665, 0),
    ClearTerms(666, 0),
    ClearPlayback(667, 0),
    ClearReaders(668, 0),
    RemoveTranslations(669, 1),
    ClearAnnotations(670, 0),
    ClearSessions(671, 0),
    RestoreReading(672, 14),
    PutJournal(673, 4),
    ClearJournal(674, 1),
    SaveNovel(675, 12),
    DeleteNovel(676, 2),
    SeedNovel(677, 12),
    AddFolder(678, 5),
    RenameFolder(679, 3),
    DeleteFolder(680, 1),
    MoveFolder(681, 3),
    AddMembership(682, 5),
    DeleteMembership(683, 4),
    UnassignItem(684, 3),
    SaveAuthorOverride(685, 4),
    ClearAuthorOverride(686, 2),
    ClearAuthorOverrides(687, 1),
    SaveTagOverride(688, 4),
    ClearTagOverride(689, 2),
    ClearTagOverrides(690, 1),
    SaveRule(691, 7),
    DeleteRule(692, 2),
    DeleteSiteRules(693, 1),
    DeleteRules(694, 0),
    DeleteTranslation(695, 3),
    ImportTranslations(696, 6),
    SaveLocalMetadata(697, 8),
    DeleteLocalMetadata(698, 1),
    DeleteMediaFavorites(699, 2),
    DeleteMediaImages(700, 2),
    DeleteMediaShelves(701, 2),
}

/**
 * A synchronous JNI call on the current Room transaction thread. A callback failure
 * must escape to Room and roll back the entire batch, even on its first row.
 */
@Keep
internal class NativeWriter(private val bindAndExecute: (String, Int, Int) -> Int) {
    private var started = false

    private external fun mutateV1(operation: Int, columns: Int, rows: Int): Int

    @Suppress("unused") // Called by database/mutations.rs
    private fun execute(sql: String, row: Int, columns: Int): Int {
        started = true
        return bindAndExecute(sql, row, columns)
    }

    fun run(change: Change, columns: Int, rows: Int): Int? {
        require(rows > 0)
        require(
            when (change) {
                Change.LinkChapters -> columns in 5..change.columns
                else -> columns == change.columns
            },
        )
        if (!RustParsers.available) return null
        val result = try {
            mutateV1(change.operation, columns, rows)
        } catch (missing: UnsatisfiedLinkError) {
            if (started) throw missing
            RavenLog.w("NativeWriter", "Native SQLite entry point unavailable", missing)
            return null
        }
        check(result >= 0 && started) { "Invalid native transaction for ${change.name}" }
        return result
    }
}

internal suspend fun DatabaseTransactionRunner?.write(change: Change, vararg args: Any?): Int? =
    writeBatch(change, listOf(args))

/**
 * Returns the runner itself when the native SQLite layer is available, enabling
 * runner-agnostic write/read dispatch. Previously gated to [RoomTransactionRunner];
 * now supports [RustConnectionTransactionRunner] for P4 cutover.
 */
internal val DatabaseTransactionRunner?.nativeRoom: DatabaseTransactionRunner?
    get() = this?.takeIf { RustParsers.available }

/** Rust chooses the parameter span. Bind directly to Room's prepared statement without flattening rows. */
internal fun List<Array<out Any?>>.bindStatement(statement: SupportSQLiteProgram, row: Int, count: Int) {
    require(row in indices && count >= 0)
    val width = this[row].size
    val batchSize = if (count <= width) 1 else {
        require(width > 0 && count <= 900 && count % width == 0 && count / width <= size - row)
        count / width
    }
    val columns = minOf(width, count)
    var slot = 1
    for (index in row until row + batchSize) {
        val values = this[index]
        require(values.size == width)
        for (column in 0 until columns) {
            when (val value = values[column]) {
                null -> statement.bindNull(slot)
                is String -> statement.bindString(slot, value)
                is Long -> statement.bindLong(slot, value)
                is Int -> statement.bindLong(slot, value.toLong())
                is Boolean -> statement.bindLong(slot, if (value) 1L else 0L)
                is Double -> statement.bindDouble(slot, value)
                is Float -> statement.bindDouble(slot, value.toDouble())
                is ByteArray -> statement.bindBlob(slot, value)
                is Short -> statement.bindLong(slot, value.toLong())
                is Byte -> statement.bindLong(slot, value.toLong())
                else -> throw IllegalArgumentException("Unsupported SQLite binding type at slot $slot")
            }
            slot++
        }
    }
}

/** Flattens the bounded span into positional values for [NativeSqliteConnection.execute]. */
internal fun List<Array<out Any?>>.bindValues(row: Int, count: Int): List<Any?> {
    require(row in indices && count >= 0)
    val width = this[row].size
    val batchSize = if (count <= width) 1 else {
        require(width > 0 && count <= 900 && count % width == 0 && count / width <= size - row)
        count / width
    }
    val columns = minOf(width, count)
    val values = ArrayList<Any?>(batchSize * columns)
    for (index in row until row + batchSize) {
        val rowValues = this[index]
        require(rowValues.size == width)
        for (column in 0 until columns) {
            values += when (val value = rowValues[column]) {
                null -> null
                is String -> value
                is Long -> value
                is Int -> value.toLong()
                is Boolean -> if (value) 1L else 0L
                is Double -> value
                is Float -> value.toDouble()
                is ByteArray -> value
                is Short -> value.toLong()
                is Byte -> value.toLong()
                else -> throw IllegalArgumentException("Unsupported SQLite binding type at slot ${values.size + 1}")
            }
        }
    }
    return values
}

internal suspend fun DatabaseTransactionRunner?.insert(change: Change, args: Array<Any?>): Long? {
    require(change == Change.SaveAnnotation || change == Change.SaveSession)
    var id: Long? = null
    writeBatch(change, listOf(args)) { id = it } ?: return null
    return checkNotNull(id)
}

internal suspend fun DatabaseTransactionRunner?.writeBatch(
    change: Change,
    rows: List<Array<out Any?>>,
    inserted: ((Long) -> Unit)? = null,
): Int? {
    // The cutover runner must never hand a write back to the caller for a Room DAO fallback;
    // it fails inside writeBatchThroughConnection instead of returning null.
    if (this !is RustConnectionTransactionRunner && !RustParsers.available) return null
    if (rows.isEmpty()) return 0
    val width = rows.first().size
    require(rows.all { it.size == width })
    // Rust binds the last timestamp once for the entire UPDATE. Group changes
    // bind the first name once as well. Reject accidental mixed batches.
    if (change == Change.DownloadPriorities || change == Change.DownloadGroups) {
        require(width == 3 && rows.all { it[2] == rows.first()[2] })
        if (change == Change.DownloadGroups) require(rows.all { it[1] == rows.first()[1] })
    }
    return when (this) {
        is RoomTransactionRunner -> writeBatchThroughRoom(change, rows, width, inserted)
        is RustConnectionTransactionRunner -> writeBatchThroughConnection(change, rows, width, inserted)
        else -> null
    }
}

private suspend fun RoomTransactionRunner.writeBatchThroughRoom(
    change: Change,
    rows: List<Array<out Any?>>,
    width: Int,
    inserted: ((Long) -> Unit)?,
): Int? = onWriter(bulk = false) { context ->
    val db = database.openHelper.writableDatabase
    val statements = mutableMapOf<String, SupportSQLiteStatement>()
    try {
        val writer = NativeWriter { sql, row, count ->
            context.ensureActive()
            val statement = statements.getOrPut(sql) { db.compileStatement(sql) }
            rows.bindStatement(statement, row, count)
            if (inserted == null) statement.executeUpdateDelete() else {
                val id = statement.executeInsert()
                check(id > 0) { "Insert did not return a valid row ID" }
                inserted(id)
                1
            }
        }
        writer.run(change, width, rows.size).also { context.ensureActive() }
    } finally {
        statements.values.forEach { it.close() }
    }
}?.getOrThrow()

/**
 * P4 step 3 cutover: runs the Rust-selected mutation SQL on the Rust-owned SQLite connection
 * ([NativeSqliteConnection.execute]) instead of Room's prepared statement, so a repository
 * write performs zero JVM/Room write attempts.
 */
private suspend fun RustConnectionTransactionRunner.writeBatchThroughConnection(
    change: Change,
    rows: List<Array<out Any?>>,
    width: Int,
    inserted: ((Long) -> Unit)?,
): Int = invoke {
    val writer = NativeWriter { sql, row, count ->
        val affected = connection.execute(sql, rows.bindValues(row, count))
        if (inserted == null) {
            affected
        } else {
            val id = connection.query("SELECT last_insert_rowid()").single().single() as Long
            check(id > 0) { "Insert did not return a valid row ID" }
            inserted(id)
            1
        }
    }
    checkNotNull(writer.run(change, width, rows.size)) {
        "Rust writer unavailable after cutover; refusing Room fallback for ${change.name}"
    }
}
