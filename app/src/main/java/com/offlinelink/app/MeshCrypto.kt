package com.offlinelink.app

import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class MeshCrypto(
    private val profile: Profile,
    private val ephemeral: java.security.KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
) {
    private val identity by lazy(Identity::signingIdentity)
    private val random = SecureRandom()
    private val sessions = mutableMapOf<String, Session>()

    fun sign(topology: Topology, timestamp: Long): MeshFrame.Notice {
        val contents = NodeNotice(profile.let { Peer(it.id, it.name) }, ephemeral.public.encoded,
            identity.second.encoded, timestamp, topology).encode()
        return MeshFrame.Notice(contents, Identity.sign(identity.first, contents), maxHops)
    }

    fun verify(frame: MeshFrame.Notice): NodeNotice? = runCatching {
        val notice = NodeNotice.read(frame.contents)
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(notice.certificate.inputStream()) as X509Certificate
        require(Identity.fingerprint(cert) == notice.peer.id)
        require(Identity.verify(cert, frame.contents, frame.signature))
        notice
    }.getOrNull()

    fun forget(id: String) {
        sessions.remove(id)
    }

    fun encrypt(mail: MeshFrame.Mail, remote: NodeNotice, payload: ByteArray): ByteArray {
        val nonce = ByteArray(12).also(random::nextBytes)
        return nonce + crypt(Cipher.ENCRYPT_MODE, mail, remote, nonce, payload)
    }

    fun decrypt(mail: MeshFrame.Mail, remote: NodeNotice): ByteArray? = runCatching {
        require(mail.content.size >= 28)
        crypt(Cipher.DECRYPT_MODE, mail, remote, mail.content.copyOfRange(0, 12),
            mail.content.copyOfRange(12, mail.content.size))
    }.getOrNull()

    private fun crypt(mode: Int, mail: MeshFrame.Mail, remote: NodeNotice, nonce: ByteArray, payload: ByteArray): ByteArray {
        val session = sessions[remote.peer.id]?.takeIf { it.publicKey.contentEquals(remote.key) } ?: run {
            val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(remote.key))
            val secret = KeyAgreement.getInstance("ECDH").run {
                init(ephemeral.private)
                doPhase(publicKey, true)
                generateSecret()
            }
            Session(remote.key, derive(secret, profile.id, remote.peer.id), derive(secret, remote.peer.id, profile.id))
                .also { sessions[remote.peer.id] = it }
        }
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, if (mode == Cipher.ENCRYPT_MODE) session.send else session.receive, GCMParameterSpec(128, nonce))
            updateAAD(mail.aad())
            doFinal(payload)
        }
    }

    private fun derive(secret: ByteArray, sender: String, recipient: String): SecretKeySpec {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(secret)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val key = mac.doFinal("OfflineLink/ECDH/v1/$sender/$recipient".toByteArray(Charsets.UTF_8) + byteArrayOf(1))
        return SecretKeySpec(key, "AES")
    }

    private data class Session(val publicKey: ByteArray, val send: SecretKeySpec, val receive: SecretKeySpec)
}
