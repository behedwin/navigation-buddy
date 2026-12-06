package io.github.behedwin.navigationbuddy.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LogRedactTest {
  // All fake: shaped like real keys, valid nowhere.
  private val azureKey = "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8S9t0U1v2W3x4Y5z6A7b8C9d0E1f2G3h4I5j6K7l8M9n0OPQR"
  private val hexKey = "0123456789abcdef0123456789abcdef"

  @Test fun `keys of every provider are hidden`() {
    for (secret in listOf("sk-ant-api03-FAKEFAKEFAKEFAKE", "sk_0123456789abcdefFAKE", azureKey, hexKey)) {
      assertFalse(secret, Log.redact("failed with $secret here").contains(secret))
    }
  }

  @Test fun `key headers are hidden`() {
    for (h in listOf("api-key: abc123", "Ocp-Apim-Subscription-Key: abc123", "xi-api-key: abc123", "Authorization: Bearer abc123", "x-api-key: abc123")) {
      assertFalse(h, Log.redact(h).contains("abc123"))
    }
  }

  @Test fun `ordinary text stays readable`() {
    assertEquals("HTTP 400 from my-resource.services.ai.azure.com", Log.redact("HTTP 400 from my-resource.services.ai.azure.com"))
  }

  @Test fun `coordinates are shortened`() {
    assertEquals("at 60.886,15.116", Log.redact("at 60.886906,15.116726"))
  }
}
