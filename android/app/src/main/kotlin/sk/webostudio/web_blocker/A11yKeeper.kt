package sk.webostudio.web_blocker

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log

/**
 * Poistka: ak niekto počas časového blokovania (alebo so zapnutou ochranou proti
 * odinštalovaniu) vypne službu prístupnosti WSGuard, hneď ju zapne späť.
 *
 * Funguje iba vtedy, keď má WSGuard systémové povolenie WRITE_SECURE_SETTINGS.
 * Bežná aplikácia ho dostať nemôže – udeľuje sa jednorazovo z počítača:
 *   adb shell pm grant sk.webostudio.web_blocker android.permission.WRITE_SECURE_SETTINGS
 * Bez neho sa nič nedeje (ostáva len strážca nastavení).
 */
object A11yKeeper {
    private const val TAG = "A11yKeeper"

    @Volatile
    private var observer: ContentObserver? = null

    /** Má WSGuard povolenie zapínať službu prístupnosti sám? */
    fun canRestore(context: Context) =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    /** Má sa služba udržiavať zapnutá? Len ak ju používateľ používa a ochrana je zamknutá. */
    private fun shouldKeep(context: Context) =
        BlockStore.isAccessibilityEnabled(context) &&
            (BlockStore.isLocked(context) || BlockStore.isUninstallProtection(context))

    /** Ak bola služba vypnutá a nemala byť, zapne ju späť. */
    fun ensure(context: Context) {
        if (!canRestore(context) || !shouldKeep(context)) return
        if (BlockerAccessibilityService.isEnabledInSettings(context)) return
        val resolver = context.contentResolver
        val ours = ComponentName(context, BlockerAccessibilityService::class.java).flattenToString()
        try {
            val current = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty()
            val updated = if (current.isBlank()) ours else "$current:$ours"
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated)
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(TAG, "Služba prístupnosti bola vypnutá počas zámku – zapnutá späť")
        } catch (e: SecurityException) {
            Log.w(TAG, "Chýba povolenie WRITE_SECURE_SETTINGS", e)
        }
    }

    /** Sleduje zmeny zoznamu zapnutých služieb prístupnosti (stačí raz za beh procesu). */
    fun watch(context: Context) {
        val app = context.applicationContext
        ensure(app)
        if (observer != null) return
        synchronized(this) {
            if (observer != null) return
            val handler = Handler(Looper.getMainLooper())
            val obs = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) = ensure(app)
            }
            val resolver = app.contentResolver
            resolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, obs,
            )
            resolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED), false, obs,
            )
            observer = obs
        }
    }
}
