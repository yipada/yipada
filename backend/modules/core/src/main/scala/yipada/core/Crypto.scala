package yipada.core

import java.security.{MessageDigest, SecureRandom}
import java.util.Base64

object Crypto {
  private val random       = new SecureRandom()
  private val TOKEN_PREFIX = "yip_"
  private val RANDOM_BYTES = 24 // 24 bytes = 32 chars in base64 (url-safe)

  /** Generate a new API token with prefix */
  def generateToken(): String = {
    val bytes = new Array[Byte](RANDOM_BYTES)
    random.nextBytes(bytes)
    val encoded = Base64.getUrlEncoder.withoutPadding().encodeToString(bytes)
    s"$TOKEN_PREFIX$encoded"
  }

  /** Extract prefix from token (first 8 chars for display) */
  def tokenPrefix(token: String): String =
    token.take(8)

  /** SHA-256 hash of a token */
  def sha256(input: String): String = {
    val digest    = MessageDigest.getInstance("SHA-256")
    val hashBytes = digest.digest(input.getBytes("UTF-8"))
    hashBytes.map("%02x".format(_)).mkString
  }

  /** Verify a token against a stored hash */
  def verifyToken(token: String, storedHash: String): Boolean =
    sha256(token) == storedHash
}
