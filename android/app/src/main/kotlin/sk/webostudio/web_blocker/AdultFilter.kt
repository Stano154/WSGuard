package sk.webostudio.web_blocker

import android.content.Context
import android.util.Log

/**
 * Filter obsahu pre dospelých. Stránka sa zablokuje, ak:
 *  1. je vo vstavanom zozname (assets/adult_domains.txt, vrátane subdomén),
 *  2. jej adresa obsahuje jednoznačné kľúčové slovo (porn, xxx, hentai…),
 *  3. má doménu .xxx / .sex / .porn / .adult.
 * Pri VPN sa navyše ostatné dotazy posielajú na rodinný DNS Cloudflare (1.1.1.3),
 * ktorý pozná milióny ďalších stránok pre dospelých.
 */
object AdultFilter {
    private const val TAG = "AdultFilter"
    private const val ASSET = "adult_domains.txt"

    /** Rodinný DNS Cloudflare – blokuje malvér a obsah pre dospelých (zadarmo, bez registrácie). */
    val FAMILY_DNS = listOf("1.1.1.3", "1.0.0.3")

    private val ADULT_TLDS = setOf("xxx", "sex", "porn", "adult")

    /** Slová, ktoré v názve stránky takmer vždy znamenajú obsah pre dospelých. */
    private val STRONG = listOf(
        "porn", "xxx", "hentai", "xvideo", "xnxx", "xhamster", "redtube", "youporn", "brazzers",
        "chaturbate", "stripchat", "bongacams", "livejasmin", "camsoda", "rule34", "spankbang",
        "onlyfans", "fansly", "nsfw", "motherless", "fapello",
    )

    /** Slová, ktoré môžu byť aj súčasťou bežných slov – preto majú výnimky nižšie. */
    private val WEAK = listOf("sex", "milf", "erotic", "erotik", "fetish", "bdsm", "nude", "camgirl")

    /** Ak časť domény obsahuje niektoré z týchto slov, kľúčové slovo sa ignoruje (napr. essex.ac.uk). */
    private val EXCEPTIONS = listOf(
        "xxxlutz", "essex", "sussex", "wessex", "middlesex", "sexual", "sexton", "sextant",
        "sextet", "unisex", "sexta", "sexto", "sexuol", "milford", "nudel", "pornic",
    )

    /** Kľúčové slová v ceste adresy (iba režim prístupnosti, ktorý vidí celú adresu). */
    private val PATH_WORDS = listOf("porn", "hentai", "nsfw")

    @Volatile
    private var hashes: LongArray? = null

    @Volatile
    private var loading = false

    fun isEnabled(context: Context) = BlockStore.isAdultFilter(context)

    /** Načíta zoznam na pozadí, aby prvé overenie nečakalo. */
    fun preload(context: Context) {
        if (hashes != null || loading) return
        loading = true
        val app = context.applicationContext
        Thread({ ensureLoaded(app) }, "adult-list").start()
    }

    @Synchronized
    private fun ensureLoaded(context: Context): LongArray {
        hashes?.let { return it }
        val started = System.currentTimeMillis()
        val list = ArrayList<Long>(50_000)
        try {
            context.assets.open(ASSET).bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.isEmpty() || line[0] == '#') continue
                    list.add(fnv(line))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Zoznam sa nepodarilo načítať", e)
        }
        val result = list.toLongArray().also { it.sort() }
        hashes = result
        loading = false
        Log.d(TAG, "Načítaných ${result.size} domén za ${System.currentTimeMillis() - started} ms")
        return result
    }

    /**
     * Je doména stránkou pre dospelých? [wait] = počkať na načítanie zoznamu (vlákna VPN);
     * bez čakania (hlavné vlákno) sa dovtedy použijú iba kľúčové slová.
     */
    fun isAdultHost(context: Context, rawHost: String, wait: Boolean): Boolean {
        val host = rawHost.lowercase().trimEnd('.').removePrefix("www.")
        if (host.isEmpty()) return false
        if (host.substringAfterLast('.') in ADULT_TLDS) return true
        if (hostHasKeyword(host)) return true

        val set = hashes ?: if (wait) ensureLoaded(context) else {
            preload(context)
            return false
        }
        // Doména aj všetky nadradené domény (a.b.priklad.sk -> b.priklad.sk -> priklad.sk).
        var s = host
        while (s.contains('.')) {
            if (set.binarySearch(fnv(s)) >= 0) return true
            s = s.substringAfter('.')
        }
        return false
    }

    /** Celá adresa z prehliadača (režim prístupnosti) – doména aj cesta. */
    fun isAdultUrl(context: Context, url: String): Boolean {
        val target = BlockStore.normalize(url) ?: return false
        val host = target.substringBefore('/')
        if (isAdultHost(context, host, wait = false)) return true
        val path = target.substringAfter('/', "")
        return path.isNotEmpty() && PATH_WORDS.any { path.contains(it) }
    }

    private fun hostHasKeyword(host: String): Boolean {
        // Posledná časť je koncovka (.sk, .com) – tú nekontrolujeme.
        val labels = host.split('.').dropLast(1)
        for (label in labels) {
            // Výnimky (essex, unisex…) z textu vystrihneme – zvyšok sa kontroluje ďalej,
            // takže napr. "essexporn" sa zablokuje, ale "essex" nie.
            val rest = EXCEPTIONS.fold(label) { acc, ex -> acc.replace(ex, " ") }
            if (STRONG.any { rest.contains(it) } || WEAK.any { rest.contains(it) }) return true
        }
        return false
    }

    /** 64-bitový FNV-1a – stačí na porovnanie domén bez držania všetkých textov v pamäti. */
    private fun fnv(s: String): Long {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (c in s) {
            h = h xor c.code.toLong()
            h *= 0x100000001b3L
        }
        return h
    }
}
