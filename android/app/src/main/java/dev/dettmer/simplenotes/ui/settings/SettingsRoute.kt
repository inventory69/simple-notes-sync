package dev.dettmer.simplenotes.ui.settings

/**
 * Navigation routes for Settings screens
 * v1.5.0: Jetpack Compose Settings Redesign
 */
sealed class SettingsRoute(val route: String) {
    data object Main : SettingsRoute("settings_main")

    data object Language : SettingsRoute("settings_language")

    data object Server : SettingsRoute("settings_server")

    data object Sync : SettingsRoute("settings_sync")

    data object Backup : SettingsRoute("settings_backup")

    data object About : SettingsRoute("settings_about")

    data object Debug : SettingsRoute("settings_debug")

    data object CalendarParsingExperiment : SettingsRoute("settings_calendar_parsing_experiment")

    data object Display : SettingsRoute("settings_display") // 🎨 v1.7.0

    data object Import : SettingsRoute("settings_import") // 🆕 Issue #21

    data object KeepImport : SettingsRoute("settings_keep_import")

    data object Trash : SettingsRoute("settings_trash") // 🆕 v2.9.0 (Trash)

    data object ActivityLog : SettingsRoute("settings_activity_log") // 🆕 Issue #128 Teil 3

    data object Changelog : SettingsRoute("settings_changelog")

    data object Contributors : SettingsRoute("settings_contributors")

    data object Security : SettingsRoute("settings_security")
}
