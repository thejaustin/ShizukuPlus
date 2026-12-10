package af.shizuku.manager.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import androidx.annotation.StyleRes;
import androidx.core.graphics.ColorUtils;
import af.shizuku.manager.R;
import af.shizuku.manager.ShizukuSettings;
import af.shizuku.manager.utils.EnvironmentUtils;
import rikka.core.util.ResourceUtils;

public class ThemeHelper {

    private static final String THEME_DEFAULT = "DEFAULT";
    private static final String THEME_BLACK = "BLACK";
    private static final String THEME_BLACK_PLUS = "BLACK_PLUS";

    public static boolean isBlackNightTheme(Context context) {
        return ShizukuSettings.getPreferences().getBoolean(ShizukuSettings.Keys.KEY_BLACK_NIGHT_THEME, EnvironmentUtils.isWatch());
    }

    public static boolean isUsingSystemColor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        android.content.SharedPreferences prefs = ShizukuSettings.getPreferences();
        if (!prefs.contains(ShizukuSettings.Keys.KEY_USE_SYSTEM_COLOR)) {
            // Installs that predate the Shizuku palette keep the phone's colours; new installs start
            // on the Shizuku palette (onboarding offers the phone's colours as a choice).
            prefs.edit().putBoolean(ShizukuSettings.Keys.KEY_USE_SYSTEM_COLOR, ShizukuSettings.isReturningUser()).apply();
        }
        return prefs.getBoolean(ShizukuSettings.Keys.KEY_USE_SYSTEM_COLOR, false);
    }

    public static String getTheme(Context context) {
        if ((isBlackNightTheme(context) || ShizukuSettings.isAmoledPlusEnabled())
                && ResourceUtils.isNightMode(context.getResources().getConfiguration())) {
            return ShizukuSettings.isAmoledPlusEnabled() ? THEME_BLACK_PLUS : THEME_BLACK;
        }

        return ShizukuSettings.getPreferences().getString(ShizukuSettings.Keys.KEY_LIGHT_THEME, THEME_DEFAULT);
    }

    @StyleRes
    public static int getThemeStyleRes(Context context) {
        switch (getTheme(context)) {
            case THEME_BLACK_PLUS:
                return R.style.ThemeOverlay_Black_Plus;
            case THEME_BLACK:
                return R.style.ThemeOverlay_Black;
            case THEME_DEFAULT:
            default:
                return R.style.ThemeOverlay;
        }
    }

    public static int resolveColor(Context context, int color) {
        TypedValue typedValue = new TypedValue();
        context.getTheme().resolveAttribute(color, typedValue, true);
        return typedValue.data;
    }
}
