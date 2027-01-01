package af.shizuku.manager.home

import af.shizuku.manager.R
import af.shizuku.manager.databinding.HomeItemContainerBinding
import af.shizuku.manager.databinding.HomeServerStatusBinding
import af.shizuku.manager.ktx.startWithSceneTransition
import af.shizuku.manager.model.ServiceStatus
import af.shizuku.manager.utils.MotionUtils.applySpringTouch
import af.shizuku.manager.utils.springTo
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import rikka.core.content.asActivity
import rikka.html.text.HtmlCompat
import rikka.html.text.toHtml
import rikka.recyclerview.BaseViewHolder
import rikka.recyclerview.BaseViewHolder.Creator
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuApiConstants
import timber.log.Timber

class ServerStatusViewHolder(
    private val binding: HomeServerStatusBinding,
    root: View,
) : BaseViewHolder<ServiceStatus>(root) {
    /** Last running state the icon morph was drawn for (null = first bind, no animation). */
    private var lastMorphOk: Boolean? = null

    private val cardView: com.google.android.material.card.MaterialCardView = itemView as com.google.android.material.card.MaterialCardView

    companion object {
        val CREATOR =
            Creator<ServiceStatus> { inflater: LayoutInflater, parent: ViewGroup? ->
                val outer = HomeItemContainerBinding.inflate(inflater, parent, false)
                val inner = HomeServerStatusBinding.inflate(inflater, outer.cardContent, true)
                ServerStatusViewHolder(inner, outer.root)
            }
    }

    private var prevBgColor: Int? = null
    private var bgAnimator: android.animation.ValueAnimator? = null

    init {
        cardView.applySpringTouch()
    }

    private inline val textView get() = binding.text1
    private inline val summaryView get() = binding.text2
    private inline val iconView get() = binding.icon
    private inline val logChip get() = binding.btnActivityLog
    private inline val diagnosticsChip get() = binding.btnDiagnostics
    private inline val dontShowAgainChip get() = binding.btnIssueDontShowAgain

    override fun onBind() {
        val context = itemView.context
        af.shizuku.manager.utils.CardBorder
            .apply(cardView)
        val status = data
        val ok = status.isRunning
        val state =
            af.shizuku.manager.utils.ShizukuStateMachine
                .get()

        // S-Pen / DeX Mouse Hover Effect (Expressive Polish)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            itemView.setOnHoverListener { v, event ->
                when (event.action) {
                    android.view.MotionEvent.ACTION_HOVER_ENTER -> {
                        v
                            ?.animate()
                            ?.scaleX(1.015f)
                            ?.scaleY(1.015f)
                            ?.translationZ(6f)
                            ?.setDuration(
                                af.shizuku.manager.ShizukuSettings
                                    .scaledAnimationDuration(150),
                            )?.setInterpolator(android.view.animation.DecelerateInterpolator())
                            ?.start()
                        true
                    }
                    android.view.MotionEvent.ACTION_HOVER_EXIT -> {
                        v
                            ?.animate()
                            ?.scaleX(1f)
                            ?.scaleY(1f)
                            ?.translationZ(0f)
                            ?.setDuration(
                                af.shizuku.manager.ShizukuSettings
                                    .scaledAnimationDuration(150),
                            )?.setInterpolator(android.view.animation.AccelerateInterpolator())
                            ?.start()
                        true
                    }
                    else -> false
                }
            }
        }

        logChip.visibility =
            if (ok &&
                af.shizuku.manager.ShizukuSettings
                    .showActivityLogHome()
            ) {
                View.VISIBLE
            } else {
                View.GONE
            }
        logChip.setOnClickListener {
            val activity = context.asActivity<android.app.Activity>() ?: return@setOnClickListener
            activity.startWithSceneTransition(
                android.content.Intent(activity, af.shizuku.manager.activitylog.ActivityLogActivity::class.java),
            )
        }

        // The long-press and tooltip only belong to the "not running" chip; clear them first so
        // they don't stick around once the service is back.
        diagnosticsChip.setOnLongClickListener(null)
        diagnosticsChip.isLongClickable = false
        ViewCompat.setTooltipText(diagnosticsChip, null)
        if (ok) {
            diagnosticsChip.visibility = View.VISIBLE
            diagnosticsChip.text = context.getString(R.string.settings_diagnostics_category)
            diagnosticsChip.setChipIconResource(R.drawable.ic_server_ok_24)
            diagnosticsChip.setOnClickListener {
                val activity = context.asActivity<android.app.Activity>() ?: return@setOnClickListener
                activity.startWithSceneTransition(android.content.Intent(activity, SystemHubActivity::class.java))
            }
        } else if (af.shizuku.manager.ShizukuSettings
                .isDiagnosticsEnabled()
        ) {
            diagnosticsChip.visibility = View.VISIBLE
            diagnosticsChip.text = context.getString(R.string.home_status_diagnostics_tips)
            diagnosticsChip.setChipIconResource(R.drawable.ic_settings_suggest_24)
            ViewCompat.setTooltipText(diagnosticsChip, context.getString(R.string.home_service_doctor_title))
            diagnosticsChip.setOnClickListener {
                af.shizuku.manager.utils.DeactivationAdvisor.showStabilityTipsDialog(context) {
                    onBind()
                }
            }
            diagnosticsChip.setOnLongClickListener {
                context.startActivity(android.content.Intent(context, af.shizuku.manager.settings.ServiceDoctorActivity::class.java))
                true
            }
        } else {
            diagnosticsChip.visibility = View.GONE
        }

        val okColorAttr = if (ok) com.google.android.material.R.attr.colorPrimaryContainer else com.google.android.material.R.attr.colorErrorContainer
        val onColorAttr = if (ok) com.google.android.material.R.attr.colorOnPrimaryContainer else com.google.android.material.R.attr.colorOnErrorContainer

        val bgColor =
            com.google.android.material.color.MaterialColors.getColor(
                context,
                okColorAttr,
                com.google.android.material.color.MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorSurfaceContainerHigh,
                    android.graphics.Color.TRANSPARENT,
                ),
            )
        val textColor =
            com.google.android.material.color.MaterialColors.getColor(
                context,
                onColorAttr,
                com.google.android.material.color.MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorOnSurface,
                    android.graphics.Color.BLACK,
                ),
            )

        // Animate background color transition when service state changes (running ↔ stopped)
        val prevBg = prevBgColor
        prevBgColor = bgColor
        // A state change within the 450 ms must not be painted over by the earlier animation.
        bgAnimator?.cancel()
        if (prevBg != null && prevBg != bgColor) {
            bgAnimator =
                android.animation.ValueAnimator
                    .ofArgb(prevBg, bgColor)
                    .apply {
                        duration =
                            af.shizuku.manager.ShizukuSettings
                                .scaledAnimationDuration(450)
                        interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                        addUpdateListener { cardView.setCardBackgroundColor(it.animatedValue as Int) }
                        start()
                    }
        } else {
            cardView.setCardBackgroundColor(bgColor)
        }

        // Outline: hidden when user disables it. Style toggles between Material (theme roles) and
        // Status (semantic green/red).
        if (af.shizuku.manager.ShizukuSettings
                .isShowStatusCardOutlineEnabled()
        ) {
            val strokeDp = 2f
            cardView.strokeWidth = (strokeDp * context.resources.displayMetrics.density + 0.5f).toInt()
            cardView.strokeColor =
                StatusOutlineColors.color(
                    context,
                    ok,
                    af.shizuku.manager.ShizukuSettings
                        .getStatusCardOutlineStyle(),
                )
        } else {
            cardView.strokeWidth = 0
        }

        textView.setTextColor(textColor)
        summaryView.setTextColor(textColor)
        logChip.setTextColor(textColor)
        logChip.chipIconTint =
            android.content.res.ColorStateList
                .valueOf(textColor)
        dontShowAgainChip.setTextColor(textColor)
        dontShowAgainChip.chipIconTint =
            android.content.res.ColorStateList
                .valueOf(textColor)
        diagnosticsChip.setTextColor(textColor)
        diagnosticsChip.chipIconTint =
            android.content.res.ColorStateList
                .valueOf(textColor)
        // Chips sit on the card, so they take their colours from its "on" colour: a container can
        // be light in a dark theme (high-contrast schemes), and the chips' own dark surface left
        // dark text on a dark chip there (#687).
        // Opaque: M3 chips paint their own surface colour underneath the background, so a
        // translucent background still showed the dark surface (the first #687 fix).
        val chipBg =
            android.content.res.ColorStateList.valueOf(
                androidx.core.graphics.ColorUtils.compositeColors(
                    androidx.core.graphics.ColorUtils
                        .setAlphaComponent(textColor, 0x1F),
                    bgColor,
                ),
            )
        val chipStroke =
            android.content.res.ColorStateList.valueOf(
                androidx.core.graphics.ColorUtils
                    .setAlphaComponent(textColor, 0x80),
            )
        // Per-surface look (Experimental). AUTO and MATERIAL keep the tint above; AMOLED is a black
        // chip with light text and a visible rim; GLASS is a frosted light tint with a bright rim.
        val chipStyle =
            af.shizuku.manager.utils.SurfaceStyles
                .get(af.shizuku.manager.utils.Surface.STATUS_BUTTONS)
        val cornerDp =
            af.shizuku.manager.utils.SurfaceStyles.statusButtonCornerDp(
                af.shizuku.manager.utils.CornerScale
                    .globalDp(),
            )
        for (chip in listOf(logChip, diagnosticsChip, dontShowAgainChip)) {
            chip.shapeAppearanceModel =
                chip.shapeAppearanceModel.withCornerSize(
                    if (cornerDp >= af.shizuku.manager.utils.SurfaceStyles.STATUS_BUTTON_PILL_DP) {
                        // Stays round when large text makes the button taller.
                        com.google.android.material.shape
                            .RelativeCornerSize(0.5f)
                    } else {
                        com.google.android.material.shape.AbsoluteCornerSize(
                            cornerDp * context.resources.displayMetrics.density,
                        )
                    },
                )
            when (chipStyle) {
                af.shizuku.manager.utils.SurfaceStyle.AMOLED -> {
                    val on = android.graphics.Color.WHITE
                    chip.chipBackgroundColor =
                        android.content.res.ColorStateList
                            .valueOf(android.graphics.Color.BLACK)
                    chip.chipStrokeColor =
                        android.content.res.ColorStateList.valueOf(
                            androidx.core.graphics.ColorUtils
                                .setAlphaComponent(on, 0xB0),
                        )
                    chip.setTextColor(on)
                    chip.chipIconTint =
                        android.content.res.ColorStateList
                            .valueOf(on)
                }

                af.shizuku.manager.utils.SurfaceStyle.GLASS -> {
                    val frost =
                        androidx.core.graphics.ColorUtils.compositeColors(
                            androidx.core.graphics.ColorUtils
                                .setAlphaComponent(android.graphics.Color.WHITE, 0x40),
                            bgColor,
                        )
                    chip.chipBackgroundColor =
                        android.content.res.ColorStateList
                            .valueOf(frost)
                    chip.chipStrokeColor =
                        android.content.res.ColorStateList.valueOf(
                            androidx.core.graphics.ColorUtils
                                .setAlphaComponent(android.graphics.Color.WHITE, 0x99),
                        )
                }

                else -> {
                    chip.chipBackgroundColor = chipBg
                    chip.chipStrokeColor = chipStroke
                }
            }
        }

        // Icon pill uses vivid semantic role colors so it stands out against the card's lighter
        // container background — matching pill-to-card was invisible in users' issue screenshots.
        val (iconPillColor, iconOnPillColor) =
            when {
                ok -> {
                    // The card is colorPrimaryContainer, so flip its own pair: a pill that always
                    // contrasts with it and stays in its hue (colorPrimary could be a different hue).
                    com.google.android.material.color.MaterialColors.getColor(
                        context,
                        com.google.android.material.R.attr.colorOnPrimaryContainer,
                        android.graphics.Color.WHITE,
                    ) to
                        com.google.android.material.color.MaterialColors.getColor(
                            context,
                            com.google.android.material.R.attr.colorPrimaryContainer,
                            android.graphics.Color.BLACK,
                        )
                }
                else -> {
                    com.google.android.material.color.MaterialColors.getColor(
                        context,
                        R.attr.colorError,
                        android.graphics.Color.RED,
                    ) to
                        com.google.android.material.color.MaterialColors.getColor(
                            context,
                            com.google.android.material.R.attr.colorOnError,
                            android.graphics.Color.WHITE,
                        )
                }
            }
        af.shizuku.manager.utils.IconStyleHelper
            .applyToStatusCardIcon(iconView, pillColor = iconPillColor, tintColor = iconOnPillColor)
        // With an expressive icon shape picked, running = that shape, stopped = plain circle, and
        // the icon springs between them when the state changes (M3E MaterialShapes morph, #430).
        (iconView.background as? af.shizuku.manager.utils.MorphShapeDrawable)?.let { morph ->
            val target = if (ok) 1f else 0f
            val previous = lastMorphOk
            lastMorphOk = ok
            if (previous == null || previous == ok) {
                morph.progress = target
            } else {
                morph.progress = 1f - target
                morph.springTo(target)
            }
        }

        // Tapping the status icon stops the server (only while it runs, unless Stop is in the top bar).
        if (ok &&
            !af.shizuku.manager.ShizukuSettings
                .isStopInTopBarEnabled()
        ) {
            iconView.setOnClickListener {
                af.shizuku.manager.utils.HapticUtils
                    .tap(it)
                showStopServerDialog(it.context.asActivity<android.app.Activity>() ?: it.context)
            }
            iconView.contentDescription = context.getString(R.string.action_stop)
        } else {
            iconView.setOnClickListener(null)
            iconView.isClickable = false
            iconView.contentDescription = context.getString(R.string.accessibility_icon_server_status)
        }
        val isRoot = status.uid == 0
        val apiVersion = status.apiVersion
        val patchVersion = status.patchVersion
        if (ok) {
            iconView.setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_check_24))
        } else {
            iconView.setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_priority_high_24))
        }
        val user =
            when {
                isRoot -> context.getString(R.string.home_status_service_user_root)
                !status.startMethod.isNullOrEmpty() -> status.startMethod
                else -> context.getString(R.string.home_status_service_user_adb)
            }
        val title =
            if (ok) {
                context.getString(R.string.home_status_service_is_running, context.getString(R.string.app_name))
            } else {
                context.getString(R.string.home_status_service_not_running, context.getString(R.string.app_name))
            }
        val summary =
            if (ok) {
                // patchVersion is -1 when unknown (not yet delivered / not supported by the server);
                // 0 is a legitimate patch value. Don't claim the server is outdated based on an unknown
                // patch, or the "restart to update" prompt shows spuriously.
                val patchKnown = patchVersion >= 0
                val versionText = if (patchKnown) "$apiVersion.$patchVersion" else "$apiVersion"
                if (apiVersion != Shizuku.getLatestServiceVersion() || (patchKnown && patchVersion != ShizukuApiConstants.SERVER_PATCH_VERSION)) {
                    context.getString(
                        R.string.home_status_service_version_update,
                        user,
                        versionText,
                        "${Shizuku.getLatestServiceVersion()}.${ShizukuApiConstants.SERVER_PATCH_VERSION}",
                    )
                } else {
                    context.getString(R.string.home_status_service_version, user, versionText)
                }
            } else {
                context.getString(R.string.home_status_service_not_running_summary, context.getString(R.string.app_name))
            }
        // What the helper notifications would say, here too, for whoever has them off.
        val issue =
            af.shizuku.manager.utils.ShizukuIssues
                .top()
                ?.takeIf {
                    af.shizuku.manager.ShizukuSettings
                        .isProblemsOnHomeEnabled()
                }
        val problem =
            issue?.let {
                "<br><br><b>${TextUtils.htmlEncode(it.title)}</b><br>" +
                    TextUtils.htmlEncode(it.text.substringBefore("\n\n"))
            } ?: ""
        textView.text = title.toHtml(HtmlCompat.FROM_HTML_OPTION_TRIM_WHITESPACE)
        summaryView.text = (summary + problem).toHtml(HtmlCompat.FROM_HTML_OPTION_TRIM_WHITESPACE)
        summaryView.visibility = if (TextUtils.isEmpty(summaryView.text)) View.GONE else View.VISIBLE
        issue?.onShownOnHome?.invoke()
        val dontShowAgain = issue?.onDontShowAgain
        dontShowAgainChip.visibility = if (dontShowAgain != null) View.VISIBLE else View.GONE
        dontShowAgainChip.setOnClickListener { dontShowAgain?.invoke() }
        // The problem text often ends "Tap to …" (watchdog crash, vendor battery limit): the
        // notification opens its contentIntent, so the card has to as well.
        val tapIntent = issue?.contentIntent
        val helpId = issue?.helpCheckId
        if (helpId != null) {
            // In-app help first: sending our own PendingIntent can be blocked as a background launch.
            summaryView.setOnClickListener {
                af.shizuku.manager.knowledgebase.KnowledgebaseHelper
                    .showForCheck(summaryView.context, helpId)
            }
        } else if (tapIntent != null) {
            summaryView.setOnClickListener {
                try {
                    tapIntent.send()
                } catch (e: android.app.PendingIntent.CanceledException) {
                    Timber.w(e, "Problem card tap: intent was cancelled")
                }
            }
        } else {
            summaryView.setOnClickListener(null)
            summaryView.isClickable = false
        }
    }
}
