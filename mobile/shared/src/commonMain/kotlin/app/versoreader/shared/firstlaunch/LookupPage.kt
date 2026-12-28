package app.versoreader.shared.firstlaunch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.versoreader.shared.core.AppLanguageState
import app.versoreader.shared.core.BookFont
import app.versoreader.shared.core.OnlineLanguage
import app.versoreader.shared.core.PackCategory
import app.versoreader.shared.core.PackError
import app.versoreader.shared.core.PackInfo
import app.versoreader.shared.core.PackKind
import app.versoreader.shared.core.PackVariant
import app.versoreader.shared.core.PacksSnapshot
import app.versoreader.shared.core.PhoneSettings
import app.versoreader.shared.design.Layout
import app.versoreader.shared.design.Space
import app.versoreader.shared.design.VersoButton
import app.versoreader.shared.design.VersoRow
import app.versoreader.shared.design.paperPreviewColors
import app.versoreader.shared.design.rememberBookFontFamily
import app.versoreader.shared.dictionaries.ErrorText
import app.versoreader.shared.dictionaries.LanguagePickerSheet
import app.versoreader.shared.dictionaries.PackJob
import app.versoreader.shared.dictionaries.formatSize
import app.versoreader.shared.dictionaries.jobLabel
import app.versoreader.shared.dictionaries.jobOf
import app.versoreader.shared.dictionaries.packErrorSpec
import app.versoreader.shared.dictionaries.translationTarget
import app.versoreader.shared.i18n.tr
import app.versoreader.shared.reader.LookupTab
import app.versoreader.shared.reader.LookupTool
import app.versoreader.shared.settings.effectiveTypeface
import app.versoreader.shared.settings.readingTheme

/** The passage and translations are English-book sample data, independent of the app locale. */
internal enum class SampleWord(
    val word: String,
    val definition: String,
    val article: String,
    val translations: Map<String, String>,
) {
    Fleecy(
        "fleecy", "first-launch-fleecy-definition", "first-launch-fleecy-wiki",
        mapOf("es" to "algodonoso", "fr" to "floconneux", "de" to "wollig", "ru" to "пушистый",
            "it" to "lanoso", "pt" to "felpudo", "zh" to "羊毛般的"),
    ),
    Surrey(
        "Surrey", "first-launch-surrey-definition", "first-launch-surrey-wiki",
        mapOf("es" to "Surrey", "fr" to "Surrey", "de" to "Surrey", "ru" to "Суррей",
            "it" to "Surrey", "pt" to "Surrey", "zh" to "萨里郡"),
    );

    fun preview(tool: LookupTool, target: String?): String? = when (tool) {
        LookupTool.Dictionary -> definition
        LookupTool.Wikipedia -> article
        LookupTool.Translate -> translations[target]
    }
}

// Arthur Conan Doyle, The Adventure of the Speckled Band.
internal fun lookupPassage(selected: SampleWord, ink: Color, onWord: (SampleWord) -> Unit) = buildAnnotatedString {
    fun link(entry: SampleWord) {
        val style = SpanStyle(
            color = ink,
            background = ink.copy(alpha = if (entry == selected) 0.22f else 0.07f),
            textDecoration = TextDecoration.Underline,
        )
        withLink(LinkAnnotation.Clickable(entry.word, TextLinkStyles(style)) { onWord(entry) }) {
            append(entry.word)
        }
    }
    append("At Waterloo we were fortunate in catching a train for Leatherhead, ")
    append("where we hired a trap at the station inn and drove for four or five miles through the lovely ")
    link(SampleWord.Surrey)
    append(" lanes. It was a perfect day, with a bright sun and a few ")
    link(SampleWord.Fleecy)
    append(" clouds in the heavens.")
}

