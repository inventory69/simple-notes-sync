package dev.dettmer.simplenotes.backup

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Base64
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import dev.dettmer.simplenotes.BuildConfig
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.storage.FolderMeta
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.E2eeGate
import dev.dettmer.simplenotes.sync.PendingServerDeletions
import dev.dettmer.simplenotes.sync.WebDavSyncService
import dev.dettmer.simplenotes.utils.AssetReferences
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import dev.dettmer.simplenotes.utils.Logger
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * BackupManager: Lokale Backup & Restore Funktionalität
 *
 * Features:
 * - Backup aller Notizen in JSON-Datei
 * - Restore mit 3 Modi (Merge, Replace, Overwrite Duplicates)
 * - Auto-Backup vor Restore (Sicherheitsnetz)
 * - Backup-Validierung
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LargeClass")
class BackupManager(private val context: Context, private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
    companion object {
        private const val TAG = "BackupManager"
        private const val BACKUP_VERSION = 1
        private const val AUTO_BACKUP_DIR = "auto_backups"
        private const val AUTO_BACKUP_RETENTION_DAYS = 7
        private const val MAGIC_BYTES_LENGTH = 4 // v1.7.0: For encryption check

        /**
         * Ist diese Notiz aus dem Backup wiederherstellbar?
         *
         * Gson baut die Notizen per Reflection auf und umgeht dabei Kotlins Non-Null-Typen:
         * fehlt ein Feld im JSON (Alt-Backups vor v1.4.0 haben z.B. kein `noteType`), steht dort
         * `null`, obwohl der Typ das ausschließt. Ein `when (note.noteType)` warf deshalb eine NPE
         * und ließ das komplette Backup als „beschädigt" durchfallen. Hier wird alles nullable
         * gelesen; ein fehlendes `noteType` ist unkritisch, weil `Note.fromJson` es beim nächsten
         * Laden wieder auf TEXT setzt.
         */
        @Suppress("USELESS_ELVIS")
        internal fun isRestorable(note: Note): Boolean {
            val id = note.id ?: return false
            if (id.isBlank()) return false
            val title = note.title ?: ""
            val content = note.content ?: ""
            return title.isNotBlank() || content.isNotBlank() || !note.checklistItems.isNullOrEmpty()
        }
    }

    private val storage = NotesStorage(context)
    private val folderStore = FolderStore(context)
    private val pendingServerDeletions = PendingServerDeletions(context)
    private val assetStore = AssetStore(context) // 🆕 Bild-Attachments
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val encryptionManager = EncryptionManager() // 🔐 v1.7.0
    private val prefs: SharedPreferences =
        context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Erstellt Backup aller Notizen
     *
     * @param uri Output-URI (via Storage Access Framework)
     * @param password Optional password for encryption (null = unencrypted)
     * @param includeServerSettings v1.9.0: If true, server credentials are included in the backup
     * @return BackupResult mit Erfolg/Fehler Info
     */
    // Recycle: false positive — `?.use { }` closes the stream, lint can't track through the safe call.
    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
    @Suppress("MaxLineLength", "Recycle", "LongMethod")
    suspend fun createBackup(uri: Uri, password: String? = null, includeServerSettings: Boolean = false): BackupResult =
        withContext(ioDispatcher) {
            return@withContext try {
                val encryptedSuffix = if (password != null) " (encrypted)" else ""
                Logger.d(TAG, "📦 Creating backup$encryptedSuffix to: $uri")

                val allNotes = storage.loadAllNotes()
                Logger.d(TAG, "   Found ${allNotes.size} notes to backup")

                // v1.9.0: Optionally include full app settings snapshot
                val appSettings = if (includeServerSettings) {
                    Logger.d(
                        TAG,
                        "   includeServerSettings=true, serverUrl=${prefs.getString(
                            Constants.KEY_SERVER_URL,
                            null
                        )?.take(20).orEmpty()}"
                    )
                    AppSettings(
                        // Server connection
                        serverUrl = prefs.getString(Constants.KEY_SERVER_URL, null),
                        username = CredentialStore.getUsername(context),
                        password = CredentialStore.getPassword(context),
                        syncFolder = prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, null),
                        connectionTimeoutSeconds = prefs.getInt(Constants.KEY_CONNECTION_TIMEOUT_SECONDS, -1).takeIf {
                            it >=
                                0
                        },
                        maxParallelConnections = prefs.getInt(Constants.KEY_MAX_PARALLEL_CONNECTIONS, -1).takeIf {
                            it >= 0
                        },
                        // Sync behaviour
                        offlineMode = prefs.getBoolean(Constants.KEY_OFFLINE_MODE, false).takeIf {
                            prefs.contains(Constants.KEY_OFFLINE_MODE)
                        },
                        wifiOnlySync = prefs.getBoolean(Constants.KEY_WIFI_ONLY_SYNC, false).takeIf {
                            prefs.contains(Constants.KEY_WIFI_ONLY_SYNC)
                        },
                        markdownExport = prefs.getBoolean(Constants.KEY_MARKDOWN_EXPORT, false).takeIf {
                            prefs.contains(Constants.KEY_MARKDOWN_EXPORT)
                        },
                        markdownAutoImport = prefs.getBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, false).takeIf {
                            prefs.contains(Constants.KEY_MARKDOWN_AUTO_IMPORT)
                        },
                        alwaysCheckServer = prefs.getBoolean(Constants.KEY_ALWAYS_CHECK_SERVER, true).takeIf {
                            prefs.contains(Constants.KEY_ALWAYS_CHECK_SERVER)
                        },
                        alwaysDeleteFromServer = prefs.getBoolean(
                            Constants.KEY_ALWAYS_DELETE_FROM_SERVER,
                            false
                        ).takeIf {
                            prefs.contains(Constants.KEY_ALWAYS_DELETE_FROM_SERVER)
                        },
                        // Sync triggers
                        syncTriggerOnSave = prefs.getBoolean(Constants.KEY_SYNC_TRIGGER_ON_SAVE, true).takeIf {
                            prefs.contains(Constants.KEY_SYNC_TRIGGER_ON_SAVE)
                        },
                        syncTriggerOnResume = prefs.getBoolean(Constants.KEY_SYNC_TRIGGER_ON_RESUME, true).takeIf {
                            prefs.contains(Constants.KEY_SYNC_TRIGGER_ON_RESUME)
                        },
                        syncTriggerWifiConnect = prefs.getBoolean(
                            Constants.KEY_SYNC_TRIGGER_WIFI_CONNECT,
                            true
                        ).takeIf {
                            prefs.contains(Constants.KEY_SYNC_TRIGGER_WIFI_CONNECT)
                        },
                        syncTriggerPeriodic = prefs.getBoolean(Constants.KEY_SYNC_TRIGGER_PERIODIC, false).takeIf {
                            prefs.contains(Constants.KEY_SYNC_TRIGGER_PERIODIC)
                        },
                        syncTriggerBoot = prefs.getBoolean(Constants.KEY_SYNC_TRIGGER_BOOT, false).takeIf {
                            prefs.contains(Constants.KEY_SYNC_TRIGGER_BOOT)
                        },
                        syncIntervalMinutes = prefs.getLong(Constants.PREF_SYNC_INTERVAL_MINUTES, -1L).takeIf {
                            it >= 0
                        },
                        // Display
                        displayMode = prefs.getString(Constants.KEY_DISPLAY_MODE, null),
                        themeMode = prefs.getString("theme_mode", null),
                        colorTheme = prefs.getString("color_theme", null),
                        customAppTitle = prefs.getString(Constants.KEY_CUSTOM_APP_TITLE, null),
                        // Notes behaviour
                        autosaveEnabled = prefs.getBoolean(Constants.KEY_AUTOSAVE_ENABLED, true).takeIf {
                            prefs.contains(Constants.KEY_AUTOSAVE_ENABLED)
                        },
                        sortOption = prefs.getString(Constants.KEY_SORT_OPTION, null),
                        sortDirection = prefs.getString(Constants.KEY_SORT_DIRECTION, null),
                        // Notifications
                        notificationsEnabled = prefs.getBoolean(Constants.KEY_NOTIFICATIONS_ENABLED, true).takeIf {
                            prefs.contains(Constants.KEY_NOTIFICATIONS_ENABLED)
                        },
                        notificationsErrorsOnly = prefs.getBoolean(
                            Constants.KEY_NOTIFICATIONS_ERRORS_ONLY,
                            false
                        ).takeIf {
                            prefs.contains(Constants.KEY_NOTIFICATIONS_ERRORS_ONLY)
                        },
                        notificationsServerWarning = prefs.getBoolean(
                            Constants.KEY_NOTIFICATIONS_SERVER_WARNING,
                            true
                        ).takeIf {
                            prefs.contains(Constants.KEY_NOTIFICATIONS_SERVER_WARNING)
                        },
                        // Grid column control
                        gridAdaptiveScaling = prefs.getBoolean(Constants.KEY_GRID_ADAPTIVE_SCALING, true).takeIf {
                            prefs.contains(Constants.KEY_GRID_ADAPTIVE_SCALING)
                        },
                        gridManualColumns = prefs.getInt(Constants.KEY_GRID_MANUAL_COLUMNS, -1).takeIf { it >= 0 }
                    )
                } else {
                    Logger.d(TAG, "   includeServerSettings=false – no app settings in backup")
                    null
                }

                // 🆕 Folders are core user data → always included (not gated by settings).
                val folderMeta = folderStore.loadMeta()
                Logger.d(TAG, "   Found ${folderMeta.size} folder entries to backup")

                // 🆕 Bild-Attachments (E9): Ohne das würde ein Restore die Notizen zurückbringen,
                // aber alle Bilder als Platzhalter zeigen. Base64 im Backup-JSON ist hier ok —
                // das "kein Base64 im Content"-Verbot gilt nur für den Notiz-Text selbst.
                val assetNames = AssetReferences.extractAllReferenced(allNotes)
                Logger.d(TAG, "   Found ${assetNames.size} referenced asset(s) to backup")

                val backupData = BackupData(
                    backupVersion = BACKUP_VERSION,
                    createdAt = System.currentTimeMillis(),
                    notesCount = allNotes.size,
                    appVersion = BuildConfig.VERSION_NAME,
                    notes = allNotes,
                    appSettings = appSettings,
                    folders = folderMeta,
                    localOnlyFolders = folderStore.getLocalOnlyFolderNames().toList(),
                    localOnlyServerRemoval = folderStore.getServerRemovalQueue().toList()
                )

                // Gestreamt: ein Bild nach dem anderen, bei Passwort blockweise verschlüsselt (SNE2).
                // Bis v2.18.x lag das ganze Backup mehrfach im Speicher und stürzte mit vielen
                // Bildern per OutOfMemoryError ab.
                val output = context.contentResolver.openOutputStream(uri)
                    ?: throw IOException("Cannot open backup file for writing")
                output.use { raw ->
                    val out = if (password != null) encryptionManager.encryptingStream(raw, password) else raw
                    BackupStream.write(out, gson, backupData, backupAssets(assetNames))
                }
                Logger.d(TAG, "✅ Backup created successfully$encryptedSuffix")

                BackupResult(
                    success = true,
                    notesCount = allNotes.size,
                    message = context.resources.getQuantityString(
                        R.plurals.backup_created_notes,
                        allNotes.size,
                        allNotes.size
                    )
                )
            } catch (e: OutOfMemoryError) {
                Logger.e(TAG, "Out of memory while creating backup", e)
                deleteIncompleteBackup(uri)
                BackupResult(success = false, error = context.getString(R.string.error_backup_out_of_memory))
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to create backup", e)
                deleteIncompleteBackup(uri)
                BackupResult(
                    success = false,
                    error = e.message
                )
            }
        }

    /**
     * Die Datei hat der Speichern-Dialog schon angelegt. Scheitert oder endet das Backup vorzeitig,
     * bliebe sie leer oder halb geschrieben liegen und sähe aus wie eine gültige Sicherung.
     */
    suspend fun deleteIncompleteBackup(uri: Uri) {
        withContext(ioDispatcher) {
            try {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
                Logger.d(TAG, "🗑️ Deleted incomplete backup file")
            } catch (e: Exception) {
                Logger.w(TAG, "⚠️ Could not delete incomplete backup file: ${e.message}")
            }
        }
    }

    /**
     * Erstellt automatisches Backup (vor Restore)
     * Gespeichert in app-internem Storage
     *
     * @return Uri des Auto-Backups oder null bei Fehler
     */
    suspend fun createAutoBackup(): Uri? = withContext(ioDispatcher) {
        return@withContext try {
            val autoBackupDir = File(context.filesDir, AUTO_BACKUP_DIR).apply {
                if (!exists()) mkdirs()
            }

            val timestamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US)
                .format(Date())
            val filename = "auto_backup_before_restore_$timestamp.json"
            val file = File(autoBackupDir, filename)

            Logger.d(TAG, "📦 Creating auto-backup: ${file.absolutePath}")

            val allNotes = storage.loadAllNotes()
            val backupData = BackupData(
                backupVersion = BACKUP_VERSION,
                createdAt = System.currentTimeMillis(),
                notesCount = allNotes.size,
                appVersion = BuildConfig.VERSION_NAME,
                notes = allNotes,
                folders = folderStore.loadMeta(),
                localOnlyFolders = folderStore.getLocalOnlyFolderNames().toList(),
                localOnlyServerRemoval = folderStore.getServerRemovalQueue().toList()
            )

            file.writeText(gson.toJson(backupData))

            // Cleanup alte Auto-Backups
            cleanupOldAutoBackups(autoBackupDir)

            Logger.d(TAG, "✅ Auto-backup created: ${file.absolutePath}")
            Uri.fromFile(file)
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to create auto-backup", e)
            null
        }
    }

    /**
     * Stellt Notizen aus Backup wieder her
     *
     * @param uri Backup-Datei URI
     * @param mode Wiederherstellungs-Modus (Merge/Replace/Overwrite)
     * @param password Optional password if backup is encrypted
     * @param restoreServerSettings v1.9.0: If true and backup contains server settings, restore them
     * @return RestoreResult mit Details
     */
    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    suspend fun restoreBackup(
        uri: Uri,
        mode: RestoreMode,
        password: String? = null,
        restoreServerSettings: Boolean = false
    ): RestoreResult = WebDavSyncService.withSyncPaused {
        if (E2eeGate.migrating(context)) {
            return@withSyncPaused RestoreResult(success = false, error = context.getString(R.string.restore_e2ee_blocked))
        }
        withContext(ioDispatcher) {
            return@withContext try {
                Logger.d(TAG, "📥 Restoring backup from: $uri (mode: $mode)")

                // 1. Backup in einem Durchlauf lesen: Bilder gehen einzeln direkt in den AssetStore,
                // der Rest wird BackupData. Bricht der Restore danach ab, bleiben die Bilder verwaist.
                // Das ist harmlos (inhaltsadressiert), AssetSyncManager.garbageCollect räumt sie weg.
                val encrypted = isBackupEncrypted(uri)
                if (encrypted && password == null) {
                    return@withContext RestoreResult(
                        success = false,
                        error = context.getString(R.string.error_backup_encrypted_password_required)
                    )
                }
                var restoredAssets = 0
                val backupData = try {
                    context.contentResolver.openInputStream(uri)?.use { raw ->
                        val input = if (encrypted && password != null) encryptionManager.decryptingStream(raw, password) else raw
                        BackupStream.read(input, gson) { asset -> if (restoreAsset(asset)) restoredAssets++ }
                    } ?: return@withContext RestoreResult(
                        success = false,
                        error = context.getString(R.string.error_backup_unreadable)
                    )
                } catch (e: EncryptionException) {
                    return@withContext RestoreResult(
                        success = false,
                        error = context.getString(R.string.error_backup_decryption_failed, e.message.orEmpty())
                    )
                } catch (e: Exception) {
                    Logger.w(TAG, "⚠️ Backup unreadable: ${e.message}")
                    return@withContext RestoreResult(
                        success = false,
                        error = context.getString(R.string.error_backup_corrupt, e.message.orEmpty())
                    )
                }
                if (restoredAssets > 0) Logger.d(TAG, "🖼️ Restored $restoredAssets asset(s) from backup")

                // 2. Backup validieren
                val validationResult = validateBackup(backupData)
                if (!validationResult.isValid) {
                    Logger.w(TAG, "⚠️ Backup rejected: ${validationResult.errorMessage}")
                    return@withContext RestoreResult(
                        success = false,
                        error = validationResult.errorMessage ?: context.getString(R.string.error_invalid_backup_file)
                    )
                }
                Logger.d(TAG, "   Backup valid: ${backupData.notesCount} notes, version ${backupData.backupVersion}")

                // 3. Lesbare Notizen vor dem Settings-Restore bestimmen. Bricht der Restore hier ab,
                // dürfen Server-URL, Credentials und App-Einstellungen nicht bereits überschrieben
                // sein: der User sieht „Restore failed" und hätte sonst trotzdem eine veränderte
                // Konfiguration. Bis v2.17.1 lag die Prüfung in validateBackup() und damit vor
                // diesem Block.
                val notes = usableNotes(backupData.notes)
                val unusable = backupData.notes.size - notes.size
                if (unusable > 0) {
                    Logger.w(TAG, "⚠️ Skipping $unusable unreadable note(s) of ${backupData.notes.size}")
                }
                if (notes.isEmpty()) {
                    return@withContext RestoreResult(
                        success = false,
                        error = context.getString(R.string.error_backup_invalid_notes, backupData.notes.size)
                    )
                }

                // v1.9.0: Optionally restore all app settings if present
                if (restoreServerSettings && backupData.appSettings != null) {
                    val s = backupData.appSettings
                    val targetBefore = syncTarget()
                    prefs.edit {
                        // Server connection
                        s.serverUrl?.let { putString(Constants.KEY_SERVER_URL, it) }
                        s.username?.let { username ->
                            val password = s.password.orEmpty()
                            // 🆕 v2.17.0: Beim Restore kann derselbe Klartext-Downgrade auftreten wie
                            // bei der Eingabe im Server-Screen. Sichtbar wird er über
                            // SettingsViewModel.reloadServerSettingsFromPrefs() — Warnzeile + Snackbar.
                            if (!CredentialStore.setCredentials(context, username, password)) {
                                Logger.w(TAG, "⚠️ Restored credentials could not be encrypted — fallback prefs")
                            }
                        }
                        s.syncFolder?.let { putString(Constants.KEY_SYNC_FOLDER_NAME, it) }
                        s.connectionTimeoutSeconds?.let { putInt(Constants.KEY_CONNECTION_TIMEOUT_SECONDS, it) }
                        s.maxParallelConnections?.let { putInt(Constants.KEY_MAX_PARALLEL_CONNECTIONS, it) }
                        // Sync behaviour
                        s.offlineMode?.let { putBoolean(Constants.KEY_OFFLINE_MODE, it) }
                        s.wifiOnlySync?.let { putBoolean(Constants.KEY_WIFI_ONLY_SYNC, it) }
                        s.markdownExport?.let { putBoolean(Constants.KEY_MARKDOWN_EXPORT, it) }
                        s.markdownAutoImport?.let { putBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, it) }
                        s.alwaysCheckServer?.let { putBoolean(Constants.KEY_ALWAYS_CHECK_SERVER, it) }
                        s.alwaysDeleteFromServer?.let { putBoolean(Constants.KEY_ALWAYS_DELETE_FROM_SERVER, it) }
                        // Sync triggers
                        s.syncTriggerOnSave?.let { putBoolean(Constants.KEY_SYNC_TRIGGER_ON_SAVE, it) }
                        s.syncTriggerOnResume?.let { putBoolean(Constants.KEY_SYNC_TRIGGER_ON_RESUME, it) }
                        s.syncTriggerWifiConnect?.let { putBoolean(Constants.KEY_SYNC_TRIGGER_WIFI_CONNECT, it) }
                        s.syncTriggerPeriodic?.let { putBoolean(Constants.KEY_SYNC_TRIGGER_PERIODIC, it) }
                        s.syncTriggerBoot?.let { putBoolean(Constants.KEY_SYNC_TRIGGER_BOOT, it) }
                        s.syncIntervalMinutes?.let { putLong(Constants.PREF_SYNC_INTERVAL_MINUTES, it) }
                        // Display
                        s.displayMode?.let { putString(Constants.KEY_DISPLAY_MODE, it) }
                        s.themeMode?.let { putString("theme_mode", it) }
                        s.colorTheme?.let { putString("color_theme", it) }
                        s.customAppTitle?.let { putString(Constants.KEY_CUSTOM_APP_TITLE, it) }
                        // Notes behaviour
                        s.autosaveEnabled?.let { putBoolean(Constants.KEY_AUTOSAVE_ENABLED, it) }
                        s.sortOption?.let { putString(Constants.KEY_SORT_OPTION, it) }
                        s.sortDirection?.let { putString(Constants.KEY_SORT_DIRECTION, it) }
                        // Notifications
                        s.notificationsEnabled?.let { putBoolean(Constants.KEY_NOTIFICATIONS_ENABLED, it) }
                        s.notificationsErrorsOnly?.let { putBoolean(Constants.KEY_NOTIFICATIONS_ERRORS_ONLY, it) }
                        s.notificationsServerWarning?.let { putBoolean(Constants.KEY_NOTIFICATIONS_SERVER_WARNING, it) }
                        // Grid column control
                        s.gridAdaptiveScaling?.let { putBoolean(Constants.KEY_GRID_ADAPTIVE_SCALING, it) }
                        s.gridManualColumns?.let { putInt(Constants.KEY_GRID_MANUAL_COLUMNS, it) }
                    }
                    Logger.d(TAG, "✅ App settings restored from backup")
                    // Anderes Ziel als bisher: ETags, Hashes und Sync-Zeit gehören zum alten. Stehen gelassen übersprang
                    // der Upload Notizen per Hash, und ohne ETags hielt die alte Sync-Zeit Server-Fassungen für längst
                    // bekannt. Die lokale Löschhistorie bleibt, Löschaufträge sind an ihr Ziel gebunden.
                    if (syncTarget() != targetBefore) {
                        WebDavSyncService.clearServerCaches(prefs)
                        Logger.d(TAG, "🧹 Sync target changed by restore, server caches cleared")
                    }
                }

                // 4. Auto-Backup erstellen (Sicherheitsnetz)
                val autoBackupUri = createAutoBackup()
                if (autoBackupUri == null) {
                    Logger.w(TAG, "⚠️ Auto-backup failed, but continuing with restore")
                }

                // 🆕 Ordner wiederherstellen (oder aus Notizen ableiten bei Alt-Backups). Vor den Notizen:
                // ob ihr Ordner nur lokal ist, bestimmt den Status zurückgeholter Notizen.
                restoreFolders(backupData, mode)

                // 5. Nur die lesbaren Notizen wiederherstellen (je nach Modus). Gelöschte vorher
                // bestimmen: "Ersetzen" leert den Speicher, danach steht jede Notiz im Löschtracker.
                val restorable = reviveDeleted(notes, mode)
                val result = when (mode) {
                    RestoreMode.MERGE -> restoreMerge(restorable)
                    RestoreMode.REPLACE -> restoreReplace(restorable)
                    RestoreMode.OVERWRITE_DUPLICATES -> restoreOverwriteDuplicates(restorable)
                }

                Logger.d(TAG, "✅ Restore completed: ${result.importedNotes} imported, ${result.skippedNotes} skipped")
                if (unusable > 0) {
                    val skipped = context.resources.getQuantityString(
                        R.plurals.restore_partial_notes_skipped,
                        unusable,
                        unusable
                    )
                    result.copy(message = listOfNotNull(result.message, skipped).joinToString("\n"))
                } else {
                    result
                }
            } catch (e: OutOfMemoryError) {
                Logger.e(TAG, "Out of memory while restoring backup", e)
                RestoreResult(success = false, error = context.getString(R.string.error_backup_out_of_memory))
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to restore backup", e)
                RestoreResult(
                    success = false,
                    error = context.getString(R.string.error_restore_failed, e.message.orEmpty())
                )
            }
        }
    }

    /** Server, Ordner und Benutzer: dieselbe Abgrenzung wie die Dir-Flags in ConnectionManager. */
    private fun syncTarget(): String = listOf(
        prefs.getString(Constants.KEY_SERVER_URL, "").orEmpty(),
        prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, Constants.DEFAULT_SYNC_FOLDER_NAME).orEmpty(),
        CredentialStore.getUsername(context).orEmpty()
    ).joinToString("|")

    /**
     * 🔐 v1.7.0: Check if backup file is encrypted
     */
    suspend fun isBackupEncrypted(uri: Uri): Boolean = withContext(ioDispatcher) {
        return@withContext try {
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                val header = ByteArray(MAGIC_BYTES_LENGTH)
                val bytesRead = inputStream.read(header)
                bytesRead == MAGIC_BYTES_LENGTH && encryptionManager.isEncrypted(header)
            } ?: false
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to check encryption status", e)
            false
        }
    }

    /**
     * v1.9.0: Check if a (decrypted) backup contains app settings
     */
    suspend fun backupContainsAppSettings(uri: Uri, password: String? = null): Boolean = withContext(ioDispatcher) {
        return@withContext try {
            val encrypted = isBackupEncrypted(uri)
            if (encrypted && password == null) return@withContext false
            context.contentResolver.openInputStream(uri)?.use { raw ->
                val input = if (encrypted && password != null) encryptionManager.decryptingStream(raw, password) else raw
                BackupStream.read(input, gson, onAsset = null).appSettings != null
            } ?: false
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to check app settings in backup", e)
            false
        }
    }

    /**
     * Validiert Backup-Datei
     */
    private fun validateBackup(backupData: BackupData): ValidationResult {
        return try {
            // Version kompatibel?
            if (backupData.backupVersion > BACKUP_VERSION) {
                return ValidationResult(
                    isValid = false,
                    errorMessage = context.getString(
                        R.string.error_backup_version_unsupported,
                        backupData.backupVersion,
                        BACKUP_VERSION
                    )
                )
            }

            // Notizen-Array vorhanden?
            if (backupData.notes.isEmpty()) {
                return ValidationResult(
                    isValid = false,
                    errorMessage = context.getString(R.string.error_backup_empty)
                )
            }

            // Einzelne unlesbare Notizen machen das Backup NICHT ungültig — sie werden beim
            // Restore übersprungen (siehe usableNotes). Vorher lehnte eine einzige leere Notiz
            // das komplette Backup ab, der User bekam 0 von N Notizen zurück.
            ValidationResult(isValid = true)
        } catch (e: Exception) {
            ValidationResult(
                isValid = false,
                errorMessage = context.getString(R.string.error_backup_corrupt, e.message.orEmpty())
            )
        }
    }

    /**
     * Filtert die wiederherstellbaren Notizen aus einem Backup.
     *
     * Wiederherstellbar = hat eine ID und irgendeinen Inhalt (Titel, Text oder Checklist-Items).
     * Entspricht der Editor-Logik in NoteEditorViewModel: leer ist eine Notiz nur dann, wenn
     * Titel UND Inhalt/Items leer sind.
     */
    private fun usableNotes(notes: List<Note>): List<Note> = notes.filter(::isRestorable)

    /**
     * Gelöschte Notizen, die mit diesem Restore zurückkommen, endgültig gelöscht oder im Papierkorb:
     * PENDING und frisches `updatedAt`, wie beim Wiederherstellen aus dem Papierkorb (TrashManager.restore).
     * Als SYNCED löschte sie der nächste Sync wieder (NoteDownloader.detectDeletions), oder Server und
     * andere Geräte behielten ihre Papierkorb-Fassung, bis eines davon ihn leert.
     *
     * Alle übrigen bleiben unverändert. Pauschal PENDING überschriebe ein altes Backup neuere
     * Server-Fassungen. Der gecachte ETag bleibt stehen: Hat ein anderes Gerät die Notiz inzwischen
     * bearbeitet, meldet der Upload dadurch einen Konflikt.
     */
    private suspend fun reviveDeleted(notes: List<Note>, mode: RestoreMode): List<Note> {
        val tracker = storage.loadDeletionTracker()
        val local = storage.loadAllNotes(forceReload = true).associateBy { it.id }
        val now = System.currentTimeMillis()
        val oldCopies = mutableListOf<PendingServerDeletions.PendingDeletion>()
        val revivedFolders = mutableSetOf<String>()
        val result = notes.map { raw ->
            val trashed = local[raw.id]
            val comesBack = if (trashed == null) tracker.isDeleted(raw.id) else leavesTrash(trashed, raw, mode)
            if (!comesBack) return@map raw
            // Über toJson/fromJson wie beim Laden von der Platte: Felder, die in Alt-Backups fehlen,
            // sind hier null, copy() würfe darauf eine NPE.
            val note = Note.fromJson(raw.toJson()) ?: return@map raw
            val localOnly = folderStore.isLocalOnly(note.folderName)
            // Papierkorb-Kopie an einem anderen Pfad (Ordner gelöscht) wie beim Verschieben aufräumen.
            if (trashed != null && trashed.folderName != note.folderName && trashed.syncStatus != SyncStatus.LOCAL_ONLY) {
                oldCopies += PendingServerDeletions.PendingDeletion(note.id, trashed.folderName, isMove = !localOnly)
            }
            if (!note.isTrashed) note.folderName?.let { revivedFolders += it }
            note.copy(
                updatedAt = now,
                contentUpdatedAt = note.editedAt,
                syncStatus = when {
                    note.syncStatus != SyncStatus.SYNCED -> note.syncStatus
                    localOnly -> SyncStatus.LOCAL_ONLY
                    else -> SyncStatus.PENDING
                }
            )
        }
        if (oldCopies.isNotEmpty()) pendingServerDeletions.add(oldCopies)
        // Ihre Ordner auch: In einem gelöschten Ordner wären die Notizen in der Liste unsichtbar. Das
        // betrifft MERGE und Alt-Backups ohne Ordnerliste, sonst hat restoreFolders ihn schon belebt.
        // addFolder lässt vorhandene Ordner unberührt, neuere Farben anderer Geräte bleiben also.
        revivedFolders.forEach { folderStore.addFolder(it) }
        return result
    }

    /** MERGE lässt vorhandene Notizen stehen, auch die im Papierkorb. */
    private fun leavesTrash(local: Note, backup: Note, mode: RestoreMode): Boolean =
        mode != RestoreMode.MERGE && local.isTrashed && !backup.isTrashed

    /** Speichert wiederhergestellte Notizen und nimmt ihre Löschvermerke zurück. */
    private suspend fun saveRestored(notes: List<Note>) {
        // Zuerst die Queue: Ein Sync dazwischen lüde die Notiz hoch und löschte sie danach vom Server.
        // Im nur-lokalen Ordner bleibt der Auftrag stehen, dort gehört keine Kopie auf den Server.
        pendingServerDeletions.keepNotes(notes.filterNot { folderStore.isLocalOnly(it.folderName) }.map { it.id })
        notes.forEach { storage.saveNote(it) }
        storage.untrackDeletions(notes.map { it.id })
    }

    /**
     * Restore-Modus: MERGE
     * Fügt neue Notizen hinzu, behält bestehende
     */
    private suspend fun restoreMerge(backupNotes: List<Note>): RestoreResult {
        val existingNotes = storage.loadAllNotes()
        val existingIds = existingNotes.map { it.id }.toSet()

        val newNotes = backupNotes.filter { it.id !in existingIds }
        val skippedNotes = backupNotes.size - newNotes.size

        saveRestored(newNotes)

        return RestoreResult(
            success = true,
            importedNotes = newNotes.size,
            skippedNotes = skippedNotes,
            message = context.getString(R.string.restore_merge_result, newNotes.size, skippedNotes)
        )
    }

    /**
     * Restore-Modus: REPLACE
     * Löscht alle bestehenden Notizen, importiert Backup
     */
    private suspend fun restoreReplace(backupNotes: List<Note>): RestoreResult {
        // Alle bestehenden Notizen löschen
        storage.deleteAllNotes()

        // Backup-Notizen importieren
        saveRestored(backupNotes)

        return RestoreResult(
            success = true,
            importedNotes = backupNotes.size,
            skippedNotes = 0,
            message = context.getString(R.string.restore_replace_result, backupNotes.size)
        )
    }

    /**
     * Restore-Modus: OVERWRITE_DUPLICATES
     * Backup überschreibt bei ID-Konflikten
     */
    private suspend fun restoreOverwriteDuplicates(backupNotes: List<Note>): RestoreResult {
        val existingNotes = storage.loadAllNotes()
        val existingIds = existingNotes.map { it.id }.toSet()

        val newNotes = backupNotes.filter { it.id !in existingIds }
        val overwrittenNotes = backupNotes.filter { it.id in existingIds }

        // Alle Backup-Notizen speichern (überschreibt automatisch)
        saveRestored(backupNotes)

        return RestoreResult(
            success = true,
            importedNotes = newNotes.size,
            skippedNotes = 0,
            overwrittenNotes = overwrittenNotes.size,
            message = context.getString(R.string.restore_overwrite_result, newNotes.size, overwrittenNotes.size)
        )
    }

    /**
     * 🆕 Stellt Ordner-Metadaten (folders.json) + local-only-Markierungen wieder her.
     *
     * Enthält das Backup Ordner-Daten, werden sie je nach Modus gemerged/ersetzt. Alte Backups
     * (vor Folder-Support) tragen keine Ordner-Daten — dann werden die Ordnernamen aus den
     * `folderName`-Feldern der Notizen abgeleitet (wie die Server-Discovery: ohne Farbe, kein dirty).
     */
    private suspend fun restoreFolders(backupData: BackupData, mode: RestoreMode) {
        val backupFolders = backupData.folders.orEmpty().filter { !it.name.isNullOrBlank() }

        if (backupFolders.isEmpty()) {
            // Fallback für Alt-Backups: Ordner aus Notiz-Ordnernamen ableiten.
            val derived = backupData.notes
                .mapNotNull { it.folderName?.trim()?.takeIf(String::isNotEmpty) }
                .toSet()
            folderStore.addFolders(derived)
            return
        }

        val tombstones = folderStore.loadMeta().filter { it.deleted }.map { it.name.lowercase() }.toSet()
        // Tombstones aus dem Backup zählen nicht: Der Ordner kann danach neu angelegt worden sein, seine
        // Notizen fehlten sonst in der Liste.
        val activeFolders = backupFolders.filter { !it.deleted }
        when (mode) {
            RestoreMode.REPLACE -> folderStore.replaceMeta(activeFolders)
            RestoreMode.MERGE, RestoreMode.OVERWRITE_DUPLICATES -> {
                // Name-basierter Merge (case-insensitiv). MERGE: bestehender Eintrag gewinnt,
                // OVERWRITE_DUPLICATES: Backup-Eintrag gewinnt.
                val backupWins = mode == RestoreMode.OVERWRITE_DUPLICATES
                val merged = LinkedHashMap<String, FolderMeta>()
                folderStore.loadMeta().forEach { merged[it.name.lowercase()] = it }
                activeFolders.forEach { meta ->
                    val key = meta.name.lowercase()
                    if (backupWins || key !in merged) merged[key] = meta
                }
                folderStore.replaceMeta(merged.values.toList())
            }
        }

        // Local-only-Status wiederherstellen.
        val backupLocalOnly = backupData.localOnlyFolders.orEmpty().toSet()
        val backupRemoval = backupData.localOnlyServerRemoval.orEmpty().toSet()
        if (mode == RestoreMode.REPLACE) {
            folderStore.setLocalOnlyFolderNames(backupLocalOnly)
            folderStore.setServerRemovalQueue(backupRemoval)
        } else {
            folderStore.setLocalOnlyFolderNames(folderStore.getLocalOnlyFolderNames() + backupLocalOnly)
            folderStore.setServerRemovalQueue(folderStore.getServerRemovalQueue() + backupRemoval)
        }

        // Hier gelöschte Ordner, die das Backup zurückholt, müssen den Tombstone auf dem Server schlagen.
        // Nur diese: Für alle anderen gewinnt beim Sync die neuere Fassung, sonst überschriebe ein altes
        // Backup Farben und Löschungen anderer Geräte. MERGE lässt den Tombstone stehen, touch() tut dann nichts.
        activeFolders
            .filter { it.name.lowercase() in tombstones && !folderStore.isLocalOnly(it.name) }
            .forEach { folderStore.touch(it.name) }
    }

    /**
     * 🆕 Bild-Attachments: die lokal vorhandenen Assets unter [names], Base64-kodiert fürs
     * Backup-JSON. Lazy, damit beim Schreiben immer nur ein Bild im Speicher liegt.
     */
    private fun backupAssets(names: Set<String>): Sequence<BackupAsset> = names.asSequence().mapNotNull { name ->
        val file = assetStore.getAssetFile(name)
        if (!file.exists()) return@mapNotNull null
        try {
            BackupAsset(name, Base64.encodeToString(file.readBytes(), Base64.NO_WRAP))
        } catch (e: Exception) {
            Logger.w(TAG, "⚠️ Failed to read asset for backup: $name (${e.message})")
            null
        }
    }

    /**
     * 🆕 Bild-Attachments (E9): Schreibt ein Backup-Asset zurück in den AssetStore. Unabhängig vom
     * Restore-Modus — Assets sind content-adressiert/immutable, `saveAssetAs` ist ein No-op
     * wenn die Datei bereits existiert.
     */
    private suspend fun restoreAsset(asset: BackupAsset): Boolean = try {
        assetStore.saveAssetAs(Base64.decode(asset.dataBase64, Base64.NO_WRAP), asset.name)
        true
    } catch (e: Exception) {
        Logger.w(TAG, "⚠️ Failed to restore asset: ${asset.name} (${e.message})")
        false
    }

    /**
     * Löscht Auto-Backups älter als RETENTION_DAYS
     */
    private fun cleanupOldAutoBackups(autoBackupDir: File) {
        try {
            val retentionTimeMs = AUTO_BACKUP_RETENTION_DAYS * 24 * 60 * 60 * 1000L
            val cutoffTime = System.currentTimeMillis() - retentionTimeMs

            autoBackupDir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoffTime) {
                    Logger.d(TAG, "🗑️ Deleting old auto-backup: ${file.name}")
                    file.delete()
                }
            }
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to cleanup old backups", e)
        }
    }
}

