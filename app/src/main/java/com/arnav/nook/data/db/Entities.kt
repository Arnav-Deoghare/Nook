package com.arnav.nook.data.db

import androidx.room.ColumnInfo
import com.arnav.nook.chat.InstagramLink
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** This phone's own key pair. Always a single row with id 0. */
@Entity(tableName = "identity")
class IdentityEntity(
    @PrimaryKey val id: Int = 0,
    val privateKey: ByteArray,
    val publicKey: ByteArray,
)

/** The one person this phone is paired with, plus the live ratchet state. Single row, id 0. */
@Entity(tableName = "peer")
class PeerEntity(
    @PrimaryKey val id: Int = 0,
    val name: String,
    val publicKey: ByteArray,
    val safetyCode: String,
    val inboxTopic: String,
    val outboxTopic: String,
    val sendChain: ByteArray,
    val sendCounter: Long,
    val recvChain: ByteArray,
    val recvCounter: Long,
    val skipped: ByteArray,
    /** ntfy id of the last relay event handled, so a reconnect resumes exactly where it left off. */
    val lastRelayId: String?,
    val pairedAt: Long,
    /** Disappearing-messages timer shared by both phones, in seconds. 0 means off. */
    val disappearSeconds: Long = 0,
)

@Entity(
    tableName = "messages",
    indices = [Index(value = ["id"], unique = true), Index(value = ["expireAt"]), Index(value = ["scheduledAt"])],
)
class MessageEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    /** Random id chosen by the sender; also used for de-duplication. */
    val id: String,
    val outgoing: Boolean,
    val body: String,
    /** Sender's clock, shown under the bubble. */
    val sentAt: Long,
    /** This phone's clock when the message was written or received; used for ordering. */
    val localAt: Long,
    val status: Int,
    /** Id of the message this one replies to. */
    val replyTo: String? = null,
    val edited: Boolean = false,
    /** Deleted for both phones: the bubble stays as "Message deleted". */
    val deleted: Boolean = false,
    /** Local only. */
    val starred: Boolean = false,
    val myReaction: String? = null,
    val theirReaction: String? = null,
    /** When a disappearing message is removed from this phone. */
    val expireAt: Long? = null,
    /** For [SCHEDULED] messages: when to send. */
    val scheduledAt: Long? = null,
    /** A centred notice such as "Disappearing messages set to 24 hours", not a chat bubble. */
    val system: Boolean = false,

    // ---- Photos (added in database version 3). [body] is the caption. ----
    @ColumnInfo(defaultValue = "0") val isPhoto: Boolean = false,
    @ColumnInfo(defaultValue = "0") val viewOnce: Boolean = false,
    /** A view-once photo has been opened (by them, for mine; by me, for theirs). */
    @ColumnInfo(defaultValue = "0") val opened: Boolean = false,
    @ColumnInfo(defaultValue = "0") val mediaState: Int = MEDIA_NONE,
    /** Where the relay keeps the encrypted file. */
    val mediaUrl: String? = null,
    /** The photo's own key. Lives only in this encrypted database and inside encrypted messages. */
    val mediaKey: ByteArray? = null,
    /** SHA-256 of the encrypted file, so a swapped file is caught before decrypting. */
    val mediaHash: String? = null,
    /** Name of the encrypted file in this app's private media folder. */
    val mediaFile: String? = null,
    @ColumnInfo(defaultValue = "0") val mediaWidth: Int = 0,
    @ColumnInfo(defaultValue = "0") val mediaHeight: Int = 0,
    /** Tiny blurred preview shown while the photo downloads (never for view-once photos). */
    val thumb: ByteArray? = null,
    /** Why the last upload attempt failed, shown under the photo. */
    val mediaError: String? = null,

    // ---- Voice, video, files and message info (database version 4). ----
    /** One of the KIND_ constants; 0 on older photo rows, which [kind] reads as a photo. */
    @ColumnInfo(defaultValue = "0") val mediaKind: Int = KIND_NONE,
    /** Original file name, for files. */
    val mediaName: String? = null,
    val mediaMime: String? = null,
    /** Size of the original (unencrypted) media in bytes. */
    @ColumnInfo(defaultValue = "0") val mediaSize: Long = 0,
    /** Length of a voice note or video in milliseconds. */
    @ColumnInfo(defaultValue = "0") val mediaDuration: Long = 0,
    /** Voice-note loudness, one byte (0-255) per bar. */
    val waveform: ByteArray? = null,
    /** When the relay accepted my message. */
    val postedAt: Long? = null,
    /** When they read my message (their read receipt arrived). */
    val seenAt: Long? = null,
    /** When I read their message. */
    val readAt: Long? = null,

    // ---- Photo stacks (database version 5). ----
    /** Shared by photos sent together; the chat shows them as one stack. Null for everything else. */
    val stackId: String? = null,
    /** Place in the stack, from 0. The first photo carries the caption and stands for the stack. */
    @ColumnInfo(defaultValue = "0") val stackIndex: Int = 0,

    // ---- Delivery receipts (database version 7). ----
    /** When their phone confirmed it has my message. */
    val deliveredAt: Long? = null,
) {
    fun copy(
        body: String = this.body,
        status: Int = this.status,
        sentAt: Long = this.sentAt,
        localAt: Long = this.localAt,
        edited: Boolean = this.edited,
        deleted: Boolean = this.deleted,
        starred: Boolean = this.starred,
        myReaction: String? = this.myReaction,
        theirReaction: String? = this.theirReaction,
        expireAt: Long? = this.expireAt,
        scheduledAt: Long? = this.scheduledAt,
        opened: Boolean = this.opened,
        mediaState: Int = this.mediaState,
        mediaUrl: String? = this.mediaUrl,
        mediaKey: ByteArray? = this.mediaKey,
        mediaHash: String? = this.mediaHash,
        mediaFile: String? = this.mediaFile,
        thumb: ByteArray? = this.thumb,
        mediaError: String? = this.mediaError,
        postedAt: Long? = this.postedAt,
    ) = MessageEntity(
        seq, id, outgoing, body, sentAt, localAt, status, replyTo, edited, deleted, starred,
        myReaction, theirReaction, expireAt, scheduledAt, system,
        isPhoto, viewOnce, opened, mediaState, mediaUrl, mediaKey, mediaHash, mediaFile,
        mediaWidth, mediaHeight, thumb, mediaError,
        mediaKind, mediaName, mediaMime, mediaSize, mediaDuration, waveform, postedAt, seenAt, readAt,
        stackId, stackIndex, deliveredAt,
    )

    companion object {
        // Media kinds
        const val KIND_NONE = 0
        const val KIND_PHOTO = 1
        const val KIND_VIDEO = 2
        const val KIND_VOICE = 3
        const val KIND_FILE = 4

        // Photo states
        const val MEDIA_NONE = 0
        const val MEDIA_UPLOADING = 1
        const val MEDIA_DOWNLOADING = 2
        const val MEDIA_READY = 3
        const val MEDIA_FAILED = 4
        /** The relay no longer has it, or it was a view-once photo that has been opened. */
        const val MEDIA_GONE = 5

        // What [mediaError] says about media of theirs that is gone
        /** I asked them to send it again. */
        const val GONE_ASKED = "asked"
        /** They don't have it any more either. */
        const val GONE_LOST = "lost"

        // Outgoing
        const val PENDING = 0
        const val SENT = 1
        const val SEEN = 2
        const val SCHEDULED = 3
        /** Their phone has it but they haven't read it. Comes between [SENT] and [SEEN]; see [progress]. */
        const val DELIVERED = 4

        // Incoming
        const val UNREAD = 10
        const val READ = 11
    }
}

