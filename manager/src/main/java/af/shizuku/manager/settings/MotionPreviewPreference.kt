package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.utils.DesignMotion
import android.content.Context
import android.content.SharedPreferences
import android.util.AttributeSet
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import kotlinx.coroutines.delay

/**
 * The selected motion against Standard: two blocks cross the row together, each on its own spring, so
 * a slower, quicker or bouncier choice shows as one lagging, leading or overshooting the other.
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
        canPlay = motionOn,
    ) { playing ->
        // One clock for both lanes, so they always leave at the same moment.
        var atEnd by remember { mutableStateOf(false) }
        LaunchedEffect(playing, theme, feel) {
            while (playing) {
                delay(LANE_PAUSE_MS)
                atEnd = !atEnd
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MotionLane(
                label = stringResource(R.string.design_theme_standard),
                scheme = DesignMotion.composeScheme(DesignMotion.STANDARD, DesignMotion.FEEL_DEFAULT),
                atEnd = atEnd,
                color = MaterialTheme.colorScheme.outline,
            )
            MotionLane(
                label = previewLabel(theme, feel),
                scheme = selectedScheme,
                atEnd = atEnd,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private const val LANE_PAUSE_MS = 1400L

/** Room left at both ends of a lane for a bouncy spring to overshoot into, as a share of the travel. */
private const val LANE_OVERSHOOT = 0.18f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MotionLane(
    label: String,
    scheme: MotionScheme,
    atEnd: Boolean,
    color: Color,
) {
    val position by animateFloatAsState(if (atEnd) 1f else 0f, scheme.slowSpatialSpec(), label = "lane")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            val free = constraints.maxWidth - with(LocalDensity.current) { 56.dp.toPx() }
            val travel = free / (1f + 2 * LANE_OVERSHOOT)
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .graphicsLayer { translationX = travel * (LANE_OVERSHOOT + position) }
                    .size(width = 56.dp, height = 28.dp)
                    .background(color, CircleShape),
            )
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
