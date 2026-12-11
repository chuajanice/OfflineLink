package com.offlinelink.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate

internal object Identity {
    private const val alias = "offlinelink-tls-identity"
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun deviceId(): String {
        val store = keyStore()
        if (!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                        .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                        .build()
                )
            }.generateKeyPair()
        }
        return fingerprint(store.getCertificate(alias) as X509Certificate)
    }

    fun signingIdentity(): Pair<PrivateKey, X509Certificate> {
        val store = keyStore()
        return (store.getKey(alias, null) as PrivateKey) to (store.getCertificate(alias) as X509Certificate)
    }

    fun sign(key: PrivateKey, contents: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
        initSign(key)
        update(contents)
        sign()
    }

    fun verify(certificate: X509Certificate, contents: ByteArray, signature: ByteArray): Boolean =
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(certificate.publicKey)
            update(contents)
            verify(signature)
        }

    fun fingerprint(certificate: X509Certificate): String = MessageDigest.getInstance("SHA-256")
        .digest(certificate.publicKey.encoded).joinToString("") { "%02x".format(it) }
}
