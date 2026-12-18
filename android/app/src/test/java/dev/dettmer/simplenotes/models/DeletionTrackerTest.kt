package dev.dettmer.simplenotes.models

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Unit-Tests für DeletionTracker und DeletionRecord.
 */
class DeletionTrackerTest {
    // ═══════════════════════════════════════════════
    // DeletionRecord
    // ═══════════════════════════════════════════════

    @Test
    fun `DeletionRecord holds correct values`() {
        val record = DeletionRecord("note-1", 1700000000000L, "device-1")
        assertEquals("note-1", record.id)
        assertEquals(1700000000000L, record.deletedAt)
        assertEquals("device-1", record.deviceId)
    }

    // ═══════════════════════════════════════════════
    // addDeletion
    // ═══════════════════════════════════════════════

    @Test
    fun `addDeletion adds a new record`() {
        val tracker = DeletionTracker()
        tracker.addDeletion("note-1", "device-1")

        assertEquals(1, tracker.deletedNotes.size)
        assertEquals("note-1", tracker.deletedNotes[0].id)
    }

    @Test
    fun `addDeletion does not add duplicate`() {
        val tracker = DeletionTracker()
        tracker.addDeletion("note-1", "device-1")
        tracker.addDeletion("note-1", "device-2") // Same note ID

        assertEquals(1, tracker.deletedNotes.size)
    }

    @Test
    fun `addDeletion adds multiple different notes`() {
        val tracker = DeletionTracker()
        tracker.addDeletion("note-1", "device-1")
        tracker.addDeletion("note-2", "device-1")
        tracker.addDeletion("note-3", "device-2")

        assertEquals(3, tracker.deletedNotes.size)
    }

    // ═══════════════════════════════════════════════
    // isDeleted
    // ═══════════════════════════════════════════════

    @Test
    fun `isDeleted returns true for tracked note`() {
        val tracker = DeletionTracker()
        tracker.addDeletion("note-1", "device-1")

        assertTrue(tracker.isDeleted("note-1"))
    }

    @Test
    fun `isDeleted returns false for untracked note`() {
        val tracker = DeletionTracker()
        tracker.addDeletion("note-1", "device-1")

        assertFalse(tracker.isDeleted("note-2"))
    }

    @Test
    fun `isDeleted returns false on empty tracker`() {
        val tracker = DeletionTracker()
        assertFalse(tracker.isDeleted("any-id"))
    }

    // ═══════════════════════════════════════════════
    // getDeletionTimestamp
    // ═══════════════════════════════════════════════

    @Test
    fun `getDeletionTimestamp returns timestamp for tracked note`() {
        val tracker = DeletionTracker()
        tracker.addDeletion("note-1", "device-1")

        val timestamp = tracker.getDeletionTimestamp("note-1")
        assertNotNull(timestamp)
        assertTrue(timestamp!! > 0)
    }

    @Test
    fun `getDeletionTimestamp returns null for untracked note`() {
        val tracker = DeletionTracker()
        assertNull(tracker.getDeletionTimestamp("unknown"))
    }

    // ═══════════════════════════════════════════════
    // removeDeletion
    // ═══════════════════════════════════════════════

    @Test
    fun `removeDeletion removes tracked note`() {
        val tracker = DeletionTracker()
        tracker.addDeletion("note-1", "device-1")
        tracker.addDeletion("note-2", "device-1")

        tracker.removeDeletion("note-1")

        assertFalse(tracker.isDeleted("note-1"))
        assertTrue(tracker.isDeleted("note-2"))
        assertEquals(1, tracker.deletedNotes.size)
    }

    @Test
    fun `removeDeletion on non-existent note is no-op`() {
        val tracker = DeletionTracker()
        tracker.addDeletion("note-1", "device-1")

        tracker.removeDeletion("non-existent")

        assertEquals(1, tracker.deletedNotes.size)
    }

    // ═══════════════════════════════════════════════
    // JSON Serialization/Deserialization
    // ═══════════════════════════════════════════════

