package com.offlinelink.app

import android.annotation.SuppressLint
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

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

    // Offline peers issue their own certificates. TLS proves key possession and the
    // selected device is pinned by its public key instead of a public certificate authority.
    @SuppressLint("CustomX509TrustManager")
    fun tls(expectedPeer: String?): SSLContext {
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        factory.init(keyStore(), null)
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = verify(chain)
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = verify(chain)

            private fun verify(chain: Array<X509Certificate>?) {
                val certificate = chain?.singleOrNull() ?: throw CertificateException("Missing peer identity")
                try {
                    certificate.checkValidity()
                    certificate.verify(certificate.publicKey)
                } catch (error: Exception) {
                    throw CertificateException("Invalid peer identity", error)
                }
                if (expectedPeer != null && fingerprint(certificate) != expectedPeer) {
                    throw CertificateException("The connected device does not match the selected fingerprint")
                }
            }
        }
        return SSLContext.getInstance("TLSv1.3").apply { init(factory.keyManagers, arrayOf(trust), null) }
    }
}
