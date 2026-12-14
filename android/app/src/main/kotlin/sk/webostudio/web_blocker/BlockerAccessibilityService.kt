package sk.webostudio.web_blocker

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Blokuje aplikácie (podľa balíka v popredí) a stránky (podľa adresného riadku
 * podporovaných prehliadačov). Pri zablokovaní odíde z aplikácie/stránky
 * a zobrazí obrazovku s upozornením.
 */
class BlockerAccessibilityService : AccessibilityService() {

    companion object {
        /** Balík prehliadača -> ID políčka s adresou. */
        private val URL_BAR_IDS = mapOf(
            "com.android.chrome" to listOf("url_bar"),
            "com.chrome.beta" to listOf("url_bar"),
            "com.chrome.dev" to listOf("url_bar"),
            "com.brave.browser" to listOf("url_bar"),
            "com.microsoft.emmx" to listOf("url_bar"),
            "com.vivaldi.browser" to listOf("url_bar"),
            "com.kiwibrowser.browser" to listOf("url_bar"),
            "org.mozilla.firefox" to listOf("mozac_browser_toolbar_url_view", "url_bar_title"),
            "org.mozilla.firefox_beta" to listOf("mozac_browser_toolbar_url_view"),
            "org.mozilla.focus" to listOf("mozac_browser_toolbar_url_view", "display_url"),
            "com.sec.android.app.sbrowser" to listOf("location_bar_edit_text", "custom_tab_toolbar_url_bar_text"),
            "com.opera.browser" to listOf("url_field"),
            "com.opera.mini.native" to listOf("url_field"),
            "com.duckduckgo.mobile.android" to listOf("omnibarTextInput"),
            "com.mi.globalbrowser" to listOf("url"),
        )

        /** Systémové nastavenia a inštalátory, v ktorých sa dá WSGuard odinštalovať alebo vypnúť. */
        private val SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.samsung.android.packageinstaller",
            "com.samsung.accessibility",
            "com.android.vpndialogs",
            "com.miui.securitycenter",
            "com.coloros.safecenter",
            "com.oplus.safecenter",
            "com.huawei.systemmanager",
        )

        /** Akcie, ktoré by ochranu vyplí (SK, CZ, EN). */
        private val GUARD_KEYWORDS = listOf(
            "odinštal", "odinstal", "uninstall",
            "vynútiť", "vynutit", "force stop",
            "deaktiv", "deactivate",
            "správc", "spravce", "admin",
            "vypnúť", "vypnout", "turn off",
            "odpojiť", "odpojit", "disconnect",
            "zabudnúť", "forget",
            "vymazať", "clear storage", "clear data",
            "použiť wsguard", "použít wsguard", "use wsguard",
        )

        /**
         * Úryvky z nášho vlastného popisu služby prístupnosti a správcu zariadenia
         * (strings.xml, SK aj EN) – podľa nich spoznáme stránku WSGuard v nastaveniach.
         */
        private val PAGE_MARKERS = listOf(
            "wsguard zisťuje iba to",
            "wsguard only detects which app",
            "zabraňuje odinštalovaniu wsguard",
            "prevents wsguard from being uninstalled",
        )

        /** Tlačidlá "Zrušiť" v potvrdzovacích dialógoch (SK, CZ, EN). */
        private val CANCEL_LABELS = listOf("Zrušiť", "Zrušit", "Cancel")

