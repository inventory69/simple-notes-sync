package dev.dettmer.simplenotes.noteimport.keep.conflict

/**
 * v2.5.0 — User-wählbare Konflikt-Strategie aus dem Schritt „Optionen“ (§4.2 [3]).
 *
 *  - [ALWAYS_CREATE]: jede importierte Notiz wird neu erstellt; Hash-Match egal.
 *    Sicherste Option (Default), kann zu Duplikaten führen.
 *  - [SKIP]: bei Hash-Match wird übersprungen, sonst neu erstellt.
 *  - [REPLACE]: bei Hash-Match wird die existierende Notiz **inhaltlich**
 *    überschrieben (ID und Ordner bleiben erhalten); sonst neu erstellt.
 *
 * Gelöschte Keep-Notizen werden bei SKIP und REPLACE übersprungen, sobald ihr Inhalt irgendwo
 * existiert, auch im Papierkorb.
 */
enum class ConflictStrategy { ALWAYS_CREATE, SKIP, REPLACE }
