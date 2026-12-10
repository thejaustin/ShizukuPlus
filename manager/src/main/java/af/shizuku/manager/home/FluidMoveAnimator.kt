package af.shizuku.manager.home

import af.shizuku.manager.ShizukuSettings
import android.view.animation.PathInterpolator
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView

/**
 * Item animator for Home. With the Fluid drag style on, cards pushed aside by a moving card glide
 * on a long emphasized-decelerate curve instead of the default quick ease; otherwise it behaves
 * like [DefaultItemAnimator].
 */
class FluidMoveAnimator : DefaultItemAnimator() {
    private val glide = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)

    override fun animateMove(
        holder: RecyclerView.ViewHolder,
        fromX: Int,
        fromY: Int,
        toX: Int,
        toY: Int,
    ): Boolean {
        val fluid = ShizukuSettings.isHomeDragFluid()
        moveDuration = if (fluid) ShizukuSettings.scaledAnimationDuration(300) else DEFAULT_MOVE_DURATION
        val queued = super.animateMove(holder, fromX, fromY, toX, toY)
        // super reset the interpolator to the default; the animation starts on the next frame.
        if (queued && fluid) holder.itemView.animate().setInterpolator(glide)
        return queued
    }

    private companion object {
        const val DEFAULT_MOVE_DURATION = 250L
    }
}
