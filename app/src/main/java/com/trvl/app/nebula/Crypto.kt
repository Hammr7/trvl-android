package com.trvl.app.nebula

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-128 key and HMAC-SHA256 key of one "box" (sobre). */
class BoxKeys(val enc: ByteArray, val mac: ByteArray)

/**
 * The NBX format of the Nebula catalog, as the Kodi addon and the original app read it:
 * an Ed25519-signed manifest, boxes of `IV(16) | AES-128-CTR ciphertext | HMAC-SHA256 tag(16)`,
 * and inside each box `u32 big-endian length | zlib(JSON) | padding`.
 */
object NbxCrypto {
    private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /** Upper bound for one decompressed box (external input: a zip bomb must not exhaust RAM). */
    const val MAX_PLAIN_BYTES = 128 * 1024 * 1024

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        for (p in parts) mac.update(p)
        return mac.doFinal()
    }

    fun derive(key: ByteArray): BoxKeys =
        BoxKeys(hmac(key, "nbx/enc".toByteArray()).copyOf(16), hmac(key, "nbx/mac".toByteArray()))

    /** The day's code as people type it: no dashes or spaces, upper case, and 0/1/8 read as O/I/B (base32 has no digits 0, 1, 8). */
    fun normalizeCode(code: String): String =
        code.trim().uppercase().replace("-", "").replace(" ", "")
            .replace('0', 'O').replace('1', 'I').replace('8', 'B')

    /** A usable day code: 20 base32 characters once normalised. */
    fun isValidCode(code: String): Boolean = code.length == 20 && code.all { it in BASE32 }

    /** Slot id (hex) under which the manifest keeps the data key for [code], and the keys that open it. */
    fun slotKeys(code: String): Pair<String, BoxKeys> {
        val c = normalizeCode(code).toByteArray()
        val slot = hex(hmac(c, "nbx/slot-id".toByteArray()).copyOf(6))
        return slot to derive(hmac(c, "nbx/slot-key".toByteArray()))
    }

    /** Checks the tag (constant time), then decrypts. Throws [NebulaException] (CORRUPT) on a bad tag or size. */
    fun openBox(keys: BoxKeys, box: ByteArray): ByteArray {
        if (box.size < 32) throw NebulaException(NebulaError.CORRUPT, "box shorter than IV + tag")
        val iv = box.copyOfRange(0, 16)
        val ct = box.copyOfRange(16, box.size - 16)
        val tag = box.copyOfRange(box.size - 16, box.size)
        val want = hmac(keys.mac, iv, ct).copyOf(16)
        if (!MessageDigest.isEqual(want, tag)) throw NebulaException(NebulaError.CORRUPT, "box tag mismatch (damaged file or wrong key)")
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.enc, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(ct)
    }

    /** `u32 BE length | zlib | padding` → the inflated bytes, at most [MAX_PLAIN_BYTES]. */
    fun unpack(plain: ByteArray): ByteArray {
        if (plain.size < 4) throw NebulaException(NebulaError.CORRUPT, "box payload too short")
        val n = ((plain[0].toLong() and 0xff) shl 24) or ((plain[1].toLong() and 0xff) shl 16) or
            ((plain[2].toLong() and 0xff) shl 8) or (plain[3].toLong() and 0xff)
        if (n > plain.size - 4) throw NebulaException(NebulaError.CORRUPT, "box length beyond payload")
        val inflater = Inflater()
        try {
            inflater.setInput(plain, 4, n.toInt())
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val k = inflater.inflate(buf)
                if (k == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw NebulaException(NebulaError.CORRUPT, "truncated zlib stream")
                }
                out.write(buf, 0, k)
                if (out.size() > MAX_PLAIN_BYTES) throw NebulaException(NebulaError.CORRUPT, "box inflates beyond the size cap")
            }
            return out.toByteArray()
        } catch (e: DataFormatException) {
            throw NebulaException(NebulaError.CORRUPT, "bad zlib stream", e)
        } finally {
            inflater.end()
        }
    }

    /**
     * A signed document `{"p": b64(payload), "s": b64(sig), "k": b64(pubkey)}`: the public key must hash to the
     * catalog's fingerprint (first 8 bytes of SHA-256, hex) and sign the payload. Returns the payload as JSON.
     */
    fun verifySigned(raw: ByteArray, fingerprint: String): JSONObject {
        val outer = try {
            JSONObject(String(raw, Charsets.UTF_8))
        } catch (e: Exception) {
            throw NebulaException(NebulaError.NOT_THIS_CATALOG, "signed document is not JSON", e)
        }
        val p = b64(outer.optString("p"))
        val sig = b64(outer.optString("s"))
        val pub = b64(outer.optString("k"))
        if (hex(sha256(pub).copyOf(8)) != fingerprint) {
            throw NebulaException(NebulaError.NOT_THIS_CATALOG, "public key does not match the catalog fingerprint")
        }
        if (pub.size != 32 || sig.size != 64) throw NebulaException(NebulaError.BAD_SIGNATURE, "malformed key or signature")
        val verifier = Ed25519Signer()
        verifier.init(false, Ed25519PublicKeyParameters(pub, 0))
        verifier.update(p, 0, p.size)
        if (!verifier.verifySignature(sig)) throw NebulaException(NebulaError.BAD_SIGNATURE, "Ed25519 signature is not valid")
        return try {
            JSONObject(String(p, Charsets.UTF_8))
        } catch (e: Exception) {
            throw NebulaException(NebulaError.NOT_THIS_CATALOG, "signed payload is not JSON", e)
        }
    }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun b64(text: String): ByteArray = try {
        Base64.getDecoder().decode(text.trim())
    } catch (e: IllegalArgumentException) {
        throw NebulaException(NebulaError.CORRUPT, "invalid base64", e)
    }
}
