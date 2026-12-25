package yipada.core

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.{GCMParameterSpec, SecretKeySpec}

trait EncryptionService {
  def encrypt(plaintext: String): String
  def decrypt(ciphertext: String): String
}

object EncryptionService {
  private val AES_GCM          = "AES/GCM/NoPadding"
  private val GCM_NONCE_LENGTH = 12  // 96 bits
  private val GCM_TAG_LENGTH   = 128 // 128 bits auth tag
  private val VERSION_PREFIX   = "v1:"

  def fromKey(base64Key: String): EncryptionService = {
    val keyBytes = Base64.getDecoder.decode(base64Key)
    require(keyBytes.length == 32, s"Encryption key must be 256 bits (32 bytes), got ${keyBytes.length}")
    val secretKey = new SecretKeySpec(keyBytes, "AES")
    val random    = new SecureRandom()

    new EncryptionService {
      override def encrypt(plaintext: String): String = {
        val nonce = new Array[Byte](GCM_NONCE_LENGTH)
        random.nextBytes(nonce)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH, nonce))
        val ciphertext = cipher.doFinal(plaintext.getBytes("UTF-8"))
        VERSION_PREFIX + Base64.getEncoder.encodeToString(nonce ++ ciphertext)
      }

      override def decrypt(ciphertext: String): String = {
        require(ciphertext.startsWith(VERSION_PREFIX), s"Unknown encryption version: ${ciphertext.take(3)}")
        val combined  = Base64.getDecoder.decode(ciphertext.drop(VERSION_PREFIX.length))
        val nonce     = combined.take(GCM_NONCE_LENGTH)
        val encrypted = combined.drop(GCM_NONCE_LENGTH)
        val cipher    = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH, nonce))
        new String(cipher.doFinal(encrypted), "UTF-8")
      }
    }
  }
}
