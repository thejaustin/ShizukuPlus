package af.shizuku.manager.utils

import af.shizuku.manager.ShizukuSettings
import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SurfaceCornersTest {
    @Before
    fun setUp() {
        ShizukuSettings.initialize(RuntimeEnvironment.getApplication())
        ShizukuSettings
            .getPreferences()
            .edit()
            .clear()
            .commit()
    }

    private fun choose(value: String) =
        ShizukuSettings
            .getPreferences()
            .edit()
            .putString(Surface.STATUS_BUTTONS.cornerKey, value)
            .commit()

    @Test
    fun statusButtonsStayRoundUntilChanged() {
        assertEquals(SurfaceCorners.PILL, SurfaceStyles.corners(Surface.STATUS_BUTTONS))
        assertEquals("whatever the app's corners are", SurfaceStyles.STATUS_BUTTON_PILL_DP, SurfaceStyles.statusButtonCornerDp(0f), 0f)
        assertEquals("the bar keeps following", SurfaceCorners.FOLLOW, SurfaceStyles.corners(Surface.NAV_BAR))
    }

    @Test
    fun statusButtonsHaveTheirOwnCorners() {
        choose("sharp")
        assertEquals(0f, SurfaceStyles.statusButtonCornerDp(32f), 0f)
        choose("soft")
        assertEquals(6f, SurfaceStyles.statusButtonCornerDp(32f), 0f)
        choose("round")
        assertEquals(12f, SurfaceStyles.statusButtonCornerDp(32f), 0f)
    }

    @Test
    fun followUsesTheCornerRoundingSetting() {
        choose("follow")
        assertEquals(0f, SurfaceStyles.statusButtonCornerDp(CornerScale.dp("sharp")), 0f)
        assertEquals(4f, SurfaceStyles.statusButtonCornerDp(CornerScale.dp("compact")), 0f)
        assertEquals("default rounding is a pill", SurfaceStyles.STATUS_BUTTON_PILL_DP, SurfaceStyles.statusButtonCornerDp(CornerScale.dp("default")), 0f)
    }
}
