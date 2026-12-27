package dev.dettmer.simplenotes.utils

object Constants {
    // SharedPreferences
    const val PREFS_NAME = "simple_notes_prefs"

    /** Legacy prefs name — used only for credential migration fallback in CredentialStore. */
    const val PREFS_NAME_LEGACY = PREFS_NAME
    const val KEY_SERVER_URL = "server_url"
    const val KEY_USERNAME = "username"
    const val KEY_PASSWORD = "password"
    const val KEY_LAST_SYNC = "last_sync_timestamp"

    // 🔥 v1.1.2: Last Successful Sync Monitoring
    const val KEY_LAST_SUCCESSFUL_SYNC = "last_successful_sync_time"
    const val KEY_LAST_SYNC_WARNING_SHOWN = "last_sync_warning_shown_time"
    const val SYNC_WARNING_THRESHOLD_MS = 24 * 60 * 60 * 1000L // 24h

    // 🆕 v2.19.0: letzter Sync-Fehler für den Sync-Status-Dialog (siehe SyncStateManager)
    const val KEY_LAST_SYNC_ERROR = "last_sync_error"
    const val KEY_LAST_SYNC_ERROR_AT = "last_sync_error_at"

    // 🆕 v2.19.0: offene Export-Probleme (Badge, Legende, Benachrichtigung) — siehe ExportProblems
    const val KEY_EXPORT_MD_FAILED_IDS = "export_md_failed_ids"
    const val KEY_EXPORT_MD_IMPORT_FAILED = "export_md_import_failed"
    const val KEY_EXPORT_ASSETS_FAILED = "export_assets_failed"
    const val KEY_EXPORT_MD_REASON = "export_md_reason"
    const val KEY_EXPORT_ASSETS_REASON = "export_assets_reason"

    // 🆕 v1.11.0: Notification preferences
    const val KEY_NOTIFICATIONS_ENABLED = "notifications_enabled"
    const val DEFAULT_NOTIFICATIONS_ENABLED = true
    const val KEY_NOTIFICATIONS_ERRORS_ONLY = "notifications_errors_only"
    const val DEFAULT_NOTIFICATIONS_ERRORS_ONLY = true
    const val KEY_NOTIFICATIONS_SERVER_WARNING = "notifications_server_warning"
    const val DEFAULT_NOTIFICATIONS_SERVER_WARNING = true

    // 🔥 NEU: Sync Interval Configuration
    const val PREF_SYNC_INTERVAL_MINUTES = "sync_interval_minutes"
    const val DEFAULT_SYNC_INTERVAL_MINUTES = 30L

    // 🔥 v1.2.0: Markdown Export/Import
    const val KEY_MARKDOWN_EXPORT = "markdown_export_enabled"
    const val KEY_MARKDOWN_AUTO_IMPORT = "markdown_auto_import_enabled"

    // 🔥 v1.3.0: Performance & Multi-Device Sync
    const val KEY_ALWAYS_CHECK_SERVER = "always_check_server"
    const val KEY_ALWAYS_DELETE_FROM_SERVER = "always_delete_from_server"

    // 🔥 v1.3.1: Debug & Logging
    const val KEY_FILE_LOGGING_ENABLED = "file_logging_enabled"

    // 🔥 v1.6.0: Offline Mode Toggle
    // Default: true — new installs start in offline mode (no server configured yet).
    // Migrated for updates in SimpleNotesApplication.migrateOfflineModeSetting().
    const val KEY_OFFLINE_MODE = "offline_mode_enabled"
    const val DEFAULT_OFFLINE_MODE = true

    // 🔥 v1.7.0: WiFi-Only Sync Toggle
    const val KEY_WIFI_ONLY_SYNC = "wifi_only_sync_enabled"
    const val DEFAULT_WIFI_ONLY_SYNC = false // Standardmäßig auch mobil syncen

    // 🔥 v1.6.0: Configurable Sync Triggers
    const val KEY_SYNC_TRIGGER_ON_SAVE = "sync_trigger_on_save"
    const val KEY_SYNC_TRIGGER_ON_RESUME = "sync_trigger_on_resume"
    const val KEY_SYNC_TRIGGER_WIFI_CONNECT = "sync_trigger_wifi_connect"
    const val KEY_SYNC_TRIGGER_PERIODIC = "sync_trigger_periodic"
    const val KEY_SYNC_TRIGGER_BOOT = "sync_trigger_boot"

