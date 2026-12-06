package io.github.behedwin.navigationbuddy.speech

import io.github.behedwin.navigationbuddy.settings.Defaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneVoicesTest {
  private fun v(name: String, locale: String, network: Boolean = name.endsWith("-network"), installed: Boolean = true) =
    PhoneVoice(name, locale, 400, network, installed)

  private val all = listOf(
    v("sv-se-x-dmc-network", "sv-SE"),
    v("en-us-x-iol-local", "en-US"),
    v("sv-se-x-lfs-local", "sv-SE"),
    v("sv-se-x-cmh-local", "sv-SE", installed = false),
    v("sv-se-x-lfs-network", "sv-SE"),
    v("sv-se-x-dmc-local", "sv-SE"),
    v("en-gb-x-gba-local", "en-GB"),
  )

  @Test fun `voices of a language, installed first, local before network`() {
    assertEquals(
      listOf("sv-se-x-dmc-local", "sv-se-x-dmc-network", "sv-se-x-lfs-local", "sv-se-x-lfs-network", "sv-se-x-cmh-local"),
      PhoneVoices.forLanguage(all, "sv").map { it.name },
    )
    assertEquals(listOf("en-gb-x-gba-local", "en-us-x-iol-local"), PhoneVoices.forLanguage(all, "en").map { it.name })
  }

  @Test fun `codes and genders of Google voices`() {
    val lfs = all.first { it.name == "sv-se-x-lfs-network" }
    assertEquals("sv-se-x-lfs", lfs.base)
    assertEquals("lfs", lfs.code)
    assertEquals(Defaults.Gender.FEMALE, PhoneVoices.gender(lfs))
    assertEquals(Defaults.Gender.MALE, PhoneVoices.gender(all.first { it.code == "dmc" }))
    assertEquals("Custom voice", v("Custom voice", "sv-SE").code)
  }

  @Test fun `a network voice falls back to its local twin, unknown or no choice to the default`() {
    assertEquals(listOf("sv-se-x-lfs-network", "sv-se-x-lfs-local"), PhoneVoices.attempts("sv-se-x-lfs-network", all).map { it.name })
    assertEquals(listOf("sv-se-x-dmc-local"), PhoneVoices.attempts("sv-se-x-dmc-local", all).map { it.name })
    assertTrue(PhoneVoices.attempts("gone", all).isEmpty())
    assertTrue(PhoneVoices.attempts(null, all).isEmpty())
  }
}
