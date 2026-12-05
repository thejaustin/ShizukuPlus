package af.shizuku.manager.adb

import af.shizuku.manager.R
import af.shizuku.manager.utils.ShizukuIssues
import android.app.Application
import android.os.Build
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * What a background start does when Android still wants the user's local-network decision. The
 * system prompt itself is not exercised here (a JVM test cannot show it); the API 37.0 emulator
 * job (scripts/ci/android17_consent.py) drives the real prompt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalNetworkConsentTest {
    private lateinit var app: Application
    private val originalSdk = Build.VERSION.SDK_INT
    private val localNetwork = "android.permission.ACCESS_LOCAL_NETWORK"

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        LocalNetworkConsent.clear(app)
    }

    @After
    fun tearDown() {
        setSdk(originalSdk)
        LocalNetworkConsent.clear(app)
    }

    private fun setSdk(sdk: Int) = ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)

    private fun targeting(sdk: Int) {
        app.applicationInfo.targetSdkVersion = sdk
    }

    private fun assertWaits() {
        try {
            LocalNetworkConsent.requireOrThrow(app)
            fail("expected LocalNetworkConsentNeededException")
        } catch (_: LocalNetworkConsentNeededException) {
        }
    }

    @Test
    fun nothing_to_wait_for_before_android_16() {
        setSdk(35)
        targeting(37)
        assertTrue(LocalNetworkConsent.isSatisfied(app))
        LocalNetworkConsent.requireOrThrow(app)
    }

    @Test
    fun android_16_never_blocks_a_start_because_its_gate_was_opt_in() {
        setSdk(36)
        targeting(37)
        shadowOf(app).denyPermissions(android.Manifest.permission.NEARBY_WIFI_DEVICES, localNetwork)
        assertFalse(LocalNetworkConsent.enforced(app))
        LocalNetworkConsent.requireOrThrow(app)
    }

    @Test
    fun the_shipping_target_is_not_blocked_on_android_17_even_if_the_permission_is_off() {
        setSdk(37)
        targeting(36)
        shadowOf(app).denyPermissions(localNetwork)
        assertFalse(LocalNetworkConsent.enforced(app))
        LocalNetworkConsent.requireOrThrow(app)
    }

    @Test
    fun android_17_targeting_37_without_the_permission_waits_for_the_user() {
        setSdk(37)
        targeting(37)
        shadowOf(app).denyPermissions(localNetwork)
        assertTrue(LocalNetworkConsent.enforced(app))
        assertWaits()
    }

    @Test
    fun android_17_targeting_37_with_the_permission_carries_on() {
        setSdk(37)
        targeting(37)
        shadowOf(app).grantPermissions(localNetwork)
        LocalNetworkConsent.requireOrThrow(app)
    }

    private fun top() = ShizukuIssues.top()!!

    private fun label(res: Int) = app.getString(res)

    @Test
    fun the_first_card_offers_allow() {
        LocalNetworkConsent.reportPending(app)
        assertEquals(ShizukuIssues.KEY_LOCAL_NETWORK, top().key)
        assertEquals(ShizukuIssues.Severity.URGENT, top().severity)
        assertEquals(label(R.string.issue_local_network_allow), top().actions.first().label)
        assertEquals(label(R.string.issue_local_network_text), top().text)
    }

    @Test
    fun a_first_denial_asks_again_and_a_dismissed_prompt_is_not_a_refusal() {
        // Android still has a rationale to show after one refusal.
        LocalNetworkConsent.onDenied(app, rationaleStillShown = true)
        assertEquals(label(R.string.issue_local_network_allow), top().actions.first().label)
        assertEquals(label(R.string.issue_local_network_denied_text), top().text)

        // A prompt closed with Back records nothing at Android, so no rationale shows either.
        LocalNetworkConsent.clear(app)
        LocalNetworkConsent.onDenied(app, rationaleStillShown = false)
        assertEquals(label(R.string.issue_local_network_allow), top().actions.first().label)
    }

    @Test
    fun a_second_refusal_android_will_not_repeat_leads_to_app_info() {
        LocalNetworkConsent.onDenied(app, rationaleStillShown = true)
        LocalNetworkConsent.onDenied(app, rationaleStillShown = false)
        assertEquals(label(R.string.issue_local_network_open_settings), top().actions.first().label)
        assertEquals(label(R.string.issue_local_network_settings_text), top().text)
    }

    @Test
    fun an_unattended_start_repeats_the_answer_already_given_instead_of_resetting_the_card() {
        LocalNetworkConsent.onDenied(app, rationaleStillShown = true)
        LocalNetworkConsent.onDenied(app, rationaleStillShown = false)
        val before = top()
        LocalNetworkConsent.reportPending(app)
        assertEquals(before.text, top().text)
        assertEquals(before.actions.first().label, top().actions.first().label)
    }

    @Test
    fun allowing_clears_the_card_and_the_remembered_refusal() {
        setSdk(37)
        targeting(37)
        LocalNetworkConsent.onDenied(app, rationaleStillShown = true)
        shadowOf(app).grantPermissions(localNetwork)
        LocalNetworkConsent.requireOrThrow(app)
        LocalNetworkConsent.clear(app)
        assertNull(ShizukuIssues.top())
        // Revoked later: the story starts again from the first card.
        shadowOf(app).denyPermissions(localNetwork)
        LocalNetworkConsent.reportPending(app)
        assertEquals(label(R.string.issue_local_network_text), top().text)
    }

    @Test
    fun a_running_server_clears_the_card() {
        LocalNetworkConsent.reportPending(app)
        ShizukuIssues.clearStartProblems(app)
        assertNull(ShizukuIssues.top())
    }
}