    @Test
    fun `toJson produces valid JSON structure`() {
        val tracker = DeletionTracker()
        val record = DeletionRecord("note-1", 1700000000000L, "device-1")
        tracker.upsertIfNewer(record)

        val json = JSONObject(tracker.toJson())
        assertEquals(1, json.get("version"))
        val notes = json.getJSONArray("deletedNotes")
        assertEquals(1, notes.length())
        val note = notes.getJSONObject(0)
        assertEquals(record.id, note.getString("id"))
        assertEquals(record.deletedAt, note.get("deletedAt"))
        assertEquals(record.deviceId, note.getString("deviceId"))
    }

    @Test
    fun `fromJson roundtrip preserves data`() {
        val original = DeletionTracker(version = 2)
        original.upsertIfNewer(DeletionRecord("note-1", 1700000000000L, "device-1"))
        original.upsertIfNewer(DeletionRecord("note-2", 1700000000001L, "device-2"))

        assertEquals(original, DeletionTracker.fromJson(original.toJson()))
    }

    @Test
    fun `fromJson empty JSON does not crash`() {
        // With Android SDK stubs, JSONObject("") does not throw;
        // behavior differs from real Android. We verify no crash.
        DeletionTracker.fromJson("")
    }

    @Test
    fun `fromJson invalid JSON does not crash`() {
        // With Android SDK stubs, JSONObject("not json") does not throw;
        // we verify no crash.
        DeletionTracker.fromJson("not json")
    }

    @Test
    fun `fromJson missing deletedNotes array returns empty tracker`() {
        val json = """{"version": 1}"""
        val tracker = DeletionTracker.fromJson(json)

        assertNotNull(tracker)
        assertEquals(0, tracker!!.deletedNotes.size)
    }

    @Test
    fun `fromJson empty deletedNotes array returns empty tracker`() {
        val json = """{"version": 1, "deletedNotes": []}"""
        val tracker = DeletionTracker.fromJson(json)

        assertNotNull(tracker)
        assertEquals(0, tracker!!.deletedNotes.size)
    }

    @Test
    fun `toJson empty tracker produces empty deletedNotes array`() {
        val json = JSONObject(DeletionTracker().toJson())

        assertEquals(1, json.get("version"))
        assertEquals(0, json.getJSONArray("deletedNotes").length())
    }

    @Test
    fun `default version is 1`() {
        val tracker = DeletionTracker()
        assertEquals(1, tracker.version)
    }

    // ═══════════════════════════════════════════════
    // upsertIfNewer
    // ═══════════════════════════════════════════════

    @Test
    fun `upsertIfNewer adds record when none exists`() {
        val tracker = DeletionTracker()
        tracker.upsertIfNewer(DeletionRecord("note-1", 1000L, "device-1"))

        assertEquals(1, tracker.deletedNotes.size)
        assertEquals(1000L, tracker.getDeletionTimestamp("note-1"))
    }

    @Test
    fun `upsertIfNewer replaces older record with newer one`() {
        val tracker = DeletionTracker()
        tracker.upsertIfNewer(DeletionRecord("note-1", 1000L, "device-1"))
        tracker.upsertIfNewer(DeletionRecord("note-1", 2000L, "device-2"))

        assertEquals(1, tracker.deletedNotes.size)
        assertEquals(2000L, tracker.getDeletionTimestamp("note-1"))
    }

    @Test
    fun `upsertIfNewer keeps existing record when candidate is older`() {
        val tracker = DeletionTracker()
        tracker.upsertIfNewer(DeletionRecord("note-1", 2000L, "device-1"))
        tracker.upsertIfNewer(DeletionRecord("note-1", 1000L, "device-2"))

        assertEquals(1, tracker.deletedNotes.size)
        assertEquals(2000L, tracker.getDeletionTimestamp("note-1"))
    }

    // ═══════════════════════════════════════════════
    // pruneOlderThan
    // ═══════════════════════════════════════════════

    @Test
    fun `pruneOlderThan removes only expired entries`() {
        val tracker = DeletionTracker()
        val now = 10_000L
        tracker.upsertIfNewer(DeletionRecord("expired", now - 5_000L, "device-1"))
        tracker.upsertIfNewer(DeletionRecord("fresh", now - 100L, "device-1"))

        tracker.pruneOlderThan(maxAgeMs = 1_000L, now = now)

        assertFalse(tracker.isDeleted("expired"))
        assertTrue(tracker.isDeleted("fresh"))
        assertEquals(1, tracker.deletedNotes.size)
    }
}