    // Sync Trigger Defaults (active after server configuration)
    const val DEFAULT_TRIGGER_ON_SAVE = true
    const val DEFAULT_TRIGGER_ON_RESUME = true
    const val DEFAULT_TRIGGER_WIFI_CONNECT = true
    const val DEFAULT_TRIGGER_PERIODIC = false
    const val DEFAULT_TRIGGER_BOOT = false

    // Throttling for onSave sync (5 seconds)
    const val MIN_ON_SAVE_SYNC_INTERVAL_MS = 5_000L
    const val PREF_LAST_ON_SAVE_SYNC_TIME = "last_on_save_sync_time"

    // WorkManager
    const val SYNC_WORK_TAG = "notes_sync"
    const val SYNC_DELAY_SECONDS = 5L

    // Notifications
    const val NOTIFICATION_CHANNEL_ID = "notes_sync_channel"
    const val NOTIFICATION_ID = 1001

    // 🎨 v1.7.0: Staggered Grid Layout
    const val KEY_DISPLAY_MODE = "display_mode" // "list" or "grid"
    const val DEFAULT_DISPLAY_MODE = "grid" // v1.8.0: Grid als Standard-Ansicht
    const val GRID_COLUMNS = 2
    const val GRID_SPACING_DP = 8

    // 🆕 v1.9.0 (F05): Custom App Title
    const val KEY_CUSTOM_APP_TITLE = "custom_app_title"
    const val DEFAULT_CUSTOM_APP_TITLE = "" // Empty = use default "Simple Notes"
    const val MAX_CUSTOM_APP_TITLE_LENGTH = 30

    // 🆕 v1.9.0: Configurable WebDAV Sync Folder
    const val KEY_SYNC_FOLDER_NAME = "sync_folder_name"
    const val DEFAULT_SYNC_FOLDER_NAME = "notes" // Backward compatible default
    const val MAX_SYNC_FOLDER_NAME_LENGTH = 50

    // 🆕 v2.27.0: Ziel, für das der Sync-Status der Notizen gilt (SyncTarget)
    const val KEY_SYNC_STATE_TARGET = "sync_state_target"

    // 🆕 v2.14.0: ETag der zuletzt gesehenen folders.json — erlaubt es dem FolderSyncManager,
    // den GET/PUT-Round-Trip zu überspringen.
    // Das Präfix `etag_json_` ist ABSICHTLICH: die Prefix-Filter in WebDavSyncService.clearServerCaches()
    // (Server-Wechsel, Restore) und clearETagCache() räumen den Key dadurch automatisch mit.
    const val KEY_FOLDERS_JSON_ETAG = "etag_json_folders.json"

    // 🆕 v2.14.0: Server-Verzeichnisse bleiben über App-Starts hinweg als "verifiziert" bekannt.
    // Der Fingerprint (serverUrl|syncFolder|username) invalidiert die Flags bei jeder
    // Config-Änderung von selbst — deshalb braucht es keinen expliziten Reset-Hook.
    const val KEY_DIRS_ENSURED_FINGERPRINT = "dirs_ensured_fingerprint"
    const val KEY_NOTES_DIR_ENSURED = "dirs_ensured_notes"
    const val KEY_MD_DIR_ENSURED = "dirs_ensured_md"
    const val KEY_ASSETS_DIR_ENSURED = "dirs_ensured_assets"

    // 🆕 v2.16.0: Server verarbeitet kein If-Match beim PUT (400/501) → Upload ohne Precondition.
    const val KEY_PRECONDITIONS_UNSUPPORTED = "preconditions_unsupported"
    const val KEY_STALE_ROOT_CLEANED = "dirs_ensured_stale_root"
    const val KEY_DEEP_PROPFIND_REFUSED = "dirs_ensured_deep_propfind_refused"

