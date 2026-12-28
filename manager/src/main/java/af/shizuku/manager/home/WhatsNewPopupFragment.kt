package af.shizuku.manager.home

import af.shizuku.manager.R
import af.shizuku.manager.home.changelog.ReleaseStore
import af.shizuku.manager.home.changelog.UpdateSummaryBinder
import af.shizuku.manager.onboarding.OnboardingActivity
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * The "Popup" style of What's New: the same compact summary as the "Update available" dialog.
 * "All changes" opens the full timeline.
 */
class WhatsNewPopupFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val tagName = arguments?.getString(ARG_TAG_NAME) ?: ""
        val view = layoutInflater.inflate(R.layout.dialog_update_summary, null)
        val binder = UpdateSummaryBinder(view)
        binder.bindVersions(from = null, to = tagName)
        binder.setLoading(true)
        lifecycleScope.launch {
            val shown = binder.bind(ReleaseStore.get(requireContext()))
            binder.setLoading(false)
            if (!shown) binder.showMessage(R.string.changelog_fallback_message)
        }
        return MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.changelog_title)
            .setView(view)
            .setPositiveButton(R.string.changelog_close, null)
            .setNegativeButton(R.string.onboarding_take_tour) { _, _ ->
                startActivity(
                    Intent(requireContext(), OnboardingActivity::class.java)
                        .putExtra(OnboardingActivity.EXTRA_NEW_FEATURES_ONLY, true),
                )
            }.setNeutralButton(R.string.changelog_all_changes) { _, _ ->
                if (!parentFragmentManager.isStateSaved) {
                    ChangelogDialogFragment
                        .newInstance(tagName, forceTimeline = true)
                        .show(parentFragmentManager, ChangelogDialogFragment.TAG)
                }
            }.create()
    }

    companion object {
        private const val ARG_TAG_NAME = "tag_name"

        fun newInstance(tagName: String): WhatsNewPopupFragment =
            WhatsNewPopupFragment().apply {
                arguments = Bundle().apply { putString(ARG_TAG_NAME, tagName) }
            }
    }
}
