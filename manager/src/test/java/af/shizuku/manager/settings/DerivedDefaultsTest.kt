package af.shizuku.manager.settings

import af.shizuku.manager.ShizukuSettings.Keys
import af.shizuku.manager.harness.FakePrefs
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File

class DerivedDefaultsTest :
    FunSpec({
        afterTest { DerivedDefaults.flavor = "shizukuplus" }

        test("wireless auto-disable starts from the USB toggle on an update") {
            val prefs = FakePrefs()
            prefs.edit().putBoolean(Keys.KEY_AUTO_DISABLE_USB_DEBUGGING, true).commit()
            DerivedDefaults.seed(prefs)
            prefs.getBoolean(Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING, false) shouldBe true
        }

        test("a value the user set is never overwritten") {
            val prefs = FakePrefs()
            prefs
                .edit()
                .putBoolean(Keys.KEY_AUTO_DISABLE_USB_DEBUGGING, true)
                .putBoolean(Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING, false)
                .commit()
            DerivedDefaults.seed(prefs)
            prefs.getBoolean(Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING, true) shouldBe false
        }

        test("rish keep-alive follows the flavor") {
            DerivedDefaults.flavor = "dropin"
            val dropin = FakePrefs().also { DerivedDefaults.seed(it) }
            dropin.getBoolean(Keys.KEY_LEGACY_RISH_KEEPALIVE, false) shouldBe true
            DerivedDefaults.flavor = "shizukuplus"
            val plus = FakePrefs().also { DerivedDefaults.seed(it) }
            plus.getBoolean(Keys.KEY_LEGACY_RISH_KEEPALIVE, true) shouldBe false
        }

        // The settings screen shows an unset switch with its XML default; the getter uses its own.
        // When they differ the switch reads off while the feature is on. Either make them match
        // or register the key in DerivedDefaults.
        test("every settings switch shows the same default its getter uses") {
            val root = File("src/main").takeIf { it.isDirectory } ?: File("manager/src/main")
            val xmlDefaults = mutableMapOf<String, String>()
            val tag = Regex("""<([\w.]+)\s([^>]*?)/?>""", RegexOption.DOT_MATCHES_ALL)
            File(root, "res/xml").listFiles { f -> f.extension == "xml" }!!.forEach { f ->
                tag.findAll(f.readText()).forEach { m ->
                    if ("Switch" !in m.groupValues[1] && "CheckBox" !in m.groupValues[1]) return@forEach
                    val attrs = m.groupValues[2]
                    val key = Regex("""android:key="([^"]+)"""").find(attrs)?.groupValues?.get(1) ?: return@forEach
                    val def = Regex("""android:defaultValue="([^"]*)"""").find(attrs)?.groupValues?.get(1)
                    xmlDefaults[key] = if (def == "true") "true" else "false"
                }
            }
            val src =
                root
                    .resolve("java")
                    .walkTopDown()
                    .filter { it.extension == "java" || it.extension == "kt" }
                    .joinToString("\n") { it.readText() }
            val consts = Regex("""(KEY_\w+)\s*=\s*"([^"]+)"""").findAll(src).associate { it.groupValues[1] to it.groupValues[2] }
            val reads = Regex("""getBoolean\(\s*(?:Keys\.)?(KEY_\w+|"[^"]+")\s*,\s*([^,()]+(?:\([^()]*\))?)\s*\)""")
            val mismatches =
                reads
                    .findAll(src)
                    .mapNotNull { m ->
                        val key = (consts[m.groupValues[1]] ?: m.groupValues[1]).trim('"')
                        val xml = xmlDefaults[key] ?: return@mapNotNull null
                        if (key in DerivedDefaults.keys) return@mapNotNull null
                        val code = m.groupValues[2].trim()
                        if (code == xml) null else "$key: settings screen=$xml, code=$code"
                    }.distinct()
                    .toList()
            mismatches.shouldBeEmpty()
        }
    })