/**
 * Backup-Daten Struktur (JSON)
 * NOTE: Property names use @SerializedName for JSON compatibility with snake_case
 */
data class BackupData(
    @com.google.gson.annotations.SerializedName("backup_version")
    val backupVersion: Int,
    @com.google.gson.annotations.SerializedName("created_at")
    val createdAt: Long,
    @com.google.gson.annotations.SerializedName("notes_count")
    val notesCount: Int,
    @com.google.gson.annotations.SerializedName("app_version")
    val appVersion: String,
    val notes: List<Note>,
    // v1.9.0: Optional app settings snapshot (only present when user opted in).
    // Previously keyed as "server_settings"; broadened to cover all settings.
    @com.google.gson.annotations.SerializedName("app_settings")
    val appSettings: AppSettings? = null,
    // 🆕 Folder metadata (folders.json: names, colors, tombstones). Always included for
    // backups created with this version; null for older backups (folders then derived from notes).
    @com.google.gson.annotations.SerializedName("folders")
    val folders: List<FolderMeta>? = null,
    // 🆕 Device-only folder markings (not synced to WebDAV) and pending server-removal queue.
    @com.google.gson.annotations.SerializedName("local_only_folders")
    val localOnlyFolders: List<String>? = null,
    @com.google.gson.annotations.SerializedName("local_only_server_removal")
    val localOnlyServerRemoval: List<String>? = null,
    // 🆕 Bild-Attachments (E9): referenzierte Asset-Dateien, Base64-kodiert. null für Backups
    // von vor dieser Version — ein Restore zeigt dann Bild-Platzhalter statt stillem Datenverlust.
    @com.google.gson.annotations.SerializedName("assets")
    val assets: List<BackupAsset>? = null
)

