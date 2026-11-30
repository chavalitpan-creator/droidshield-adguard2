package th.droidshield.adguard

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.inputmethod.InputMethodManager

/** One app the detector considers suspicious. */
class Suspect(
    val pkg: String,
    val label: String,
    val score: Int,
    val level: Int,          // 2 = high, 1 = suspicious, 0 = low
    val reasons: List<String>
)

const val LEVEL_HIGH = 2
const val LEVEL_MID = 1

/** What a file/manifest scan found (no live evidence needed). */
class StaticInfo(
    val adSdks: List<String>,
    val overlay: Boolean,
    val boot: Boolean,
    val unlock: Boolean,
    val noLauncher: Boolean
)

object StaticScan {
    @Volatile var info: Map<String, StaticInfo> = emptyMap()
    @Volatile private var launcherPkgs: Set<String> = emptySet()

    /** Unknown launcher list (scan not run yet) -> assume the app has an icon, to avoid false alarms. */
    fun hasLauncher(pkg: String): Boolean = launcherPkgs.isEmpty() || launcherPkgs.contains(pkg)

    @Suppress("DEPRECATION")
    fun scan(ctx: Context): Int {
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        launcherPkgs = pm.queryIntentActivities(main, 0).map { it.activityInfo.packageName }.toSet()
        val out = HashMap<String, StaticInfo>()
        for (base in pm.getInstalledPackages(0)) {
            val pkg = base.packageName
            if (pkg == ctx.packageName || !Installs.isThirdParty(pm, pkg)) continue
            try {
                val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                    PackageManager.GET_RECEIVERS or PackageManager.GET_PERMISSIONS
                val pi = pm.getPackageInfo(pkg, flags)
                val names = ArrayList<String>()
                pi.activities?.forEach { names.add(it.name) }
                pi.services?.forEach { names.add(it.name) }
                pi.receivers?.forEach { names.add(it.name) }
                val ads = names.mapNotNull { Signatures.adSdkOf(it) }.toSet().toList()
                val perms = pi.requestedPermissions?.toSet() ?: emptySet()
                val unlock = pm.queryBroadcastReceivers(Intent(Intent.ACTION_USER_PRESENT).setPackage(pkg), 0).isNotEmpty()
                out[pkg] = StaticInfo(
                    ads,
                    perms.contains("android.permission.SYSTEM_ALERT_WINDOW"),
                    perms.contains("android.permission.RECEIVE_BOOT_COMPLETED"),
                    unlock,
                    !launcherPkgs.contains(pkg) && (pi.activities?.isNotEmpty() == true)
                )
            } catch (e: Exception) {
                // one broken package must not stop the scan
            }
        }
        info = out
        return out.size
    }
}

object Detector {
    private const val USER_MS = 5000L          // a window within 5 s of a tap/scroll counts as user-initiated
    private const val FLAG_WINDOW_MS = 20000L  // "I see an ad now" looks back this far

    @Volatile var lastUser = 0L
    @Volatile var foreground: String? = null

    private val recent = ArrayList<Pair<String, Long>>()
    private val lastCounted = HashMap<String, Long>()
    private var ignoreCache: Set<String> = emptySet()
    private var ignoreAt = 0L

    /** Apps whose windows are never blamed: ourselves, the launcher, keyboards, "android". */
    private fun ignoreSet(ctx: Context): Set<String> {
        val now = System.currentTimeMillis()
        if (ignoreCache.isNotEmpty() && now - ignoreAt < 300000L) return ignoreCache
        val s = HashSet<String>()
        s.add(ctx.packageName)
        s.add("android")
        try {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            ctx.packageManager.queryIntentActivities(home, 0).forEach { s.add(it.activityInfo.packageName) }
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.enabledInputMethodList.forEach { s.add(it.packageName) }
        } catch (e: Exception) {
            // keep whatever we have
        }
        ignoreCache = s
        ignoreAt = now
        return s
    }

    fun onUserAction() {
        lastUser = System.currentTimeMillis()
    }

    fun onWindow(ctx: Context, pkg: String, cls: String) {
        val now = System.currentTimeMillis()
        val previous = foreground
        foreground = pkg
        val pm = ctx.packageManager
        if (ignoreSet(ctx).contains(pkg) || !Installs.isThirdParty(pm, pkg) || Store.isTrusted(pkg)) return

        val ev = Store.get(pkg)
        ev.windows++
        ev.last = now
        synchronized(recent) {
            recent.add(Pair(pkg, now))
            while (recent.size > 40) recent.removeAt(0)
        }
        Signatures.adSdkOf(cls)?.let { ev.adClass.add(it) }

        val userInitiated = now - lastUser < USER_MS
        if (previous != pkg && !userInitiated) {
            val prev = lastCounted[pkg] ?: 0L
            if (now - prev > 2000L) {
                ev.unsolicited++
                lastCounted[pkg] = now
                if (!StaticScan.hasLauncher(pkg)) ev.hidden++
            }
        }
        Store.save()
        evaluate(ctx, pkg)
    }

