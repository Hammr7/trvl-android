package com.trvl.app.nebula

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom

class CryptoTest {
    private val keys = NbxCrypto.derive(randomBytes(32))

    private fun expect(error: NebulaError, block: () -> Unit) {
        try {
            block()
            fail("expected $error")
        } catch (e: NebulaException) {
            assertEquals(e.message, error, e.error)
        }
    }

    @Test
    fun boxRoundTrip() {
        val json = """{"hello":"world","n":[1,2,3]}"""
        val box = Publish.seal(keys, Publish.pack(json))
        assertEquals(json, NbxCrypto.unpack(NbxCrypto.openBox(keys, box)).toString(Charsets.UTF_8))
    }

    @Test
    fun tamperedBoxIsRejected() {
        val box = Publish.seal(keys, Publish.pack("{}"))
        box[20] = (box[20].toInt() xor 1).toByte()
        expect(NebulaError.CORRUPT) { NbxCrypto.openBox(keys, box) }
    }

    @Test
    fun wrongKeyIsRejected() {
        val box = Publish.seal(keys, Publish.pack("{}"))
        expect(NebulaError.CORRUPT) { NbxCrypto.openBox(NbxCrypto.derive(randomBytes(32)), box) }
    }

    @Test
    fun tooShortBoxAndBadLengthAreRejected() {
        expect(NebulaError.CORRUPT) { NbxCrypto.openBox(keys, ByteArray(31)) }
        expect(NebulaError.CORRUPT) { NbxCrypto.unpack(byteArrayOf(0, 0, 1, 0, 1, 2)) } // claims 256 bytes, has 2
        expect(NebulaError.CORRUPT) { NbxCrypto.unpack(byteArrayOf(0, 0, 0, 3, 1, 2, 3)) } // not zlib
    }

    @Test
    fun signedDocumentVerifies() {
        val priv = Ed25519PrivateKeyParameters(SecureRandom())
        val fpr = NbxCrypto.hex(NbxCrypto.sha256(priv.generatePublicKey().encoded).copyOf(8))
        val doc = Publish.sign(priv, JSONObject().put("c", "X").put("ts", 5))
        assertEquals("X", NbxCrypto.verifySigned(doc, fpr).getString("c"))
    }

    @Test
    fun keyFromAnotherCatalogIsRejected() {
        val priv = Ed25519PrivateKeyParameters(SecureRandom())
        val doc = Publish.sign(priv, JSONObject().put("c", "X"))
        expect(NebulaError.NOT_THIS_CATALOG) { NbxCrypto.verifySigned(doc, "0011223344556677") }
    }

    @Test
    fun signatureByAnotherKeyIsRejected() {
        // Signed by an attacker but carrying the real public key: the fingerprint matches, the signature does not.
        val real = Ed25519PrivateKeyParameters(SecureRandom())
        val fpr = NbxCrypto.hex(NbxCrypto.sha256(real.generatePublicKey().encoded).copyOf(8))
        val forged = Publish.sign(Ed25519PrivateKeyParameters(SecureRandom()), JSONObject().put("c", "X"), real.generatePublicKey().encoded)
        expect(NebulaError.BAD_SIGNATURE) { NbxCrypto.verifySigned(forged, fpr) }
    }

    @Test
    fun codeIsNormalisedLikeTheOriginal() {
        assertEquals("J2XGBJQNSZTOURA32O5S", NbxCrypto.normalizeCode(" j2xg-bjqn-szto-ura3-2o5s "))
        assertEquals("OIBA", NbxCrypto.normalizeCode("01 8a"))
        assertTrue(NbxCrypto.isValidCode("J2XGBJQNSZTOURA32O5S"))
        assertFalse(NbxCrypto.isValidCode("J2XGBJQNSZTOURA32O5"))
        assertFalse(NbxCrypto.isValidCode("J2XGBJQNSZTOURA32O59"))
    }

    @Test
    fun slotDependsOnlyOnTheNormalisedCode() {
        val (a, ka) = NbxCrypto.slotKeys("J2XG-BJQN-SZTO-URA3-2O5S")
        val (b, kb) = NbxCrypto.slotKeys("j2xgbjqnszto ura32o5s")
        assertEquals(12, a.length)
        assertEquals(a, b)
        assertArrayEquals(ka.enc, kb.enc)
        assertArrayEquals(ka.mac, kb.mac)
    }
}
