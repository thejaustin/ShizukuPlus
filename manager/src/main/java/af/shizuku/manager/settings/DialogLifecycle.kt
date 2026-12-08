package af.shizuku.manager.settings

import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Dismisses this dialog when its host activity is destroyed (rotation, theme change). The layout
 * editor's sheets aren't DialogFragments, so without this they leak their window on every rotation.
 */
internal fun <T : Dialog> T.dismissWithOwner(): T {
    var c: Context? = context
    while (c is ContextWrapper && c !is LifecycleOwner) c = c.baseContext
    (c as? LifecycleOwner)?.lifecycle?.addObserver(
        object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                if (isShowing) dismiss()
            }
        },
    )
    return this
}
