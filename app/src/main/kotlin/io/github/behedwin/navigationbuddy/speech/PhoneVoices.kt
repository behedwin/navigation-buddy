package io.github.behedwin.navigationbuddy.speech

import io.github.behedwin.navigationbuddy.settings.Defaults

/** One of the phone's voices, as the text-to-speech engine reports it. */
data class PhoneVoice(
  /** Engine name, e.g. "sv-se-x-lfs-local". */
  val name: String,
  /** BCP 47 tag of the voice's locale, e.g. "sv-SE". */
  val locale: String,
  /** Android's quality scale, 100 (very low) to 500 (very high). */
  val quality: Int,
  /** Needs the internet: made by the engine's server, falls back to the local twin when offline. */
  val network: Boolean,
  /** False until its data is downloaded on the phone. */
  val installed: Boolean,
) {
  /** The voice without its local/network suffix: "sv-se-x-lfs". */
  val base get() = name.removeSuffix("-local").removeSuffix("-network")

  /** Short code of the speaker in Google's naming ("lfs"), or the whole name for other engines. */
  val code get() = Regex("-x-([a-z0-9]+)$").find(base)?.groupValues?.get(1) ?: base
}

/** Sorting and choosing among the phone's voices. Pure, no Android. */
object PhoneVoices {
  /** Voices for [lang] ("sv"/"en"), the preferred country first, then by speaker, local before network. */
  fun forLanguage(all: Collection<PhoneVoice>, lang: String): List<PhoneVoice> {
    val country = Defaults.PHONE_VOICE_COUNTRY[lang]
    return all.filter { it.locale.substringBefore('-').equals(lang, ignoreCase = true) }
      .sortedWith(
        compareBy<PhoneVoice> { !it.locale.endsWith("-$country", ignoreCase = true) }
          .thenBy { it.locale }
          .thenBy { !it.installed }
          .thenBy { it.code }
          .thenBy { it.network },
      )
  }

  /** Female/male for the known Swedish Google voices, null when unknown. */
  fun gender(v: PhoneVoice): Defaults.Gender? = Defaults.PHONE_VOICE_GENDER[v.code]

  /**
   * What to try, in order, for the chosen voice [name]: the voice itself, then (for a network voice)
   * its local twin. Empty when nothing is chosen or the voice is gone, so the engine default is used.
   */
  fun attempts(name: String?, all: Collection<PhoneVoice>): List<PhoneVoice> {
    if (name.isNullOrBlank()) return emptyList()
    val chosen = all.firstOrNull { it.name == name } ?: return emptyList()
    val twin = if (chosen.network) all.firstOrNull { it.base == chosen.base && !it.network && it.installed } else null
    return listOfNotNull(chosen, twin)
  }
}
