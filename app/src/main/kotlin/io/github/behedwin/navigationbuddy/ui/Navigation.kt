package io.github.behedwin.navigationbuddy.ui

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import io.github.behedwin.navigationbuddy.service.Problem
import io.github.behedwin.navigationbuddy.ui.debug.DebugScreen
import io.github.behedwin.navigationbuddy.ui.home.HomeScreen
import io.github.behedwin.navigationbuddy.ui.settings.AboutScreen
import io.github.behedwin.navigationbuddy.ui.settings.ProfilesScreen
import io.github.behedwin.navigationbuddy.ui.settings.SettingsGroup
import io.github.behedwin.navigationbuddy.ui.settings.SettingsGroupScreen
import io.github.behedwin.navigationbuddy.ui.settings.SettingsScreen
import kotlinx.serialization.Serializable

@Serializable data object HomeKey : NavKey
@Serializable data object DebugKey : NavKey
@Serializable data object SettingsKey : NavKey
@Serializable data class SettingsGroupKey(val group: SettingsGroup) : NavKey
@Serializable data object ProfilesKey : NavKey
@Serializable data object AboutKey : NavKey

/** The settings group where the user can fix a problem shown on the home screen, if any. */
fun Problem.settingsGroup(): SettingsGroup? = when (this) {
  Problem.NO_LLM_KEY, Problem.LLM_ERROR -> SettingsGroup.CONNECTIONS
  Problem.NO_TTS_KEY, Problem.TTS_ERROR -> SettingsGroup.VOICE
  Problem.COST_LIMIT -> SettingsGroup.COST
  Problem.BATTERY_RESTRICTED -> SettingsGroup.RIDE
  Problem.NO_ROAD_DATA -> SettingsGroup.CONTENT
  Problem.OFFLINE, Problem.GPS_WEAK -> null
}

@Composable
fun AppNavigation() {
  val backStack = rememberNavBackStack(HomeKey)
  val go: (NavKey) -> Unit = { backStack.add(it) }
  val back: () -> Unit = { backStack.removeLastOrNull() }
  NavDisplay(
    backStack = backStack,
    onBack = back,
    entryProvider = entryProvider {
      entry<HomeKey> {
        HomeScreen(
          navigate = go,
          onOpenSettings = { go(SettingsKey) },
          onOpenProfiles = { go(ProfilesKey) },
          onProblem = { p -> p.settingsGroup()?.let { go(SettingsGroupKey(it)) } },
        )
      }
      entry<DebugKey> { DebugScreen(onBack = back) }
      entry<SettingsKey> {
        SettingsScreen(onBack = back, openGroup = { go(SettingsGroupKey(it)) }, openProfiles = { go(ProfilesKey) }, openAbout = { go(AboutKey) })
      }
      entry<SettingsGroupKey> { key -> SettingsGroupScreen(key.group, onBack = back) }
      entry<ProfilesKey> { ProfilesScreen(onBack = back) }
      entry<AboutKey> { AboutScreen(onBack = back, openDebug = { go(DebugKey) }) }
    },
  )
}
