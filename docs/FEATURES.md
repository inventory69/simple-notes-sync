# Features

Everything notedav (formerly Simple Notes Sync) does, as of v2.28.2. What changed in which version is in the [changelog](../CHANGELOG.md).

## Writing

- Text notes and checklists. A text note can be turned into a checklist and back.
- Markdown with live highlighting while you type, and a rendered preview with selectable text. Choose whether notes open in the editor or in the preview.
- A formatting toolbar, including a code block button. A second tap on bold, italic, strikethrough or code removes it again.
- Tables, with a toolbar button to insert one. The preview and the PDF export draw a real grid, note cards and widgets show each row on one line.
- Tap inline code in the preview to copy it. Code blocks have a copy button.
- Bare URLs become links. Checkboxes written in Markdown can be ticked in the editor.
- Pasting from a web page, Word, Google Docs or Telegram keeps headings, lists, links and tables as Markdown. Plain text is the fallback.
- Images: insert from the picker or paste from the clipboard, resize and align them, place several side by side, open them full screen. New images start at a default size you choose. Compression is configurable (compressed, lossless, original); the first two remove EXIF and location data.
- Undo and redo, up to 50 steps.
- A word and character counter below the note. Tap it to switch.
- Autosave 3 seconds after the last change and when you leave the editor. Can be turned off.
- Share a note as text or PDF (with formatting and images), add it or a single checklist item to your calendar, copy or duplicate it.
- Receive text shared from other apps as a new note, or append it to an existing one.

## Checklists

- Tap to check, long press to drag. Dragging an item across the divider checks or unchecks it.
- Sort manually, alphabetically, unchecked first (also A → Z), checked last, or by creation date. Checked items sit below a divider with a count.
- Unchecking puts an item back where it was.
- Typing the start of a checked item into a new row offers it again. Picking it unchecks it instead of adding it twice.
- One level of sub-items. A parent and its sub-items sort and move together, checking a parent checks its sub-items.
- Read mode: item texts are locked, drag handles and menus are hidden, tapping a row checks it. Existing checklists can open in read mode by default.

## Organizing and display

- Folders. A folder can be marked local only, then its notes never leave the device.
- Pinned notes stay on top in their own section. The Pinned, Folders and Notes sections can be collapsed and reordered.
- Colors for notes, a default color for new notes, and filtering and sorting by color.
- Sort by last edit, creation date, title, type or color. Moving, pinning or coloring a note does not count as an edit. Each folder remembers its own sort order, one tap resets it.
- Filter by text notes or checklists, and search across all folders.
- Archive notes you want out of the way without deleting them.
- Trash. Deleted notes stay there for 30 days by default (configurable from immediately up to 90 days) and can be restored. Every delete has an undo snackbar.
- List or grid. The grid has 1 to 5 columns, and the preview length goes from title only to extra long. Timestamps and the note icon can be hidden. Sorted by creation date, cards show that date. Checklist previews in cards and widgets can hide completed items.
- Links in card previews open in the browser. Turned off, a tap on a link opens the note.
- Long notes, the note list and the settings show a scrollbar.
- Light, dark and AMOLED mode, seven color schemes including Dynamic Color on Android 12 and newer, and five text sizes.
- A custom app title, an in-app changelog and a "What's new" sheet after updates.
- In the Google Play version, new versions download inside the app and a tap restarts into them. The F-Droid, IzzyOnDroid and GitHub builds contain no Google libraries.
- The editor is a plain sheet: one tap on the text starts editing and the title moves into the toolbar while you type. The empty title field and the formatting bar can be hidden. The note list has a search field and one sync button that opens the sync status. The old design is still available (Settings, Display).

## Widgets

- A single note or checklist, a scrollable list of notes, and a one tap "new note" button.
- Tap a text note in the widget to edit it in a small card over the home screen. Checklist widgets have a "+" to add items.
- Check items directly in the widget.
- Per widget: background opacity, text size and a lock against accidental edits. The list widget can hide its header, pinned notes or folders, and show a single folder.
- Images in widgets, and widgets as large as your launcher allows.

