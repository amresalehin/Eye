package com.amresalehin.emregallery.browser.adblock



data class ShieldsStats(
    val totalBlocked: Int = 0,
    val blockedByHost: Map<String, Int> = emptyMap(),
    val recentBlockedByHost: Map<String, List<String>> = emptyMap(),
    val ruleCount: Int = 0,
    val nativeEngineActive: Boolean = false
)

data class ShieldsFilterListDescriptor(
    val id: String,
    val title: String,
    val description: String
)

/** Bundled filter list descriptors, host/path blocklists, tracking params, and cosmetic CSS rules. */
internal object AdBlockRuleCatalog {

    val AVAILABLE_FILTER_LISTS = listOf(
        ShieldsFilterListDescriptor(
            id = "easylist",
            title = "EasyList",
            description = "Primary filter list blocking display ads, banners, and pop-ups"
        ),
        ShieldsFilterListDescriptor(
            id = "easyprivacy",
            title = "EasyPrivacy",
            description = "Blocks web analytics, telemetry beacons, and cross-site trackers"
        ),
        ShieldsFilterListDescriptor(
            id = "brave_specific",
            title = "Emre Shields & Unbreak",
            description = "Emre mobile rules and anti-breakage exceptions"
        ),
        ShieldsFilterListDescriptor(
            id = "ublock_filters",
            title = "uBlock Origin Filters",
            description = "uBlock ads, privacy, badware, and quick-fix rules"
        ),
        ShieldsFilterListDescriptor(
            id = "cookie_notices",
            title = "EasyList Cookie Notices",
            description = "Blocks CMP scripts and hides intrusive GDPR/cookie consent banners"
        ),
        ShieldsFilterListDescriptor(
            id = "social_trackers",
            title = "Fanboy's Social & Login Widgets",
            description = "Blocks embedded social trackers, pixels, and third-party login pop-ups"
        ),
        ShieldsFilterListDescriptor(
            id = "annoyances",
            title = "Fanboy's Mobile Notifications",
            description = "Hides newsletter overlays, app-install banners, and chat widgets"
        )
    )

    val PRIMARY_LIST_ASSETS = linkedMapOf(
        "easylist" to "adblock/easylist.txt.gz",
        "easyprivacy" to "adblock/easyprivacy.txt.gz",
        "brave_specific" to "adblock/brave_specific.txt.gz",
        "ublock_filters" to "adblock/ublock_filters.txt.gz"
    )

    // Curated high-impact ad and tracking hostnames (fast fallback while native engine warms up
    // or in JVM unit tests without libemre_adblock.so)
    val AD_HOST_EXACT = setOf(
        "googleadservices.com",
        "googlesyndication.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "partner.googleadservices.com",
        "doubleclick.net",
        "ad.doubleclick.net",
        "stats.g.doubleclick.net",
        "google-analytics.com",
        "analytics.google.com",
        "www.google-analytics.com",
        "ssl.google-analytics.com",
        "criteo.com",
        "static.criteo.net",
        "bidder.criteo.com",
        "taboola.com",
        "cdn.taboola.com",
        "outbrain.com",
        "widgets.outbrain.com",
        "adnxs.com",
        "ib.adnxs.com",
        "appnexus.com",
        "rubiconproject.com",
        "optimized-by.rubiconproject.com",
        "fastlane.rubiconproject.com",
        "pubmatic.com",
        "ads.pubmatic.com",
        "openx.net",
        "casalemedia.com",
        "smartadserver.com",
        "amazon-adsystem.com",
        "aax.amazon-adsystem.com",
        "media.net",
        "contextual.media.net",
        "moatads.com",
        "adroll.com",
        "d.adroll.com",
        "sovrn.com",
        "revcontent.com",
        "mgid.com",
        "bidswitch.net",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "main.exoclick.com",
        "trafficjunky.net",
        "juicyads.com",
        "zergnet.com",
        "infolinks.com",
        "chitika.com",
        "adcolony.com",
        "unityads.unity3d.com",
        "vungle.com",
        "chartboost.com",
        "ironsrc.com",
        "inmobi.com",
        "hotjar.com",
        "static.hotjar.com",
        "script.hotjar.com",
        "clarity.ms",
        "www.clarity.ms",
        "b.clarity.ms",
        "scorecardresearch.com",
        "b.scorecardresearch.com",
        "sb.scorecardresearch.com",
        "statcounter.com",
        "quantserve.com",
        "pixel.quantserve.com",
        "mixpanel.com",
        "api.mixpanel.com",
        "segment.io",
        "api.segment.io",
        "amplitude.com",
        "api.amplitude.com",
        "branch.io",
        "app.link",
        "appsflyer.com",
        "adjust.com",
        "stats.wp.com",
        "pixel.wp.com"
    )

    val AD_DOMAIN_SUFFIXES = listOf(
        "doubleclick.net",
        "googleadservices.com",
        "googlesyndication.com",
        "google-analytics.com",
        "criteo.com",
        "taboola.com",
        "outbrain.com",
        "adnxs.com",
        "rubiconproject.com",
        "pubmatic.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "trafficjunky.net",
        "moatads.com",
        "clarity.ms",
        "hotjar.com",
        "scorecardresearch.com"
    )