/** 🆕 Bild-Attachments: ein Asset-Dateiname + Base64-Inhalt im Backup-JSON. */
data class BackupAsset(
    // "a": Bis v2.18.x fehlten Annotation und Keep-Regel, R8 benannte das Feld um und
    // Release-Backups schrieben den Namen unter "a" (Debug-Builds unter "name").
    @com.google.gson.annotations.SerializedName(value = "name", alternate = ["a"])
    val name: String,
    @com.google.gson.annotations.SerializedName("data_base64")
    val dataBase64: String
)

/**
 * v1.9.0: Full app settings snapshot, optionally included in backups.
 * All fields are nullable — absent fields are silently skipped on restore,
 * ensuring backward compatibility with older backup files.
 * Encryption is strongly recommended when this is present (contains credentials).
 */
@Suppress("LongParameterList")
data class AppSettings(
    // ── Server connection ──────────────────────────────────────────────────
    @com.google.gson.annotations.SerializedName("server_url")
    val serverUrl: String? = null,
    @com.google.gson.annotations.SerializedName("username")
    val username: String? = null,
    @com.google.gson.annotations.SerializedName("password")
    val password: String? = null,
    @com.google.gson.annotations.SerializedName("sync_folder")
    val syncFolder: String? = null,
    @com.google.gson.annotations.SerializedName("connection_timeout_seconds")
    val connectionTimeoutSeconds: Int? = null,
    @com.google.gson.annotations.SerializedName("max_parallel_connections")
    val maxParallelConnections: Int? = null,
    // ── Sync behaviour ─────────────────────────────────────────────────────
    @com.google.gson.annotations.SerializedName("offline_mode")
    val offlineMode: Boolean? = null,
    @com.google.gson.annotations.SerializedName("wifi_only_sync")
    val wifiOnlySync: Boolean? = null,
    @com.google.gson.annotations.SerializedName("markdown_export")
    val markdownExport: Boolean? = null,
    @com.google.gson.annotations.SerializedName("markdown_auto_import")
    val markdownAutoImport: Boolean? = null,
    @com.google.gson.annotations.SerializedName("always_check_server")
    val alwaysCheckServer: Boolean? = null,
    @com.google.gson.annotations.SerializedName("always_delete_from_server")
    val alwaysDeleteFromServer: Boolean? = null,
    // ── Sync triggers ──────────────────────────────────────────────────────
    @com.google.gson.annotations.SerializedName("sync_trigger_on_save")
    val syncTriggerOnSave: Boolean? = null,
    @com.google.gson.annotations.SerializedName("sync_trigger_on_resume")
    val syncTriggerOnResume: Boolean? = null,
    @com.google.gson.annotations.SerializedName("sync_trigger_wifi_connect")
    val syncTriggerWifiConnect: Boolean? = null,
    @com.google.gson.annotations.SerializedName("sync_trigger_periodic")
    val syncTriggerPeriodic: Boolean? = null,
    @com.google.gson.annotations.SerializedName("sync_trigger_boot")
    val syncTriggerBoot: Boolean? = null,
    @com.google.gson.annotations.SerializedName("sync_interval_minutes")
    val syncIntervalMinutes: Long? = null,
    // ── Display ────────────────────────────────────────────────────────────
    @com.google.gson.annotations.SerializedName("display_mode")
    val displayMode: String? = null,
    @com.google.gson.annotations.SerializedName("theme_mode")
    val themeMode: String? = null,
    @com.google.gson.annotations.SerializedName("color_theme")
    val colorTheme: String? = null,
    @com.google.gson.annotations.SerializedName("custom_app_title")
    val customAppTitle: String? = null,
    // ── Notes behaviour ────────────────────────────────────────────────────
    @com.google.gson.annotations.SerializedName("autosave_enabled")
    val autosaveEnabled: Boolean? = null,
    @com.google.gson.annotations.SerializedName("sort_option")
    val sortOption: String? = null,
    @com.google.gson.annotations.SerializedName("sort_direction")
    val sortDirection: String? = null,
    // ── Notifications ──────────────────────────────────────────────────────
    @com.google.gson.annotations.SerializedName("notifications_enabled")
    val notificationsEnabled: Boolean? = null,
    @com.google.gson.annotations.SerializedName("notifications_errors_only")
    val notificationsErrorsOnly: Boolean? = null,
    @com.google.gson.annotations.SerializedName("notifications_server_warning")
    val notificationsServerWarning: Boolean? = null,
    // 🆕 v2.1.0 (F46): Grid column control
    @com.google.gson.annotations.SerializedName("grid_adaptive_scaling")
    val gridAdaptiveScaling: Boolean? = null,
    @com.google.gson.annotations.SerializedName("grid_manual_columns")
    val gridManualColumns: Int? = null
)

/**
 * Wiederherstellungs-Modi
 */
enum class RestoreMode {
    MERGE, // Bestehende + Neue (Standard)
    REPLACE, // Alles löschen + Importieren
    OVERWRITE_DUPLICATES // Backup überschreibt bei ID-Konflikten
}

/**
 * Backup-Ergebnis
 */
data class BackupResult(val success: Boolean, val notesCount: Int = 0, val message: String? = null, val error: String? = null)

/**
 * Restore-Ergebnis
 */
data class RestoreResult(
    val success: Boolean,
    val importedNotes: Int = 0,
    val skippedNotes: Int = 0,
    val overwrittenNotes: Int = 0,
    val message: String? = null,
    val error: String? = null
)

/**
 * Validierungs-Ergebnis
 */
data class ValidationResult(val isValid: Boolean, val errorMessage: String? = null)
