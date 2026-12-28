package app.versoreader.shared.firstlaunch

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.versoreader.shared.core.SampleError
import app.versoreader.shared.core.SampleStep
import app.versoreader.shared.core.Samples
import app.versoreader.shared.core.SamplesSnapshot
import app.versoreader.shared.design.Layout
import app.versoreader.shared.design.Space
import app.versoreader.shared.design.VersoButton
import app.versoreader.shared.design.rememberAssetImage
import app.versoreader.shared.dictionaries.formatSize
import app.versoreader.shared.i18n.tr
import kotlinx.coroutines.launch

private const val SAMPLE_ID = "jekyll-hyde"

internal sealed interface SampleOffer {
    data object Loading : SampleOffer
    data object Installed : SampleOffer
    data class Active(val step: SampleStep) : SampleOffer
    data class Ready(val bytes: Long) : SampleOffer
    data class Retry(val error: SampleError, val refreshCatalog: Boolean) : SampleOffer
}

internal fun sampleOffer(snapshot: SamplesSnapshot?): SampleOffer {
    if (snapshot == null) return SampleOffer.Loading
    if (snapshot.installed.any { it.sampleId == SAMPLE_ID }) return SampleOffer.Installed
    snapshot.working?.takeIf { it.id == SAMPLE_ID }?.let { return SampleOffer.Active(it.step) }
    val sample = snapshot.samples.find { it.id == SAMPLE_ID }
    val error = snapshot.failed?.takeIf { it.sampleId == SAMPLE_ID }?.error
    // A replaced file can leave the previous URL, size or digest in memory.
    val stale = when (error) {
        is SampleError.HttpStatus -> error.status == 404 || error.status == 410
        SampleError.IntegrityMismatch, SampleError.TooLarge, SampleError.NotFound -> true
        else -> false
    }
    if (sample == null || stale) {
        if (snapshot.fetching) return SampleOffer.Loading
        val reason = if (snapshot.offline) SampleError.Offline else snapshot.catalogError ?: error ?: SampleError.NotFound
        return SampleOffer.Retry(reason, refreshCatalog = true)
    }
    if (snapshot.offline) return SampleOffer.Retry(SampleError.Offline, refreshCatalog = false)
    if (error != null && error != SampleError.Cancelled) return SampleOffer.Retry(error, refreshCatalog = false)
    return SampleOffer.Ready(sample.sizeBytes)
}

/** The worker owns the transfer. Leaving either screen only stops observing it. */
@Composable
internal fun SampleReadaloudCard(samples: Samples) {
    val snapshot by samples.snapshot.collectAsState()
    val cover = rememberAssetImage(ReadaloudDemo.COVER_ASSET)
    val scope = rememberCoroutineScope()
    LaunchedEffect(samples) {
        if (samples.snapshot.value == null) samples.refresh()
    }
    Surface(Modifier.widthIn(max = 440.dp).fillMaxWidth(), Layout.cardShape, MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (cover != null) {
                    Image(
                        bitmap = cover,
                        contentDescription = null,
                        modifier = Modifier.size(width = 48.dp, height = 72.dp).clip(Layout.controlShape),
                        contentScale = ContentScale.Crop,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(tr("sample-readaloud"), style = MaterialTheme.typography.titleMedium)
                    snapshot?.samples?.find { it.id == SAMPLE_ID }?.let { sample ->
                        Text(sample.title, style = MaterialTheme.typography.bodyLarge)
                        Text(sample.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            when (val offer = sampleOffer(snapshot)) {
                SampleOffer.Loading -> Text(tr("sample-loading"))
                SampleOffer.Installed -> Text(tr("sample-installed"))
                is SampleOffer.Active -> {
                    val step = offer.step
                    if (step is SampleStep.Downloading && step.total > 0) {
                        LinearProgressIndicator(progress = { step.done.toFloat() / step.total }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    VersoButton(tr("common-cancel"), secondary = true) { scope.launch { samples.cancel(SAMPLE_ID) } }
                }
                is SampleOffer.Ready -> {
                    val label = tr("first-launch-download-pack", mapOf("size" to formatSize(offer.bytes)))
                    VersoButton(label, secondary = true) { scope.launch { samples.download(SAMPLE_ID) } }
                }
                is SampleOffer.Retry -> {
                    val message = when {
                        offer.error == SampleError.Offline -> "sample-offline"
                        offer.error == SampleError.SpaceFull -> "sample-space"
                        offer.refreshCatalog -> "sample-unavailable"
                        else -> "sample-failed"
                    }
                    Text(tr(message))
                    VersoButton(tr("online-retry"), secondary = true) {
                        scope.launch {
                            if (offer.refreshCatalog) samples.refresh() else samples.download(SAMPLE_ID)
                        }
                    }
                }
            }
        }
    }
}