    fun onNotification(ctx: Context, pkg: String, channel: String, title: String, text: String) {
        val pm = ctx.packageManager
        if (ignoreSet(ctx).contains(pkg) || !Installs.isThirdParty(pm, pkg) || Store.isTrusted(pkg)) return
        val ev = Store.get(pkg)
        ev.notifs++
        ev.last = System.currentTimeMillis()
        Signatures.scareWord(title, text, channel)?.let { ev.scare.add(it) }
        Store.save()
        evaluate(ctx, pkg)
    }

    /** "I see an ad right now": blame every third-party app that opened a window in the last 20 s. */
    fun userFlag(ctx: Context): Int {
        val cut = System.currentTimeMillis() - FLAG_WINDOW_MS
        val pkgs = HashSet<String>()
        synchronized(recent) { recent.filter { it.second > cut }.forEach { pkgs.add(it.first) } }
        val fg = foreground
        if (fg != null && !ignoreSet(ctx).contains(fg) && Installs.isThirdParty(ctx.packageManager, fg)) {
            pkgs.add(fg)
        }
        for (p in pkgs) {
            if (Store.isTrusted(p)) continue
            Store.get(p).user++
        }
        Store.save(true)
        for (p in pkgs) evaluate(ctx, p)
        return pkgs.size
    }

    fun evaluate(ctx: Context, pkg: String) {
        val s = score(ctx, pkg)
        if (s.level == LEVEL_HIGH) Notifier.alertHigh(ctx, s)
    }

    fun score(ctx: Context, pkg: String): Suspect {
        val pm = ctx.packageManager
        val e = Store.peek(pkg)
        val st = StaticScan.info[pkg]
        var s = 0
        val why = ArrayList<String>()

        if (e != null) {
            if (e.user > 0) { s += 50; why.add("คุณกดยืนยันว่าเห็นโฆษณา ขณะที่แอปนี้เพิ่งเปิดหน้าต่าง (" + e.user + " ครั้ง)") }
            if (e.adClass.isNotEmpty()) { s += 40; why.add("เปิดหน้าโฆษณาของ SDK: " + e.adClass.take(3).joinToString(", ")) }
            if (e.unsolicited > 0) {
                s += 35 + minOf(20, 5 * (e.unsolicited - 1))
                why.add("เด้งขึ้นมาเองโดยที่คุณไม่ได้แตะอะไร (" + e.unsolicited + " ครั้ง)")
            }
            if (e.hidden > 0) { s += 30; why.add("ไม่มีไอคอนเปิดแอป แต่เด้งขึ้นหน้าจอ") }
            if (e.scare.isNotEmpty()) { s += 30; why.add("ส่งแจ้งเตือนแนวหลอก/โฆษณา: " + e.scare.take(3).joinToString(", ")) }
            if (e.notifs >= 5) { s += 10; why.add("ส่งการแจ้งเตือนหลายรายการ (" + e.notifs + ")") }
        }
        if (s > 0 && st != null) {                       // static facts only add weight to live evidence
            if (st.adSdks.isNotEmpty()) { s += 10; why.add("โค้ดมี SDK โฆษณา: " + st.adSdks.take(3).joinToString(", ")) }
            val traits = ArrayList<String>()
            if (st.unlock) traits.add("ตื่นตอนเปิดจอ")
            if (st.noLauncher) traits.add("ไม่มีไอคอน")
            if (st.boot && st.overlay) traits.add("เริ่มเองตอนเปิดเครื่อง + แสดงทับแอปอื่น")
            if (traits.isNotEmpty()) { s += 15; why.add("ลักษณะแอดแวร์: " + traits.joinToString(", ")) }
        }
        if (s == 0 && st != null && st.adSdks.isNotEmpty() && (st.noLauncher || st.unlock || (st.boot && st.overlay))) {
            s = 40
            why.add("เข้าข่ายแอดแวร์จากไฟล์ (มี SDK โฆษณา + ซ่อนตัว/เด้งตอนเปิดจอ) แต่ยังไม่เคยจับได้ขณะเด้งโฆษณา")
        }
        val info = Installs.info(pm, pkg)
        if (s > 0 && (info == null || info.installer !in Signatures.TRUSTED_INSTALLERS)) {
            s += 10; why.add("ติดตั้งจากนอกร้านแอปทางการ")
        }
        if (s > 40 && Signatures.KNOWN.containsKey(pkg) && info?.installer in Signatures.TRUSTED_INSTALLERS) {
            s = 40
            why.add("แอปที่คนทั่วไปใช้จากร้านทางการ - อาจเป็นการทำงานปกติ จึงจำกัดคะแนน")
        }
        val level = if (s >= 60) LEVEL_HIGH else if (s >= 30) LEVEL_MID else 0
        return Suspect(pkg, Installs.label(pm, pkg), s, level, why)
    }

    /** Everything worth showing, highest score first. */
    fun suspects(ctx: Context): List<Suspect> {
        val pm = ctx.packageManager
        val pkgs = HashSet<String>()
        pkgs.addAll(Store.snapshot().keys)
        pkgs.addAll(StaticScan.info.keys)
        return pkgs.filter { !Store.isTrusted(it) && Installs.installed(pm, it) && Installs.isThirdParty(pm, it) }
            .map { score(ctx, it) }
            .filter { it.score >= 25 }
            .sortedByDescending { it.score }
    }
}