@Composable
internal fun LookupPage(
    settings: PhoneSettings,
    dark: Boolean,
    fonts: List<BookFont>,
    language: AppLanguageState,
    languages: List<OnlineLanguage>,
    packs: PacksSnapshot?,
    onLanguage: (String) -> Unit,
    onRefresh: () -> Unit,
    onInstall: (String) -> Unit,
) {
    var word by rememberSaveable { mutableStateOf(SampleWord.Fleecy) }
    var tool by rememberSaveable { mutableStateOf(LookupTool.Dictionary) }
    val paper = paperPreviewColors(settings.readingTheme(dark))
    val typography = settings.typography
    val family = rememberBookFontFamily(fonts.firstOrNull { it.name == effectiveTypeface(typography.font, false) })
    val size = with(LocalDensity.current) { (typography.sizePt * 160f / 72f).dp.toSp() }
    val card = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, Layout.itemShape)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Text(
            lookupPassage(word, paper.link ?: paper.text) { word = it },
            card.background(paper.background, Layout.itemShape).padding(Space.m),
            color = paper.text,
            fontFamily = family,
            fontSize = size,
            lineHeight = size * (typography.lineSpacing / 100f),
        )
    }
    Column(card.padding(horizontal = Space.m).padding(bottom = Space.m), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceEvenly) {
            LookupTool.entries.forEach { tab ->
                LookupTab(tr(tab.label), tool == tab) { tool = tab }
            }
        }
        Text(word.word, style = MaterialTheme.typography.titleMedium)
        val target = translationTarget(settings.translateLanguage, languages, language.effective)
        val result = word.preview(tool, target)
        if (tool == LookupTool.Translate) {
            var picking by rememberSaveable { mutableStateOf(false) }
            val name = languages.firstOrNull { it.code == target }?.name ?: target
            if (target == "en") {
                Text(tr("first-launch-translation-english"))
            } else if (result == word.word && name != null) {
                Text(tr("first-launch-translation-same", mapOf("language" to name)))
            } else if (result != null) {
                Text(result)
            } else if (name != null) {
                Text(tr("first-launch-translation-unavailable", mapOf("language" to name)))
            }
            val title = tr("dictionaries-translation-into")
            VersoRow(title, hint = name, enabled = languages.isNotEmpty()) { picking = true }
            if (picking) {
                LanguagePickerSheet(
                    title, languages.map { it.code to it.name }, target,
                    onSelect = {
                        picking = false
                        it?.let(onLanguage)
                    },
                    onDismiss = { picking = false },
                )
            }
        } else {
            Text(tr(checkNotNull(result)))
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(tr("first-launch-offline-dictionary"), style = MaterialTheme.typography.titleMedium)
        DictionaryOffer(dictionaryOffer(packs, language.dictionaryLanguage), onRefresh, onInstall)
    }
}

internal fun suggestedDictionary(catalog: List<PackInfo>, language: String): PackInfo? {
    val code = language.substringBefore('-').substringBefore('_').lowercase()
    val candidates = catalog.filter {
        it.kind == PackKind.Dictionary && it.category != PackCategory.ToEnglish && it.category != PackCategory.Thesaurus &&
            it.languageFrom == it.languageTo
    }
    val local = candidates.filter { it.languageFrom == code }
    val english = candidates.filter { it.languageFrom == "en" }
    if (code == "en" || local.isEmpty()) {
        english.firstOrNull { it.id == "en-wordnet" }?.let { return it }
        if (local.isEmpty()) return english.minByOrNull { it.downloadBytes }
    }
    return local.minWithOrNull(compareBy({ it.variant != PackVariant.Compact }, { it.downloadBytes }))
}

internal sealed interface Offer {
    data object Loading : Offer
    data class Unavailable(val error: PackError) : Offer
    data class Installed(val name: String) : Offer
    data class Download(val pack: PackInfo, val job: PackJob?) : Offer
}

internal fun dictionaryOffer(packs: PacksSnapshot?, language: String): Offer {
    if (packs == null) return Offer.Loading
    // The bridge publishes the saved snapshot before starting the first fetch.
    if (packs.catalog == null && packs.catalogError == null) return Offer.Loading
    val pack = suggestedDictionary(packs.catalog.orEmpty(), language)
    if (pack == null) {
        return if (packs.fetching) Offer.Loading else Offer.Unavailable(packs.catalogError ?: PackError.NotOffered)
    }
    return if (pack.installedVersion != null || packs.installed.any { it.id == pack.id }) {
        Offer.Installed(pack.name)
    } else {
        Offer.Download(pack, packs.jobOf(pack.id))
    }
}

@Composable
private fun DictionaryOffer(offer: Offer, onRefresh: () -> Unit, onInstall: (String) -> Unit) {
    when (offer) {
        Offer.Loading -> Text(tr("dictionaries-loading"))
        is Offer.Unavailable -> {
            ErrorText(packErrorSpec(offer.error))
            VersoButton(tr("dictionaries-retry"), secondary = true, onClick = onRefresh)
        }
        is Offer.Installed -> {
            Text(offer.name)
            Text(tr("dictionaries-installed"))
        }
        is Offer.Download -> DownloadDictionary(offer.pack, offer.job, onInstall)
    }
}

@Composable
private fun DownloadDictionary(pack: PackInfo, job: PackJob?, onInstall: (String) -> Unit) {
    Text(pack.name)
    when (job) {
        PackJob.Queued -> Text(tr("dictionaries-queued"))
        is PackJob.Working -> Text(jobLabel(job.step))
        else -> {
            val error = (job as? PackJob.Failed)?.error
            if (error != null) ErrorText(packErrorSpec(error))
            val label = if (error != null) tr("dictionaries-retry")
            else tr("first-launch-download-pack", mapOf("size" to formatSize(pack.downloadBytes)))
            VersoButton(label, secondary = true) { onInstall(pack.id) }
        }
    }
}
