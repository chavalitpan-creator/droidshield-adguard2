package th.droidshield.adguard

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** What the detector has observed about one app. */
class Evidence {
    var windows = 0
    var unsolicited = 0   // window opened while the user had not touched anything and another app was in front
    var hidden = 0        // ... and the app has no launcher icon
    var user = 0          // the user pressed "I see an ad now" while this app was on screen
    var notifs = 0
    var last = 0L
    val adClass = LinkedHashSet<String>()
    val scare = LinkedHashSet<String>()

    fun toJson(): JSONObject = JSONObject().apply {
        put("w", windows); put("u", unsolicited); put("h", hidden); put("f", user); put("n", notifs); put("l", last)
        put("a", JSONArray(adClass.toList())); put("s", JSONArray(scare.toList()))
    }

    companion object {
        fun fromJson(o: JSONObject): Evidence = Evidence().apply {
            windows = o.optInt("w"); unsolicited = o.optInt("u"); hidden = o.optInt("h")
            user = o.optInt("f"); notifs = o.optInt("n"); last = o.optLong("l")
            o.optJSONArray("a")?.let { a -> for (i in 0 until a.length()) adClass.add(a.getString(i)) }
            o.optJSONArray("s")?.let { a -> for (i in 0 until a.length()) scare.add(a.getString(i)) }
        }
    }
}

object Store {
    private var prefs: SharedPreferences? = null
    private val map = HashMap<String, Evidence>()
    private val trusted = HashSet<String>()
    private var lastSave = 0L

    /** Auto mode: when a high-risk app is found, open the system uninstall screen straight away (you still tap OK). */
    @Volatile var auto = true

    @Synchronized
    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("adguard", Context.MODE_PRIVATE)
        prefs = p
        auto = p.getBoolean("auto", true)
        trusted.addAll(p.getStringSet("trusted", emptySet()) ?: emptySet())
        try {
            val o = JSONObject(p.getString("ev", "{}") ?: "{}")
            for (k in o.keys()) map[k] = Evidence.fromJson(o.getJSONObject(k))
        } catch (e: Exception) {
            // corrupted data is simply dropped
        }
    }

    @Synchronized fun get(pkg: String): Evidence = map.getOrPut(pkg) { Evidence() }
    @Synchronized fun peek(pkg: String): Evidence? = map[pkg]
    @Synchronized fun snapshot(): Map<String, Evidence> = HashMap(map)
    @Synchronized fun isTrusted(pkg: String): Boolean = trusted.contains(pkg)

    @Synchronized
    fun setAuto(v: Boolean) {
        auto = v
        prefs?.edit()?.putBoolean("auto", v)?.apply()
    }

    @Synchronized
    fun trust(pkg: String) {
        trusted.add(pkg)
        map.remove(pkg)
        prefs?.edit()?.putStringSet("trusted", HashSet(trusted))?.apply()
        save(true)
    }

    @Synchronized
    fun forget(pkg: String) {
        map.remove(pkg)
        save(true)
    }

    @Synchronized
    fun save(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSave < 2000) return
        lastSave = now
        val o = JSONObject()
        for ((k, v) in map) o.put(k, v.toJson())
        prefs?.edit()?.putString("ev", o.toString())?.apply()
    }
}
