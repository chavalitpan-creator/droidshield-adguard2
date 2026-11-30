package th.droidshield.adguard

/** Static knowledge used by the detector. Everything here is local - the app has no internet permission. */
object Signatures {
    /** Package prefixes of well-known ad SDKs (activities/services with these names mean ads are being served). */
    val AD_PREFIXES = listOf(
        "com.google.android.gms.ads", "com.google.ads", "com.applovin", "com.unity3d.ads", "com.unity3d.services.ads",
        "com.ironsource", "com.vungle", "com.chartboost", "com.mbridge", "com.inmobi", "com.startapp", "com.adcolony",
        "com.mopub", "com.facebook.ads", "net.pubnative", "com.bytedance.sdk.openadsdk", "com.fyber", "com.tapjoy",
        "com.smaato", "com.amazon.device.ads", "com.yandex.mobile.ads", "com.my.target", "com.adjoe", "com.appnext",
        "com.ogury", "com.verizon.ads", "com.criteo", "com.pubmatic", "com.mintegral"
    )

    fun adSdkOf(className: String): String? = AD_PREFIXES.firstOrNull { className.startsWith(it) }

    private val SCARE = listOf(
        "virus", "infected", "malware", "trojan", "your phone", "battery", "clean now", "speed up", "overheat",
        "congratulations", "you won", "winner", "prize", "gift card", "free gift", "claim",
        "ไวรัส", "ติดไวรัส", "เครื่องร้อน", "แบตเตอรี่", "ถูกรางวัล", "ลุ้นรับ", "รับฟรี", "แจกฟรี", "คลิกเลย", "ล้างเครื่อง", "เพิ่มความเร็ว"
    )

    fun scareWord(vararg texts: String): String? {
        val t = texts.joinToString(" ").lowercase()
        return SCARE.firstOrNull { t.contains(it) }
    }

    val TRUSTED_INSTALLERS = setOf(
        "com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket", "com.xiaomi.mipicks",
        "com.heytap.market", "com.amazon.venezia", "com.oppo.market", "com.vivo.appstore"
    )

    /** Popular apps: never auto-flagged high when installed from a store; extra confirmation before removal. */
    val KNOWN: Map<String, String> = mapOf(
        "com.facebook.katana" to "Facebook", "com.facebook.orca" to "Messenger", "com.facebook.lite" to "Facebook Lite",
        "jp.naver.line.android" to "LINE", "com.whatsapp" to "WhatsApp", "com.instagram.android" to "Instagram",
        "org.telegram.messenger" to "Telegram", "com.google.android.youtube" to "YouTube",
        "com.zhiliaoapp.musically" to "TikTok", "com.twitter.android" to "X (Twitter)", "com.lazada.android" to "Lazada",
        "com.shopee.th" to "Shopee", "com.grabtaxi.passenger" to "Grab",
        "com.kasikorn.retail.mbanking.wap" to "K PLUS", "com.scb.phone" to "SCB EASY"
    )
}
