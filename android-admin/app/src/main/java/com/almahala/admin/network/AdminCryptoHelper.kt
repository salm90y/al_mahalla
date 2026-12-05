package com.almahala.admin.network

import android.util.Base64
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object AdminCryptoHelper {
    private const val PREFIX_LEGACY = "ENC::"
    private const val PREFIX_GCM = "ENC::GCM::"
    private const val GCM_TAG_LENGTH = 128

    private fun normalizeConvId(convId: String): String {
        return convId.split("_").map { it.trim().lowercase() }.sorted().joinToString("_")
    }

    private fun deriveKey256(convId: String): SecretKeySpec {
        val norm = normalizeConvId(convId)
        val sha = MessageDigest.getInstance("SHA-256")
            .digest(("almahalla_conv_salt_" + norm).toByteArray(Charsets.UTF_8))
        return SecretKeySpec(sha, "AES")
    }

    private fun deriveKeyLegacy(convId: String): Pair<SecretKeySpec, IvParameterSpec> {
        val norm = normalizeConvId(convId)
        val sha = MessageDigest.getInstance("SHA-256")
            .digest(("ps1_chat_salt_" + norm).toByteArray(Charsets.UTF_8))
        return Pair(SecretKeySpec(sha.copyOfRange(0, 16), "AES"), IvParameterSpec(sha.copyOfRange(16, 32)))
    }

    private fun deriveUniversalKeyLegacy(): Pair<SecretKeySpec, IvParameterSpec> {
        val sha = MessageDigest.getInstance("SHA-256")
            .digest("ps1_chat_universal_v1_salt".toByteArray(Charsets.UTF_8))
        return Pair(SecretKeySpec(sha.copyOfRange(0, 16), "AES"), IvParameterSpec(sha.copyOfRange(16, 32)))
    }

    fun decrypt(cipherText: String, convId: String): String {
        if (!cipherText.startsWith(PREFIX_LEGACY)) return cipherText

        if (cipherText.startsWith(PREFIX_GCM)) {
            try {
                val parts = cipherText.removePrefix(PREFIX_GCM).split("::")
                if (parts.size == 2) {
                    val iv = Base64.decode(parts[0], Base64.DEFAULT)
                    val cipherBytes = Base64.decode(parts[1], Base64.DEFAULT)
                    val key = deriveKey256(convId)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH, iv))
                    return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
                }
            } catch (_: Exception) {}
        }

        val clean = cipherText.removePrefix(PREFIX_LEGACY)
        val decodedBytes = try {
            Base64.decode(clean, Base64.DEFAULT)
        } catch (_: Exception) {
            return cipherText
        }

        try {
            val (key, iv) = deriveUniversalKeyLegacy()
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, key, iv)
            return String(cipher.doFinal(decodedBytes), Charsets.UTF_8)
        } catch (_: Exception) {}

        try {
            val (key, iv) = deriveKeyLegacy(convId)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, key, iv)
            return String(cipher.doFinal(decodedBytes), Charsets.UTF_8)
        } catch (_: Exception) {}

        return cipherText
    }
}
