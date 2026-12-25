package com.seti.netmeter

import android.app.AppOpsManager
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.os.Build
import android.os.Process
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs

fun rxTotal() = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
fun txTotal() = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
fun size(b: Long): String =
    if (b >= 1L shl 30) String.format(Locale.US, "%.2f GB", b / 1073741824.0)
    else String.format(Locale.US, "%.1f MB", b / 1048576.0)
fun dayKey(t: Long): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(t))
fun dayStart(back: Int): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, -back)
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

class Meter {
    private var rx = rxTotal()
    private var tx = txTotal()
    private var time = SystemClock.elapsedRealtime()
    fun read(): LongArray {
        val r = rxTotal(); val t = txTotal(); val now = SystemClock.elapsedRealtime()
        val ms = (now - time).coerceAtLeast(1L)
        val dr = (r - rx).coerceAtLeast(0L); val dt = (t - tx).coerceAtLeast(0L)
        rx = r; tx = t; time = now
        return longArrayOf(dr * 1000 / ms, dt * 1000 / ms, dr, dt)
    }
}

/** Byte arrays are: mobile down, mobile up, wifi down, wifi up */
object Store {
    fun prefs(c: Context) = c.getSharedPreferences("seti", Context.MODE_PRIVATE)

    private fun counters(): LongArray {
        val mr = TrafficStats.getMobileRxBytes().coerceAtLeast(0L)
        val mt = TrafficStats.getMobileTxBytes().coerceAtLeast(0L)
        var wr = -1L
        var wt = -1L
        if (Build.VERSION.SDK_INT >= 31) {
            wr = TrafficStats.getRxBytes("wlan0"); wt = TrafficStats.getTxBytes("wlan0")
        }
        if (wr < 0) wr = (rxTotal() - mr).coerceAtLeast(0L)
        if (wt < 0) wt = (txTotal() - mt).coerceAtLeast(0L)
        return longArrayOf(mr, mt, wr, wt)
    }

    fun day(c: Context, key: String): LongArray {
        val parts = prefs(c).getString("d$key", null)?.split(",")
        return LongArray(4) { parts?.get(it)?.toLong() ?: 0L }
    }

    @Synchronized
    fun sample(c: Context, speed: Long) {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val key = dayKey(now)
        val cur = counters()
        val boot = now - SystemClock.elapsedRealtime()
        val rebooted = abs(boot - p.getLong("boot", boot)) > 120000
        val first = !p.contains("last0")
        val sameDay = p.getString("day", "") == key
        val delta = LongArray(4) {
            val last = p.getLong("last$it", cur[it])
            if (first || !sameDay) 0L else if (rebooted || cur[it] < last) cur[it] else cur[it] - last
        }
        val total = day(c, key)
        for (i in 0..3) total[i] += delta[i]
        var used = p.getLong("pkgUsed", 0L) + delta[0] + delta[1]
        if (p.getBoolean("pkgWifi", false)) used += delta[2] + delta[3]
        val e = p.edit()
        for (i in 0..3) e.putLong("last$i", cur[i])
        e.putString("d$key", total.joinToString(",")).putString("day", key)
        e.putLong("boot", boot).putLong("pkgUsed", used)
        e.putLong("down", total[0] + total[2]).putLong("up", total[1] + total[3]).apply()
    }

    @Suppress("DEPRECATION")
    fun hasAccess(c: Context) = c.getSystemService(AppOpsManager::class.java).checkOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED

    /** Android's own records; needs Usage Access */
    @Suppress("DEPRECATION")
    fun system(c: Context, start: Long, end: Long): LongArray? {
        if (!hasAccess(c)) return null
        return runCatching {
            val m = c.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
            val a = m.querySummaryForDevice(ConnectivityManager.TYPE_MOBILE, null, start, end)
            val w = m.querySummaryForDevice(ConnectivityManager.TYPE_WIFI, null, start, end)
            longArrayOf(a.rxBytes, a.txBytes, w.rxBytes, w.txBytes)
        }.getOrNull()
    }
}
