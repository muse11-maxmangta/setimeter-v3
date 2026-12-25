package com.seti.netmeter

import android.Manifest
import android.app.*
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.*
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : Activity() {
    private val cyan = Color.parseColor("#00E5FF")
    private val green = Color.parseColor("#39FF88")
    private val orange = Color.parseColor("#FFA726")
    private val red = Color.parseColor("#FF4D5E")
    private val gray = Color.parseColor("#8FA9BF")
    private val handler = Handler(Looper.getMainLooper())
    private var meter = Meter()
    private var seconds = 0
    private var days = 7

    private lateinit var status: TextView
    private lateinit var gauge: GaugeView
    private lateinit var down: TextView
    private lateinit var up: TextView
    private val today = mutableListOf<Pair<TextView, ProgressBar>>()
    private lateinit var split: TextView
    private lateinit var pkgText: TextView
    private lateinit var pkgBar: ProgressBar
    private lateinit var bars: BarsView
    private lateinit var historyText: TextView
    private lateinit var apps: LinearLayout
    private lateinit var ip: LinearLayout

    private val tick = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, 1000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun ltr(s: String) = "\u2066$s\u2069"
    private fun tint(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

    private fun shape(color: Int, radius: Int = 20) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.parseColor("#102739"), Color.parseColor("#050B14"))).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), tint(color, 150))
    }

    private fun box(parent: LinearLayout, color: Int = cyan, weight: Float = 0f) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(color)
            elevation = dp(8).toFloat()
            if (Build.VERSION.SDK_INT >= 28) outlineSpotShadowColor = color
            setPadding(dp(12), dp(12), dp(12), dp(12))
            val lp = LinearLayout.LayoutParams(if (weight > 0f) 0 else -1, if (weight > 0f) -1 else -2, weight)
            lp.setMargins(dp(4), dp(4), dp(4), dp(4))
            parent.addView(this, lp)
        }

    private fun row(parent: LinearLayout) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        parent.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    private fun label(parent: LinearLayout, s: String, sp: Float = 14f, color: Int = Color.WHITE) =
        TextView(this).apply {
            text = s
            textSize = sp
            setTextColor(color)
            gravity = Gravity.CENTER
            parent.addView(this, LinearLayout.LayoutParams(-1, -2))
        }

    private fun icon(parent: LinearLayout, res: Int, color: Int, s: Int = 42, click: (() -> Unit)? = null) {
        val v = ImageView(this)
        v.setImageResource(res)
        v.setPadding(dp(8), dp(8), dp(8), dp(8))
        v.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(tint(color, 25))
            setStroke(dp(1), tint(color, 170))
        }
        if (click != null) v.setOnClickListener { click() }
        parent.addView(v, LinearLayout.LayoutParams(dp(s), dp(s)).apply { setMargins(dp(3), 0, dp(3), 0) })
    }

    /** icon beside a title and a value; returns the value */
    private fun tile(parent: LinearLayout, res: Int, title: String, color: Int, weight: Float = 0f): TextView {
        val card = box(parent, color, weight)
        val line = row(card)
        icon(line, res, color, 38)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        line.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        label(column, title, 12f, gray)
        return label(column, "—", 17f, color).apply { typeface = Typeface.DEFAULT_BOLD }
    }

    private fun bar(parent: LinearLayout, color: Int) =
        ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = ColorStateList.valueOf(color)
            parent.addView(this, LinearLayout.LayoutParams(-1, dp(12)))
        }

    private fun title(parent: LinearLayout, res: Int, s: String, color: Int) {
        val line = row(parent)
        icon(line, res, color, 36)
        label(line, s, 17f).typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(parent: LinearLayout, s: String, color: Int, click: () -> Unit) {
        val card = box(parent, color)
        card.setOnClickListener { click() }
        label(card, s, 15f, color)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.parseColor("#02050A"))
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(8), dp(12), dp(8), dp(16))
        }
        scroll.addView(page)

        val head = row(page)
        icon(head, R.drawable.ic_gauge, green, 64)
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        head.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        label(names, "SetiMeter", 28f).typeface = Typeface.DEFAULT_BOLD
        label(names, "نمایش لحظه‌ای سرعت و مصرف اینترنت", 11f, gray)
        icon(head, R.drawable.ic_bell, cyan) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        icon(head, R.drawable.ic_gear, cyan) { settings() }
        status = label(box(page, green), "", 13f, green)

        val main = box(page, green)
        label(main, "سرعت دانلود فعلی", 14f, cyan)
        gauge = GaugeView(this)
        gauge.max = Store.prefs(this).getInt("max", 100).toFloat()
        main.addView(gauge)
        val speeds = row(main)
        down = tile(speeds, R.drawable.ic_download, "دانلود", green, 1f)
        up = tile(speeds, R.drawable.ic_upload, "آپلود", cyan, 1f)

        val cards = row(page)
        for ((i, color) in listOf(green, cyan).withIndex()) {
            val value = tile(cards, if (i == 0) R.drawable.ic_download else R.drawable.ic_upload,
                if (i == 0) "دانلود امروز" else "آپلود امروز", color, 1f)
            val holder = value.parent.parent.parent as LinearLayout
            today.add(value to bar(holder, color))
            label(holder, "از ساعت ۰۰:۰۰", 10f, gray)
        }
        split = label(box(page), "", 13f, gray)

        val pkg = box(page, green)
        title(pkg, R.drawable.ic_package, "بسته اینترنت", green)
        pkgText = label(pkg, "")
        pkgBar = bar(pkg, green)
        button(pkg, "ثبت بسته جدید", green) { newPackage() }

        val history = box(page)
        title(history, R.drawable.ic_history, "تاریخچه مصرف", cyan)
        val tabs = row(history)
        for ((s, n) in listOf("هفتگی" to 7, "ماهانه" to 30)) {
            val t = label(tabs, s, 14f, cyan)
            t.layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
            t.background = shape(cyan)
            t.setOnClickListener { days = n; loadHistory() }
        }
        bars = BarsView(this)
        history.addView(bars, LinearLayout.LayoutParams(-1, dp(140)))
        historyText = label(history, "", 13f, gray)

        val appCard = box(page)
        title(appCard, R.drawable.ic_usage, "مصرف امروز برنامه‌ها", cyan)
        apps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appCard.addView(apps)

        val ipCard = box(page, green)
        title(ipCard, R.drawable.ic_globe, "IP من", green)
        ip = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ipCard.addView(ip)
        button(ipCard, "تازه‌سازی IP", cyan) { loadIp() }

        label(page, "ساخته شده توسط Ali Mtmd", 13f, gray).setPadding(0, dp(16), 0, 0)
        setContentView(scroll)

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        if (Store.prefs(this).getBoolean("service", true)) startForegroundService(Intent(this, SpeedService::class.java))
        loadIp()
    }

    override fun onResume() {
        super.onResume()
        meter = Meter()
        seconds = 0
        handler.post(tick)
        loadApps()
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    private fun rate(b: Long) = ltr(if (b >= 1048576) String.format(Locale.US, "%.2f MB/s", b / 1048576.0)
        else "${b / 1024} KB/s")

    private fun update() {
        val s = meter.read()
        Store.sample(this, s[0])
        gauge.setSpeed(s[0] / 1048576f)
        down.text = rate(s[0])
        up.text = rate(s[1])
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val operator = getSystemService(TelephonyManager::class.java).networkOperatorName
        val type = when {
            caps == null -> "قطع"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
            else -> "دیتای موبایل"
        }
        val vpn = if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) " • VPN" else ""
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        status.text = (if (caps != null) "● متصل  " else "○ ") + ltr("$operator • $type$vpn  $clock")
        if (seconds++ % 5 == 0) loadHistory()
        showPackage()
    }

    private fun loadHistory() {
        val count = days
        Thread {
            val data = (count - 1 downTo 0).map { back ->
                val start = dayStart(back)
                val end = if (back == 0) System.currentTimeMillis() else dayStart(back - 1)
                Store.system(this, start, end) ?: Store.day(this, dayKey(start))
            }
            runOnUiThread {
                if (count != days) return@runOnUiThread
                val d = data.last()
                val values = longArrayOf(d[0] + d[2], d[1] + d[3])
                val most = maxOf(values[0], values[1], 1L)
                today.forEachIndexed { i, (text, progress) ->
                    text.text = ltr(size(values[i]))
                    progress.progress = (values[i] * 100 / most).toInt()
                }
                split.text = "امروز  •  دیتا: ${ltr(size(d[0] + d[1]))}   وای‌فای: ${ltr(size(d[2] + d[3]))}"
                bars.data = data
                bars.invalidate()
                historyText.text = "سبز = دیتا: ${ltr(size(data.sumOf { it[0] + it[1] }))}\n" +
                    "فیروزه‌ای = وای‌فای: ${ltr(size(data.sumOf { it[2] + it[3] }))}"
            }
        }.start()
    }

    private fun showPackage() {
        val p = Store.prefs(this)
        val total = p.getLong("pkgTotal", 0L)
        if (total <= 0) {
            pkgText.text = "هنوز بسته‌ای ثبت نشده است"
            pkgBar.progress = 0
            return
        }
        val left = (total - p.getLong("pkgUsed", 0L)).coerceAtLeast(0L)
        val time = p.getLong("pkgEnd", 0L) - System.currentTimeMillis()
        val rest = if (time > 0) (time + 86399999L) / 86400000L else 0L
        pkgText.text = if (rest == 0L) "مهلت بسته تمام شده است" else
            "باقی‌مانده: ${ltr(size(left))}\nروز مانده: $rest  •  سهم هر روز: ${ltr(size(left / rest))}"
        pkgBar.progress = (left * 100 / total).toInt()
    }

    private fun newPackage() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val volume = EditText(this).apply { hint = "حجم باقی‌مانده (گیگابایت)"; inputType = 8194 }
        val rest = EditText(this).apply { hint = "چند روز مانده؟"; inputType = 2 }
        val wifi = CheckBox(this).apply { text = "وای‌فای هم از بسته کم شود (مودم سیم‌کارتی)" }
        form.addView(volume)
        form.addView(rest)
        form.addView(wifi)
        AlertDialog.Builder(this).setTitle("بسته جدید").setView(form)
            .setPositiveButton("ثبت") { _, _ ->
                val gb = volume.text.toString().toDoubleOrNull()
                val n = rest.text.toString().toLongOrNull()
                if (gb == null || n == null || gb <= 0 || n <= 0) {
                    Toast.makeText(this, "عدد درست وارد کنید", Toast.LENGTH_SHORT).show()
                } else {
                    Store.prefs(this).edit().putLong("pkgTotal", (gb * 1073741824).toLong())
                        .putLong("pkgUsed", 0L).putBoolean("pkgWifi", wifi.isChecked)
                        .putLong("pkgEnd", System.currentTimeMillis() + n * 86400000L).apply()
                }
            }.setNegativeButton("لغو", null).show()
    }

    @Suppress("DEPRECATION")
    private fun loadApps() {
        apps.removeAllViews()
        if (!Store.hasAccess(this)) {
            label(apps, "اختیاری: برای مصرف هر برنامه و آمار دقیق‌تر", 12f, gray)
            button(apps, "دادن دسترسی مصرف", orange) { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            return
        }
        Thread {
            val manager = getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
            val totals = HashMap<Int, Long>()
            for (net in intArrayOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) {
                runCatching {
                    val stats = manager.querySummary(net, null, dayStart(0), System.currentTimeMillis())
                    val b = NetworkStats.Bucket()
                    while (stats.hasNextBucket()) {
                        stats.getNextBucket(b)
                        totals[b.uid] = (totals[b.uid] ?: 0L) + b.rxBytes + b.txBytes
                    }
                    stats.close()
                }
            }
            val top = totals.entries.sortedByDescending { it.value }.take(6).map { it.key to it.value }
            runOnUiThread {
                apps.removeAllViews()
                val colors = intArrayOf(Color.MAGENTA, cyan, red, green, orange, cyan)
                val most = top.firstOrNull()?.second?.coerceAtLeast(1L) ?: 1L
                top.forEachIndexed { i, (uid, bytes) ->
                    val pm = packageManager
                    val info = pm.getPackagesForUid(uid)?.firstOrNull()
                        ?.let { runCatching { pm.getApplicationInfo(it, 0) }.getOrNull() }
                    val line = row(apps)
                    val image = ImageView(this)
                    image.setImageDrawable(info?.let { pm.getApplicationIcon(it) } ?: getDrawable(R.drawable.ic_usage))
                    line.addView(image, dp(36), dp(36))
                    val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    line.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
                    val name = info?.let { pm.getApplicationLabel(it).toString() } ?: "سیستم / سایر"
                    label(column, "$name  •  ${ltr(size(bytes))}", 13f)
                    bar(column, colors[i]).progress = (bytes * 100 / most).toInt()
                }
            }
        }.start()
    }

    private fun get(url: String): JSONObject {
        val c = URL(url).openConnection()
        c.connectTimeout = 8000
        c.readTimeout = 8000
        return JSONObject(c.getInputStream().bufferedReader().use { it.readText() })
    }

    private fun loadIp() {
        ip.removeAllViews()
        label(ip, "در حال دریافت…", 14f, gray)
        Thread {
            try {
                val j = get("https://ipwho.is/")
                check(j.optBoolean("success"))
                val address = j.getString("ip")
                val code = j.optString("country_code").lowercase(Locale.US)
                val flag = runCatching {
                    URL("https://flagcdn.com/w160/$code.png").openStream().use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
                val risk = runCatching {
                    get("https://proxycheck.io/v2/$address?vpn=1&risk=1").getJSONObject(address).optInt("risk", -1)
                }.getOrDefault(-1)
                runOnUiThread { showIp(j, address, flag, risk) }
            } catch (e: Exception) {
                runOnUiThread {
                    ip.removeAllViews()
                    label(ip, "دریافت IP ناموفق بود. اینترنت را بررسی و دوباره تلاش کنید.", 14f, red)
                }
            }
        }.start()
    }

    private fun showIp(j: JSONObject, address: String, flag: Bitmap?, risk: Int) {
        ip.removeAllViews()
        if (flag != null) {
            ip.addView(ImageView(this).apply { setImageBitmap(flag) }, LinearLayout.LayoutParams(-1, dp(64)))
        }
        label(ip, j.optString("country", "نامشخص"), 22f).typeface = Typeface.DEFAULT_BOLD
        val cm = getSystemService(ConnectivityManager::class.java)
        val vpn = cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        tile(ip, R.drawable.ic_globe, if (vpn) "IP وی‌پی‌ان (فعال)" else "IP عمومی", green).text = ltr(address)
        tile(ip, R.drawable.ic_home, "شهر", cyan).text = j.optString("city", "نامشخص")
        tile(ip, R.drawable.ic_stability, "اپراتور / ISP", cyan).text =
            ltr(j.optJSONObject("connection")?.optString("isp") ?: "—")
        val score = if (risk < 0) -1 else (100 - risk).coerceIn(0, 100)
        val color = if (score < 0) gray else if (score >= 67) green else if (score >= 34) orange else red
        val word = if (score >= 67) "تمیز" else if (score >= 34) "مشکوک" else "کثیف"
        val value = tile(ip, R.drawable.ic_ping, "امتیاز تمیزی (تخمینی)", color)
        value.text = if (score < 0) "نامشخص" else "$score٪ • $word"
        bar(ip, color).progress = score.coerceAtLeast(0)
    }

    private fun settings() {
        val names = arrayOf("سقف عقربه: ۱۰", "سقف عقربه: ۵۰", "سقف عقربه: ۱۰۰",
            "هشدار مصرف: خاموش", "هشدار مصرف: ۵۰۰ مگابایت", "هشدار مصرف: ۱ گیگابایت",
            "نمایش سرعت در اعلان: روشن / خاموش")
        AlertDialog.Builder(this).setTitle("تنظیمات").setItems(names) { _, i ->
            val p = Store.prefs(this)
            val e = p.edit()
            if (i < 3) {
                val max = intArrayOf(10, 50, 100)[i]
                gauge.max = max.toFloat()
                e.putInt("max", max)
            } else if (i < 6) {
                e.putLong("limit", longArrayOf(0L, 500L shl 20, 1L shl 30)[i - 3]).remove("warned")
            } else {
                val on = !p.getBoolean("service", true)
                val intent = Intent(this, SpeedService::class.java)
                if (on) startForegroundService(intent) else stopService(intent)
                e.putBoolean("service", on)
            }
            e.apply()
        }.show()
    }
}

class BarsView(context: Context) : View(context) {
    var data: List<LongArray> = emptyList()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        if (data.isEmpty()) return
        val top = data.maxOf { maxOf(it[0] + it[1], it[2] + it[3]) }.coerceAtLeast(1L).toFloat()
        val w = width.toFloat() / data.size
        data.forEachIndexed { i, d ->
            for (k in 0..1) {
                p.color = Color.parseColor(if (k == 0) "#39FF88" else "#00E5FF")
                val h = ((d[k * 2] + d[k * 2 + 1]) / top * (height - 8)).coerceAtLeast(3f)
                val x = i * w + w * (0.08f + k * 0.44f)
                canvas.drawRoundRect(x, height - h, x + w * 0.4f, height.toFloat(), 6f, 6f, p)
            }
        }
    }
}