    // 🆕 v2.19.0: Einmaliger Aufräumlauf doppelter MD-Kopien (MarkdownSyncManager.healStaleMirrors).
    // 🐛 #211: `_2`, damit er nach dem Update noch einmal läuft und verlorene Kopien findet.
    const val KEY_MD_MIRRORS_HEALED = "dirs_ensured_md_mirrors_healed_2"

    // 🆕 v2.20.0 (E2EE-Slice 1): Marker-URL, unter der der Sync zuletzt einen verschlüsselten Ordner
    // fand. Gesperrt nur, solange sie zur aktuellen Konfiguration passt (E2eeGate.isBlocked).
    // Bewusst ohne `etag_`-Präfix: clearServerCaches() soll ihn nicht räumen.
    const val KEY_E2EE_BLOCKED_MARKER = "e2ee_blocked_marker"
    const val KEY_E2EE_BLOCKED_WHY = "e2ee_blocked_why"
    const val KEY_E2EE_UNDECRYPTABLE_IDS = "e2ee_undecryptable_ids"

    // 🆕 v2.28.0 (E2EE-Slice 4): Marker-URL des Ziels, das dieses Gerät verschlüsselt (SyncUrlBuilder.e2eeLayout).
    // Bewusst in den gesicherten Prefs, der Schlüssel nicht: Nach einem Restore hält das Gerät an, statt Klartext
    // zu schreiben. Ohne `etag_`-Präfix, clearServerCaches() räumt ihn nicht.
    const val KEY_E2EE_LAYOUT_MARKER = "e2ee_layout_marker"

    // 🆕 v2.21.0: SHA-256 des Server-Zertifikats, dem der Nutzer im Verbindungstest vertraut hat
    // (`AB:CD:…`), ein Key je `host:port`. Öffentlicher Wert, deshalb nicht im CredentialStore.
    // Ohne `etag_`-Präfix.
    const val KEY_TRUSTED_CERT_PREFIX = "trusted_cert_sha256_"

    // 🆕 v1.10.0: Configurable connection timeout
    const val KEY_CONNECTION_TIMEOUT_SECONDS = "connection_timeout_seconds"
    const val DEFAULT_CONNECTION_TIMEOUT_SECONDS = 8 // 8s default, good for mobile
    const val MIN_CONNECTION_TIMEOUT_SECONDS = 3
    const val MAX_CONNECTION_TIMEOUT_SECONDS = 30

    // 🆕 v1.9.0: Autosave with debounce
    const val KEY_AUTOSAVE_ENABLED = "autosave_enabled"
    const val DEFAULT_AUTOSAVE_ENABLED = true

    // 🆕 v2.8.0: Default open mode for existing text notes
    // 🔄 v2.12.0: Default auf true (Vorschau) — Beta-Feedback: Lesen ist der häufigere Einstieg
    const val KEY_DEFAULT_START_IN_PREVIEW_MODE = "default_start_in_preview_mode"
    const val DEFAULT_START_IN_PREVIEW_MODE = true

    // #131: neues Design für Editor und Übersicht, Standard an. Der Schlüssel behält „beta“, sonst ginge ein
    // bewusstes Ausschalten aus v2.23.0 bis v2.26.0 verloren.
    const val KEY_NEW_DESIGN = "new_design_beta"

    // #131 (E11): Formatierleiste im Text-Editor ein-/ausblenden
    const val KEY_FORMATTING_BAR = "editor_formatting_bar"
    const val DEFAULT_FORMATTING_BAR = true

    // UI-Beta: leeres Titelfeld im Editor anzeigen (aus = nur Notizen mit Titel zeigen eins)
    const val KEY_TITLE_FIELD = "editor_title_field"
    const val DEFAULT_TITLE_FIELD = true

    // 🆕 Issue #156: Checklisten im Lesemodus öffnen (Antippen der Zeile hakt ab)
    const val KEY_CHECKLIST_START_IN_READ_MODE = "checklist_start_in_read_mode"
    const val DEFAULT_CHECKLIST_START_IN_READ_MODE = false
    const val AUTOSAVE_DEBOUNCE_MS = 3_000L // 3 seconds after last edit
    const val AUTOSAVE_INDICATOR_DURATION_MS = 2_000L // indicator visible duration
    const val AUTOSAVE_INDICATOR_FADE_MS = 400 // fade animation duration (ms)

