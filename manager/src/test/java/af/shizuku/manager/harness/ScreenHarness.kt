package af.shizuku.manager.harness

import af.shizuku.core.ui.ThemeDelegateManager
import af.shizuku.manager.ShizukuApplication
import af.shizuku.manager.ShizukuSettings
import af.shizuku.manager.database.ActivityLogManager
import af.shizuku.manager.di.appModule
import af.shizuku.manager.utils.ActivityLogSettingsImpl
import af.shizuku.manager.utils.ShizukuStateMachine
import af.shizuku.manager.utils.ThemeDelegateImpl
import android.app.Application
import android.os.Looper
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** The parts of [ShizukuApplication]'s start-up a real screen needs, without its services and receivers. */
object ScreenHarness {
    fun start(): Application {
        val app = RuntimeEnvironment.getApplication()
        ShizukuApplication::class.java
            .getDeclaredField("appContext")
            .apply { isAccessible = true }
            .set(null, app)
        ShizukuSettings.initialize(app)
        stopKoin()
        startKoin {
            androidContext(app)
            modules(appModule)
        }
        ActivityLogManager.initialize(app, ActivityLogSettingsImpl())
        ThemeDelegateManager.setDelegate(ThemeDelegateImpl())
        ShizukuStateMachine.resetForTesting()
        return app
    }

    fun stop() {
        stopKoin()
        ShizukuStateMachine.resetForTesting()
    }

    fun settle(millis: Long = 1_000) = repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis / 5)) }
}
