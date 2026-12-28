package com.arnav.nook.crypto

import com.arnav.nook.transport.CallManager
import com.arnav.nook.transport.DirectLink
import com.arnav.nook.data.ChatRepository
import com.arnav.nook.data.VideoPrep
import com.arnav.nook.util.Format
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Run on the laptop with: gradlew.bat testDebugUnitTest */
class CryptoTest {

    private fun pair(): Pair<PairingResult, PairingResult> {
        val a = Identity.generate()
        val b = Identity.generate()
        return Pairing.derive(a, b.publicKey) to Pairing.derive(b, a.publicKey)
    }

    @Test
    fun hkdfMatchesRfc5869TestCase1() {
        fun h(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val okm = Primitives.hkdf(
            ikm = h("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
            salt = h("000102030405060708090a0b0c"),
            info = h("f0f1f2f3f4f5f6f7f8f9"),
            length = 42,
        )
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            Primitives.hex(okm),
        )
    }

    @Test
    fun bothSidesDeriveMatchingValues() {
        val (a, b) = pair()
        assertEquals(a.safetyCode, b.safetyCode)
        assertEquals(a.outboxTopic, b.inboxTopic)
        assertEquals(a.inboxTopic, b.outboxTopic)
        assertNotEquals(a.inboxTopic, a.outboxTopic)
        assertArrayEquals(a.session.sendChain, b.session.recvChain)
        assertArrayEquals(a.session.recvChain, b.session.sendChain)
        assertTrue(a.inboxTopic.matches(Regex("[A-Za-z0-9_-]{1,64}")))
    }

    @Test
    fun pairingCodeRoundTripsAndRejectsTypos() {
        val id = Identity.generate()
        val code = id.pairingCode()
        assertArrayEquals(id.publicKey, PairingCode.decode(code))
        val broken = code.dropLast(1) + if (code.last() == 'A') 'B' else 'A'
        assertNull(PairingCode.decode(broken))
        assertNull(PairingCode.decode("hello"))
    }

    @Test(expected = Pairing.SamePhoneException::class)
    fun scanningOwnCodeIsRejected() {
        val a = Identity.generate()
        Pairing.derive(a, a.publicKey)
    }

    @Test
    fun conversationInBothDirections() {
        val (pa, pb) = pair()
        var a = pa.session
        var b = pb.session
        repeat(20) { i ->
            val e1 = Session.encrypt(a, "hi $i".toByteArray()); a = e1.state
            val d1 = Session.decrypt(b, e1.envelope)!!; b = d1.state
            assertEquals("hi $i", String(d1.plaintext))

            val e2 = Session.encrypt(b, "hey $i".toByteArray()); b = e2.state
            val d2 = Session.decrypt(a, e2.envelope)!!; a = d2.state
            assertEquals("hey $i", String(d2.plaintext))
        }
    }

    @Test
    fun duplicatesAndReplaysAreDropped() {
        val (pa, pb) = pair()
        val e = Session.encrypt(pa.session, "once".toByteArray())
        val d = Session.decrypt(pb.session, e.envelope)!!
        assertNull(Session.decrypt(d.state, e.envelope))
    }

    @Test
    fun outOfOrderMessagesStillDecryptOnce() {
        val (pa, pb) = pair()
        var a = pa.session
        val envelopes = (0 until 5).map { i -> Session.encrypt(a, "m$i".toByteArray()).also { a = it.state }.envelope }
        var b = pb.session
        for (i in listOf(3, 0, 4, 1, 2)) {
            val d = Session.decrypt(b, envelopes[i])!!
            assertEquals("m$i", String(d.plaintext))
            b = d.state
        }
        for (env in envelopes) assertNull(Session.decrypt(b, env))
        assertTrue(b.skipped.isEmpty())
    }

    @Test
    fun tamperingAndStrangersAreRejectedWithoutChangingState() {
        val (pa, pb) = pair()
        val e = Session.encrypt(pa.session, "secret".toByteArray())
        val tampered = e.envelope.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertNull(Session.decrypt(pb.session, tampered))

        val (stranger, _) = pair()
        val junk = Session.encrypt(stranger.session, "spam".toByteArray()).envelope
        assertNull(Session.decrypt(pb.session, junk))

        // The real message still works afterwards.
        assertNotNull(Session.decrypt(pb.session, e.envelope))
    }

    @Test
    fun paddingHidesLength() {
        val (pa, _) = pair()
        val short = Session.encrypt(pa.session, "k".toByteArray()).envelope
        val longer = Session.encrypt(pa.session, ByteArray(200) { 'x'.code.toByte() }).envelope
        assertEquals(short.size, longer.size)
    }

    @Test
    fun largestMessageFitsInOneRelayMessage() {
        val (pa, _) = pair()
        val env = Session.encrypt(pa.session, ByteArray(Session.MAX_PLAINTEXT)).envelope
        val b64 = java.util.Base64.getEncoder().encodeToString(env)
        assertTrue("was ${b64.length}", b64.length <= 4096)
    }

    @Test
    fun skippedKeysSurviveStorage() {
        val map = mapOf(3L to ByteArray(32) { 1 }, 9L to ByteArray(32) { 2 })
        val back = Session.decodeSkipped(Session.encodeSkipped(map))
        assertEquals(map.keys, back.keys)
        assertArrayEquals(map[9L], back[9L])
    }

    @Test
    fun inviteCodesNormalizeAndDeriveTheSameOnBothSides() {
        val code = Invite.newCode()
        assertEquals(12, code.length)
        val typed = Invite.pretty(code).lowercase().replace('0', 'o').replace("-", " ")
        assertEquals(code, Invite.normalize(typed))
        assertNull(Invite.normalize("ABC"))
        assertNull(Invite.normalize("ABCD-EFGH-JKMU"))
        val a = Invite.derive(code)
        val b = Invite.derive(Invite.normalize(typed)!!)
        assertEquals(a.topic, b.topic)
        assertArrayEquals(a.key, b.key)
        assertTrue(a.topic.matches(Regex("[A-Za-z0-9_-]{1,64}")))
    }

    @Test
    fun inviteExchangeOnlyWorksWithTheRightCodeAndRole() {
        val host = Identity.generate()
        val joiner = Identity.generate()
        val keys = Invite.derive(Invite.newCode())
        val fromJoiner = Invite.seal(keys, Invite.JOINER, joiner.publicKey)
        val fromHost = Invite.seal(keys, Invite.HOST, host.publicKey)
        assertArrayEquals(joiner.publicKey, Invite.open(keys, Invite.JOINER, fromJoiner))
        assertArrayEquals(host.publicKey, Invite.open(keys, Invite.HOST, fromHost))
        // A message can't be reflected back as the other role.
        assertNull(Invite.open(keys, Invite.HOST, fromJoiner))
        // Someone with a different code can't read or fake anything.
        val wrong = Invite.derive(Invite.newCode())
        assertNull(Invite.open(wrong, Invite.JOINER, fromJoiner))
        val forged = Invite.seal(wrong, Invite.JOINER, Identity.generate().publicKey)
        assertNull(Invite.open(keys, Invite.JOINER, forged))
    }

    @Test
    fun mediaRoundTripAndTamperCheck() {
        val key = MediaCrypto.newKey()
        val photo = ByteArray(50_000) { (it % 251).toByte() }
        val sealed = MediaCrypto.seal(key, photo)
        assertArrayEquals(photo, MediaCrypto.open(key, sealed))
        sealed[100] = (sealed[100].toInt() xor 1).toByte()
        assertNull(MediaCrypto.open(key, sealed))
        assertNull(MediaCrypto.open(MediaCrypto.newKey(), MediaCrypto.seal(key, photo)))
    }

    // ---- backups (fewer PBKDF2 rounds than real backups, to keep the tests quick)

    private fun sealBackup(data: ByteArray, pass: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        BackupCrypto.sealing(out, pass.toCharArray(), rounds = 100_000).use { it.write(data) }
        return out.toByteArray()
    }

    private fun openBackup(sealed: ByteArray, pass: String): ByteArray =
        BackupCrypto.opening(java.io.ByteArrayInputStream(sealed), pass.toCharArray()).use { it.readBytes() }

    @Test
    fun backupRoundTripsAcrossManyChunks() {
        val data = ByteArray(3 * (1 shl 20) + 12_345) { (it * 31 % 253).toByte() }
        assertArrayEquals(data, openBackup(sealBackup(data, "correct horse battery"), "correct horse battery"))
        assertArrayEquals(ByteArray(0), openBackup(sealBackup(ByteArray(0), "correct horse battery"), "correct horse battery"))
    }

    @Test(expected = BackupCrypto.WrongPassphraseException::class)
    fun backupRejectsWrongPassphrase() {
        openBackup(sealBackup(ByteArray(5000) { 7 }, "correct horse battery"), "correct horse batterz")
    }

    @Test
    fun backupRejectsTamperingAndCuttingOff() {
        val data = ByteArray(2 * (1 shl 20) + 10) { (it % 199).toByte() }
        val sealed = sealBackup(data, "correct horse battery")

        val flipped = sealed.copyOf().also { it[it.size - 40] = (it[it.size - 40].toInt() xor 1).toByte() }
        var failed = false
        try { openBackup(flipped, "correct horse battery") } catch (e: BackupCrypto.DamagedException) { failed = true }
        assertTrue(failed)

        // Drop the last chunk entirely: the end of a whole chunk, so only the "last" flag can catch it.
        val fullChunk = 1 + 4 + 12 + (1 shl 20) + 16
        val cut = sealed.copyOf(28 + fullChunk * 2)
        failed = false
        try { openBackup(cut, "correct horse battery") } catch (e: BackupCrypto.DamagedException) { failed = true }
        assertTrue(failed)
    }

    @Test
    fun restoredPhoneSkipsAheadAndIsStillUnderstood() {
        val (pa, pb) = pair()
        var a = pa.session
        var b = pb.session
        repeat(3) {
            val e = Session.encrypt(a, "before".toByteArray()); a = e.state
            b = Session.decrypt(b, e.envelope)!!.state
        }
        // The backup holds `a` as it is now; the old install then sends a few more.
        val backup = a
        repeat(5) {
            val e = Session.encrypt(a, "old phone".toByteArray()); a = e.state
            b = Session.decrypt(b, e.envelope)!!.state
        }
        val restored = Session.skipAhead(backup)
        assertEquals(backup.sendCounter + Session.RESTORE_JUMP, restored.sendCounter)
        val e = Session.encrypt(restored, "new phone".toByteArray())
        val d = Session.decrypt(b, e.envelope)
        assertNotNull(d)
        assertEquals("new phone", String(d!!.plaintext))
        // Without the jump the new phone would reuse numbers the other side has already seen.
        assertNull(Session.decrypt(b, Session.encrypt(backup, "reused".toByteArray()).envelope))
    }

    @Test
    fun repeatsAreRecognisedButFreshAndSkippedOnesAreNot() {
        val (a, b) = pair()
        val one = Session.encrypt(a.session, "one".toByteArray())
        val two = Session.encrypt(one.state, "two".toByteArray())
        assertFalse(Session.isRepeat(b.session, one.envelope))
        val gotTwo = Session.decrypt(b.session, two.envelope)!!.state
        // "one" was skipped over, so it can still arrive; "two" can't be read twice.
        assertFalse(Session.isRepeat(gotTwo, one.envelope))
        assertTrue(Session.isRepeat(gotTwo, two.envelope))
        assertNull(Session.decrypt(gotTwo, two.envelope))
        assertFalse(Session.isRepeat(gotTwo, "junk".toByteArray()))
    }

    // ---------------------------------------------------------------- splitting long messages

    private fun split(text: String, max: Int) = Format.split(text) { part, _ -> part.toByteArray().size <= max }

    @Test
    fun shortTextStaysWhole() {
        assertEquals(listOf("hello there"), split("  hello there ", 100))
        assertEquals(emptyList<String>(), split("   ", 100))
    }

    @Test
    fun longTextIsCutAtSentencesAndWordsWithoutLosingAny() {
        val text = (1..400).joinToString(" ") { if (it % 9 == 0) "word$it." else "word$it" }
        val parts = split(text, 200)
        assertTrue(parts.size > 5)
        assertTrue(parts.all { it.toByteArray().size <= 200 })
        assertEquals(text, parts.joinToString(" "))
        assertTrue(parts.first().endsWith("."))
    }

    @Test
    fun textWithoutSpacesIsCutBetweenCharacters() {
        val text = "\uD83D\uDE00".repeat(300)
        val parts = split(text, 101)
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.all { it.toByteArray().size <= 101 && !it.last().isHighSurrogate() })
        val hindi = "\u0928\u092E\u0938".repeat(400)
        assertEquals(hindi, split(hindi, 250).joinToString(""))
    }

