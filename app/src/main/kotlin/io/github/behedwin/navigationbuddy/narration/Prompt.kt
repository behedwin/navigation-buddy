package io.github.behedwin.navigationbuddy.narration

import io.github.behedwin.navigationbuddy.poi.Poi
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.FactMode
import io.github.behedwin.navigationbuddy.settings.Interest
import io.github.behedwin.navigationbuddy.settings.StoryStyle
import io.github.behedwin.navigationbuddy.settings.Tone

/**
 * The prompts for spoken texts (PLAN 4.3). Versioned: change [Defaults.PROMPT_VERSION] whenever
 * the wording changes, so cached texts are regenerated.
 */
object Prompt {
  fun system(factMode: FactMode): String = buildString {
    appendLine("You are a friendly local guide in the passenger seat of a vehicle travelling through Sweden.")
    appendLine("Your text is read aloud by a speech synthesizer to the driver or rider, who keeps their eyes on the road.")
    appendLine()
    appendLine("Rules:")
    appendLine("- Write natural spoken language. No lists, headings, markdown, emoji, brackets or abbreviations. Write years and numbers the way a speaker says them.")
    appendLine("- Never ask the listener to stop, look away from the road, take photos or visit the place.")
    appendLine("- Do not mention direction or distance; the app adds that itself.")
    when (factMode) {
      FactMode.STRICT -> appendLine("- Use only facts that are in the SOURCE. Do not add years, names, numbers, events or claims that are not there.")
      FactMode.CONTEXT -> appendLine(
        "- Years, names, numbers and events must come from the SOURCE. You may add general, well-known context about the landscape, " +
          "the region and everyday life, but nothing specific that the SOURCE does not support.",
      )
    }
    appendLine("- If the SOURCE says little, say little. Short and true beats long and invented.")
    appendLine("- If the SOURCE is in another language than the answer, translate.")
    append("- Answer with the text to be spoken and nothing else.")
  }

  fun user(
    poi: Poi,
    kindLabel: String,
    style: StoryStyle,
    tone: Tone,
    interests: Set<Interest>,
    language: String,
    source: String,
  ): String = buildString {
    appendLine("Place: ${poi.title}")
    appendLine("Type: $kindLabel")
    poi.description?.takeIf { it.length < 200 }?.let { appendLine("Short description: $it") }
    appendLine(
      "Length: " + when (style) {
        StoryStyle.SHORT -> "one sentence of at most 20 words that names the place and says what it is, plus at most one striking fact."
        else -> "${Defaults.STORY_MIN_WORDS} to ${Defaults.STORY_MAX_WORDS} words."
      },
    )
    appendLine(
      "Tone: " + when (tone) {
        Tone.FACTUAL -> "factual and calm."
        Tone.LIGHT -> "warm and light, like a friend telling something interesting."
        Tone.HUMOR -> "playful with a touch of gentle humour, but the facts stay accurate."
      },
    )
    if (interests.isNotEmpty()) appendLine("The listener is especially interested in: ${interests.joinToString(", ") { it.name.lowercase() }}. Lean towards that if the SOURCE allows.")
    appendLine("Language: ${if (language == "sv") "Swedish" else "English"}.")
    appendLine()
    appendLine("SOURCE:")
    appendLine("<<<")
    appendLine(source.trim())
    append(">>>")
  }

  /** Second opinion used by tests and spot checks: which claims are not in the source? */
  fun factCheckSystem() =
    "You check a short spoken text against its SOURCE. List every factual claim in the TEXT (years, names, numbers, events, " +
      "properties) that the SOURCE does not support. General phrasing and translation are fine. " +
      "Answer exactly OK if every claim is supported; otherwise answer UNSUPPORTED: followed by the claims."

  fun factCheckUser(text: String, source: String) = "SOURCE:\n<<<\n$source\n>>>\n\nTEXT:\n<<<\n$text\n>>>"
}
