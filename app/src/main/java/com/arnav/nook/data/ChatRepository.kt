package com.arnav.nook.data

import androidx.room.withTransaction
import com.arnav.nook.crypto.Identity
import com.arnav.nook.crypto.MediaCrypto
import com.arnav.nook.crypto.Pairing
import com.arnav.nook.crypto.PairingResult
import com.arnav.nook.crypto.Session
import com.arnav.nook.crypto.SessionState
import com.arnav.nook.data.db.IdentityEntity
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.NookDatabase
import com.arnav.nook.data.db.OutboxEntity
import com.arnav.nook.data.db.PeerEntity
import com.arnav.nook.data.db.kind
import com.arnav.nook.data.db.preview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.arnav.nook.util.Format
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.UUID

/** What one relay event turned out to be. */
class Received(
    /** A new chat message, worth a notification. */
    val message: MessageEntity? = null,
    /** The other phone says they are typing right now. */
    val typing: Boolean = false,
    /** Any message from them ends "typing…". */
    val stopTyping: Boolean = false,
    /** Their profile (Instagram username and maybe a photo to fetch), when they sent it. */
    val profile: PeerProfile? = null,
    /** Their phone changed the chat's look, which applies to both phones. */
    val theme: PeerTheme? = null,
    /** The pet they picked for the chat, a position in [com.arnav.nook.chat.PetNames]. */
    val pet: Int? = null,
    /** An offer or answer for the direct link (see [com.arnav.nook.transport.DirectLink]). */
    val signal: JSONObject? = null,
    /** Something about a call: ringing, answering, hanging up (see [com.arnav.nook.transport.CallManager]). */
    val call: JSONObject? = null,
    /** The laptop relay as the other phone has it set up, which also means that phone listens there. */
    val laptop: LaptopRelay? = null,
    /** They reacted to this message of mine with this emoji. */
    val reaction: Pair<MessageEntity, String>? = null,
    /** They ask for this photo, video or file of mine again, because the relay no longer has it. */
    val resend: String? = null,
    /** Media I asked for again is on the relay now. */
    val mediaAgain: Boolean = false,
    /** Their Nook confirms messages that came through the main relay. */
    val confirms: Boolean = false,
) {
    /** It decrypted: really from the other phone, and not seen before. */
    var genuine = false
    /** The other phone is waiting to hear that this arrived, if it came through the laptop. */
    var wantsReceipt = false
}

/** What their phone said about them: [photoUrl]/[photoKey]/[photoHash] are null when they have no photo. */
class PeerProfile(val instagram: String, val photoUrl: String?, val photoKey: ByteArray?, val photoHash: String?)

/**
 * The chat's look as one phone set it. [wallpaper] is [SettingsStore.WALLPAPER_PHOTO] with
 * [photoUrl]/[photoKey]/[photoHash] for a photo; [at] is when it was changed (epoch millis).
 */
class PeerTheme(
    val dark: Boolean,
    val accent: Int,
    val bubbleStyle: Int,
    val wallpaper: Int,
    val at: Long,
    val photoUrl: String?,
    val photoKey: ByteArray?,
    val photoHash: String?,
)

/**
 * All chat logic in one place. Every change to the ratchet state happens under one lock and inside
 * one database transaction together with whatever it belongs to, so a crash can never reuse a key.
 *
 * Wire payloads (always inside the encryption):
 *   {"t":"m","id","b","ts","rp"?,"ex"?}  message; rp = id it replies to, ex = disappearing timer (s)
 *   {"t":"r","ts","h"?}                  read everything you sent up to ts; h = as in "lk", for the
 *                                        latest messages however they came, which saves a receipt
 *   {"t":"x","id","e"}                   reaction on message id ("" removes it)
 *   {"t":"e","id","b"}                   edit of the sender's own message
 *   {"t":"d","id"}                       delete the sender's own message for both
 *   {"t":"dt","s"}                       disappearing-messages timer for the chat (0 = off)
 *   {"t":"ty","ts"}                      typing (sent directly, never queued)
 *   {"t":"p","id","b","ts","u","k","h","w","ht","th"?,"vo"?,"rp"?,"ex"?}
 *                                        photo: b = caption, u = where the relay holds the encrypted
 *                                        file, k = its key, h = SHA-256 of the encrypted file,
 *                                        th = tiny preview, vo = view once
 *                                        kd = kind (1 photo, 2 video, 3 voice, 4 file; missing = photo),
 *                                        n = file name, mt = type, sz = size, du = length (ms), wf = waveform
 *   {"t":"o","id"}                       I opened your view-once photo or video
 *   {"t":"pf","ig","u"?,"k"?,"h"?}       my profile: ig = Instagram username ("" = none); u/k/h = my
 *                                        profile photo, encrypted on the relay like a photo (missing = no photo).
 *                                        Sent after pairing and whenever it changes. Older versions ignore
 *                                        types they don't know, so this is safe to send to them.
 *   {"t":"th","dk","a","bs","w","at","u"?,"k"?,"h"?}
 *                                        the chat's look, shared by both phones: dk = dark, a = accent,
 *                                        bs = bubble style, w = wallpaper, at = when it changed; u/k/h =
 *                                        the wallpaper photo (encrypted on the relay) when w is a photo.
 *   {"t":"pe","p"}                       my pet in the chat, a position in PetNames (0 = none). Sent once after
 *                                        pairing or updating, and whenever it changes. Never shown as a notice.
 *   {"t":"rt","k","sid","ts","sdp"}      direct link setup: k = "o" offer or "a" answer, sid = attempt id,
 *                                        sdp = compressed WebRTC session description. Never shown in the chat.
 *   {"t":"cl","k","c","ts",...}          a call: ringing, answering, hanging up. Described in CallManager. Sent
 *                                        at once and never queued, because a late one is useless.
 *   {"t":"ls","u","k","at"}              laptop relay: u = its address ("" = none), k = access token, at = when
 *                                        it was set. Sent once this phone is connected to it, so it also
 *                                        means "I listen there". Shared so only one person has to type it.
 *   {"t":"lk","h":[...],"m"?}            these envelopes reached me through a relay (see [envelopeId]).
 *                                        m = true from phones that also confirm what came through the main
 *                                        relay. Sent directly, never queued.
 *   {"t":"ra","id"}                      the relay no longer has this photo or file: please send it again.
 *                                        Answered with the same "p" as before and a new u, or with "rn".
 *   {"t":"rn","id"}                      I don't have that photo or file any more
 *   {"t":"lq"}                           are you there? Only its "lk" matters. Sent directly, never queued.
 *
 * A photo's u is an https:// relay address, or "nookdirect:<hash>" when the file was pushed over the
 * direct link and is already on the other phone.
 */
class ChatRepository(private val db: NookDatabase, private val photos: PhotoStore) {