    // 🆕 v1.10.0: Undo/Redo
    const val UNDO_STACK_MAX_SIZE = 50
    const val UNDO_SNAPSHOT_DEBOUNCE_MS = 500L // Group keystrokes into single undo step
    const val SNAPSHOT_RESTORE_GUARD_DELAY_MS = 50L // Delay before clearing isRestoringSnapshot
    const val CHECKLIST_SCROLL_LAYOUT_DELAY_MS = 50L // Wait for item layout before scroll check

    // 🆕 v1.10.0: Sync Banner auto-hide delays
    const val BANNER_DELAY_COMPLETED_MS = 2_000L
    const val BANNER_DELAY_INFO_MS = 2_500L
    const val BANNER_DELAY_ERROR_MS = 4_000L
    const val BANNER_DELAY_WARNING_MS = 4_000L

    // Minimum display duration for active sync phases (PREPARING/UPLOADING/…) — prevents too-brief flashes
    const val BANNER_PHASE_MIN_MS = 400L

    // ⚡ v1.8.0: Parallel Connections (Downloads + Uploads)
    // 🔧 v1.9.0: Unified setting for both downloads and uploads
    const val KEY_MAX_PARALLEL_CONNECTIONS = "max_parallel_downloads" // Keep old key for migration
    const val DEFAULT_MAX_PARALLEL_CONNECTIONS = 5
    const val MIN_PARALLEL_CONNECTIONS = 1
    const val MAX_PARALLEL_CONNECTIONS = 5 // v1.9.0: Reduced from 10 (uploads cap at 6)
    const val MAX_PARALLEL_UPLOADS_CAP = 6 // Hard cap for upload concurrency

    // 🔀 v1.8.0: Sortierung
    const val KEY_SORT_OPTION = "sort_option"
    const val KEY_SORT_DIRECTION = "sort_direction"
    const val DEFAULT_SORT_OPTION = "updatedAt"
    const val DEFAULT_SORT_DIRECTION = "desc"

    // 🆕 v1.9.0 (F06): Filter
    const val KEY_NOTE_FILTER = "note_filter"
    const val DEFAULT_NOTE_FILTER = "all" // NoteFilter.ALL.prefsValue

    // 🆕 v2.5.0: Farbfilter
    const val KEY_COLOR_FILTER = "color_filter"
    const val DEFAULT_COLOR_FILTER = "" // "" = kein Filter aktiv

    // 📋 v1.8.0: Post-Update Changelog
    const val KEY_LAST_SHOWN_CHANGELOG_VERSION = "last_shown_changelog_version"

    // 🆕 v1.8.1 (IMPL_08): Globaler Sync-Cooldown (über alle Trigger hinweg)
    const val KEY_LAST_GLOBAL_SYNC_TIME = "last_global_sync_timestamp"
    const val MIN_GLOBAL_SYNC_INTERVAL_MS = 30_000L // 30 Sekunden

    // 🆕 v1.8.1 (IMPL_08B): onSave-Sync Worker-Tag (bypassed globalen Cooldown)
    const val SYNC_ONSAVE_TAG = "onsave"

    // Trigger-Tags fürs Aktivitätsprotokoll (ActivityLog.Trigger) — zweiter Leser neben NetworkMonitor
    const val SYNC_WIFI_CONNECT_TAG = "wifi-connect"
    const val SYNC_WIFI_FALLBACK_TAG = "wifi-fallback"
    const val SYNC_PERIODIC_TAG = "periodic"

    // 🆕 v2.2.0: WiFi-Connect Fallback Worker — überlebt Prozess-Tod
    const val WIFI_FALLBACK_WORK_NAME = "wifi_connect_fallback"

    // 🔥 v2.4.0: Reduziert von 6 h → 30 min, da WiFi-Connect-Trigger nach Process-Death
    // nicht feuert (NetworkCallback ist prozessgebunden, CONNECTIVITY_ACTION-Broadcast
    // seit Android 7 für Manifest-Receiver blockiert). UNMETERED-Constraint stellt
    // sicher, dass nur bei WiFi gesynct wird; hasUnsyncedChanges() short-circuits
    // bei nichts zu tun → minimaler Battery-/Server-Impact.
    const val WIFI_FALLBACK_INTERVAL_MINUTES = 30L

