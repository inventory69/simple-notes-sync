package dev.dettmer.simplenotes.models

data class ContributorsFile(val contributors: List<Contributor> = emptyList())

/**
 * Ein Eintrag aus `android/contributors.json`. Gson füllt fehlende Felder mit null statt mit
 * Kotlin-Defaults, deshalb ist alles Optionale nullable.
 *
 * Angezeigt wird [name], sonst das Handle. Verlinkt wird GitHub vor Weblate; ohne beides
 * bleibt die Zeile ohne Link.
 */
data class Contributor(
    val role: String,
    val github: String? = null,
    val weblate: String? = null,
    val name: String? = null,
    /** BCP-47-Tags, z. B. "zh-Hans"; die App zeigt sie in der eigenen Sprache an. */
    val languages: List<String>? = null,
    val note: String? = null
)
