# WSGuard – blokovanie stránok a aplikácií

Android aplikácia (Flutter), ktorá blokuje webové stránky, aplikácie a ich časti, napríklad
Instagram Reels. Funguje bez účtu a bez rootu, v slovenčine aj angličtine.

**[Stiahnuť WSGuard.apk](https://github.com/Stano154/WSGuard/releases/latest)** ·
[Návod na inštaláciu a používanie](NAVOD.md)

## Čo vie

- **Stránky a aplikácie** – vlastná adresa, aplikácia z telefónu alebo obľúbené služby jedným klepnutím.
- **Iba časti aplikácií** – Instagram Reels, YouTube Shorts, Facebook Reels, Snapchat Spotlight.
  Zvyšok aplikácie funguje ďalej a WSGuard ťa vráti na jej domovskú obrazovku.
- **Obsah pre dospelých** – jeden vypínač, stránky netreba pridávať ručne.
- **Časové blokovanie** – 1 hodina, 1 deň, 1 týždeň alebo vlastný čas. Do 10 minút sa dá zrušiť,
  potom už iba predĺžiť. Posunutie hodín v telefóne ho neskráti.
- **Dočasné odblokovanie** – krátka výnimka počas časového blokovania s denným limitom.
- **Zoznamy** – skupiny stránok a aplikácií, ktoré zablokuješ naraz.
- **Zabezpečenie** – zámok heslom a ochrana proti odinštalovaniu.

## Dva spôsoby blokovania

| | **Stránky v celom zariadení** (lokálna VPN) | **Aplikácie a prehliadače** (prístupnosť) |
|---|---|---|
| Kde funguje | všetky prehliadače aj aplikácie | aplikácie + Chrome, Firefox, Samsung Internet, Edge, Brave, Opera, DuckDuckGo… |
| Čo blokuje | celé domény (+ subdomény) | aplikácie, ich časti, domény aj konkrétne cesty (`youtube.com/shorts`) |
| Čo uvidí používateľ | stránka sa nenačíta (chyba DNS) | obrazovka „Aplikácia/Stránka je zablokovaná“ |
| Obmedzenie | nemôže bežať súčasne s inou VPN | treba povoliť v nastaveniach Prístupnosti |

Oba spôsoby môžu bežať naraz.

### Ako funguje VPN režim

`BlockerVpnService` nastaví systému falošný DNS server `10.111.222.2` a do tunela smeruje
**iba** premávku naň. DNS dotazy na zablokované domény dostanú odpoveď `NXDOMAIN`,
ostatné sa prepošlú na verejný DNS server. Ostatná premávka cez tunel nejde a WSGuard
nemá vlastný server, na ktorý by niečo posielal.

| | DNS server |
|---|---|
| bežne | `1.1.1.1` (záloha `8.8.8.8`) |
| so zapnutým filtrom pre dospelých | Cloudflare pre rodiny `1.1.1.3` (záloha `1.0.0.3`) |

Prehliadač aj Android si môžu DNS odpoveď chvíľu pamätať, preto môže blokovanie práve otvorenej
stránky začať platiť s malým oneskorením.

### Ako funguje filter obsahu pre dospelých

Stránka sa zablokuje, ak:

1. je vo vstavanom zozname (vyše 47 000 domén vrátane subdomén),
2. má v adrese jednoznačné kľúčové slovo alebo koncovku `.xxx`, `.sex`, `.porn`, `.adult`,
3. ju pri VPN režime odmietne rodinný DNS server Cloudflare.

Filter sa dá zapnúť natrvalo alebo na čas. Po skončení času sa vráti do stavu, v akom bol predtým.
Žiadny filter nie je na 100 % – obísť sa dá napríklad inou VPN alebo vlastným „zabezpečeným DNS“
v prehliadači.

### Ako funguje blokovanie častí aplikácií

Služba prístupnosti ich spozná podľa prvkov na obrazovke (`AppSections.kt`). Ak sa po aktualizácii
niektorej aplikácie zmení jej vzhľad, môže byť potrebné značky doplniť.

## Štruktúra

```
lib/
  main.dart            – téma, jazyk, zámok heslom
  home_page.dart       – hlavná obrazovka
  blocked_list.dart    – zoznam „Čo blokujem“ (filtre, vypínače, stav)
  lists_section.dart   – sekcia „Zoznamy“ (skupiny stránok a aplikácií)
  list_edit_page.dart  – vytvorenie/úprava zoznamu, šablóny
  rule_card.dart       – karta položky (vypínač, časové blokovanie, odblokovanie na N min)
  timer_picker.dart    – výber dĺžky časového blokovania (dá sa iba predĺžiť)
  add_site_sheet.dart  – pridanie stránky, aplikácie alebo jej časti + obľúbené
  settings_page.dart   – nastavenia (téma, jazyk, filter pre dospelých, heslo)
  lock_screen.dart     – zamykacia obrazovka a dialógy hesla
  app_settings.dart    – uloženie nastavení, hash hesla
  l10n.dart            – všetky texty SK/EN
  known_services.dart  – známe služby a časti aplikácií (doména, farba, balíky)
  blocker_api.dart     – MethodChannel most na natívnu časť
android/app/src/main/
  assets/adult_domains.txt        – vstavaný zoznam stránok pre dospelých
  kotlin/sk/webostudio/web_blocker/
    MainActivity.kt                 – MethodChannel, povolenie VPN
    BlockStore.kt                   – pravidlá, časovače, porovnávanie domén
    BlockerVpnService.kt            – DNS filter cez VpnService
    BlockerAccessibilityService.kt  – sledovanie adresného riadku a aplikácií
    AppSections.kt                  – rozpoznanie častí aplikácií (Reels, Shorts…)
    AdultFilter.kt                  – filter obsahu pre dospelých
    BlockedActivity.kt              – obrazovka „Stránka je zablokovaná“
    BootReceiver.kt                 – obnovenie VPN a budíkov po reštarte
    TimerReceiver.kt                – koniec časového blokovania (bez upozornení)
    ClockReceiver.kt                – zachytenie posunu hodín (dôveryhodný čas v BlockStore)
    GuardAdminReceiver.kt           – správca zariadenia (ochrana proti odinštalovaniu)
tool/
  adult_list.dart      – vygenerovanie zoznamu stránok pre dospelých
  icons/               – vygenerovanie ikon
```

## Vývoj

```
flutter run
flutter test
flutter build apk --release
```

Ak Gradle na Windows hlási `Unable to establish loopback connection`, nastav pred buildom
(PowerShell):

```
$env:JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=$PWD\.gradle-tmp"
```

### Aktualizácia zoznamu stránok pre dospelých

Stiahni [zdrojový zoznam](https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts)
a spusti:

```
dart run tool/adult_list.dart <stiahnutý súbor>
```

### Ikona

Zdroj je `assets/branding/wsguard_source.webp`. Po jeho výmene ikony pre Android
(adaptívna aj klasická), iOS a Google Play (`assets/branding/wsguard_playstore.png`) znovu vygeneruješ:

```
cd tool/icons
dart run bin/generate.dart
```

## iOS

Zatiaľ nie je podporované – rozhranie je pripravené, natívne blokovanie chýba. Použilo by sa
**Screen Time API** (`FamilyControls` + `ManagedSettings`), ktoré vyžaduje Mac s Xcode,
Apple Developer účet a schválenie oprávnenia *Family Controls* od Apple.

## Zdroje

Zoznam stránok pre dospelých vychádza z projektu
[StevenBlack/hosts](https://github.com/StevenBlack/hosts) (licencia MIT) –
pozri [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
