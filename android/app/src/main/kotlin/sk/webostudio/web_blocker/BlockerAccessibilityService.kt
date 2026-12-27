package sk.webostudio.web_blocker

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
            "com.sec.android.app.sbrowser.beta" to listOf("location_bar_edit_text", "custom_tab_toolbar_url_bar_text"),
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

        /**
         * Časti ID, podľa ktorých spoznáme adresný riadok aj v prehliadači, ktorý nepoznáme
         * (alebo ktorý v aktualizácii premenoval svoje políčko).
         */
        private val URL_ID_HINTS = listOf("url", "location", "address", "omnibox", "omnibar")

        /** Ako dlho musia byť Reels/Shorts na obrazovke, kým ich zablokujeme. */
        private const val SECTION_CONFIRM_MS = 500L

        /** Návrat do zablokovanej časti do tohto času po zavretí upozornenia = bez ďalšieho upozornenia. */
        private const val QUICK_RETURN_MS = 2000L

        fun isEnabledInSettings(context: Context): Boolean {
            val expected = ComponentName(context, BlockerAccessibilityService::class.java).flattenToString()
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }

    /** Balíky prehliadačov – známe aj tie, ktoré systém hlási ako aplikácie na otváranie webu. */
    private var browsers: Set<String> = URL_BAR_IDS.keys

    override fun onServiceConnected() {
        super.onServiceConnected()
        A11yKeeper.watch(this)
        browsers = URL_BAR_IDS.keys + detectBrowsers()
        if (BlockStore.isAdultFilter(this)) AdultFilter.preload(this)
    }

    private fun detectBrowsers(): Set<String> = try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }
            .filter { it != packageName }
            .toSet()
    } catch (_: Exception) {
        emptySet()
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

        // 2) Zablokovaná časť aplikácie (Reels, Shorts, Spotlight…).
        val sections = BlockStore.activeSections(this, pkg)
        if (sections.isNotEmpty()) {
            val root = rootInActiveWindow ?: return
            if (root.packageName?.toString() != pkg) return
            for (key in sections) {
                val section = AppSections.get(key) ?: continue
                if (AppSections.isShowing(root, section)) return confirmSection(pkg, section)
            }
            return
        }

        // 3) Zablokovaná stránka v prehliadači.
        if (pkg !in browsers) return
        val root = rootInActiveWindow ?: return
        val url = findUrl(root, pkg) ?: return
        val kind = when {
            BlockStore.isUrlBlocked(this, url) -> BlockedActivity.KIND_SITE
            BlockStore.isAdultFilter(this) && AdultFilter.isAdultUrl(this, url) -> BlockedActivity.KIND_ADULT
            else -> return
        }

        // Ochrana pred opakovaným spustením pri tej istej udalosti.
        if (url == lastBlockedUrl && now - lastBlockedAt < 3000) return
        lastBlockedUrl = url
        lastBlockedAt = now

        BlockStore.incrementBlocked(this)
        // Najprv prehliadač odíde zo stránky, až potom ukážeme upozornenie –
        // inak by systémové "Späť" zavrelo hneď aj obrazovku s upozornením.
        performGlobalAction(GLOBAL_ACTION_BACK)
        showBlocked(kind, BlockStore.normalize(url) ?: url)
    }

    /** Časy, keď sa aplikácia hneď po zavretí upozornenia vrátila do zablokovanej časti. */
    private val quickReturns = ArrayDeque<Long>()

    /** Čaká sa na potvrdenie, že časť aplikácie je naozaj na obrazovke. */
    private var sectionPending = false

    /**
     * Reels/Shorts zablokujeme, až keď sú na obrazovke aj o pol sekundy. Pri návrate do aplikácie
     * (napr. po "Rozumiem") totiž aplikácia na okamih ukáže posledný obrázok, kým sa prepne –
     * bez tohto čakania by sa to zablokovalo znova a zacyklilo.
     */
    private fun confirmSection(pkg: String, section: AppSections.Section) {
        if (sectionPending) return
        sectionPending = true
        handler.postDelayed({
            sectionPending = false
            val now = System.currentTimeMillis()
            if (now < pausedUntil) return@postDelayed
            val root = rootInActiveWindow ?: return@postDelayed
            if (root.packageName?.toString() != pkg) return@postDelayed
            if (section.key !in BlockStore.activeSections(this, pkg)) return@postDelayed
            if (AppSections.isShowing(root, section)) blockSection(root, section, now)
        }, SECTION_CONFIRM_MS)
    }

    /**
     * Prepne aplikáciu na domovskú záložku (Instagram → Domov) a ukáže upozornenie.
     * Po "Rozumiem" je používateľ späť v aplikácii, už mimo Reels/Shorts.
     */
    private fun blockSection(root: AccessibilityNodeInfo, section: AppSections.Section, now: Long) {
        pausedUntil = now + 2000

        // Časť sa objavila hneď po zavretí upozornenia (aplikácia sa do nej vrátila sama, alebo
        // používateľ hneď ťukol znova) – upozornenie neukazujeme znova, len ho vrátime na Domov.
        // Tak nemôže vzniknúť nekonečný kolotoč upozornení.
        if (now - BlockedActivity.sectionClosedAt < QUICK_RETURN_MS) {
            quickReturns.addLast(now)
            while (quickReturns.isNotEmpty() && now - quickReturns.first() > 60_000) quickReturns.removeFirst()
            // Aplikácia sa z tejto časti opakovane nedá dostať – odídeme z nej úplne.
            if (quickReturns.size >= 3) {
                quickReturns.clear()
                performGlobalAction(GLOBAL_ACTION_HOME)
            } else if (!AppSections.goHome(root, section)) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
            return
        }

        BlockStore.incrementBlocked(this)
        // Upozornenie ukážeme až po prepnutí na Domov – aplikácia sa musí stihnúť prepnúť,
        // kým je ešte v popredí.
        if (AppSections.goHome(root, section)) {
            showBlocked(BlockedActivity.KIND_SECTION, section.name, delayMs = 700)
        } else {
            performGlobalAction(GLOBAL_ACTION_BACK)
            showBlocked(BlockedActivity.KIND_SECTION, section.name)
        }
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

    private fun findUrl(root: AccessibilityNodeInfo, pkg: String): String? {
        for (id in URL_BAR_IDS[pkg].orEmpty()) {
            val nodes = root.findAccessibilityNodeInfosByViewId("$pkg:id/$id")
            for (node in nodes) {
                // Kým používateľ píše do adresného riadku, neblokujeme.
                if (node.isFocused) continue
                urlText(node)?.let { return it }
            }
        }
        return findUrlByHint(root)
    }

    /**
     * Záloha: prejde horné vrstvy obrazovky a hľadá políčko, ktorého ID naznačuje adresný
     * riadok (…url…, …location…). Ide po vrstvách, takže lišta prehliadača príde na rad skôr
     * ako obsah stránky.
     */
    private fun findUrlByHint(root: AccessibilityNodeInfo): String? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var budget = 250
        while (queue.isNotEmpty() && budget-- > 0) {
            val node = queue.removeFirst()
            // Iba natívne prvky prehliadača ("balík:id/…") – nie prvky samotnej webovej stránky.
            val id = node.viewIdResourceName?.takeIf { it.contains(":id/") }?.substringAfter(":id/")?.lowercase()
            if (id != null && !node.isFocused && URL_ID_HINTS.any { id.contains(it) }) {
                urlText(node)?.let { return it }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    /** Text políčka, ak vyzerá ako adresa (doména s bodkou, bez medzier). */
    private fun urlText(node: AccessibilityNodeInfo): String? {
        for (raw in listOf(node.text, node.contentDescription)) {
            val text = raw?.toString()?.trim() ?: continue
            if (text.contains('.') && !text.contains(' ') && BlockStore.normalize(text) != null) return text
        }
        return null
    }

    override fun onInterrupt() {}
}