        fun isEnabledInSettings(context: Context): Boolean {
            val expected = ComponentName(context, BlockerAccessibilityService::class.java).flattenToString()
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        A11yKeeper.watch(this)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        // Službu niekto vypína – ak je ochrana zamknutá a WSGuard má povolenie, zapne ju späť.
        val app = applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ A11yKeeper.ensure(app) }, 300)
        return super.onUnbind(intent)
    }

    private var lastBlockedUrl: String? = null
    private var lastBlockedAt = 0L

    /** Krátka pauza po zablokovaní, aby sa jedno otvorenie nespracovalo viackrát. */
    private var pausedUntil = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        val now = System.currentTimeMillis()
        if (now < pausedUntil) return

        // 0) Strážca: nepustí na obrazovky, kde sa dá WSGuard odinštalovať alebo vypnúť.
        if (pkg in SETTINGS_PACKAGES) {
            if (BlockStore.guardSettings(this)) guardSettings(now)
            return
        }

        if (!BlockStore.isAccessibilityEnabled(this)) return

        // 1) Zablokovaná aplikácia – stačí, že je v popredí.
        if (BlockStore.isAppBlocked(this, pkg)) {
            val foreground = rootInActiveWindow?.packageName?.toString()
            if (foreground == null || foreground == pkg) blockApp(pkg, now)
            return
        }

        // 2) Zablokovaná stránka v prehliadači.
        val ids = URL_BAR_IDS[pkg] ?: return
        val root = rootInActiveWindow ?: return
        val url = findUrl(root, pkg, ids) ?: return
        if (!BlockStore.isUrlBlocked(this, url)) return

        // Ochrana pred opakovaným spustením pri tej istej udalosti.
        if (url == lastBlockedUrl && now - lastBlockedAt < 3000) return
        lastBlockedUrl = url
        lastBlockedAt = now

        BlockStore.incrementBlocked(this)
        // Najprv prehliadač odíde zo stránky, až potom ukážeme upozornenie –
        // inak by systémové "Späť" zavrelo hneď aj obrazovku s upozornením.
        performGlobalAction(GLOBAL_ACTION_BACK)
        showBlocked(BlockedActivity.KIND_SITE, BlockStore.normalize(url) ?: url)
    }

    /**
     * Obrazovka nastavení je "o nás", ak obsahuje názov WSGuard a niektorú z akcií,
     * ktorými by sa ochrana dala obísť (odinštalovať, vynútiť zastavenie, deaktivovať…).
     * Bežný zoznam aplikácií alebo služieb tak zostáva prístupný.
     */
    private fun guardSettings(now: Long) {
        val root = rootInActiveWindow ?: return
        val texts = StringBuilder()
        collectText(root, texts, intArrayOf(400))
        val screen = texts.toString().lowercase()
        if (!screen.contains("wsguard")) return

        // Stránka WSGuard v Prístupnosti alebo v správcoch zariadenia obsahuje náš vlastný
        // popis – spoznáme ju hneď pri otvorení, ešte kým sa dá ťuknúť na prepínač.
        val ownPage = PAGE_MARKERS.any { screen.contains(it) }
        if (!ownPage && GUARD_KEYWORDS.none { screen.contains(it) }) return

        // Ak je otvorený potvrdzovací dialóg ("Vypnúť funkciu WSGuard?"), zrušíme ho –
        // inak by po návrate z plochy zostal otvorený a stačilo by ťuknúť na "Vypnúť".
        clickCancel(root)

        // Nastavenia hneď prekryjeme obrazovkou "WSGuard je chránený" (bez odbočky cez plochu –
        // tá by bola pomalšia a mohla by upozornenie prekryť). "Rozumiem" potom vedie na plochu.
        pausedUntil = now + 2500
        showBlocked(BlockedActivity.KIND_PROTECTED, "WSGuard", delayMs = 0)
    }

    /** Ťukne na "Zrušiť"/"Cancel" v potvrdzovacom dialógu, ak tam je. */
    private fun clickCancel(root: AccessibilityNodeInfo) {
        for (label in CANCEL_LABELS) {
            for (node in root.findAccessibilityNodeInfosByText(label)) {
                if (node.text?.toString()?.trim()?.equals(label, ignoreCase = true) != true) continue
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) target = target.parent
                if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            }
        }
    }

    private fun collectText(node: AccessibilityNodeInfo, out: StringBuilder, budget: IntArray) {
        if (budget[0]-- <= 0) return
        node.text?.let { out.append(it).append(' ') }
        node.contentDescription?.let { out.append(it).append(' ') }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectText(child, out, budget)
        }
    }

    private fun blockApp(pkg: String, now: Long) {
        pausedUntil = now + 1000
        BlockStore.incrementBlocked(this)
        performGlobalAction(GLOBAL_ACTION_HOME)
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
        showBlocked(BlockedActivity.KIND_APP, label)
    }

    private fun showBlocked(kind: String, name: String, delayMs: Long = 400) {
        val show = {
            startActivity(
                Intent(this, BlockedActivity::class.java)
                    .putExtra(BlockedActivity.EXTRA_KIND, kind)
                    .putExtra(BlockedActivity.EXTRA_URL, name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
        }
        if (delayMs <= 0) show() else handler.postDelayed(show, delayMs)
    }

    private val handler = Handler(Looper.getMainLooper())

    private fun findUrl(root: AccessibilityNodeInfo, pkg: String, ids: List<String>): String? {
        for (id in ids) {
            val nodes = root.findAccessibilityNodeInfosByViewId("$pkg:id/$id")
            for (node in nodes) {
                // Kým používateľ píše do adresného riadku, neblokujeme.
                if (node.isFocused) continue
                val text = node.text?.toString()?.trim()
                if (!text.isNullOrEmpty() && text.contains('.') && !text.contains(' ')) return text
            }
        }
        return null
    }

    override fun onInterrupt() {}
}
