package af.shizuku.manager.settings

import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.ShizukuSettings.Keys
import af.shizuku.manager.harness.FakePrefs
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe

/** The one-time changes an update makes to stored settings: they run once and keep the user's choices. */
class SettingsUpgradeRulesTest :
    FunSpec({
        lateinit var prefs: FakePrefs

        beforeTest {
            prefs = FakePrefs()
            ShizukuSettings.setPreferencesForTesting(prefs)
            ShizukuSettings.setOnTrustedNetwork(false)
            ShizukuSettings.setAppFirewallOverride(null)
        }
        afterTest {
            ShizukuSettings.setOnTrustedNetwork(false)
            ShizukuSettings.setAppFirewallOverride(null)
        }

        test("square edges become Corner rounding 'sharp', once") {
            prefs.edit().putBoolean(Keys.KEY_ROUNDED_EDGES, false).commit()
            ShizukuSettings.migrateCornerSettingsIfNeeded()
            prefs.getString(Keys.KEY_CORNER_ROUNDING_OVERRIDE, null) shouldBe "sharp"
            prefs.contains(Keys.KEY_ROUNDED_EDGES) shouldBe false

            prefs.edit().putString(Keys.KEY_CORNER_ROUNDING_OVERRIDE, "default").commit()
            ShizukuSettings.migrateCornerSettingsIfNeeded()
            prefs.getString(Keys.KEY_CORNER_ROUNDING_OVERRIDE, null) shouldBe "default"
        }

        test("features in development go off, and Home asks about the ones that were on") {
            prefs
                .edit()
                .putBoolean(Keys.KEY_AI_CORE_PLUS_ENABLED, true)
                .putBoolean(Keys.KEY_AVF_MANAGER_ENABLED, false)
                .putBoolean(Keys.KEY_WINDOW_MANAGER_PLUS_ENABLED, false)
                .putBoolean(Keys.KEY_OVERLAY_MANAGER_PLUS_ENABLED, false)
                .putBoolean(Keys.KEY_CONTINUITY_BRIDGE_ENABLED, false)
                .commit()
            ShizukuSettings.setOnboardingSeen()
            ShizukuSettings.migrateInDevelopmentFeaturesOffIfNeeded()
            prefs.contains(Keys.KEY_AI_CORE_PLUS_ENABLED) shouldBe false
            ShizukuSettings.getInDevelopmentFeaturesToReview() shouldContainExactlyInAnyOrder setOf(Keys.KEY_AI_CORE_PLUS_ENABLED)
        }

        test("a feature turned back on after that stays on") {
            ShizukuSettings.migrateInDevelopmentFeaturesOffIfNeeded()
            prefs.edit().putBoolean(Keys.KEY_AI_CORE_PLUS_ENABLED, true).commit()
            ShizukuSettings.migrateInDevelopmentFeaturesOffIfNeeded()
            prefs.getBoolean(Keys.KEY_AI_CORE_PLUS_ENABLED, false) shouldBe true
        }

        test("a new install has no features to review") {
            ShizukuSettings.migrateInDevelopmentFeaturesOffIfNeeded()
            ShizukuSettings.getInDevelopmentFeaturesToReview().shouldBeEmpty()
        }

        test("a new install waits for its first start to turn the Watchdog on") {
            ShizukuSettings.decideWatchdogDefault(false)
            ShizukuSettings.isWatchdogDefaultPending() shouldBe true
        }

        test("an update that never had the Watchdog keeps it off") {
            ShizukuSettings.decideWatchdogDefault(true)
            prefs.getBoolean(Keys.KEY_WATCHDOG, true) shouldBe false
            ShizukuSettings.isWatchdogDefaultPending() shouldBe false
        }

        test("a Watchdog choice already made is kept") {
            prefs.edit().putBoolean(Keys.KEY_WATCHDOG, true).commit()
            ShizukuSettings.decideWatchdogDefault(true)
            prefs.getBoolean(Keys.KEY_WATCHDOG, false) shouldBe true
        }

        test("the firewall follows the switch, relaxes on a trusted network, and an app's profile wins") {
            ShizukuSettings.isBinderFirewallEffective() shouldBe false
            prefs.edit().putBoolean(Keys.KEY_BINDER_FIREWALL_ENABLED, true).commit()
            ShizukuSettings.isBinderFirewallEffective() shouldBe true
            ShizukuSettings.setOnTrustedNetwork(true)
            ShizukuSettings.isBinderFirewallEffective() shouldBe false
            ShizukuSettings.setAppFirewallOverride(true)
            ShizukuSettings.isBinderFirewallEffective() shouldBe true
            // None of that may rewrite the user's own switch.
            prefs.getBoolean(Keys.KEY_BINDER_FIREWALL_ENABLED, false) shouldBe true
        }

        test("the firewall comes back on once for users the old rule left off, and can be turned off again") {
            prefs.edit().putString(Keys.KEY_AUTOMATION_TRUSTED_NETWORKS, "Home").commit()
            ShizukuSettings.migrateFirewallAutomationIfNeeded()
            prefs.getBoolean(Keys.KEY_BINDER_FIREWALL_ENABLED, false) shouldBe true
            prefs.edit().putBoolean(Keys.KEY_BINDER_FIREWALL_ENABLED, false).commit()
            ShizukuSettings.migrateFirewallAutomationIfNeeded()
            prefs.getBoolean(Keys.KEY_BINDER_FIREWALL_ENABLED, true) shouldBe false
        }

        test("a TCP port that isn't a number falls back to 5555") {
            prefs.edit().putString(Keys.KEY_TCP_PORT, "abc").commit()
            ShizukuSettings.getTcpPort() shouldBe 5555
        }
    })
