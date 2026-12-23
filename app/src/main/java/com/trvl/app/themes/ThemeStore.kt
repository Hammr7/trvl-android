package com.trvl.app.themes

import android.content.Context
import android.content.res.Configuration
import com.trvl.app.R
import com.trvl.app.data.UserPrefs
import com.trvl.app.themes.ThemeRefused.Fault
import com.trvl.app.ui.AppTheme
import com.trvl.app.ui.Graphite
import com.trvl.app.ui.Themes
import com.trvl.app.ui.chosenTheme
import com.trvl.app.ui.importedThemes
import com.trvl.app.ui.themeOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

/** The imported themes: a file each, as they came, in the app's own folder. Settings and the phone page both go through here. */
class ThemeStore(private val context: Context, private val prefs: UserPrefs, private val dir: File = File(context.filesDir, "themes")) {
    /** At start, before anything is drawn. One that a later version no longer accepts is left out, not deleted. */
    fun load() {
        importedThemes.value = files().mapNotNull { f ->
            runCatching { ThemeFile.read(f.readText(), f.name.removeSuffix(ThemeFile.EXTENSION)).let { it.theme.named(it.name ?: "?") } }.getOrNull()
        }.sortedBy { it.name?.lowercase() }
    }

    private fun files() = dir.listFiles().orEmpty().filter { it.name.endsWith(ThemeFile.EXTENSION) }

    /**
     * Checks, keeps and applies the theme in [text]. One of the same name takes the place of the imported one that had it, so a file
     * can be edited and brought in again; trvl's own are never replaced: theirs gets a number. [fileName] names one that has no `$description`.
     */
    suspend fun import(text: String, fileName: String? = null): AppTheme {
        val theme = withContext(Dispatchers.IO) {
            val read = ThemeFile.read(text, "imported-${UUID.randomUUID()}")
            val said = read.name ?: fileName?.removeSuffix(".json")?.removeSuffix(".tokens")?.let(ThemeFile::cleanName) ?: "trvl"
            val taken = Themes.flatMap { t -> listOf("en", "es").map { words(it).getString(t.label).lowercase() } }
            val name = if (said.lowercase() in taken) "$said (2)" else said
            val same = importedThemes.value.firstOrNull { it.name.equals(name, ignoreCase = true) }
            if (same == null && importedThemes.value.size >= MAX) throw ThemeRefused(Fault.TOO_MANY, detail = "$MAX")
            val kept = ThemeFile.read(text, same?.id ?: read.theme.id).theme.named(name)
            // The name is kept in the file too: it is where it is read from.
            val source = org.json.JSONObject(text).put("\$description", name).toString()
            dir.mkdirs()
            val tmp = File(dir, "${kept.id}.tmp")
            tmp.writeText(source)
            if (!tmp.renameTo(file(kept.id))) { tmp.delete(); throw java.io.IOException("theme not saved") }
            kept
        }
        withContext(Dispatchers.Main) {
            importedThemes.value = (importedThemes.value.filter { it.id != theme.id } + theme).sortedBy { it.name?.lowercase() }
            choose(theme)
        }
        return theme
    }

    fun choose(theme: AppTheme) { prefs.theme = theme.id; chosenTheme.value = theme }

    /** Back to the default if it was the one in use. */
    suspend fun remove(id: String) {
        withContext(Dispatchers.IO) { if (importedThemes.value.any { it.id == id }) file(id).delete() }
        withContext(Dispatchers.Main) {
            importedThemes.value = importedThemes.value.filter { it.id != id }
            if (chosenTheme.value.id == id) choose(Graphite)
        }
    }

    /** The whole theme as a file, ready to be the start of another. */
    fun export(id: String): String {
        val theme = themeOf(id)
        return ThemeFile.write(theme, nameOf(theme), if (theme.name == null) null else file(theme.id).readText())
    }

    fun fileName(id: String): String {
        val plain = java.text.Normalizer.normalize(nameOf(themeOf(id)), java.text.Normalizer.Form.NFD).lowercase(Locale.ROOT)
        return plain.replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "trvl" } + ThemeFile.EXTENSION
    }

    fun nameOf(theme: AppTheme, language: String? = null): String = theme.name ?: (language?.let(::words) ?: context).getString(theme.label)

    /** Why a file was refused, for the user. */
    fun explain(e: ThemeRefused, language: String? = null): String {
        val c = language?.let(::words) ?: context
        val where = e.where.ifEmpty { e.detail }
        return when (e.fault) {
            Fault.TOO_BIG -> c.getString(R.string.theme_error_big, ThemeFile.MAX_CHARS / 1024)
            Fault.NOT_JSON -> c.getString(R.string.theme_error_json)
            Fault.NOTHING_KNOWN -> c.getString(R.string.theme_error_unknown)
            Fault.INVALID -> c.getString(R.string.theme_error_value, where)
            Fault.BAD_REFERENCE -> c.getString(R.string.theme_error_reference, where, e.detail)
            Fault.CIRCULAR -> c.getString(R.string.theme_error_circular, where)
            Fault.RANGE -> c.getString(R.string.theme_error_range, where, e.detail)
            Fault.UNREADABLE -> c.getString(R.string.theme_error_contrast, where, e.detail)
            Fault.NOT_DARK -> c.getString(R.string.theme_error_film)
            Fault.SAME_SHAPE -> c.getString(R.string.theme_error_shapes, e.where, e.detail)
            Fault.TOO_MANY -> c.getString(R.string.theme_error_many, e.detail)
        }
    }

    private fun file(id: String) = File(dir, id + ThemeFile.EXTENSION)

    private fun words(language: String): Context =
        context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) })

    companion object { const val MAX = 20 }
}