/** Encrypted envelopes waiting to be posted to the relay, in order. */
@Entity(tableName = "outbox")
class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val topic: String,
    /** Base64 of the encrypted envelope. Already encrypted, so retrying never reuses a key. */
    val payload: String,
    /** Set when this envelope carries a chat message, so its tick can change to "sent". */
    val messageId: String?,
    /**
     * When the laptop relay took it (database version 6). It is kept until the other phone confirms
     * it, and goes through the public relay if that doesn't happen. Null while still to be posted.
     */
    val laptopAt: Long? = null,
    /**
     * When the main relay last took it (database version 7). Chat messages are kept until the other
     * phone confirms them, and posted again before the relay forgets them. Null while still to be posted.
     */
    val relayAt: Long? = null,
)

/** What kind of media a message carries (rows from before voice and video only had isPhoto). */
val MessageEntity.kind: Int
    get() = when {
        mediaKind != MessageEntity.KIND_NONE -> mediaKind
        isPhoto -> MessageEntity.KIND_PHOTO
        else -> MessageEntity.KIND_NONE
    }

/** How far my message has got, for comparing: the [MessageEntity.status] numbers aren't in order. */
val MessageEntity.progress: Int
    get() = when (status) {
        MessageEntity.PENDING -> 0
        MessageEntity.SENT -> 1
        MessageEntity.DELIVERED -> 2
        else -> 3
    }

/** The same for every photo of a stack, and the message's own id for anything else. */
val MessageEntity.groupId: String get() = stackId ?: id

val MessageEntity.hasMedia: Boolean get() = kind != MessageEntity.KIND_NONE

/** Short text for notifications, reply quotes and search results. */
fun MessageEntity.preview(): String {
    sharedLink()?.let { return "🎬 " + it.label() }
    // A shared Instagram link can carry the post's caption after "#c="; that isn't shown here.
    val caption = body.replace(CARRIED_CAPTION, "").takeIf { it.isNotBlank() }
    return when (kind) {
        MessageEntity.KIND_PHOTO -> if (viewOnce) "📷 View-once photo" else "📷 " + (caption ?: "Photo")
        MessageEntity.KIND_VIDEO -> if (viewOnce) "🎥 View-once video" else "🎥 " + (caption ?: "Video")
        MessageEntity.KIND_VOICE -> "🎤 Voice note"
        MessageEntity.KIND_FILE -> "📄 " + (mediaName ?: "File")
        else -> body
    }
}

/** Notification line: "Sent a reel by @poster" for a shared reel or post, else [preview]. */
fun MessageEntity.notificationText(): String =
    sharedLink()?.let { "Sent a " + it.label().replaceFirstChar { c -> c.lowercase() } } ?: preview()

/** One notification line for photos that arrived as a stack, or the usual line for a single message. */
fun List<MessageEntity>.groupNotificationText(): String {
    val caption = firstNotNullOfOrNull { m -> m.body.takeIf { it.isNotBlank() } }
    return if (size == 1) first().notificationText() else "📷 $size photos" + (caption?.let { " · $it" } ?: "")
}

/** True for a shared Instagram reel or post. */
val MessageEntity.isSharedPost: Boolean get() = sharedLink() != null

/** The Instagram reel or post this message shares, sent as a photo of its preview or as plain text. */
private fun MessageEntity.sharedLink(): InstagramLink? =
    if (kind == MessageEntity.KIND_PHOTO || kind == MessageEntity.KIND_NONE) InstagramLink.find(body) else null

/** "Reel by @poster", plus anything the sender wrote with the link. */
private fun InstagramLink.label(): String =
    kind + (account?.let { " by @$it" } ?: "") + (caption.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")

private val CARRIED_CAPTION =Regex("""(?<=instagram\.com/\S{0,80})#c=\S*""", RegexOption.IGNORE_CASE)