    val AD_PATH_PATTERNS = listOf(
        "/pagead/",
        "/adserver/",
        "/ad_banner",
        "/banner-ad",
        "/popunder",
        "/popup-ad",
        "/track/pixel",
        "/telemetry/pixel",
        "/beacon/event"
    )

    // CMP cookie consent notice providers blocked when blockCookieConsentNotices is enabled
    val COOKIE_CONSENT_HOSTS = listOf(
        "cdn.cookielaw.org",
        "geolocation.onetrust.com",
        "consent.cookiebot.com",
        "consentcdn.cookiebot.com",
        "quantcast.mgr.consensu.org",
        "cmp.quantcast.com",
        "consent.trustarc.com",
        "sdk.privacy-center.org",
        "cdn.privacy-mgmt.com",
        "cmp.osano.com",
        "cdn.iubenda.com",
        "app.usercentrics.eu",
        "cdn-cookieyes.com"
    )

    // Embedded social trackers & third-party login popups blocked when blockSocialTrackers is enabled
    val SOCIAL_TRACKER_PATTERNS = listOf(
        "facebook.com/tr",
        "connect.facebook.net/en_us/fbevents.js",
        "connect.facebook.net/signals/",
        "platform.twitter.com/widgets.js",
        "analytics.twitter.com",
        "ads-twitter.com",
        "snap.licdn.com/li.lms-analytics/",
        "px.ads.linkedin.com",
        "analytics.tiktok.com",
        "ads.tiktok.com",
        "tr.snapchat.com",
        "sc-static.net/scevent.min.js",
        "accounts.google.com/gsi/client",
        "accounts.google.com/gsi/iframe"
    )

    // Aggressive mode first-party tracker subdomain prefixes
    val AGGRESSIVE_TRACKER_PREFIXES = listOf(
        "ads.", "ad.", "adserver.", "adservice.", "track.", "tracker.",
        "tracking.", "metrics.", "telemetry.", "pixel.", "beacon.",
        "analytics.", "collect.", "events."
    )

    // Brave Query Filter: tracking query parameters stripped on navigation
    val TRACKING_QUERY_PARAMS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "utm_id", "utm_cid", "utm_reader", "utm_name", "utm_pubreferrer",
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "yclid", "msclkid",
        "twclid", "ttclid", "li_fat_id", "igshid", "igsh", "si",
        "mc_cid", "mc_eid", "mkt_tok", "_hsenc", "_hsmi", "hsctatracking",
        "vero_id", "vero_conv", "oly_enc_id", "oly_anon_id", "s_cid",
        "ref_src", "ref_url", "spm", "wickedid", "rb_clickid", "ef_id"
    )

    val EMPTY_BYTES = ByteArray(0)

    const val SWITCH_TO_APP_COSMETIC_CSS =
        ".smartbanner,.smart-app-banner,[id*='app-banner'],[class*='app-banner']," +
        "[data-testid='open-in-app-banner'],shreddit-experience-tree,xpromo-app-selector," +
        ".OpenInAppButton,[class*='openInApp'],[class*='open-in-app']{display:none!important;}"

    const val COOKIE_CONSENT_COSMETIC_CSS =
        "#onetrust-banner-sdk,#onetrust-consent-sdk,#CybotCookiebotDialog,.qc-cmp2-container," +
        "#truste-consent-track,.didomi-popup-container,[id*='cookie-banner'],[class*='cookie-banner']," +
        "[id*='cookie-consent'],[class*='cookie-consent'],[aria-label*='cookie' i][role='dialog']{display:none!important;}"

    const val BUILTIN_COOKIE_NOTICE_RULES =
        "! Brave EasyList Cookie Notices\n" +
        "||cdn.cookielaw.org^\n" +
        "||consent.cookiebot.com^\n" +
        "||quantcast.mgr.consensu.org^\n" +
        "||consent.trustarc.com^\n" +
        "||sdk.privacy-center.org^\n" +
        "||cdn.privacy-mgmt.com^\n" +
        "||cmp.osano.com^\n" +
        "##.qc-cmp2-container\n" +
        "###onetrust-banner-sdk\n" +
        "###CybotCookiebotDialog\n"

    const val BUILTIN_SOCIAL_TRACKER_RULES =
        "! Brave Fanboy Social & Login Widgets\n" +
        "||connect.facebook.net/en_US/fbevents.js^\n" +
        "||platform.twitter.com/widgets.js^\n" +
        "||snap.licdn.com/li.lms-analytics/^\n" +
        "||analytics.tiktok.com^\n" +
        "||accounts.google.com/gsi/client^\n"

    const val BUILTIN_ANNOYANCE_RULES =
        "! Brave Fanboy Mobile Annoyances\n" +
        "##.smartbanner\n" +
        "##[id*='newsletter-popup']\n" +
        "##[class*='newsletter-modal']\n"
}
