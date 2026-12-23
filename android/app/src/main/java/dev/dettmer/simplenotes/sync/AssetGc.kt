package dev.dettmer.simplenotes.sync

/**
 * Mark-and-Sweep-Entscheidung für Bild-Attachments. Pure Funktion (kein I/O) — Assets sind
 * vollständig aus dem Notiz-Korpus ableitbar, es gibt keinen `deletions.json`-Eintrag für sie.
 */
object AssetGc {
    /** Schutzfrist gegen Cross-Device-Races: Asset A hochgeladen, Notiz-Upload von Gerät B
     * mit der Referenz auf A noch unterwegs — A darf nicht als Orphan gelten, bevor B fertig ist. */
    const val GRACE_PERIOD_MS = 72 * 60 * 60 * 1000L

    data class Targets(val localToDelete: Set<String>, val remoteToDelete: Set<String>)

    /**
     * @param referenced Alle `.assets/<name>`-Referenzen aus dem kompletten Notiz-Korpus
     *   (inkl. Trash + Archiv, siehe [dev.dettmer.simplenotes.utils.AssetReferences]).
     * @param localMtimes Name → letzte Änderungszeit (ms epoch) aller lokal vorhandenen Asset-Dateien.
     * @param serverMtimes Name → Server-Last-Modified (ms epoch, null wenn unbekannt) aller
     *   Dateien im `-assets/`-Ordner (aus einem einzelnen PROPFIND).
     * @param allowRemoteSweep Analog `ALL_DELETED_GUARD_THRESHOLD`: der Aufrufer setzt dies auf
     *   `false`, wenn die Notizliste leer ist oder die Download-Phase fehlgeschlagen ist — sonst
     *   würde ein kaputter Sync-Zyklus serverseitige Assets aller Geräte fälschlich löschen.
     * @param neededOnServer 🆕 v2.28.0: Teil von [referenced], ohne Bilder, die nur Notizen aus nur lokalen Ordnern zeigen.
     */
    fun computeTargets(
        referenced: Set<String>,
        localMtimes: Map<String, Long>,
        serverMtimes: Map<String, Long?>,
        now: Long,
        allowRemoteSweep: Boolean,
        graceMs: Long = GRACE_PERIOD_MS,
        neededOnServer: Set<String> = referenced
    ): Targets {
        val localToDelete = localMtimes
            .filterKeys { it !in referenced }
            .filterValues { now - it > graceMs }
            .keys

        // 🆕 v2.28.0 (E2EE-Slice 4): Kein referenziertes Bild liegt auf dem Server, aber andere schon: anderer
        // Namensraum (anderer Ordner, anderes Namensschema). Dort ist jedes Bild „unreferenziert“, gelöscht wird nichts.
        val foreignNamespace = referenced.isNotEmpty() && serverMtimes.isNotEmpty() && serverMtimes.keys.none { it in referenced }
        val remoteToDelete = if (!allowRemoteSweep || foreignNamespace) {
            emptySet()
        } else {
            serverMtimes
                .filterKeys { it !in neededOnServer }
                .filter { (_, mtime) -> mtime != null && now - mtime > graceMs }
                .keys
        }

        return Targets(localToDelete, remoteToDelete)
    }
}