    // ---------------------------------------------------------------- fitting videos to the relay

    @Test
    fun videoQualityFollowsTheSizeLimit() {
        assertEquals(720, VideoPrep.qualityFor(60_000, false, ChatRepository.MAX_MEDIA_BYTES)!!.height)
        assertEquals(1_500_000, VideoPrep.qualityFor(60_000, false, ChatRepository.MAX_MEDIA_BYTES)!!.bitrate)
        assertNotNull(VideoPrep.qualityFor(30_000, false, ChatRepository.MAX_NTFY_SH_BYTES))
        assertNull(VideoPrep.qualityFor(60_000, false, ChatRepository.MAX_NTFY_SH_BYTES))
        for (ms in listOf(1L, 5_000L, 15_000L, 30_000L)) {
            val q = VideoPrep.qualityFor(ms, false, ChatRepository.MAX_NTFY_SH_BYTES)!!
            assertTrue((q.bitrate + 135_000L) * ms / 8000 <= ChatRepository.MAX_NTFY_SH_BYTES)
        }
    }

    @Test
    fun callRelayPasswordMatchesTheLaptop() {
        // The laptop's setup script makes the same key, so this value must never change.
        assertEquals(
            "53a01f0f5d86f504af1fc30eb817b559d4e92c3ea1c5ac2038668d26867c8832", CallManager.relayPassword(" tk_abcdefghijklmnopqrstuvwxyz123 \n"),
        )
    }

    @Test
    fun callOfferAlwaysFitsInOneMessage() {
        val random = java.util.Random(1)
        val addresses = (1..60).joinToString("") {
            "a=candidate:${random.nextInt(Int.MAX_VALUE)} 1 udp ${random.nextInt(Int.MAX_VALUE)} 2401:${random.nextInt(9999)}:" +
                "${random.nextInt(9999)}::${random.nextInt(9999)} ${random.nextInt(65535)} typ host\r\n"
        }
        val relay = "a=candidate:1 1 udp 2 192.0.2.1 49152 typ relay raddr 0.0.0.0 rport 0\r\n"
        val packed = CallManager.fit("v=0\r\n$addresses$relay")
        assertTrue(packed.length + 150 <= Session.MAX_PLAINTEXT)
        val back = DirectLink.unpack(packed)!!
        assertTrue(relay in back)
        assertTrue("typ host" in back)
    }
}
