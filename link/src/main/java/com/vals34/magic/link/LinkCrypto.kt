package com.vals34.magic.link

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Primitives de la plateforme Java (javax.crypto) : rien n'est réécrit à la main. */
object LinkCrypto {
    const val SECRET_BYTES = 32
    const val MIN_SECRET_BYTES = 16
    const val MAX_SECRET_BYTES = 64
    private const val HMAC = "HmacSHA256"
    private const val PBKDF2 = "PBKDF2WithHmacSHA256" // dispo sur Android depuis l'API 26 (= minSdk)
    private const val PBKDF2_ITERATIONS = 20_000
    private val PBKDF2_SALT = "magic-aruco-link/v1".toByteArray(Charsets.UTF_8)
    private val DISCOVERY_KEY = "magic-aruco-discovery/v1".toByteArray(Charsets.UTF_8)
    private val random = SecureRandom()

    fun hmac(secret: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance(HMAC).run { init(SecretKeySpec(secret, HMAC)); doFinal(data) }

    fun hmacB64(secret: ByteArray, text: String, bytes: Int = 32): String =
        b64url(hmac(secret, text.toByteArray(Charsets.UTF_8)).copyOf(bytes))

    fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    fun randomSecret(): ByteArray = ByteArray(SECRET_BYTES).also(random::nextBytes)

    fun randomCode(): String = random.nextInt(1_000_000).toString().padStart(6, '0')

    fun nonce(bytes: Int = 12): String = b64url(ByteArray(bytes).also(random::nextBytes))

    fun isValidCode(code: String): Boolean = code.length == 6 && code.all { it in '0'..'9' }

    /**
     * Secret dérivé du code à 6 chiffres (PBKDF2), pour l'appairage « par code » sans QR.
     * Limite assumée : 10^6 codes possibles, donc un attaquant qui capte une trame peut retrouver
     * le code hors ligne. Le QR (secret aléatoire 256 bits) est plus sûr : voir ReceiverConfig.codePairing.
     */
    fun secretFromCode(code: String): ByteArray {
        require(isValidCode(code)) { "code à 6 chiffres attendu" }
        val spec = PBEKeySpec(code.toCharArray(), PBKDF2_SALT, PBKDF2_ITERATIONS, SECRET_BYTES * 8)
        return SecretKeyFactory.getInstance(PBKDF2).generateSecret(spec).encoded
    }

    /** Étiquette publique annoncée sur le réseau (NSD / UDP) : ne révèle pas le code en clair. */
    fun discoveryTag(code: String): String =
        hmac(DISCOVERY_KEY, code.toByteArray(Charsets.UTF_8)).copyOf(6).joinToString("") { "%02x".format(it) }

    fun b64url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun fromB64url(text: String): ByteArray? = runCatching { Base64.getUrlDecoder().decode(text) }.getOrNull()
}
