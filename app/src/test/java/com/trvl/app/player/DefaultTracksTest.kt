package com.trvl.app.player

import com.trvl.app.catalog.SourceInfo
import com.trvl.app.catalog.TrackCombo
import com.trvl.app.data.TrackTraits
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DefaultTracksTest {
    private fun t(language: String?, label: String? = null, forced: Boolean = false) = TrackTraits(language, label, forced)
    private val animeInJapanese = TrackCombo("ja", onlyOriginal = true, subtitles = "es")
    private val prefs = TrackDefaults(listOf(animeInJapanese) + TrackCombo.defaults("es"))

    /** The audio's language and the subtitles' label, as they would play. */
    private fun play(audios: List<TrackTraits>, subs: List<TrackTraits>, original: String?, d: TrackDefaults = prefs): Pair<String?, String?> {
        val with = d.copy(original = original)
        val a = defaultAudio(audios, subs, with) ?: 0
        return spoken(audios)[a] to defaultSubtitle(spoken(audios)[a], subs, with)?.let { subs[it].label }
    }
    private val subs = listOf(t("es", "Forzados", forced = true), t("es", "Completos"), t("en", "English"))

    @Test fun spanishIsSpainsUnlessTheFileSaysOtherwise() {
        fun of(tag: String?, label: String? = null) = SourceInfo.trackLanguage(tag, label)
        for (es in listOf(of("es"), of("spa"), of("es-ES"), of("spa", "Castellano"), of(null, "Castellano"), of("und", "Español 5.1"))) assertEquals("es", es)
        for (latin in listOf(of("es-419"), of("es-MX"), of("lat"), of("spa", "Latino"), of("es", "Spanish (Latin America)"), of("es", "Español LAT"))) assertEquals("es-419", latin)
        assertEquals("en", of("eng", "Latin subtitles burned in"))
        assertNull(of(null, "Audio por defecto"))
        assertNull(of("und"))
    }

    @Test fun japaneseInJapaneseAndTheRestInSpanish() {
        val dual = listOf(t("es"), t("ja"), t("en"))
        assertEquals("ja" to "Completos", play(dual, subs, "ja"))
        assertEquals("a Japanese dub", "es" to "Forzados", play(dual, subs, "en"))
        assertEquals("unknown original", "es" to "Forzados", play(dual, subs, null))
        assertEquals("no Spanish subtitles to read", "es" to null, play(dual, listOf(t("en", "English")), "ja"))
        assertEquals("ja" to "Completos", play(listOf(t("ja")), subs, "ja"))
        val latin = listOf(t("en", "English"), t("es", "Spanish (Latin America)"))
        assertEquals("the other Spanish, before none", "ja" to "Spanish (Latin America)", play(listOf(t("ja")), latin, "ja"))
        assertEquals("but not before a Spanish dub", "es" to null, play(dual, latin, "ja"))
        assertEquals("nothing better", "ja" to null, play(listOf(t("ja")), emptyList(), "ja"))
        assertEquals("without the box, the dub too", "ja" to "Completos", play(dual, subs, "en", TrackDefaults(listOf(TrackCombo("ja", subtitles = "es")))))
    }

    @Test fun anythingElseAsItWasMade() {
        assertEquals("ko" to "Completos", play(listOf(t("en"), t("ko")), subs, "ko"))
        assertEquals("the file's default", "en" to "Completos", play(listOf(t("en"), t("fr")), subs, "ko"))
        assertEquals("Latin American is another language", "en" to "Completos", play(listOf(t("es", "Latino"), t("en")), subs, "en"))
        assertEquals("a commentary is no answer", "en" to "Completos", play(listOf(t("es", "Comentarios"), t("en")), subs, "en"))
        assertEquals("nothing labelled: Spanish", "es" to "Forzados", play(listOf(t(null), t("und")), subs, "en"))
    }

    @Test fun subtitlesFollowAudioPickedByHand() {
        fun after(audio: String, original: String, d: TrackDefaults = prefs) = defaultSubtitle(audio, subs, d.copy(original = original))
        assertEquals(1, after("en", "en"))
        assertEquals("a dub no combination names", 1, after("ja", "en"))
        assertEquals(0, after("es", "ja"))
        assertNull(after("es", "ja", prefs.copy(forced = false)))
        assertEquals("plain before SDH", 1, defaultSubtitle("en", listOf(t("es", "Español SDH"), t("es")), prefs.copy(original = "en")))
    }

    @Test fun combinationsSurviveStorageAndBadOnesAreRefused() {
        fun parse(json: String) = TrackCombo.parse(JSONArray(json))
        assertEquals(prefs.combos, parse(JSONArray(prefs.combos.map { it.toJson() }).toString()))
        assertEquals(emptyList<TrackCombo>(), parse("[]"))
        val ok = """{"audio":"es","onlyOriginal":false,"subtitles":""}"""
        for (bad in listOf("[$ok,$ok]", "[1]", "[{}]", ok.replace("\"es\"", "\"xx\"").let { "[$it]" }, ok.replace("false", "\"no\"").let { "[$it]" })) assertNull(bad, parse(bad))
    }
}
