package th.droidshield.adguard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val checked = LinkedHashSet<String>()
    private val queue = ArrayDeque<String>()
    private var items: List<Suspect> = emptyList()
    private val adapter = SuspectAdapter()

    private lateinit var banner: TextView
    private lateinit var accStatus: TextView
    private lateinit var lisStatus: TextView
    private lateinit var notStatus: TextView
    private lateinit var removeBtn: Button

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 3000L)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radius).toFloat()
        return g
    }

    private fun button(text: String, color: Int, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.isAllCaps = false
        b.setTextColor(Color.WHITE)
        b.background = rounded(color, 10)
        b.setOnClickListener { onClick() }
        return b
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Notifier.ensureChannels(this)
        setContentView(buildUi())
        handleIntent(intent)
        if (StaticScan.info.isEmpty()) runStaticScan(false)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        i?.getStringExtra(Notifier.EXTRA_PKG)?.let { checked.add(it) }
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    // ---------------------------------------------------------------- UI
    private fun buildUi(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.parseColor("#F3F5F9"))

        val header = LinearLayout(this)
        header.orientation = LinearLayout.VERTICAL
        header.setBackgroundColor(Color.parseColor("#1B2540"))
        header.setPadding(dp(16), dp(28), dp(16), dp(14))
        val title = TextView(this)
        title.text = "DroidShield AdGuard"
        title.setTextColor(Color.WHITE)
        title.textSize = 20f
        title.setTypeface(null, Typeface.BOLD)
        val sub = TextView(this)
        sub.text = "จับแอปที่เด้งโฆษณา แสดงที่ติดตั้ง และถอนออกได้ - ข้อมูลอยู่ในเครื่องเท่านั้น"
        sub.setTextColor(Color.parseColor("#9FB0D8"))
        sub.textSize = 12f
        header.addView(title)
        header.addView(sub)
        root.addView(header)

        val perms = LinearLayout(this)
        perms.orientation = LinearLayout.VERTICAL
        perms.setPadding(dp(12), dp(8), dp(12), dp(4))
        accStatus = permRow(perms, "1. สิทธิ์เฝ้าดูหน้าต่าง (Accessibility)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        lisStatus = permRow(perms, "2. สิทธิ์อ่านการแจ้งเตือน (จับแจ้งเตือนหลอก)") {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }
        notStatus = permRow(perms, "3. อนุญาตให้ส่งการแจ้งเตือน") {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        val help = TextView(this)
        help.text = "เปิดสิทธิ์ไม่ได้ (ขึ้นว่า \"ถูกจำกัด\")? แตะที่นี่"
        help.setTextColor(Color.parseColor("#2F6BFF"))
        help.textSize = 12f
        help.setPadding(dp(4), dp(4), dp(4), dp(4))
        help.setOnClickListener { showRestrictedHelp() }
        perms.addView(help)
        root.addView(perms)

        val auto = Switch(this)
        auto.text = "โหมดอัตโนมัติ: เด้งหน้าถอนการติดตั้งทันทีเมื่อพบแอปเสี่ยงสูง"
        auto.textSize = 13f
        auto.isChecked = Store.auto
        auto.setPadding(dp(16), dp(4), dp(16), dp(4))
        auto.setOnCheckedChangeListener { _, v -> Store.setAuto(v) }
        root.addView(auto)

        banner = TextView(this)
        banner.textSize = 14f
        banner.setTypeface(null, Typeface.BOLD)
        banner.setPadding(dp(16), dp(10), dp(16), dp(10))
        root.addView(banner)

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.setPadding(dp(8), 0, dp(8), 0)
        top.addView(button("สแกนแอปที่ติดตั้ง", Color.parseColor("#2F6BFF")) { runStaticScan(true) }, weight())
        top.addView(button("ฉันเห็นโฆษณาเด้ง", Color.parseColor("#C5221F")) {
            val n = Detector.userFlag(this)
            Toast.makeText(this, if (n > 0) "บันทึกแล้ว $n แอป" else "ยังไม่พบแอปที่เพิ่งเด้งขึ้นมา", Toast.LENGTH_LONG).show()
            refresh()
        }, weight())
        root.addView(top)

        val list = ListView(this)
        list.adapter = adapter
        list.divider = null
        list.setOnItemClickListener { _, _, pos, _ ->
            val p = items[pos].pkg
            if (!checked.add(p)) checked.remove(p)
            adapter.notifyDataSetChanged()
            updateRemoveBtn()
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setPadding(dp(8), dp(4), dp(8), dp(8))
        bar.addView(button("ติ๊กเสี่ยงสูง", Color.parseColor("#5F6368")) {
            checked.clear()
            items.filter { it.level == LEVEL_HIGH }.forEach { checked.add(it.pkg) }
            adapter.notifyDataSetChanged()
            updateRemoveBtn()
        }, weight())
        bar.addView(button("เชื่อถือ", Color.parseColor("#1E8E3E")) { trustChecked() }, weight())
        bar.addView(button("ตั้งค่าแอป", Color.parseColor("#5F6368")) { openAppSettings() }, weight())
        removeBtn = button("ถอนที่ติ๊ก (0)", Color.parseColor("#C5221F")) { startUninstall() }
        bar.addView(removeBtn, weight())
        root.addView(bar)
        return root
    }

    private fun weight(): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        p.setMargins(dp(3), 0, dp(3), 0)
        return p
    }

    private fun permRow(parent: LinearLayout, title: String, onOpen: () -> Unit): TextView {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val t = TextView(this)
        t.text = title
        t.textSize = 13f
        val status = TextView(this)
        status.textSize = 13f
        status.setTypeface(null, Typeface.BOLD)
        status.setPadding(dp(8), 0, dp(8), 0)
        val open = Button(this)
        open.text = "เปิด"
        open.isAllCaps = false
        open.setOnClickListener { onOpen() }
        row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(status)
        row.addView(open)
        parent.addView(row)
        return status
    }

    private fun showRestrictedHelp() {
        AlertDialog.Builder(this)
            .setTitle("Android 13 ขึ้นไป: สิทธิ์ถูกจำกัด")
            .setMessage(
                "แอปที่ติดตั้งจากไฟล์ APK จะถูก Android ล็อกสิทธิ์ Accessibility และการอ่านแจ้งเตือนไว้ก่อน\n\n" +
                    "วิธีปลดล็อก:\n1) กด \"เปิดหน้าข้อมูลแอป\"\n2) แตะจุดสามจุดมุมขวาบน\n3) เลือก \"อนุญาตการตั้งค่าที่ถูกจำกัด\"\n" +
                    "4) กลับมาเปิดสิทธิ์ข้อ 1 และ 2 ตามปกติ"
            )
            .setPositiveButton("เปิดหน้าข้อมูลแอป") { _, _ -> openSettingsFor(packageName) }
            .setNegativeButton("ปิด", null)
            .show()
    }

    // ---------------------------------------------------------------- data
    private fun accessibilityOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains(packageName) && s.contains("AdWatchService")
    }

    private fun listenerOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(packageName)
    }

    private fun notificationsOn(): Boolean =
        Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun mark(v: TextView, ok: Boolean) {
        v.text = if (ok) "เปิดแล้ว" else "ยังไม่เปิด"
        v.setTextColor(Color.parseColor(if (ok) "#1E8E3E" else "#C5221F"))
    }

    private fun refresh() {
        mark(accStatus, accessibilityOn())
        mark(lisStatus, listenerOn())
        mark(notStatus, notificationsOn())
        items = Detector.suspects(this)
        checked.retainAll(items.map { it.pkg }.toSet())
        val high = items.count { it.level == LEVEL_HIGH }
        val mid = items.count { it.level == LEVEL_MID }
        when {
            !accessibilityOn() -> banner.setTextColor(Color.parseColor("#B06000"))
            high > 0 -> banner.setTextColor(Color.parseColor("#C5221F"))
            else -> banner.setTextColor(Color.parseColor("#1E8E3E"))
        }
        banner.text = when {
            !accessibilityOn() -> "เปิดสิทธิ์ข้อ 1 ก่อน จึงจะเฝ้าดูโฆษณาป๊อปอัปได้"
            high > 0 -> "พบแอปเสี่ยงสูง $high รายการ และน่าสงสัย $mid - ติ๊กแล้วกด \"ถอนที่ติ๊ก\""
            mid > 0 -> "พบแอปน่าสงสัย $mid รายการ - เฝ้าดูต่อ หรือกด \"ฉันเห็นโฆษณาเด้ง\" เมื่อเห็นโฆษณา"
            else -> "กำลังเฝ้าดู - ยังไม่พบแอปที่เด้งโฆษณา"
        }
        adapter.notifyDataSetChanged()
        updateRemoveBtn()
    }

    private fun updateRemoveBtn() {
        removeBtn.text = "ถอนที่ติ๊ก (" + checked.size + ")"
        removeBtn.isEnabled = checked.isNotEmpty()
    }

    private fun runStaticScan(toast: Boolean) {
        if (toast) Toast.makeText(this, "กำลังสแกนแอปที่ติดตั้ง...", Toast.LENGTH_SHORT).show()
        Thread {
            val n = StaticScan.scan(this)
            runOnUiThread {
                if (toast) Toast.makeText(this, "สแกนแล้ว $n แอป", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }.start()
    }

    // ---------------------------------------------------------------- actions
    private fun openSettingsFor(pkg: String) {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)))
    }

    private fun openAppSettings() {
        val p = checked.firstOrNull() ?: items.firstOrNull()?.pkg
        if (p == null) Toast.makeText(this, "ยังไม่มีแอปให้เปิดตั้งค่า", Toast.LENGTH_SHORT).show() else openSettingsFor(p)
    }

    private fun trustChecked() {
        if (checked.isEmpty()) return
        for (p in checked.toList()) Store.trust(p)
        checked.clear()
        refresh()
        Toast.makeText(this, "จะไม่ตั้งธงแอปเหล่านี้อีก", Toast.LENGTH_SHORT).show()
    }

    private fun showDetails(s: Suspect) {
        val i = Installs.info(packageManager, s.pkg)
        val msg = StringBuilder()
        msg.append("แพ็กเกจ: ").append(s.pkg).append('\n')
        msg.append("ติดตั้งจาก: ").append(Installs.describeSource(i)).append('\n')
        if (i != null) {
            msg.append("ที่อยู่ไฟล์: ").append(i.path)
            if (i.splits > 0) msg.append(" (+").append(i.splits).append(" ไฟล์ย่อย)")
            msg.append('\n')
            msg.append("ติดตั้งเมื่อ: ").append(Installs.describeWhen(i.firstInstall)).append("  |  เวอร์ชัน ").append(i.version).append('\n')
        }
        msg.append("คะแนนความเสี่ยง: ").append(s.score).append("\n\nเหตุผล:\n")
        for (r in s.reasons) msg.append("• ").append(r).append('\n')
        AlertDialog.Builder(this)
            .setTitle(s.label)
            .setMessage(msg.toString())
            .setPositiveButton("ปิด", null)
            .setNeutralButton("ตั้งค่าแอป") { _, _ -> openSettingsFor(s.pkg) }
            .show()
    }

    private fun startUninstall() {
        val pkgs = checked.toList()
        if (pkgs.isEmpty()) return
        val names = pkgs.joinToString("\n") { "• " + Installs.label(packageManager, it) }
        val known = pkgs.filter { Signatures.KNOWN.containsKey(it) }.map { Signatures.KNOWN[it] }
        val extra = if (known.isNotEmpty()) "\n\nคำเตือน: มีแอปที่คนทั่วไปใช้ (" + known.joinToString(", ") + ") ตรวจให้แน่ใจก่อน" else ""
        AlertDialog.Builder(this)
            .setTitle("ถอนการติดตั้ง " + pkgs.size + " แอป?")
            .setMessage(
                names + extra + "\n\nระบบ Android จะถามยืนยันทีละแอป (กด \"ตกลง\") โปรแกรมจะสำรองไฟล์ APK ไว้ในพื้นที่แอปก่อนถอน"
            )
            .setPositiveButton("ดำเนินการ") { _, _ ->
                for (p in pkgs) Installs.backup(this, p)
                queue.clear()
                queue.addAll(pkgs)
                nextUninstall()
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun nextUninstall() {
        val p = queue.removeFirstOrNull()
        if (p == null) {
            refresh()
            return
        }
        if (!Installs.installed(packageManager, p)) {
            Store.forget(p)
            nextUninstall()
            return
        }
        startActivityForResult(Notifier.deleteIntent(p), 100)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 100) {
            for (p in checked.toList()) if (!Installs.installed(packageManager, p)) {
                Store.forget(p)
                checked.remove(p)
            }
            nextUninstall()
        }
    }

    // ---------------------------------------------------------------- list
    private class Row(val check: CheckBox, val icon: ImageView, val title: TextView, val sub: TextView, val detail: TextView)

    private inner class SuspectAdapter : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        private fun build(): LinearLayout {
            val row = LinearLayout(this@MainActivity)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(10), dp(8), dp(10), dp(8))
            val check = CheckBox(this@MainActivity)
            check.isClickable = false
            check.isFocusable = false
            val icon = ImageView(this@MainActivity)
            val texts = LinearLayout(this@MainActivity)
            texts.orientation = LinearLayout.VERTICAL
            val title = TextView(this@MainActivity)
            title.textSize = 15f
            title.setTypeface(null, Typeface.BOLD)
            val sub = TextView(this@MainActivity)
            sub.textSize = 11f
            sub.setTextColor(Color.parseColor("#5F6368"))
            texts.addView(title)
            texts.addView(sub)
            val detail = TextView(this@MainActivity)
            detail.text = "ดู ›"
            detail.setTextColor(Color.parseColor("#2F6BFF"))
            detail.setPadding(dp(10), dp(10), dp(6), dp(10))
            row.addView(check)
            row.addView(icon, LinearLayout.LayoutParams(dp(44), dp(44)))
            val tp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            tp.setMargins(dp(10), 0, dp(4), 0)
            row.addView(texts, tp)
            row.addView(detail)
            row.tag = Row(check, icon, title, sub, detail)
            return row
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val s = items[position]
            val row = (convertView as? LinearLayout) ?: build()
            val h = row.tag as Row
            h.check.isChecked = checked.contains(s.pkg)
            h.icon.setImageDrawable(Installs.icon(packageManager, s.pkg))
            h.title.text = s.label
            val src = Installs.describeSource(Installs.info(packageManager, s.pkg))
            val level = if (s.level == LEVEL_HIGH) "เสี่ยงสูง" else "น่าสงสัย"
            h.sub.text = level + " (" + s.score + ")  |  " + src + "\n" + s.pkg
            row.setBackgroundColor(
                Color.parseColor(if (s.level == LEVEL_HIGH) "#FCE8E6" else "#FEF3DC")
            )
            h.detail.setOnClickListener { showDetails(s) }
            return row
        }
    }
}
