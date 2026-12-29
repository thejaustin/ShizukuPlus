package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import android.content.Context
import android.content.SharedPreferences
import android.util.AttributeSet
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import kotlinx.coroutines.delay

/**
 * Live preview for the Wavy progress toggle: a linear bar and a spinner drawn flat or wavy as the
 * switch flips. The View indicators elsewhere in the app only change after screens are rebuilt;
 * this row is Compose, so it reacts immediately.
 */
class WavyProgressPreviewPreference
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : Preference(context, attrs),
        SharedPreferences.OnSharedPreferenceChangeListener {
        private val wavy = mutableStateOf(ShizukuSettings.isWavyProgressEnabled())
        private val animated = mutableStateOf(ShizukuSettings.scaledAnimationDuration(200) > 0)

        init {
            layoutResource = R.layout.preference_compose
            isSelectable = false
        }

        private fun sync() {
            wavy.value = ShizukuSettings.isWavyProgressEnabled()
            animated.value = ShizukuSettings.scaledAnimationDuration(200) > 0
        }

        override fun onAttached() {
            super.onAttached()
            ShizukuSettings.getPreferences()?.registerOnSharedPreferenceChangeListener(this)
            sync()
        }

        override fun onDetached() {
            super.onDetached()
            ShizukuSettings.getPreferences()?.unregisterOnSharedPreferenceChangeListener(this)
        }

        override fun onSharedPreferenceChanged(
            prefs: SharedPreferences?,
            key: String?,
        ) = sync()

        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val cv =
                holder.findViewById(R.id.preference_compose_view) as? ComposeView
                    ?: holder.itemView as? ComposeView ?: return
            cv.setPreferenceContent { WavyProgressPreview(wavy.value, animated.value) }
        }
    }

private const val FILL_MS = 4000
private const val STILL_PROGRESS = 0.6f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WavyProgressPreview(
    wavy: Boolean,
    animated: Boolean,
) {
    SettingsPreviewFrame(
        label = stringResource(R.string.settings_wavy_progress),
        canPlay = animated,
    ) { playing ->
        // Fills like a real download, so the flat and the wavy one can be compared in use.
        val fill = remember { Animatable(STILL_PROGRESS) }
        LaunchedEffect(playing) {
            while (playing) {
                fill.animateTo(1f, tween(((1f - fill.value) * FILL_MS).toInt(), easing = LinearEasing))
                delay(500)
                fill.snapTo(0f)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProgressStyleSample(
                label = stringResource(R.string.design_theme_standard),
                isWavy = false,
                selected = !wavy,
                playing = playing,
                progress = { fill.value },
                modifier = Modifier.weight(1f),
            )
            ProgressStyleSample(
                label = stringResource(R.string.settings_wavy_progress),
                isWavy = true,
                selected = wavy,
                playing = playing,
                progress = { fill.value },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProgressStyleSample(
    label: String,
    isWavy: Boolean,
    selected: Boolean,
    playing: Boolean,
    progress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val speed = if (playing) 10.dp else 0.dp
    Column(
        modifier = modifier.padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
        if (isWavy) {
            LinearWavyProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth(), waveSpeed = speed)
            CircularWavyProgressIndicator(progress = progress, modifier = Modifier.size(36.dp), waveSpeed = speed)
        } else {
            LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth())
            CircularProgressIndicator(progress = progress, modifier = Modifier.size(36.dp))
        }
    }
}
