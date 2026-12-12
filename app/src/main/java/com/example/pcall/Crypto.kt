package com.example.pcall
import java.nio.ByteBuffer
import java.security.*
import java.security.spec.*
import javax.crypto.*
import javax.crypto.spec.*

object Crypto {
    const val FRAMES_PER_EPOCH = 150
    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    fun shared(priv: PrivateKey, pub: ByteArray): ByteArray {
        val p = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(pub))
        return KeyAgreement.getInstance("ECDH").apply { init(priv); doPhase(p, true) }.generateSecret()
    }
    fun hmac(k: ByteArray, d: String): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k, "HmacSHA256")) }.doFinal(d.toByteArray())
    fun sas(a: ByteArray, b: ByteArray): String {
        val (x, y) = if (a.toList().toString() < b.toList().toString()) a to b else b to a
        val h = MessageDigest.getInstance("SHA-256").digest(x + y)
        return "%06d".format(((h[0].toInt() and 255) shl 16 or ((h[1].toInt() and 255) shl 8) or (h[2].toInt() and 255)) % 1000000)
    }
    class Chain(secret: ByteArray, private val role: Int) {
        private var key = hmac(secret, "chain$role"); private var epoch = 0; var last = -1L
        @Synchronized fun keyFor(e: Int): ByteArray? { if (e < epoch) return null; while (epoch < e) { key = hmac(key, "next"); epoch++ }; return key }
        fun roleId() = role
    }
    private fun nonce(role: Int, seq: Long) = ByteBuffer.allocate(12).put(role.toByte()).putLong(seq).array()
    fun seal(c: Chain, seq: Long, pcm: ByteArray): ByteArray {
        val k = c.keyFor((seq / FRAMES_PER_EPOCH).toInt()) ?: error("epoch")
        val ci = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, nonce(c.roleId(), seq))) }
        return ByteBuffer.allocate(9).put(c.roleId().toByte()).putLong(seq).array() + ci.doFinal(pcm)
    }
    fun open(c: Chain, pkt: ByteArray): ByteArray? = try {
        val bb = ByteBuffer.wrap(pkt); val role = bb.get().toInt(); val seq = bb.getLong()
        if (role != c.roleId() || seq <= c.last) null else {
            val k = c.keyFor((seq / FRAMES_PER_EPOCH).toInt())!!
            val ci = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, nonce(role, seq))) }
            ci.doFinal(pkt, 9, pkt.size - 9).also { c.last = seq }
        }
    } catch (e: Exception) { null }
}
