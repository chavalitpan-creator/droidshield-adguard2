package th.droidshield.adguard

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Everything about WHERE an app came from and where it lives on the phone. */
object Installs {
    class Info(
        val installer: String?, val installerLabel: String?,
        val initiator: String?, val initiatorLabel: String?,
        val path: String, val splits: Int, val firstInstall: Long, val version: String
    )

    fun isThirdParty(pm: PackageManager, pkg: String): Boolean = try {
        (pm.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SYSTEM) == 0
    } catch (e: Exception) {
        false
    }

    fun installed(pm: PackageManager, pkg: String): Boolean = try {
        pm.getApplicationInfo(pkg, 0)
        true
    } catch (e: Exception) {
        false
    }

    fun label(pm: PackageManager, pkg: String): String = try {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        Signatures.KNOWN[pkg] ?: pkg
    }

    fun icon(pm: PackageManager, pkg: String): Drawable? = try {
        pm.getApplicationIcon(pkg)
    } catch (e: Exception) {
        null
    }

    fun trustedStore(pm: PackageManager, pkg: String): Boolean = info(pm, pkg)?.installer in Signatures.TRUSTED_INSTALLERS

    @Suppress("DEPRECATION")
    fun info(pm: PackageManager, pkg: String): Info? {
        return try {
            val pi = pm.getPackageInfo(pkg, 0)
            val ai: ApplicationInfo? = pi.applicationInfo
            var installer: String? = null
            var initiator: String? = null
            if (Build.VERSION.SDK_INT >= 30) {
                val s = pm.getInstallSourceInfo(pkg)
                installer = s.installingPackageName
                initiator = s.initiatingPackageName
            } else {
                installer = pm.getInstallerPackageName(pkg)
            }
            Info(
                installer, installer?.let { label(pm, it) }, initiator, initiator?.let { label(pm, it) },
                ai?.sourceDir ?: "-", ai?.splitSourceDirs?.size ?: 0, pi.firstInstallTime, pi.versionName ?: "-"
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Human readable "where did this app come from". */
    fun describeSource(i: Info?): String {
        if (i == null) return "ไม่ทราบ"
        val by = if (i.initiator != null && i.initiator != i.installer) " (เปิดติดตั้งโดย " + (i.initiatorLabel ?: i.initiator) + ")" else ""
        return when {
            i.installer == null -> "ไฟล์ APK / ไม่ทราบแหล่งที่มา" + by
            i.installer in Signatures.TRUSTED_INSTALLERS -> "ร้านแอปทางการ: " + (i.installerLabel ?: i.installer)
            else -> "ติดตั้งผ่านแอป: " + (i.installerLabel ?: i.installer) + by
        }
    }

    fun describeWhen(ms: Long): String = DateFormat.getDateTimeInstance().format(Date(ms))

    /** Best-effort copy of the APK(s) to app storage before removal. Returns the folder or null. */
    fun backup(ctx: Context, pkg: String): String? {
        return try {
            val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
            val root = ctx.getExternalFilesDir("backups") ?: return null
            val dir = File(root, pkg + "-" + System.currentTimeMillis())
            dir.mkdirs()
            val files = ArrayList<String>()
            files.add(ai.sourceDir)
            ai.splitSourceDirs?.let { files.addAll(it) }
            for (f in files) File(f).copyTo(File(dir, File(f).name), true)
            dir.absolutePath
        } catch (e: Exception) {
            null
        }
    }
}
