package com.robinworld.runtracker.data.prefs

sealed interface UserSettingsLoadState {
    data object Loading : UserSettingsLoadState
    data class Ready(val settings: UserSettings) : UserSettingsLoadState
    data class Error(val cause: Throwable) : UserSettingsLoadState
}