    private val lock = Mutex()
    /** Held while media files are written, adopted or cleared, so a shared file is never lost. */
    private val mediaLock = Mutex()
    /** Set when a shared media file may have lost its last message; cleared by [sweepSharedMedia]. */
    @Volatile private var sharedMediaDirty = true
    /** Envelopes that came through the main relay and aren't confirmed yet. */
    private val toConfirm = LinkedHashSet<String>()
    /** The latest messages however they came: read receipts name them, in case a receipt is late or lost. */
    private val lastReceived = ArrayDeque<String>()
    private val messages = db.messageDao()
    private val peers = db.peerDao()

    val peer: Flow<PeerEntity?> = peers.observe()
    val chatMessages: Flow<List<MessageEntity>> = messages.observeChat()
    val scheduledMessages: Flow<List<MessageEntity>> = messages.observeScheduled()
    val starredMessages: Flow<List<MessageEntity>> = messages.observeStarred()
    val keyboardImages: Flow<List<MessageEntity>> = messages.observeKeyboardImages()

    suspend fun currentPeer(): PeerEntity? = peers.get()

    suspend fun identity(): Identity {
        lock.withLock {
            val stored = db.identityDao().get()
            if (stored != null) return Identity(stored.privateKey, stored.publicKey)
            val fresh = Identity.generate()
            db.identityDao().put(IdentityEntity(privateKey = fresh.privateKey, publicKey = fresh.publicKey))
            return fresh
        }
    }

    // ---------------------------------------------------------------- pairing

    /** Throws [Pairing.SamePhoneException] if the user scanned their own code. */
    suspend fun preview(peerPublicKey: ByteArray): PairingResult = Pairing.derive(identity(), peerPublicKey)

    /**
     * Saves the pairing. Pairing again while already paired ("Pair again" in Settings) keeps the
     * messages: the ratchet and topics start fresh, anything still queued for the old pairing is
     * dropped, and the chat gets a note. Returns true when their key differs from before, so the
     * person should compare the new safety code.
     */
    suspend fun pair(name: String, peerPublicKey: ByteArray): Boolean {
        val result = preview(peerPublicKey)
        return lock.withLock { db.withTransaction {
            val old = peers.get()
            peers.put(
                PeerEntity(
                    name = name.trim().ifBlank { "Them" },
                    publicKey = peerPublicKey,
                    safetyCode = result.safetyCode,
                    inboxTopic = result.inboxTopic,
                    outboxTopic = result.outboxTopic,
                    sendChain = result.session.sendChain,
                    sendCounter = 0,
                    recvChain = result.session.recvChain,
                    recvCounter = 0,
                    skipped = Session.encodeSkipped(emptyMap()),
                    lastRelayId = null,
                    pairedAt = System.currentTimeMillis(),
                )
            )
            if (old == null) return@withTransaction false
            db.outboxDao().clear()
            val changed = !old.publicKey.contentEquals(peerPublicKey)
            insertNotice(
                if (changed) "Security code changed. Compare the new code with them before trusting new messages."
                else "Paired again. Same security code as before."
            )
            changed
        } }
    }

    suspend fun rename(name: String) = peers.rename(name.trim().ifBlank { "Them" })

    // ---------------------------------------------------------------- backup

    /**
     * First start after restoring a backup. The sending chain jumps ahead so numbers the old
     * install may have used after the backup are never reused, and the chat gets a note.
     */
    suspend fun afterRestore() {
        lock.withLock {
            db.withTransaction {
                val peer = peers.get() ?: return@withTransaction
                peers.put(peer.with(Session.skipAhead(peer.session())))
                insertNotice("Restored from a backup")
            }
        }
    }

    // ---------------------------------------------------------------- sending

    /** Bytes the text would take on the wire; the UI uses it to stop over-long messages. */
    fun payloadSize(text: String, replyTo: String?): Int =
        messageJson(PLACEHOLDER_ID, text, 0L, replyTo, 999_999_999L).toString().toByteArray().size

    fun fits(text: String, replyTo: String?) = payloadSize(text, replyTo) <= Session.MAX_PLAINTEXT

    private fun messageJson(id: String, text: String, ts: Long, replyTo: String?, expireSeconds: Long): JSONObject {
        val json = JSONObject().put("t", "m").put("id", id).put("b", text).put("ts", ts)
        if (replyTo != null) json.put("rp", replyTo)
        if (expireSeconds > 0) json.put("ex", expireSeconds)
        return json
    }

    /** Encrypts and queues one payload. Call only under [lock] and inside a transaction. */
    private suspend fun enqueue(json: JSONObject, messageId: String? = null): Boolean {
        val peer = peers.get() ?: return false
        val enc = Session.encrypt(peer.session(), json.toString().toByteArray())
        peers.put(peer.with(enc.state))
        db.outboxDao().add(OutboxEntity(topic = peer.outboxTopic, payload = b64(enc.envelope), messageId = messageId))
        return true
    }

    /** The messages a text goes out as: itself if it fits in one, else parts. Only the first is a reply. */
    fun parts(text: String, replyTo: String?): List<String> =
        Format.split(text) { part, first -> fits(part, if (first) replyTo else null) }

    /** Encrypts, stores and queues a message, split into several if it's long. False if it's over [MAX_PARTS]. */
    suspend fun send(text: String, replyTo: String? = null): Boolean {
        val bodies = parts(text, replyTo)
        if (bodies.size > MAX_PARTS) return false
        lock.withLock {
            db.withTransaction {
                val peer = peers.get() ?: return@withTransaction
                bodies.forEachIndexed { i, body ->
                    sendLocked(UUID.randomUUID().toString(), body, if (i == 0) replyTo else null, peer.disappearSeconds, existing = null)
                }
                Unit
            }
        }
        return true
    }

    private suspend fun sendLocked(id: String, body: String, replyTo: String?, expireSeconds: Long, existing: MessageEntity?) {
        val now = System.currentTimeMillis()
        val expireAt = if (expireSeconds > 0) now + expireSeconds * 1000 else null
        val msg = MessageEntity(
            seq = existing?.seq ?: 0,
            id = id,
            outgoing = true,
            body = body,
            sentAt = now,
            localAt = now,
            status = MessageEntity.PENDING,
            replyTo = replyTo,
            expireAt = expireAt,
            starred = existing?.starred ?: false,
        )
        if (existing != null) messages.update(msg) else messages.insert(msg)
        enqueue(messageJson(id, body, now, replyTo, expireSeconds), messageId = id)
    }