## Sync

- Works with any WebDAV server: Nextcloud, ownCloud, Nutstore, a NAS or the [Docker server](../server/README.md) in this repo. Basic and Digest authentication.
- Syncs after saving, on app start, when Wi-Fi connects, every 15, 30 or 60 minutes and after a restart. Each trigger can be turned off. See [when the app syncs](../QUICKSTART.md#3-when-the-app-syncs).
- Folders become subfolders on the server, images are synced too.
- A note changed on two devices is not overwritten. You choose which version stays, with a side by side comparison. See [SYNC.md](SYNC.md#conflicts).
- Notes deleted on another device land in the local trash.
- A sync status dialog that shows the last successful sync, conflicts, missing files and failed syncs, each with a next step.
- Notifications only for errors, warnings and conflicts by default.
- Optional Markdown copies of every note on the server, for Obsidian or any other editor. Changes made there come back into the app. Not available with end-to-end encryption.
- [Simple Notes Desktop](https://github.com/notedav/notedav-desktop) for Windows and Linux uses the same server folder.
- Optional end-to-end encryption (beta) with a passphrase and a recovery code, also in Simple Notes Desktop. The server only stores encrypted files. See [SYNC.md](SYNC.md#end-to-end-encryption).
- A configurable sync folder name, VPNs, and a Wi-Fi only option.
- Self-signed certificates: trust one by its SHA-256 fingerprint in the connection test, or install your own CA on the phone. See [self-signed certificates](../QUICKSTART.md#4-self-signed-certificates).

## Backup

- Backup to a single JSON file wherever you want, including folders and images, and optionally all app settings.
- Optional password encryption.
- Restore by merging, replacing everything, or letting the backup win on duplicates. A safety backup is made before every restore from a file.
- Details in [BACKUP.md](BACKUP.md).

## Import

- Google Keep: import a Takeout export on its own screen, including checklists, colors and labels. Archived and trashed notes go to the archive and the trash.
- Import `.md`, `.json` and `.txt` files from the device or from the WebDAV server, with a choice for duplicates.

## Privacy and security

- No account needed, no analytics, no ads, no Google services. AGPL v3.
- Server credentials are encrypted with a key from the Android Keystore and excluded from Android cloud backups and device transfers.
- `http://` only for addresses in your home network, everything else needs HTTPS.
- Your login and your notes only go to the server you entered. If it redirects to another one, the sync stops and names the new address.
- App lock with fingerprint, face or device PIN, a configurable grace period, and screenshot protection that also hides the app in the recent apps view.
- An activity log of what happened to which note and why a sync started. It stays on the device.
- An optional debug log. When you share it, server address, username, note titles and folder names are replaced with placeholders.

### Permissions

| Permission | Why |
|---|---|
| `INTERNET` | Talk to your WebDAV server |
| `ACCESS_NETWORK_STATE` | Know whether you are on Wi-Fi, for the background triggers |
| `POST_NOTIFICATIONS` | Report sync problems and conflicts |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Ask to be exempt from battery optimization, so background sync runs |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | Run an immediate sync on Android 9 to 11, where WorkManager needs a foreground service for it |
| `RECEIVE_BOOT_COMPLETED` | Restart background sync after a reboot, only if you turned that on |
| `USE_BIOMETRIC` | App lock |

No location, contacts, storage or camera permission. Files and images are picked through the Android file picker.

## Languages

12 languages: English, German, Spanish, French, Indonesian, Italian, Norwegian Bokmål, Polish, Russian, Turkish, Ukrainian and Chinese (Simplified). The app follows the system language, or you pick one in the settings. Translations are done by volunteers on [Weblate](https://hosted.weblate.org/engage/simple-notes-sync/), a new language ships once it reaches 40 percent of about 1,070 strings.

## Requirements

Android 7.0 or newer. A WebDAV server only if you want to sync.