    // 🆕 v2.3.0: Battery optimization migration prompt (one-time)
    const val KEY_BATTERY_OPT_MIGRATION_SHOWN = "battery_opt_migration_shown"

    // 🆕 v2.1.0 (F46): Grid column control
    const val KEY_GRID_ADAPTIVE_SCALING = "grid_adaptive_scaling"
    const val DEFAULT_GRID_ADAPTIVE_SCALING = true
    const val KEY_GRID_MANUAL_COLUMNS = "grid_manual_columns"
    const val DEFAULT_GRID_MANUAL_COLUMNS = 2
    const val GRID_MIN_COLUMNS = 1
    const val GRID_MAX_COLUMNS = 5

    // 🆕 collapsible sections: Set<String> von "pinned"/"folders"/"notes"
    const val KEY_COLLAPSED_SECTIONS = "collapsed_sections"

    // 🆕 section reordering: comma-joined ordered list of "pinned"/"folders"/"notes"
    const val KEY_SECTION_ORDER = "section_order"

    // 🆕 one-time onboarding hint: "long-press the arrow to reorder sections"
    const val KEY_SECTION_REORDER_HINT_SHOWN = "section_reorder_hint_shown"

    // 🆕 v2.2.0: Persistent sync debug logging
    const val KEY_SYNC_DEBUG_LOGGING = "sync_debug_logging"

    // 🆕 v2.2.0: Max retry count for WiFi-connect and WiFi-fallback sync workers
    const val MAX_WIFI_CONNECT_RETRY_COUNT = 3

    // 🆕 v2.4.0: Cold-start-guard bypass — if the last wifi-connect trigger is older than
    // this threshold the guard is skipped. Handles process-kill scenarios where the 2 s
    // wall-clock guard would otherwise eat the first real reconnect after a long gap.
    const val KEY_LAST_WIFI_CONNECT_TRIGGER_TIME = "last_wifi_connect_trigger_time"
    const val COLD_START_GUARD_BYPASS_AFTER_MS = 5L * 60_000L // 5 min

    // 🆕 v2.4.0: Linear backoff cap for WiFi-connect + WiFi-fallback retry workers.
    // WorkManager default (10s × 2^n, max 5h) is too aggressive for transient recovery.
    // 30s linear ≙ 3 retries within ~90s.
    const val WIFI_CONNECT_BACKOFF_SECONDS = 30L

    // 🆕 v2.7.0 (Folders): Dirty-Flag für FolderStore — gesetzt bei User-Änderungen (Anlage, Farbe, Rename, Löschen)
    const val KEY_FOLDERS_DIRTY = "folders_dirty"

    // 🆕 v2.9.0 (Trash): Aufbewahrungsdauer im Papierkorb — konfigurierbar (0–90 Tage).
    // Notizen mit `now - trashedAt >= retentionMs` werden automatisch endgültig gelöscht.
    // 0 = sofort nach Undo-Fenster (über Deletion-Ledger, siehe MainViewModel).
    const val KEY_TRASH_RETENTION_DAYS = "trash_retention_days"
    const val DEFAULT_TRASH_RETENTION_DAYS = 30
    const val MIN_TRASH_RETENTION_DAYS = 0
    const val MAX_TRASH_RETENTION_DAYS = 90
    const val DAY_MS = 24L * 60L * 60L * 1000L

    // Fallback-Konstanten für bestehende Referenzen und TrashManager ohne injizierten Provider.
    const val TRASH_RETENTION_DAYS = DEFAULT_TRASH_RETENTION_DAYS
    const val TRASH_RETENTION_MS = DEFAULT_TRASH_RETENTION_DAYS * DAY_MS

    // 🆕 v2.9.0 (Trash): Einmal-Migration bestehender DELETED_ON_SERVER-Notizen in den Papierkorb.
    const val KEY_TRASH_MIGRATION_DONE = "trash_migration_done"

