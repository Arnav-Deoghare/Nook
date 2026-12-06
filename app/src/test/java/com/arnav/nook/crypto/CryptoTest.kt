package com.arnav.nook.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
}
