package af.shizuku.manager.widget

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe

class NavIndicatorMathTest :
    FunSpec({
        val a = NavIndicatorMath.Edges(0f, 60f)
        val b = NavIndicatorMath.Edges(100f, 160f)
        val eps = 0.001f

        test("ends exactly on the start and target slots") {
            NavIndicatorMath.edgesAt(a, b, 0f) shouldBe a
            val end = NavIndicatorMath.edgesAt(a, b, 1f)
            end.left shouldBe (b.left plusOrMinus eps)
            end.right shouldBe (b.right plusOrMinus eps)
        }

        test("moving right the right edge leads and the pill stretches") {
            val mid = NavIndicatorMath.edgesAt(a, b, 0.3f)
            (mid.right - a.right) shouldBeGreaterThan (mid.left - a.left)
            (mid.right - mid.left) shouldBeGreaterThan 60f
        }

        test("moving left the left edge leads") {
            val mid = NavIndicatorMath.edgesAt(b, a, 0.3f)
            (b.left - mid.left) shouldBeGreaterThan (b.right - mid.right)
            (mid.right - mid.left) shouldBeGreaterThan 60f
        }

        test("a mirrored (right-to-left) layout mirrors the motion") {
            // Screen-space mirror of a->b: the pill moves left, so the left edge leads.
            val ma = NavIndicatorMath.Edges(160f - 60f, 160f - 0f)
            val mb = NavIndicatorMath.Edges(160f - 160f, 160f - 100f)
            val mid = NavIndicatorMath.edgesAt(ma, mb, 0.3f)
            val plain = NavIndicatorMath.edgesAt(a, b, 0.3f)
            mid.left shouldBe ((160f - plain.right) plusOrMinus eps)
            mid.right shouldBe ((160f - plain.left) plusOrMinus eps)
        }

        test("lagging edge has not moved before the lag window opens") {
            NavIndicatorMath.lagProgress(0.2f) shouldBe 0f
            NavIndicatorMath.lagProgress(0.5f) shouldBeGreaterThan 0f
            NavIndicatorMath.leadProgress(0.2f) shouldBeGreaterThan 0.4f
        }

        test("retargeting mid-flight starts from the current edges without a jump") {
            val mid = NavIndicatorMath.edgesAt(a, b, 0.4f)
            val back = NavIndicatorMath.edgesAt(mid, a, 0f)
            back shouldBe mid
            val later = NavIndicatorMath.edgesAt(mid, a, 1f)
            later.left shouldBe (a.left plusOrMinus eps)
            later.right shouldBe (a.right plusOrMinus eps)
        }

        test("progress is clamped and monotonic") {
            NavIndicatorMath.leadProgress(-1f) shouldBe 0f
            NavIndicatorMath.leadProgress(2f) shouldBe 1f
            NavIndicatorMath.leadProgress(0.4f) shouldBeLessThan NavIndicatorMath.leadProgress(0.6f)
        }

        test("labels shrink to fit down to a floor, never grow") {
            NavIndicatorMath.fitTextSize(12f, 60f, 80f, 10f) shouldBe 12f
            NavIndicatorMath.fitTextSize(12f, 100f, 90f, 10f) shouldBe (10.8f plusOrMinus eps)
            NavIndicatorMath.fitTextSize(12f, 100f, 50f, 10f) shouldBe 10f
            NavIndicatorMath.fitTextSize(12f, 0f, 50f, 10f) shouldBe 12f
        }
    })
