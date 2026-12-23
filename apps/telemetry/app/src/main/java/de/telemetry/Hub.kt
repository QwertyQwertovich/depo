package de.telemetry

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.util.concurrent.Executor

/** Единая точка сбора: работает, пока открыт экран или идёт запись. */
@SuppressLint("StaticFieldLeak")
object Hub {
    lateinit var ctx: Context; private set
    lateinit var gnss: Gnss; private set
    lateinit var cells: Cells; private set
    lateinit var device: Device; private set
    lateinit var sensors: Sensors; private set
    private lateinit var fast: Handler
    private lateinit var slow: Handler
    private val clients = HashSet<String>()
    private var everything = false
    private var ready = false

    @Synchronized fun init(c: Context) {
        if (ready) return
        ready = true
        ctx = c.applicationContext
        fast = Handler(HandlerThread("hub-fast").apply { start() }.looper)
        slow = Handler(HandlerThread("hub-slow").apply { start() }.looper)
        gnss = Gnss(ctx, fast)
        cells = Cells(ctx, Executor { slow.post(it) })
        device = Device(ctx)
        sensors = Sensors(ctx, fast)
    }

    /** Последние пять минут для графиков на экранах. */
    private val hist = HashMap<String, ArrayDeque<Double>>()
    private fun push(k: String, v: Double?) = synchronized(hist) {
        val q = hist.getOrPut(k) { ArrayDeque() }; q.addLast(v ?: Double.NaN); if (q.size > 300) q.removeFirst()
    }
    fun history(k: String): DoubleArray = synchronized(hist) { hist[k]?.toDoubleArray() ?: DoubleArray(0) }

    fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private val tick = object : Runnable {
        override fun run() {
            slow.postDelayed(this, 1000)
            runCatching { cells.poll() }.onFailure { Log.w("telemetry", "cells", it) }
            runCatching { device.poll() }.onFailure { Log.w("telemetry", "device", it) }
            val g = gnss.state.value; val d = device.state.value; val c = cells.state.value
            push("speed", g.location?.takeIf { g.fresh && it.hasSpeed() }?.speed?.times(3.6)); push("cn0", g.avgCn0)
            push("dbm", c.mainDbm?.toDouble()); push("wifi", c.wifi?.rssi?.toDouble()); push("rx", c.rxBps / 1e6); push("tx", c.txBps / 1e6)
            push("cpu", d.cpuLoad); push("gpu", d.gpuLoad); push("cput", d.cpuTemp); push("gput", d.gpuTemp); push("skin", d.skinTemp)
            push("watt", d.battery?.watts); push("batt", d.battery?.tempC)
        }
    }

    @Synchronized fun acquire(who: String) {
        val first = clients.isEmpty()
        clients += who
        gnss.start()
        sensors.update(true, everything)
        if (first) { slow.removeCallbacks(tick); slow.post(tick) }
    }

    @Synchronized fun release(who: String) {
        if (!clients.remove(who) || clients.isNotEmpty()) return
        gnss.stop(); sensors.update(false, false)
        slow.removeCallbacks(tick); slow.post { cells.stop() }
    }

    /** Экран «Датчики» просит включить вообще все. */
    @Synchronized fun allSensors(on: Boolean) { everything = on; sensors.update(clients.isNotEmpty(), on) }

    /** После выдачи разрешений: датчик шагов и GPS до этого не регистрировались. */
    @Synchronized fun permissionsChanged() {
        if (clients.isEmpty()) return
        sensors.update(false, false); sensors.update(true, everything); gnss.start()
    }
}
