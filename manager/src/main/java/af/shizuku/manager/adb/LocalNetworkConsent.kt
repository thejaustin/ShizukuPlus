package af.shizuku.manager.adb

import af.shizuku.manager.R
import af.shizuku.manager.utils.ShizukuIssues
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import timber.log.Timber

/**
 * Thrown by a background start that reaches mDNS discovery while Android still wants the user's
 * decision on local-network access (Android 17 blocks the lookup until it is allowed; targeting
 * SDK 37 or later is what makes the platform ask). Not retried: a retry would only time out the
 * same way, 15 seconds later, and then wrongly suggest TCP Mode.
 */
class LocalNetworkConsentNeededException(
    message: String = "Local network access is not allowed, so wireless debugging cannot be discovered",
) : Exception(message)

/**
 * What a start that needs local-network access tells the user, and where it sends them. The
 * system prompt itself is raised only by [LocalNetworkConsentActivity], in front of the user:
 * a background worker cannot show it.
 */
object LocalNetworkConsent {
    /**
     * Whether Android is enforcing local-network access on this app: Android 17 or later, and only
     * for an app that targets 37 or later. Android 16's gate was an opt-in compatibility change,
     * and an app targeting below 37 is granted access implicitly (developer.android.com/privacy-
     * and-security/local-network-permission), so nothing is asked of the user there.
     */
    fun enforced(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 37 && context.applicationInfo.targetSdkVersion >= 37

    /** Nothing to wait for on this OS and target, or access is allowed. */
    fun isSatisfied(context: Context): Boolean = !enforced(context) || LocalNetworkPermission.granted(context)

    /** Called where discovery would start; throws when the user's decision is still needed. */
    fun requireOrThrow(context: Context) {
        if (!isSatisfied(context)) throw LocalNetworkConsentNeededException()
        // Allowed (possibly in App info): forget an earlier refusal, so a later revocation starts fresh.
        if (prefs(context).all.isNotEmpty()) prefs(context).edit().clear().apply()
    }

    /** What the user has answered so far, so a later unattended start reports the same thing. */
    fun reportPending(context: Context) {
        val p = prefs(context)
        report(context, denied = p.getBoolean(DENIED, false), permanent = p.getBoolean(PERMANENT, false))
    }

    /**
     * The system prompt was refused. Android only stops asking after a refusal it recorded, so a
     * prompt that was merely dismissed (no refusal recorded) is not "won't ask again": [permanent]
     * needs an earlier refusal of ours and no rationale left to show.
     */
    fun onDenied(
        context: Context,
        rationaleStillShown: Boolean,
    ) {
        val p = prefs(context)
        val permanent = p.getBoolean(DENIED, false) && !rationaleStillShown
        p
            .edit()
            .putBoolean(DENIED, true)
            .putBoolean(PERMANENT, permanent)
            .apply()
        report(context, denied = true, permanent = permanent)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Posts the card that sends the user to the system prompt. [permanent] is true once Android
     * will not show the prompt again; the card then opens App info instead.
     */
    fun report(
        context: Context,
        denied: Boolean = false,
        permanent: Boolean = false,
    ) {
        Timber.tag(TAG).i("card: denied=%b permanent=%b", denied, permanent)
        val action =
            if (permanent) {
                ShizukuIssues.Action(
                    context.getString(R.string.issue_local_network_open_settings),
                    PendingIntent.getActivity(
                        context,
                        REQUEST_APP_INFO,
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            } else {
                ShizukuIssues.Action(
                    context.getString(R.string.issue_local_network_allow),
                    PendingIntent.getActivity(
                        context,
                        REQUEST_ALLOW,
                        Intent(context, LocalNetworkConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }
        val text =
            when {
                permanent -> R.string.issue_local_network_settings_text
                denied -> R.string.issue_local_network_denied_text
                else -> R.string.issue_local_network_text
            }
        ShizukuIssues.report(
            context,
            ShizukuIssues.Issue(
                ShizukuIssues.KEY_LOCAL_NETWORK,
                ShizukuIssues.Severity.URGENT,
                context.getString(R.string.issue_local_network_title),
                context.getString(text),
                listOf(action, ShizukuIssues.openDoctorAction(context)),
            ),
        )
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
        ShizukuIssues.clear(context, ShizukuIssues.KEY_LOCAL_NETWORK)
    }

    private const val TAG = "LocalNetworkConsent"
    private const val PREFS = "local_network_consent"
    private const val DENIED = "denied"
    private const val PERMANENT = "permanent"
    private const val REQUEST_ALLOW = 21
    private const val REQUEST_APP_INFO = 22
}