    // v2.10.0: Biometric app lock
    const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
    const val DEFAULT_APP_LOCK_ENABLED = false
    const val KEY_APP_LOCK_GRACE_MS = "app_lock_grace_ms"
    const val DEFAULT_APP_LOCK_GRACE_MS = 30_000L

    // 🆕 v2.11.0: Standard-Farbe für neue Notizen (kanonisches #RRGGBB aus NoteColorPalette).
    // "" = keine Standardfarbe (Pattern wie KEY_COLOR_FILTER).
    const val KEY_DEFAULT_NOTE_COLOR = "default_note_color"
    const val DEFAULT_NOTE_COLOR = ""

    // 🆕 v2.11.0: Neue Notiz — Cursor direkt im Inhalt statt im Titel starten.
    const val KEY_NEW_NOTE_FOCUS_CONTENT = "new_note_focus_content"
    const val DEFAULT_NEW_NOTE_FOCUS_CONTENT = false

    // 🆕 Issue #112: Un-Check scrollt optional nicht mehr an den Listenanfang.
    const val KEY_CHECKLIST_SCROLL_TOP_ON_UNCHECK = "checklist_scroll_top_on_uncheck"
    const val DEFAULT_CHECKLIST_SCROLL_TOP_ON_UNCHECK = true

    // 🆕 Issue #100: Zeitstempel/Icon auf Notizkarten ausblendbar.
    const val KEY_SHOW_NOTE_TIMESTAMP = "show_note_timestamp"
    const val DEFAULT_SHOW_NOTE_TIMESTAMP = true
    const val KEY_SHOW_NOTE_TYPE_ICON = "show_note_type_icon"
    const val DEFAULT_SHOW_NOTE_TYPE_ICON = true

    // 🆕 Issue #118: erledigte Checklisten-Einträge in Karten- und Widget-Vorschauen ausblenden
    const val KEY_HIDE_CHECKED_IN_PREVIEW = "hide_checked_in_preview"
    const val DEFAULT_HIDE_CHECKED_IN_PREVIEW = false

    // Links in Kartenvorschauen antippbar; aus = nur eingefärbt, ein Tipp öffnet die Notiz (Play-Rezension)
    const val KEY_CARD_LINKS_CLICKABLE = "card_links_clickable"
    const val DEFAULT_CARD_LINKS_CLICKABLE = true

    // 🆕 v2.12.0: Persistierte Kalender-Parsing-Strategie (Debug-Settings-Experiment).
    const val KEY_CALENDAR_PARSING_STRATEGY = "calendar_parsing_strategy"

    // 🆕 Bild-Attachments: Kompressionsmodus für neu eingefügte Bilder (ImageCompressionMode.name).
    const val KEY_IMAGE_COMPRESSION_MODE = "image_compression_mode"
    const val DEFAULT_IMAGE_COMPRESSION_MODE = "COMPRESSED"

    // 🆕 Bild-Attachments: Standardgröße für neu eingefügte Bilder (Prozent, S/M/L/XL-Chips).
    const val KEY_DEFAULT_IMAGE_SIZE_PERCENT = "default_image_size_percent"
    const val DEFAULT_DEFAULT_IMAGE_SIZE_PERCENT = 50

    // 🆕 (#126-Nachgang): Wortzähler-Sichtbarkeit (WordCounterVisibility.name) + gemerkter Modus.
    const val KEY_WORD_COUNTER_VISIBILITY = "word_counter_visibility"
    const val DEFAULT_WORD_COUNTER_VISIBILITY = "ALWAYS"

    // Enum-Name, nicht Ordinal: ein Ordinal bricht still, wenn die Reihenfolge sich ändert.
    const val KEY_NOTE_STATS_MODE = "note_stats_mode"
    const val DEFAULT_NOTE_STATS_MODE = "WORDS"
}

// ponytail: extension over a new class — single getInt call, no wrapper needed
fun android.content.SharedPreferences.trashRetentionDays(): Int =
    getInt(Constants.KEY_TRASH_RETENTION_DAYS, Constants.DEFAULT_TRASH_RETENTION_DAYS)
        .coerceIn(Constants.MIN_TRASH_RETENTION_DAYS, Constants.MAX_TRASH_RETENTION_DAYS)
