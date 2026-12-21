package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.utils.DesignMotion
import android.content.Context
import android.content.SharedPreferences
import android.util.AttributeSet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import kotlinx.coroutines.delay

/**
 * Side-by-side motion preview using actual Material switches under Standard and the selected
 * MotionScheme. Replays when the choice changes or when the user taps Replay.
 */
class MotionPreviewPreference
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : Preference(context, attrs),
        SharedPreferences.OnSharedPreferenceChangeListener {
        private val theme = mutableStateOf(DesignMotion.theme())
        private val feel = mutableStateOf(DesignMotion.feel())
        private val motionOn = mutableStateOf(ShizukuSettings.scaledAnimationDuration(200) > 0)

        init {
            layoutResource = R.layout.preference_compose
            isSelectable = false
            sync()
        }

        private fun sync() {
            theme.value = DesignMotion.theme()
            feel.value = DesignMotion.feel()
            motionOn.value = ShizukuSettings.scaledAnimationDuration(200) > 0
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
            cv.setPreferenceContent { MotionPreview(theme.value, feel.value, motionOn.value) }
        }
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MotionPreview(
    theme: String,
    feel: String,
    motionOn: Boolean,
) {
    val selectedScheme = remember(theme, feel) { DesignMotion.composeScheme(theme, feel) }
    SettingsPreviewFrame(
        label =
            if (motionOn) {
                stringResource(R.string.settings_motion_preview_title)
            } else {
                stringResource(R.string.settings_motion_preview_still)
            },
        replayKey = "$theme:$feel:$motionOn",
    ) { replay ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MotionPreviewSample(
                label = stringResource(R.string.design_theme_standard),
                scheme = DesignMotion.composeScheme(DesignMotion.STANDARD),
                replay = replay,
                motionOn = motionOn,
                modifier = Modifier.weight(1f),
            )
            MotionPreviewSample(
                label = previewLabel(theme, feel),
                scheme = selectedScheme,
                replay = replay,
                motionOn = motionOn,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MotionPreviewSample(
    label: String,
    scheme: MotionScheme,
    replay: Int,
    motionOn: Boolean,
    modifier: Modifier = Modifier,
) {
    var checked by remember { mutableStateOf(false) }
    LaunchedEffect(replay, motionOn) {
        checked = false
        if (motionOn) {
            delay(80)
            checked = true
        }
    }
    Column(modifier = modifier.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            modifier = Modifier.fillMaxWidth(),
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            style = MaterialTheme.typography.labelSmall,
        )
        MaterialTheme(motionScheme = scheme) {
            Switch(checked = checked, onCheckedChange = { checked = it })
        }
    }
}

/** "Expressive+", or "Expressive+ · Bouncy" when a Feel tunes it. */
@Composable
private fun previewLabel(
    theme: String,
    feel: String,
): String {
    val name =
        stringResource(
            when (theme) {
                DesignMotion.STANDARD -> R.string.design_theme_standard
                DesignMotion.EXPRESSIVE_PLUS -> R.string.design_theme_expressive_plus
                DesignMotion.ONE_UI -> R.string.design_theme_oneui
                else -> R.string.design_theme_expressive
            },
        )
    val feelRes =
        when (feel) {
            DesignMotion.FEEL_SOFTER -> R.string.motion_feel_softer
            DesignMotion.FEEL_SNAPPIER -> R.string.motion_feel_snappier
            DesignMotion.FEEL_BOUNCY -> R.string.motion_feel_bouncy
            else -> return name
        }
    return stringResource(R.string.settings_motion_preview_with_feel, name, stringResource(feelRes))
}
