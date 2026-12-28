package com.arnav.nook.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface IdentityDao {
    @Query("SELECT * FROM identity WHERE id = 0")
    suspend fun get(): IdentityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(identity: IdentityEntity)
}

@Dao
interface PeerDao {
    @Query("SELECT * FROM peer WHERE id = 0")
    suspend fun get(): PeerEntity?

    @Query("SELECT * FROM peer WHERE id = 0")
    fun observe(): Flow<PeerEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(peer: PeerEntity)

    @Query("UPDATE peer SET lastRelayId = :relayId WHERE id = 0")
    suspend fun setLastRelayId(relayId: String)

    @Query("UPDATE peer SET name = :name WHERE id = 0")
    suspend fun rename(name: String)

    @Query("UPDATE peer SET disappearSeconds = :seconds WHERE id = 0")
    suspend fun setDisappear(seconds: Long)
}

@Dao
interface MessageDao {
    /** The chat: everything except messages still waiting for their scheduled time. */
    @Query("SELECT * FROM messages WHERE status != ${MessageEntity.SCHEDULED} ORDER BY localAt ASC, seq ASC")
    fun observeChat(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE status = ${MessageEntity.SCHEDULED} ORDER BY scheduledAt ASC")
    fun observeScheduled(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE starred = 1 AND deleted = 0 ORDER BY localAt DESC")
    fun observeStarred(): Flow<List<MessageEntity>>

    @Query(
        "SELECT * FROM messages WHERE deleted = 0 AND system = 0 AND status != ${MessageEntity.SCHEDULED} " +
            "AND body LIKE '%' || :query || '%' ESCAPE '\\' ORDER BY localAt DESC LIMIT 200"
    )
    suspend fun search(query: String): List<MessageEntity>

    /** Keyboard stickers and GIFs (sent or received) whose file is on this phone, for the sticker panel. */
    @Query(
        "SELECT * FROM messages WHERE (isPhoto = 1 OR mediaKind = ${MessageEntity.KIND_PHOTO}) AND viewOnce = 0 " +
            "AND deleted = 0 AND mediaFile IS NOT NULL AND mediaMime IN ('image/gif', 'image/webp', 'image/png') ORDER BY localAt ASC",
    )
    fun observeKeyboardImages(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE status != ${MessageEntity.SCHEDULED} ORDER BY localAt ASC, seq ASC")
    suspend fun all(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: String): MessageEntity?

    /** Returns -1 when a message with the same id already exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(message: MessageEntity): Long

    @Update
    suspend fun update(message: MessageEntity)

    @Query("UPDATE messages SET status = ${MessageEntity.SENT}, postedAt = :now WHERE id = :id AND status = ${MessageEntity.PENDING}")
    suspend fun markPosted(id: String, now: Long)

    /** Their phone has it. Leaves messages alone that are already marked read. */
    @Query(
        "UPDATE messages SET status = ${MessageEntity.DELIVERED}, deliveredAt = :now, postedAt = COALESCE(postedAt, :now) " +
            "WHERE id = :id AND outgoing = 1 AND status IN (${MessageEntity.PENDING}, ${MessageEntity.SENT})",
    )
    suspend fun markDelivered(id: String, now: Long)

    @Query(
        "UPDATE messages SET status = ${MessageEntity.SEEN}, seenAt = :now " +
            "WHERE outgoing = 1 AND status IN (${MessageEntity.SENT}, ${MessageEntity.DELIVERED}) AND sentAt <= :upTo",
    )
    suspend fun markSeenUpTo(upTo: Long, now: Long)

    /** The same, but not for messages their phone hasn't confirmed: they can't have read those. */
    @Query(
        "UPDATE messages SET status = ${MessageEntity.SEEN}, seenAt = :now " +
            "WHERE outgoing = 1 AND status IN (${MessageEntity.SENT}, ${MessageEntity.DELIVERED}) AND sentAt <= :upTo " +
            "AND id NOT IN (SELECT messageId FROM outbox WHERE messageId IS NOT NULL)",
    )
    suspend fun markDeliveredSeenUpTo(upTo: Long, now: Long)

    @Query("SELECT MAX(sentAt) FROM messages WHERE outgoing = 0 AND status = ${MessageEntity.UNREAD}")
    suspend fun newestUnreadSentAt(): Long?

    @Query("UPDATE messages SET status = ${MessageEntity.READ}, readAt = :now WHERE outgoing = 0 AND status = ${MessageEntity.UNREAD}")
    suspend fun markAllRead(now: Long)

    @Query("SELECT COUNT(*) FROM messages WHERE outgoing = 0 AND status = ${MessageEntity.UNREAD}")
    suspend fun unreadCount(): Int

    @Query("SELECT * FROM messages WHERE outgoing = 0 AND status = ${MessageEntity.UNREAD} AND deleted = 0 ORDER BY localAt ASC")
    suspend fun unreadMessages(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE status = ${MessageEntity.SCHEDULED} AND scheduledAt <= :now ORDER BY scheduledAt ASC")
    suspend fun dueScheduled(now: Long): List<MessageEntity>

    @Query("SELECT MIN(scheduledAt) FROM messages WHERE status = ${MessageEntity.SCHEDULED}")
    suspend fun nextScheduledAt(): Long?

    @Query("SELECT * FROM messages WHERE (isPhoto = 1 OR mediaKind != 0) AND outgoing = 1 AND mediaState = ${MessageEntity.MEDIA_UPLOADING} ORDER BY seq ASC")
    suspend fun pendingUploads(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE (isPhoto = 1 OR mediaKind != 0) AND outgoing = 0 AND mediaState = ${MessageEntity.MEDIA_DOWNLOADING} ORDER BY seq ASC")
    suspend fun pendingDownloads(): List<MessageEntity>

    @Query("SELECT mediaFile FROM messages WHERE expireAt IS NOT NULL AND expireAt <= :now AND mediaFile IS NOT NULL")
    suspend fun expiredMediaFiles(now: Long): List<String>

    @Query("SELECT mediaFile FROM messages WHERE mediaFile IS NOT NULL")
    suspend fun allMediaFiles(): List<String>

    /** A message whose media lives in [name], to borrow its key (identical photos share one file). */
    @Query("SELECT * FROM messages WHERE mediaFile = :name AND mediaKey IS NOT NULL LIMIT 1")
    suspend fun firstUsingFile(name: String): MessageEntity?

    /** Downloaded or sent photos and videos still in a file of their own (from before files were shared). */
    @Query(
        "SELECT * FROM messages WHERE mediaFile IS NOT NULL AND mediaKey IS NOT NULL AND viewOnce = 0 AND deleted = 0 " +
            "AND mediaState = ${MessageEntity.MEDIA_READY} AND mediaFile NOT LIKE 'c-%'",
    )
    suspend fun unsharedMedia(): List<MessageEntity>

    @Query("UPDATE messages SET mediaFile = :file, mediaKey = :key WHERE id = :id AND mediaFile = :oldFile")
    suspend fun moveMediaFile(id: String, oldFile: String, file: String, key: ByteArray): Int

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM messages WHERE expireAt IS NOT NULL AND expireAt <= :now")
    suspend fun deleteExpired(now: Long): Int

    @Query("DELETE FROM messages")
    suspend fun deleteAll()
}

@Dao
interface OutboxDao {
    @Insert
    suspend fun add(item: OutboxEntity): Long

    /** The next envelope to post: a new one, or one the main relay took at or before [relayedBefore]. */
    @Query("SELECT * FROM outbox WHERE relayAt IS NULL OR relayAt <= :relayedBefore ORDER BY seq ASC LIMIT 1")
    suspend fun first(relayedBefore: Long): OutboxEntity?

    /** Like [first], but passes over envelopes the laptop took after [heldSince]: those can still be confirmed. */
    @Query(
        "SELECT * FROM outbox WHERE (laptopAt IS NULL OR laptopAt <= :heldSince) " +
            "AND (relayAt IS NULL OR relayAt <= :relayedBefore) ORDER BY seq ASC LIMIT 1",
    )
    suspend fun firstNotHeld(heldSince: Long, relayedBefore: Long): OutboxEntity?

    /** Everything the other phone could confirm: chat messages, and whatever the laptop took. */
    @Query("SELECT * FROM outbox WHERE messageId IS NOT NULL OR laptopAt IS NOT NULL ORDER BY seq ASC")
    suspend fun unconfirmed(): List<OutboxEntity>

    /** The main relay took it. It no longer counts as waiting on the laptop. */
    @Query("UPDATE outbox SET relayAt = :now, laptopAt = NULL WHERE seq = :seq")
    suspend fun markRelayed(seq: Long, now: Long)

    @Query("DELETE FROM outbox WHERE relayAt IS NOT NULL AND messageId = :messageId")
    suspend fun removeRelayed(messageId: String)

    /** Stops waiting for messages up to [upTo], for a phone whose Nook doesn't confirm them. */
    @Query("DELETE FROM outbox WHERE relayAt IS NOT NULL AND messageId IN (SELECT id FROM messages WHERE sentAt <= :upTo)")
    suspend fun removeRelayedUpTo(upTo: Long)

    /** Gives up on messages first posted before [postedBefore], and on ones no longer on this phone. */
    @Query(
        "DELETE FROM outbox WHERE relayAt IS NOT NULL AND messageId NOT IN " +
            "(SELECT id FROM messages WHERE postedAt IS NULL OR postedAt > :postedBefore)",
    )
    suspend fun pruneRelayed(postedBefore: Long)

    @Query("SELECT MIN(laptopAt) FROM outbox")
    suspend fun oldestHeldAt(): Long?

    @Query("UPDATE outbox SET laptopAt = :now WHERE seq = :seq")
    suspend fun markHeld(seq: Long, now: Long)

    @Query("SELECT COUNT(*) FROM outbox")
    suspend fun count(): Int

    @Query("DELETE FROM outbox")
    suspend fun clear()

    @Query("DELETE FROM outbox WHERE seq = :seq")
    suspend fun remove(seq: Long)
}
