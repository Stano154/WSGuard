package sk.webostudio.web_blocker

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Časti aplikácií, ktoré sa dajú blokovať samostatne (Reels, Shorts, Spotlight…).
 * V zozname aplikácií sú uložené ako "<balík>#<časť>", takže pre ne funguje všetko ako pre
 * aplikácie – vypínač, časové blokovanie, dočasné odblokovanie aj zoznamy.
 *
 * Rozpoznávajú sa podľa toho, čo služba prístupnosti vidí na obrazovke: ID prvkov prehrávača
 * alebo vybraná záložka v spodnej lište. Keď aplikácia v aktualizácii zmení vzhľad,
 * treba tieto značky doplniť.
 */
object AppSections {

    class Section(
        val key: String,
        val pkg: String,
        /** Názov na obrazovke s upozornením. */
        val name: String,
        /** ID prvkov, ktoré sú na obrazovke iba v tejto časti (bez "balík:id/"). */
        val viewIds: List<String> = emptyList(),
        /** Názvy záložiek v spodnej lište – blokuje sa, keď je záložka vybraná. */
        val selectedTabs: List<String> = emptyList(),
        /** Webová podoba tejto časti (blokuje sa v prehliadačoch). */
        val webPaths: List<String> = emptyList(),
        /** ID domovskej záložky, na ktorú WSGuard ťukne namiesto "Späť". */
        val homeTabIds: List<String> = emptyList(),
        /** ID spodnej lišty, ktorej prvá položka je domovská stránka. */
        val homeTabBar: String? = null,
    )

    val ALL = listOf(
        Section(
            key = "com.instagram.android#reels",
            pkg = "com.instagram.android",
            name = "Instagram Reels",
            viewIds = listOf("clips_viewer_view_pager", "clips_viewer_container"),
            selectedTabs = listOf("Reels"),
            webPaths = listOf("instagram.com/reels", "instagram.com/reel"),
            homeTabIds = listOf("feed_tab"),
        ),
        Section(
            key = "com.google.android.youtube#shorts",
            pkg = "com.google.android.youtube",
            name = "YouTube Shorts",
            viewIds = listOf("reel_recycler", "reel_player_page_container", "reel_watch_player"),
            selectedTabs = listOf("Shorts"),
            webPaths = listOf("youtube.com/shorts"),
            homeTabBar = "pivot_bar",
        ),
        Section(
            key = "com.facebook.katana#reels",
            pkg = "com.facebook.katana",
            name = "Facebook Reels",
            selectedTabs = listOf("Reels"),
            webPaths = listOf("facebook.com/reel", "facebook.com/reels"),
        ),
        Section(
            key = "com.snapchat.android#spotlight",
            pkg = "com.snapchat.android",
            name = "Snapchat Spotlight",
            // Snapchat pri záložkách nehlási "vybraná", preto rozhoduje samotný prehrávač.
            viewIds = listOf("spotlight_container"),
            selectedTabs = listOf("Spotlight"),
            webPaths = listOf("snapchat.com/spotlight"),
            // Snapchat sa otvára na fotoaparáte – to je jeho domovská obrazovka.
            homeTabIds = listOf("ngs_camera_icon_container"),
        ),
    )

    private val byKey = ALL.associateBy { it.key }

    fun get(key: String) = byKey[key]

    /** Webové cesty zablokovaných častí (pre porovnávanie adries v prehliadači). */
    fun webPaths(activeApps: Set<String>): List<String> =
        activeApps.mapNotNull { byKey[it] }.flatMap { it.webPaths }

    /** Je práve na obrazovke táto časť aplikácie? */
    fun isShowing(root: AccessibilityNodeInfo, section: Section): Boolean {
        val screen = Rect().also { root.getBoundsInScreen(it) }
        for (id in section.viewIds) {
            val nodes = root.findAccessibilityNodeInfosByViewId("${section.pkg}:id/$id")
            // Prehrávač musí byť naozaj vidieť a zaberať veľkú časť obrazovky – nie zvyšok
            // skrytej záložky, ktorý aplikácia drží v pamäti.
            if (nodes.any { it.isVisibleToUser && coversScreen(it, screen) }) return true
        }
        for (tab in section.selectedTabs) {
            for (node in root.findAccessibilityNodeInfosByText(tab)) {
                // Aplikácie držia v pamäti aj skryté obrazovky – rátajú sa len prvky, ktoré sú vidieť.
                if (!node.isVisibleToUser) continue
                val label = (node.contentDescription ?: node.text)?.toString()?.trim() ?: continue
                if (!label.equals(tab, ignoreCase = true) && !label.startsWith("$tab,", ignoreCase = true)) continue
                if (node.isSelected || node.parent?.isSelected == true) return true
            }
        }
        return false
    }

    private fun coversScreen(node: AccessibilityNodeInfo, screen: Rect): Boolean {
        val r = Rect().also { node.getBoundsInScreen(it) }
        if (!r.intersect(screen)) return false
        return r.height() >= screen.height() * 0.4 && r.width() >= screen.width() * 0.6
    }

    /**
     * Odíde z tejto časti na domovskú záložku aplikácie (Instagram → Domov, YouTube → Domov).
     * Vráti false, ak záložka nie je na obrazovke – vtedy treba použiť systémové "Späť".
     */
    fun goHome(root: AccessibilityNodeInfo, section: Section): Boolean {
        for (id in section.homeTabIds) {
            for (node in root.findAccessibilityNodeInfosByViewId("${section.pkg}:id/$id")) {
                if (node.isVisibleToUser && click(node)) return true
            }
        }
        val barId = section.homeTabBar ?: return false
        for (bar in root.findAccessibilityNodeInfosByViewId("${section.pkg}:id/$barId")) {
            if (!bar.isVisibleToUser) continue
            // Prvé klikateľné tlačidlo v spodnej lište je domovská stránka.
            val home = firstClickable(bar) ?: continue
            if (home.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        return false
    }

    private fun firstClickable(parent: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        for (i in 0 until parent.childCount) parent.getChild(i)?.let { queue.add(it) }
        var budget = 40
        while (queue.isNotEmpty() && budget-- > 0) {
            val node = queue.removeFirst()
            if (node.isClickable && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private fun click(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }
}