    /** Saves a message to be sent at [at]. Nothing is encrypted until then. */
    suspend fun schedule(text: String, replyTo: String?, at: Long): Boolean {
        val bodies = parts(text, replyTo)
        if (bodies.size > MAX_PARTS) return false
        bodies.forEachIndexed { i, body ->
            messages.insert(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    outgoing = true,
                    body = body,
                    sentAt = at,
                    localAt = at,
                    status = MessageEntity.SCHEDULED,
                    replyTo = if (i == 0) replyTo else null,
                    // A millisecond apart keeps the parts in order.
                    scheduledAt = at + i,
                )
            )
        }
        return true
    }

    /** Changes a message that is still waiting for its time. False if it's too long or has gone already. */
    suspend fun editScheduled(id: String, text: String, at: Long): Boolean = lock.withLock {
        db.withTransaction {
            val m = messages.get(id)
            val body = text.trim()
            if (m == null || m.status != MessageEntity.SCHEDULED || body.isEmpty() || !fits(body, m.replyTo)) {
                return@withTransaction false
            }
            messages.update(m.copy(body = body, sentAt = at, localAt = at, scheduledAt = at))
            true
        }
    }

    /** Sends every scheduled message whose time has come. Returns how many were queued. */
    suspend fun sendDueScheduled(now: Long = System.currentTimeMillis()): Int = lock.withLock {
        var count = 0
        db.withTransaction {
            val peer = peers.get() ?: return@withTransaction
            for (m in messages.dueScheduled(now)) {
                sendLocked(m.id, m.body, m.replyTo, peer.disappearSeconds, existing = m)
                count++
            }
            Unit
        }
        count
    }

    suspend fun nextScheduledAt(): Long? = messages.nextScheduledAt()

    suspend fun sendScheduledNow(id: String): Int {
        val m = messages.get(id) ?: return 0
        if (m.status != MessageEntity.SCHEDULED) return 0
        messages.update(m.copy(scheduledAt = 0))
        return sendDueScheduled()
    }

    suspend fun cancelScheduled(id: String) {
        val m = messages.get(id) ?: return
        if (m.status == MessageEntity.SCHEDULED) messages.delete(id)
    }

    // ---------------------------------------------------------------- edits, deletes, reactions

    /** Changes the text of one of my messages on both phones. False if too long or not allowed. */
    suspend fun edit(id: String, newText: String): Boolean {
        val body = newText.trim()
        if (body.isEmpty()) return false
        val json = JSONObject().put("t", "e").put("id", id).put("b", body)
        if (json.toString().toByteArray().size > Session.MAX_PLAINTEXT) return false
        lock.withLock {
            var ok = false
            db.withTransaction {
                val m = messages.get(id) ?: return@withTransaction
                if (!m.outgoing || m.deleted || m.system) return@withTransaction
                if (m.body == body) {
                    ok = true
                    return@withTransaction
                }
                if (m.status == MessageEntity.SCHEDULED) {
                    messages.update(m.copy(body = body))
                } else {
                    messages.update(m.copy(body = body, edited = true))
                    enqueue(json)
                }
                ok = true
                Unit
            }
            return ok
        }
    }

    /** Deletes one of my messages on both phones; it shows as "Message deleted". */
    suspend fun deleteForBoth(id: String) {
        lock.withLock {
            db.withTransaction {
                val m = messages.get(id) ?: return@withTransaction
                if (!m.outgoing || m.deleted || m.system) return@withTransaction
                if (m.status == MessageEntity.SCHEDULED) {
                    messages.delete(id)
                    return@withTransaction
                }
                dropFile(m.mediaFile)
                messages.update(m.tombstone())
                // Posting it again later would bring it back on their phone.
                db.outboxDao().removeRelayed(id)
                enqueue(JSONObject().put("t", "d").put("id", id))
                Unit
            }
        }
    }

    /** Sets my reaction on a message; choosing the same emoji again removes it. */
    suspend fun react(id: String, emoji: String) {
        lock.withLock {
            db.withTransaction {
                val m = messages.get(id) ?: return@withTransaction
                if (m.deleted || m.system || m.status == MessageEntity.SCHEDULED) return@withTransaction
                val next = if (m.myReaction == emoji) null else emoji
                messages.update(m.copy(myReaction = next))
                enqueue(JSONObject().put("t", "x").put("id", id).put("e", next ?: ""))
                Unit
            }
        }
    }

    suspend fun setStar(id: String, starred: Boolean) {
        val m = messages.get(id) ?: return
        if (m.deleted || m.system || m.starred == starred) return
        messages.update(m.copy(starred = starred))
    }

    /** Queues my profile for the other phone. [photo] is (relay url, key, hash), or null for no photo. */
    suspend fun sendProfile(instagram: String, photo: Triple<String, ByteArray, String>?): Boolean = lock.withLock {
        db.withTransaction {
            val json = JSONObject().put("t", "pf").put("ig", instagram)
            if (photo != null) json.put("u", photo.first).put("k", b64(photo.second)).put("h", photo.third)
            enqueue(json)
        }
    }

    /**
     * Queues the chat's look for the other phone and leaves a notice. [photo] is the wallpaper
     * photo as (relay url, key, hash), or null when the wallpaper isn't a photo.
     */
    suspend fun sendTheme(
        dark: Boolean, accent: Int, bubbleStyle: Int, wallpaper: Int, at: Long,
        photo: Triple<String, ByteArray, String>?,
    ): Boolean = lock.withLock {
        db.withTransaction {
            val json = JSONObject().put("t", "th").put("dk", dark).put("a", accent)
                .put("bs", bubbleStyle).put("w", wallpaper).put("at", at)
            if (photo != null) json.put("u", photo.first).put("k", b64(photo.second)).put("h", photo.third)
            val queued = enqueue(json)
            if (queued) insertNotice("You changed the chat theme")
            queued
        }
    }

    /** Queues my choice of pet for the other phone. */
    suspend fun sendPet(pet: Int): Boolean = lock.withLock {
        db.withTransaction { enqueue(JSONObject().put("t", "pe").put("p", pet)) }
    }

    /** Sets the disappearing timer for both phones and leaves a notice in the chat. */
    suspend fun setDisappearing(seconds: Long) {
        lock.withLock {
            db.withTransaction {
                val peer = peers.get() ?: return@withTransaction
                if (peer.disappearSeconds == seconds) return@withTransaction
                peers.setDisappear(seconds)
                insertNotice("You " + disappearNotice(seconds))
                enqueue(JSONObject().put("t", "dt").put("s", seconds))
                Unit
            }
        }
    }

    /**
     * Builds a direct-link offer or answer to post straight away, ahead of anything queued (a late
     * one is useless). Null if it's too big for one message. The ratchet copes if it is lost.
     */
    suspend fun signalEnvelope(json: JSONObject): OutboxEntity? = lock.withLock {
        val payload = json.toString().toByteArray()
        if (payload.size > Session.MAX_PLAINTEXT) return@withLock null
        var out: OutboxEntity? = null
        db.withTransaction {
            val peer = peers.get() ?: return@withTransaction
            val enc = Session.encrypt(peer.session(), payload)
            peers.put(peer.with(enc.state))
            out = OutboxEntity(topic = peer.outboxTopic, payload = b64(enc.envelope), messageId = null)
            Unit
        }
        out
    }

    /**
     * Builds a "typing" envelope to post straight away (never queued: a late typing signal is
     * useless). The ratchet copes fine if this one is lost.
     */
    suspend fun typingEnvelope(): OutboxEntity? =
        signalEnvelope(JSONObject().put("t", "ty").put("ts", System.currentTimeMillis()))

    // ---------------------------------------------------------------- laptop relay

    /** Tells the other phone about the laptop relay, or that it's gone when its address is blank. */
    suspend fun sendLaptop(relay: LaptopRelay): Boolean = lock.withLock {
        db.withTransaction {
            enqueue(JSONObject().put("t", "ls").put("u", relay.url).put("k", relay.token).put("at", relay.at))
        }
    }

    /** Builds the receipt for envelopes that came through a relay. */
    suspend fun receiptEnvelope(ids: List<String>): OutboxEntity? =
        signalEnvelope(JSONObject().put("t", "lk").put("h", JSONArray(ids)).put("m", true))

    /** What came through the main relay and still has to be confirmed, up to one receipt's worth. */
    fun takeUnconfirmed(): List<String> = synchronized(toConfirm) {
        toConfirm.take(MAX_RECEIPT).also { toConfirm.removeAll(it.toSet()) }
    }

    /** The receipt for [ids] couldn't be sent: they still have to be confirmed. */
    fun putBackUnconfirmed(ids: List<String>) {
        synchronized(toConfirm) { toConfirm.addAll(ids) }
    }

    private fun noteReceived(payload: String, viaRelay: Boolean) = synchronized(toConfirm) {
        val id = envelopeId(payload)
        if (viaRelay) toConfirm.add(id)
        lastReceived.remove(id)
        lastReceived.addLast(id)
        while (lastReceived.size > MAX_RECEIPT) lastReceived.removeFirst()
    }

    /** Their phone has these envelopes: stop keeping them and mark their messages delivered. */
    private suspend fun confirmed(ids: JSONArray, now: Long) {
        if (ids.length() == 0) return
        val got = (0 until ids.length()).mapTo(HashSet()) { ids.optString(it) }
        for (item in db.outboxDao().unconfirmed()) {
            if (envelopeId(item.payload) !in got) continue
            db.outboxDao().remove(item.seq)
            item.messageId?.let { messages.markDelivered(it, now) }
        }
    }

    /** Builds an "are you there?" for the laptop relay; any receipt answers it. */
    suspend fun pingEnvelope(): OutboxEntity? = signalEnvelope(JSONObject().put("t", "lq"))

    /** The laptop took it: the message counts as sent, but its envelope stays until it's confirmed. */
    suspend fun markHeld(item: OutboxEntity) {
        val now = System.currentTimeMillis()
        db.withTransaction {
            db.outboxDao().markHeld(item.seq, now)
            item.messageId?.let { messages.markPosted(it, now) }
            Unit
        }
    }

    /** When the laptop took the oldest envelope that is still unconfirmed, or null if there's none. */
    suspend fun oldestHeldAt(): Long? = db.outboxDao().oldestHeldAt()

    suspend fun addNotice(text: String) = insertNotice(text)

    /**
     * Marks incoming messages read. Returns true if a read receipt was queued (so the caller can
     * flush the outbox). Only one receipt is sent per batch, to save relay quota.
     */
    suspend fun markRead(sendReceipt: Boolean): Boolean = lock.withLock {
        var queued = false
        db.withTransaction {
            val newest = messages.newestUnreadSentAt() ?: return@withTransaction
            messages.markAllRead(System.currentTimeMillis())
            if (!sendReceipt) return@withTransaction
            // It also confirms what came through the main relay, so that needs no receipt of its own.
            val relayed = synchronized(toConfirm) { lastReceived.toList() }
            queued = enqueue(JSONObject().put("t", "r").put("ts", newest).put("h", JSONArray(relayed)))
            if (queued) synchronized(toConfirm) { toConfirm.removeAll(relayed.toSet()) }
            Unit
        }
        queued
    }

    // ---------------------------------------------------------------- receiving

    /**
     * Handles one relay event, or with [relayId] null one envelope from the direct link (which
     * leaves the relay's resume point alone). Junk from strangers and duplicates are dropped silently.
     */
    suspend fun receive(relayId: String?, text: String): Received = lock.withLock {
        var result = Received()
        db.withTransaction {
            val peer = peers.get() ?: return@withTransaction
            val envelope = try { Base64.getDecoder().decode(text.trim()) } catch (e: IllegalArgumentException) { null }
            val dec = envelope?.let { Session.decrypt(peer.session(), it) }
            if (dec == null) {
                if (relayId != null) {
                    peers.setLastRelayId(relayId)
                    // They posted it again because my receipt never reached them.
                    if (envelope != null && Session.isRepeat(peer.session(), envelope)) noteReceived(text, viaRelay = true)
                }
                return@withTransaction
            }
            peers.put(peer.with(dec.state, relayId ?: peer.lastRelayId))
            result.genuine = true
            val json = try { JSONObject(String(dec.plaintext)) } catch (e: Exception) { return@withTransaction }
            result = handle(json, peer)
            result.genuine = true
            result.wantsReceipt = json.optString("t") !in NO_RECEIPT
            // Only chat messages are kept by the sender, so only those are worth a receipt.
            if (json.optString("t") in setOf("m", "p")) noteReceived(text, viaRelay = relayId != null)
            Unit
        }
        result
    }

    private suspend fun handle(json: JSONObject, peer: PeerEntity): Received {
        val now = System.currentTimeMillis()
        val targetId = json.optString("id")
        when (json.optString("t")) {
            "m" -> {
                val ex = json.optLong("ex", 0)
                val msg = MessageEntity(
                    id = targetId.ifBlank { UUID.randomUUID().toString() },
                    outgoing = false,
                    body = json.optString("b"),
                    sentAt = json.optLong("ts", now),
                    localAt = now,
                    status = MessageEntity.UNREAD,
                    replyTo = json.optString("rp").ifBlank { null },
                    expireAt = if (ex > 0) now + ex * 1000 else null,
                )
                val inserted = messages.insert(msg) != -1L
                return Received(message = if (inserted) msg else null, stopTyping = true)
            }
            "r" -> {
                val upTo = json.optLong("ts")
                val ids = json.optJSONArray("h")
                if (ids != null) {
                    confirmed(ids, now)
                    messages.markDeliveredSeenUpTo(upTo, now)
                    return Received(confirms = true)
                }
                // An older Nook, which never confirms anything from the main relay.
                messages.markSeenUpTo(upTo, now)
                db.outboxDao().removeRelayedUpTo(upTo)
            }
            "x" -> {
                val m = messages.get(targetId)
                val emoji = json.optString("e").ifBlank { null }
                if (m != null && !m.deleted) {
                    messages.update(m.copy(theirReaction = emoji))
                    if (m.outgoing && emoji != null && emoji != m.theirReaction) return Received(reaction = m to emoji)
                }
            }
            "e" -> {
                val m = messages.get(targetId)
                val body = json.optString("b")
                if (m != null && !m.outgoing && !m.deleted && body.isNotBlank()) {
                    messages.update(m.copy(body = body, edited = true))
                }
                return Received(stopTyping = true)
            }
            "d" -> {
                val m = messages.get(targetId)
                if (m != null && !m.outgoing) {
                    dropFile(m.mediaFile)
                    messages.update(m.tombstone())
                }
            }
            "dt" -> {
                val s = json.optLong("s", 0).coerceAtLeast(0)
                if (s != peer.disappearSeconds) {
                    peers.setDisappear(s)
                    insertNotice(peer.name + " " + disappearNotice(s))
                }
            }
            "p" -> {
                val ex = json.optLong("ex", 0)
                val key = unbase64(json.optString("k"))
                val url = json.optString("u")
                val viewOnce = json.optBoolean("vo", false)
                val kind = json.optInt("kd", MessageEntity.KIND_PHOTO).let {
                    if (it in MessageEntity.KIND_PHOTO..MessageEntity.KIND_FILE) it else MessageEntity.KIND_FILE
                }
                val stackId = json.optString("si").takeIf { it.length in 1..64 && kind == MessageEntity.KIND_PHOTO && !viewOnce }
                val msg = MessageEntity(
                    id = targetId.ifBlank { UUID.randomUUID().toString() },
                    outgoing = false,
                    body = json.optString("b"),
                    sentAt = json.optLong("ts", now),
                    localAt = now,
                    status = MessageEntity.UNREAD,
                    replyTo = json.optString("rp").ifBlank { null },
                    expireAt = if (ex > 0) now + ex * 1000 else null,
                    stackId = stackId,
                    stackIndex = if (stackId != null) json.optInt("sx").coerceIn(0, MAX_STACK - 1) else 0,
                    isPhoto = kind == MessageEntity.KIND_PHOTO,
                    viewOnce = viewOnce && (kind == MessageEntity.KIND_PHOTO || kind == MessageEntity.KIND_VIDEO),
                    mediaKind = kind,
                    mediaName = json.optString("n").ifBlank { null }?.replace(Regex("[\\\\/:*?\"<>|]"), "_")?.take(120),
                    mediaMime = json.optString("mt").ifBlank { null },
                    mediaSize = json.optLong("sz"),
                    mediaDuration = json.optLong("du"),
                    waveform = json.optString("wf").ifBlank { null }?.let(::unbase64),
                    mediaState = if (key != null && key.size == 32 &&
                        (url.startsWith("https://") || url.startsWith(DIRECT_URL_PREFIX))
                    ) {
                        MessageEntity.MEDIA_DOWNLOADING
                    } else {
                        MessageEntity.MEDIA_GONE
                    },
                    mediaUrl = url,
                    mediaKey = key,
                    mediaHash = json.optString("h"),
                    mediaWidth = json.optInt("w"),
                    mediaHeight = json.optInt("ht"),
                    thumb = if (viewOnce) null else json.optString("th").ifBlank { null }?.let(::unbase64),
                )
                val inserted = messages.insert(msg) != -1L
                if (!inserted) return Received(mediaAgain = takeResent(msg))
                return Received(message = msg, stopTyping = true)
            }
            "ra" -> return Received(resend = targetId)
            "rn" -> {
                val m = messages.get(targetId)
                if (m != null && !m.outgoing && m.mediaState == MessageEntity.MEDIA_GONE) {
                    messages.update(m.copy(mediaError = MessageEntity.GONE_LOST))
                }
            }
            "o" -> {
                val m = messages.get(targetId)
                if (m != null && m.outgoing && m.viewOnce) messages.update(m.copy(opened = true))
            }
            "pf" -> {
                val ig = SettingsStore.cleanInstagram(json.optString("ig"))
                val photo = sharedPhoto(json)
                return Received(
                    profile = PeerProfile(ig, photo?.first, photo?.second, photo?.third),
                )
            }
            "th" -> {
                val photo = sharedPhoto(json)
                insertNotice(peer.name + " changed the chat theme")
                return Received(
                    theme = PeerTheme(
                        dark = json.optBoolean("dk", true),
                        accent = json.optInt("a", -1),
                        bubbleStyle = json.optInt("bs", -1),
                        wallpaper = json.optInt("w", -1),
                        at = json.optLong("at", now),
                        photoUrl = photo?.first,
                        photoKey = photo?.second,
                        photoHash = photo?.third,
                    ),
                )
            }
            "pe" -> return Received(pet = json.optInt("p", 0).coerceAtLeast(0))
            "ty" -> {
                val ts = json.optLong("ts")
                return Received(typing = kotlin.math.abs(now - ts) < 20_000)
            }
            "rt" -> return Received(signal = json)
            "cl" -> return Received(call = json)
            "ls" -> {
                val url = json.optString("u")
                if (url.isBlank() || url.startsWith("https://")) {
                    return Received(laptop = LaptopRelay(url, json.optString("k"), json.optLong("at")))
                }
            }
            "lk" -> {
                val ids = json.optJSONArray("h") ?: return Received()
                confirmed(ids, now)
                return Received(confirms = json.optBoolean("m"))
            }
        }
        return Received()
    }

    /** Media I asked for again: [fresh] says where it is now. False if the message didn't need it. */
    private suspend fun takeResent(fresh: MessageEntity): Boolean {
        val m = messages.get(fresh.id) ?: return false
        if (m.outgoing || m.deleted || m.viewOnce || m.mediaState != MessageEntity.MEDIA_GONE) return false
        if (fresh.mediaState != MessageEntity.MEDIA_DOWNLOADING) return false
        messages.update(
            m.copy(
                mediaState = MessageEntity.MEDIA_DOWNLOADING, mediaUrl = fresh.mediaUrl, mediaKey = fresh.mediaKey,
                mediaHash = fresh.mediaHash, mediaError = null,
            )
        )
        return true
    }

    /** The (url, key, hash) of a photo sent with a profile or theme, or null if there's none to fetch. */
    private fun sharedPhoto(json: JSONObject): Triple<String, ByteArray, String>? {
        val url = json.optString("u").takeIf { it.startsWith("https://") } ?: return null
        val key = unbase64(json.optString("k"))?.takeIf { it.size == 32 } ?: return null
        return Triple(url, key, json.optString("h"))
    }

    private fun unbase64(s: String): ByteArray? =
        try { Base64.getDecoder().decode(s) } catch (e: Exception) { null }

    private suspend fun insertNotice(text: String) {
        val now = System.currentTimeMillis()
        messages.insert(
            MessageEntity(
                id = UUID.randomUUID().toString(),
                outgoing = true,
                body = text,
                sentAt = now,
                localAt = now,
                status = MessageEntity.READ,
                system = true,
            )
        )
    }

    private fun MessageEntity.tombstone() = copy(
        body = "", deleted = true, starred = false, myReaction = null, theirReaction = null,
        mediaState = MessageEntity.MEDIA_NONE, mediaUrl = null, mediaKey = null, mediaFile = null, thumb = null,
    )

    // ---------------------------------------------------------------- outbox and housekeeping

    /**
     * The next envelope to post, or null when there's nothing to do. With [viaLaptop], envelopes the
     * laptop took in the last [HELD_MS] are left alone, as the other phone may still confirm them.
     * Without it they come along in their turn, so nothing overtakes what may be stuck on the laptop.
     * With [repost], messages the main relay took [REPOST_MS] ago without the other phone confirming
     * them come up again, before the relay forgets them.
     */
    suspend fun nextOutgoing(viaLaptop: Boolean, repost: Boolean): OutboxEntity? {
        val now = System.currentTimeMillis()
        val relayedBefore = if (repost) now - REPOST_MS else 0L
        return if (viaLaptop) db.outboxDao().firstNotHeld(now - HELD_MS, relayedBefore) else db.outboxDao().first(relayedBefore)
    }

    /** The main relay took it. A chat message is kept until the other phone confirms it; the rest is done with. */
    suspend fun markRelayed(item: OutboxEntity) {
        val now = System.currentTimeMillis()
        db.withTransaction {
            if (item.messageId == null) {
                db.outboxDao().remove(item.seq)
            } else {
                db.outboxDao().markRelayed(item.seq, now)
                messages.markPosted(item.messageId, now)
            }
            Unit
        }
    }

    /** It went over the direct link, where the other phone confirms each one. */
    suspend fun markDelivered(item: OutboxEntity) {
        db.withTransaction {
            db.outboxDao().remove(item.seq)
            item.messageId?.let { messages.markDelivered(it, System.currentTimeMillis()) }
            Unit
        }
    }

    suspend fun get(id: String): MessageEntity? = messages.get(id)

    suspend fun unreadCount(): Int = messages.unreadCount()

    suspend fun unreadMessages(): List<MessageEntity> = messages.unreadMessages()

    suspend fun deleteMessage(id: String) {
        val file = messages.get(id)?.mediaFile
        messages.delete(id)
        dropFile(file)
        sweepSharedMedia()
    }

    suspend fun deleteAllMessages() {
        messages.deleteAll()
        photos.deleteAll()
    }

    suspend fun deleteExpired(now: Long = System.currentTimeMillis()): Int {
        val files = messages.expiredMediaFiles(now)
        val n = messages.deleteExpired(now)
        for (f in files) dropFile(f)
        sweepSharedMedia()
        db.outboxDao().pruneRelayed(now - KEEP_UNCONFIRMED_MS)
        return n
    }

    /**
     * Deletes a media file a message no longer needs. A shared file (identical photos sent more than
     * once) may still be used by another message, so it's left for [sweepSharedMedia] instead.
     */
    private fun dropFile(name: String?) {
        if (name == null) return
        if (name.startsWith(PhotoStore.SHARED_PREFIX)) sharedMediaDirty = true else photos.delete(name)
    }

    /** Deletes shared media files that no message uses any more. Cheap when nothing changed. */
    suspend fun sweepSharedMedia() {
        if (!sharedMediaDirty) return
        mediaLock.withLock {
            sharedMediaDirty = false
            val used = messages.allMediaFiles().toHashSet()
            for (name in photos.sharedFiles()) if (name !in used) photos.delete(name)
        }
    }

    /**
     * Stores sealed media under its shared name, or points at the copy already here when this exact
     * photo or video was sent or received before. Returns the file name and the key that opens it.
     * Call with [mediaLock] held, and insert the message before letting go of it.
     */
    private suspend fun storeShared(plain: ByteArray, key: ByteArray, sealed: ByteArray): Pair<String, ByteArray> {
        val name = photos.sharedName(plain)
        if (photos.exists(name)) {
            val owner = messages.firstUsingFile(name)
            val ownerKey = owner?.mediaKey
            if (ownerKey != null && photos.readSealed(name)?.let { MediaCrypto.open(ownerKey, it) } != null) {
                return name to ownerKey
            }
        }
        photos.write(name, sealed)
        return name to key
    }

    /**
     * Moves photos and videos saved before files were shared into shared files, so copies of the
     * same picture end up as one file. Runs once at start; anything already moved is skipped.
     */
    suspend fun shareOldMedia() {
        for (m in messages.unsharedMedia()) {
            lock.withLock {
                mediaLock.withLock {
                    val old = m.mediaFile ?: return@withLock
                    val key = m.mediaKey ?: return@withLock
                    val sealed = photos.readSealed(old) ?: return@withLock
                    val plain = MediaCrypto.open(key, sealed) ?: return@withLock
                    val (name, useKey) = storeShared(plain, key, sealed)
                    if (messages.moveMediaFile(m.id, old, name, useKey) == 1) {
                        photos.delete(old)
                    } else {
                        sharedMediaDirty = true
                    }
                }
            }
        }
        sweepSharedMedia()
    }

    // ---------------------------------------------------------------- photos

    /** True if a caption leaves enough room in one relay message for the photo's details. */
    fun captionFits(caption: String) = payloadSize(caption, null) + PHOTO_OVERHEAD <= Session.MAX_PLAINTEXT

    /** Everything about a piece of media being sent, before encryption. */
    class MediaOut(
        val kind: Int,
        val plain: ByteArray,
        val width: Int = 0,
        val height: Int = 0,
        val durationMs: Long = 0,
        val name: String? = null,
        val mime: String? = null,
        val thumb: ByteArray? = null,
        val waveform: ByteArray? = null,
    )

    suspend fun sendPhoto(photo: PhotoStore.Prepared, caption: String, viewOnce: Boolean, replyTo: String?): Boolean =
        sendMedia(
            MediaOut(MessageEntity.KIND_PHOTO, photo.jpeg, photo.width, photo.height, thumb = photo.thumb, mime = "image/jpeg"),
            caption, viewOnce, replyTo,
        )

    /**
     * Encrypts media into this phone's media folder and queues it for upload. The chat message
     * itself is sent once the relay has the encrypted file (see [completeUpload]).
     */
    suspend fun sendMedia(
        media: MediaOut,
        caption: String,
        viewOnce: Boolean,
        replyTo: String?,
        stackId: String? = null,
        stackIndex: Int = 0,
    ): Boolean {
        val text = caption.trim()
        if (!captionFits(text)) return false
        if (media.plain.size > maxMediaBytes()) return false
        val canViewOnce = media.kind == MessageEntity.KIND_PHOTO || media.kind == MessageEntity.KIND_VIDEO
        val once = viewOnce && canViewOnce
        val newKey = MediaCrypto.newKey()
        val newSealed = MediaCrypto.seal(newKey, media.plain)
        mediaLock.withLock {
        // View-once media always gets a file of its own: it's destroyed as soon as it's seen.
        val (file, key) = if (once) {
            photos.newFileName().also { photos.write(it, newSealed) } to newKey
        } else {
            storeShared(media.plain, newKey, newSealed)
        }
        val sealed = if (key === newKey) newSealed else photos.readSealed(file) ?: return false
        val now = System.currentTimeMillis()
        val disappear = peers.get()?.disappearSeconds ?: 0
        messages.insert(
            MessageEntity(
                id = UUID.randomUUID().toString(),
                outgoing = true,
                body = text,
                sentAt = now,
                localAt = now,
                status = MessageEntity.PENDING,
                replyTo = replyTo,
                expireAt = if (disappear > 0) now + disappear * 1000 else null,
                isPhoto = media.kind == MessageEntity.KIND_PHOTO,
                viewOnce = once,
                mediaState = MessageEntity.MEDIA_UPLOADING,
                mediaKey = key,
                mediaHash = MediaCrypto.digest(sealed),
                mediaFile = file,
                mediaWidth = media.width,
                mediaHeight = media.height,
                thumb = if (once) null else media.thumb,
                mediaKind = media.kind,
                mediaName = media.name?.take(120),
                mediaMime = media.mime,
                mediaSize = media.plain.size.toLong(),
                mediaDuration = media.durationMs,
                waveform = media.waveform,
                stackId = stackId,
                stackIndex = stackIndex,
            )
        )
        }
        return true
    }

    /**
     * Sends up to [MAX_STACK] photos that show as one stack. Each is a message of its own with the
     * same stack id, so one that fails can be retried alone and older Nook versions simply show
     * separate photos. The first carries the caption and the reply. Returns how many were queued.
     */
    suspend fun sendStack(photos: List<MediaOut>, caption: String, replyTo: String?): Int {
        val stackId = UUID.randomUUID().toString()
        var queued = 0
        for (photo in photos.take(MAX_STACK)) {
            val first = queued == 0
            val ok = sendMedia(
                photo, if (first) caption else "", viewOnce = false, replyTo = if (first) replyTo else null,
                stackId = stackId, stackIndex = queued,
            )
            if (ok) queued++
        }
        return queued
    }

    suspend fun pendingUploads(): List<MessageEntity> = messages.pendingUploads()

    suspend fun pendingDownloads(): List<MessageEntity> = messages.pendingDownloads()

    suspend fun readSealed(m: MessageEntity): ByteArray? = m.mediaFile?.let { photos.readSealed(it) }

    /** The relay has the encrypted file: send the message that tells the other phone how to fetch it. */
    suspend fun completeUpload(id: String, url: String) {
        lock.withLock {
            db.withTransaction {
                val m = messages.get(id) ?: return@withTransaction
                if (m.deleted || m.mediaState != MessageEntity.MEDIA_UPLOADING) return@withTransaction
                val key = m.mediaKey ?: return@withTransaction
                val json = JSONObject()
                    .put("t", "p").put("id", m.id).put("b", m.body).put("ts", m.sentAt)
                    .put("u", url).put("k", b64(key)).put("h", m.mediaHash.orEmpty())
                    .put("w", m.mediaWidth).put("ht", m.mediaHeight)
                if (m.viewOnce) json.put("vo", true)
                if (m.replyTo != null) json.put("rp", m.replyTo)
                if (m.stackId != null) json.put("si", m.stackId).put("sx", m.stackIndex)
                json.put("kd", m.kind)
                m.mediaName?.let { json.put("n", it) }
                m.mediaMime?.let { json.put("mt", it) }
                if (m.mediaSize > 0) json.put("sz", m.mediaSize)
                if (m.mediaDuration > 0) json.put("du", m.mediaDuration)
                m.waveform?.let { json.put("wf", b64(it)) }
                m.expireAt?.let { json.put("ex", ((it - m.sentAt) / 1000).coerceAtLeast(1)) }
                val thumb = m.thumb
                if (thumb != null && json.toString().length + thumb.size * 2 < Session.MAX_PLAINTEXT) {
                    json.put("th", b64(thumb))
                }
                enqueue(json, messageId = m.id)
                if (m.viewOnce) {
                    // My own copy of a view-once photo goes as soon as it's on its way.
                    photos.delete(m.mediaFile)
                    messages.update(
                        m.copy(mediaUrl = url, mediaState = MessageEntity.MEDIA_READY, mediaKey = null, mediaFile = null)
                    )
                } else {
                    messages.update(m.copy(mediaUrl = url, mediaState = MessageEntity.MEDIA_READY, mediaError = null))
                }
                Unit
            }
        }
    }

    suspend fun failUpload(id: String, reason: String) {
        val m = messages.get(id) ?: return
        if (m.mediaState == MessageEntity.MEDIA_UPLOADING) {
            messages.update(m.copy(mediaState = MessageEntity.MEDIA_FAILED, mediaError = reason))
        }
    }

    suspend fun noteUploadProblem(id: String, reason: String?) {
        val m = messages.get(id) ?: return
        if (m.mediaError != reason) messages.update(m.copy(mediaError = reason))
    }

    suspend fun retryUpload(id: String) {
        val m = messages.get(id) ?: return
        if (m.mediaState == MessageEntity.MEDIA_FAILED) {
            messages.update(m.copy(mediaState = MessageEntity.MEDIA_UPLOADING, mediaError = null))
        }
    }

    /** Stores a downloaded photo after checking it is exactly the file the sender encrypted. */
    suspend fun completeDownload(id: String, sealed: ByteArray) {
        val m = messages.get(id) ?: return
        if (m.mediaState != MessageEntity.MEDIA_DOWNLOADING) return
        val key = m.mediaKey
        val plain = key?.let { MediaCrypto.open(it, sealed) }
        if (key == null || MediaCrypto.digest(sealed) != m.mediaHash || plain == null) {
            messages.update(m.copy(mediaState = MessageEntity.MEDIA_GONE, mediaUrl = null, mediaKey = null))
            return
        }
        mediaLock.withLock {
            val (file, useKey) = if (m.viewOnce) {
                photos.newFileName().also { photos.write(it, sealed) } to key
            } else {
                storeShared(plain, key, sealed)
            }
            val now = messages.get(id)
            if (now == null || now.mediaState != MessageEntity.MEDIA_DOWNLOADING) {
                dropFile(file)
                return
            }
            messages.update(now.copy(mediaState = MessageEntity.MEDIA_READY, mediaFile = file, mediaKey = useKey, mediaUrl = null))
        }
    }

    suspend fun markGone(id: String) {
        val m = messages.get(id) ?: return
        messages.update(m.copy(mediaState = MessageEntity.MEDIA_GONE, mediaUrl = null, mediaKey = null))
    }

    /** Asks the other phone to send a photo, video or file again that the relay no longer has. */
    suspend fun askAgain(id: String): Boolean = lock.withLock {
        db.withTransaction {
            val m = messages.get(id) ?: return@withTransaction false
            if (m.outgoing || m.deleted || m.viewOnce || m.mediaState != MessageEntity.MEDIA_GONE) return@withTransaction false
            messages.update(m.copy(mediaError = MessageEntity.GONE_ASKED))
            enqueue(JSONObject().put("t", "ra").put("id", id))
        }
    }

    /** They asked for [id] again: uploads it once more if it's still here, or tells them it isn't. */
    suspend fun sendMediaAgain(id: String) {
        val m = messages.get(id)
        // Already on its way.
        if (m?.mediaState == MessageEntity.MEDIA_UPLOADING) return
        val sealed = m?.takeIf { it.outgoing && !it.deleted && !it.viewOnce }?.let { readSealed(it) }
        lock.withLock {
            db.withTransaction {
                val now = messages.get(id)
                if (sealed == null || now == null || now.deleted) {
                    enqueue(JSONObject().put("t", "rn").put("id", id))
                } else {
                    // The file may have been stored again under another key since it was first sent.
                    messages.update(
                        now.copy(
                            mediaState = MessageEntity.MEDIA_UPLOADING, mediaError = null, mediaUrl = null,
                            mediaKey = m.mediaKey, mediaFile = m.mediaFile, mediaHash = MediaCrypto.digest(sealed),
                        )
                    )
                }
                Unit
            }
        }
    }

    /** After their view-once photo has been looked at: destroy it here and tell them. */
    suspend fun finishViewOnce(id: String) {
        lock.withLock {
            db.withTransaction {
                val m = messages.get(id) ?: return@withTransaction
                if (m.outgoing || !m.viewOnce || m.opened) return@withTransaction
                photos.delete(m.mediaFile)
                messages.update(
                    m.copy(
                        opened = true, mediaState = MessageEntity.MEDIA_GONE,
                        mediaKey = null, mediaFile = null, mediaUrl = null,
                    )
                )
                enqueue(JSONObject().put("t", "o").put("id", id))
                Unit
            }
        }
    }

    suspend fun search(query: String): List<MessageEntity> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return messages.search(escaped)
    }

    private fun PeerEntity.session() = SessionState(
        sendChain = sendChain,
        sendCounter = sendCounter,
        recvChain = recvChain,
        recvCounter = recvCounter,
        skipped = Session.decodeSkipped(skipped),
    )

    private fun PeerEntity.with(s: SessionState, relayId: String? = lastRelayId) = PeerEntity(
        id = id,
        name = name,
        publicKey = publicKey,
        safetyCode = safetyCode,
        inboxTopic = inboxTopic,
        outboxTopic = outboxTopic,
        sendChain = s.sendChain,
        sendCounter = s.sendCounter,
        recvChain = s.recvChain,
        recvCounter = s.recvCounter,
        skipped = Session.encodeSkipped(s.skipped),
        lastRelayId = relayId,
        pairedAt = pairedAt,
        disappearSeconds = disappearSeconds,
    )

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    companion object {
        /** How long the other phone gets to confirm an envelope on the laptop before it's sent again. */
        const val HELD_MS = 60_000L

        /** ntfy.sh keeps messages for 12 hours, so an unconfirmed one is posted again a little sooner. */
        const val REPOST_MS = 11 * 60 * 60 * 1000L

        /** How long to keep trying to get a message to a phone that doesn't confirm it. */
        private const val KEEP_UNCONFIRMED_MS = 14 * 24 * 60 * 60 * 1000L

        /** The most envelopes one receipt names. */
        private const val MAX_RECEIPT = 40

        /** Types whose loss doesn't matter, or that would answer each other for ever. */
        private val NO_RECEIPT = setOf("lk", "ty", "rt", "cl")

        /** Names an envelope in a receipt. */
        fun envelopeId(payload: String): String = MediaCrypto.digest(payload.trim().toByteArray()).take(24)

        private const val PLACEHOLDER_ID = "00000000-0000-0000-0000-000000000000"

        /** Room a photo message needs besides its caption (address, key, hash, size, preview). */
        private const val PHOTO_OVERHEAD = 1_900

        /** The most messages one long text is split into. */
        const val MAX_PARTS = 10

        /** The most photos that can go together as one stack. */
        const val MAX_STACK = 20

        /** What your own relay takes (15 MB is ntfy's default), with room for the encryption overhead. */
        const val MAX_MEDIA_BYTES = 14_500_000

        /** ntfy.sh takes files up to 2 MB, also with room for the encryption overhead. */
        const val MAX_NTFY_SH_BYTES = 1_950_000

        /** While the direct link is up, bigger files can go straight to the other phone. */
        const val MAX_DIRECT_MEDIA_BYTES = 49_000_000

        /** Same as DirectLink.URL_PREFIX, kept here so the data layer doesn't depend on transport. */
        const val DIRECT_URL_PREFIX = "nookdirect:"

        /** Set by the direct link while it is open. */
        @Volatile var directLinkUp = false

        /** The most the relay in use takes; kept up to date by the app container. */
        @Volatile var relayMediaBytes = MAX_NTFY_SH_BYTES

        /** The largest file that can be sent right now. */
        fun maxMediaBytes() = if (directLinkUp) MAX_DIRECT_MEDIA_BYTES else relayMediaBytes

        /** "2 MB", for telling people about [maxMediaBytes]. */
        fun maxMediaLabel() = when (maxMediaBytes()) {
            MAX_DIRECT_MEDIA_BYTES -> "49 MB"
            MAX_MEDIA_BYTES -> "14 MB"
            else -> "2 MB"
        }

        /** Why something is too big right now, and what helps. */
        fun tooBigText() = "That's over the ${maxMediaLabel()} limit right now." +
            if (directLinkUp) "" else " Bigger ones can go when Nook is open on both phones and they connect directly."

        /** Choices offered in the UI, in seconds. */
        val DISAPPEAR_OPTIONS = listOf(0L, 3_600L, 86_400L, 604_800L, 2_592_000L)

        fun disappearLabel(seconds: Long): String = when (seconds) {
            0L -> "Off"
            3_600L -> "1 hour"
            86_400L -> "24 hours"
            604_800L -> "7 days"
            2_592_000L -> "30 days"
            else -> "${seconds / 3600} hours"
        }

        private fun disappearNotice(seconds: Long) =
            if (seconds == 0L) "turned off disappearing messages"
            else "set messages to disappear after ${disappearLabel(seconds)}"
    }
}
