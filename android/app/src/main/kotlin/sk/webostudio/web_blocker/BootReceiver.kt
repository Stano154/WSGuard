package sk.webostudio.web_blocker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

/** Po reštarte telefónu (alebo aktualizácii WSGuard) znovu zapne VPN, ak bola zapnutá. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        // Po reštarte sa budíky zmažú – naplánujeme koniec časových blokovaní znova.
        BlockStore.housekeeping(context)
        TimerReceiver.scheduleNext(context)
        A11yKeeper.ensure(context)
        if (BlockStore.isVpnEnabled(context) && VpnService.prepare(context) == null) {
            BlockerVpnService.start(context)
        }
    }
}
