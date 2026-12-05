package com.example.btgps

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/**
 * 将本机 GPS 位置通过蓝牙 SPP (RFCOMM) 以 NMEA 0183 协议广播出去。
 * 客户端：车机、笔记本、另一台安卓的 "Bluetooth GPS Provider" App 等。
 */
class BtGpsService : Service() {

    companion object {
        const val TAG = "BtGpsService"
        const val CHANNEL_ID = "btgps_channel"
        const val NOTIF_ID = 0xB76

        // 标准 SPP UUID
        val SPP_UUID: java.util.UUID = java.util.UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val SPP_NAME = "BTGPS"

        const val DEFAULT_INTERVAL_MS = 1000L   // 默认 1Hz
        const val MIN_DIST_M = 0f

        /** 静态运行标志，供 Widget 读取 */
        @Volatile
        var runningStatic = false
            private set
    }

    private val binder = LocalBinder()
    inner class LocalBinder : Binder() { fun getService() = this@BtGpsService }
    override fun onBind(intent: Intent?): IBinder = binder

    private var wakeLock: PowerManager.WakeLock? = null
    private var serverThread: Thread? = null
    @Volatile var running = false
        private set

    private val clients = ConcurrentLinkedQueue<OutputStream>()

    // TCP 输出
    private var tcpServerSocket: java.net.ServerSocket? = null
    private val tcpClients = ConcurrentLinkedQueue<OutputStream>()
    @Volatile private var tcpEnabled = false
    private var tcpThread: Thread? = null
    private val TCP_PORT = 50008

    // 最近一次位置 & 卫星
    @Volatile private var lastLoc: Location? = null
    private var satelliteCountActive = 0

    // 位置历史（用于时间滤波大圆 COG）
    private val recentPositions = java.util.ArrayDeque<Location>(10)
    private val MAX_COG_HISTORY = 5   // 用最近 5 个点（约 5 秒 @1Hz）
    private val MIN_DISTANCE_M = 3.0   // 至少 3 米才重算航向，避免静止时抖动

    // 卫星详细列表（用于 GSA / GSV）
    data class Sat(
        val svid: Int,
        val constType: Int,    // GnssStatus.CONSTELLATION_*
        val elevation: Float,   // 度
        val azimuth: Float,    // 度
        val snr: Float,        // dB-Hz
        val usedInFix: Boolean
    ) {
        /** 该卫星对应的 Talker ID */
        fun talker(): String = when (constType) {
            GnssStatus.CONSTELLATION_GPS -> "GP"
            GnssStatus.CONSTELLATION_GLONASS -> "GL"
            GnssStatus.CONSTELLATION_BEIDOU -> "GB"
            GnssStatus.CONSTELLATION_GALILEO -> "GA"
            GnssStatus.CONSTELLATION_QZSS -> "QZ"
            else -> "GN"
        }
    }
    @Volatile private var sats: List<Sat> = emptyList()

    // 传感器状态
    private var sensorManager: SensorManager? = null
    private var rotationMatrix = FloatArray(9)
    private var inclinationMatrix = FloatArray(9)
    private var orientation = FloatArray(3)
    @Volatile private var magHeadingDeg: Float = Float.NaN   // 磁力计算出来的磁航向
    @Volatile private var pressureHpa: Float = Float.NaN      // 气压计

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            when (event.sensor.type) {
                Sensor.TYPE_ROTATION_VECTOR -> {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientation)
                    // orientation[0] = 弧度，[-π, π]，从北顺时针
                    val rad = orientation[0]
                    var deg = Math.toDegrees(rad.toDouble()).toFloat()
                    if (deg < 0) deg += 360f
                    magHeadingDeg = deg
                }
                Sensor.TYPE_PRESSURE -> {
                    pressureHpa = event.values[0]
                }
            }
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    private val executor = Executors.newCachedThreadPool()

    private var locationManager: LocationManager? = null
    private var gpsListener: LocationListener? = null

    // 状态回调到 Activity
    var onStatusChange: ((String) -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "btgps:wakelock")
        wakeLock?.acquire()
    }

    @Volatile private var requestedChannel = 0   // 0=自动, 1~10=指定通道
    @Volatile private var intervalMs = DEFAULT_INTERVAL_MS   // 输出间隔

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        requestedChannel = intent?.getIntExtra("channel", 0) ?: 0
        intervalMs = intent?.getLongExtra("rate_ms", DEFAULT_INTERVAL_MS) ?: DEFAULT_INTERVAL_MS
        tcpEnabled = intent?.getBooleanExtra("tcp_enabled", false) ?: false
        runningStatic = true
        BtGpsWidgetProvider.updateAllWidgets(this, true)
        // Android 14 (API 34) 必须显式传入 FOREGROUND_SERVICE_TYPE，否则 startForeground 抛异常
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIF_ID,
                buildNotification("BT GPS Server running"),
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIF_ID, buildNotification("BT GPS Server running"))
        }
        try {
            startServer()
            if (tcpEnabled) startTcpServer()
            startLocation()
        } catch (e: Exception) {
            postStatus("启动失败: ${e.message}")
            Log.e(TAG, "onStartCommand error", e)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        runningStatic = false
        BtGpsWidgetProvider.updateAllWidgets(this, false)
        try { clients.forEach { runCatching { it.close() } }; clients.clear() } catch (_: Exception) {}
        // 关闭 TCP
        try { tcpClients.forEach { runCatching { it.close() } }; tcpClients.clear() } catch (_: Exception) {}
        try { tcpServerSocket?.close() } catch (_: Exception) {}
        tcpThread?.interrupt()
        serverThread?.interrupt()
        stopLocation()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    // ---------------- 蓝牙 SPP Server（监听电脑/客户端连入） ----------------
    private fun startServer() {
        if (running) return
        running = true
        serverThread = Thread {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || !adapter.isEnabled) {
                postStatus("Bluetooth disabled")
                running = false
                return@Thread
            }
            var serverSocket: BluetoothServerSocket? = null
            try {
                serverSocket = if (requestedChannel > 0) {
                    // 通过反射调用 hidden API 指定 RFCOMM 通道
                    postStatus("正在监听指定 RFCOMM 通道 $requestedChannel ...")
                    try {
                        val m = adapter.javaClass.getMethod(
                            "listenUsingRfcommOn", Int::class.javaPrimitiveType
                        )
                        @Suppress("UNCHECKED_CAST")
                        m.invoke(adapter, requestedChannel) as BluetoothServerSocket
                    } catch (e: Exception) {
                        postStatus("指定通道失败 (${e.message})，回退到自动分配")
                        adapter.listenUsingRfcommWithServiceRecord(SPP_NAME, SPP_UUID)
                    }
                } else {
                    postStatus("正在监听 SPP 服务（自动分配通道）...")
                    adapter.listenUsingRfcommWithServiceRecord(SPP_NAME, SPP_UUID)
                }

                // 尝试获取实际监听的通道号（hidden API）
                val localChannel = try {
                    val m = serverSocket!!.javaClass.getMethod("getChannel")
                    m.invoke(serverSocket) as Int
                } catch (_: Exception) { -1 }

                val chStr = if (localChannel > 0) " (实际通道 $localChannel)" else ""
                postStatus("SPP 服务已启动$chStr，等待客户端连接...")

                while (running) {
                    try {
                        val client: BluetoothSocket = serverSocket!!.accept()
                        executor.execute { handleClient(client) }
                    } catch (_: Exception) {
                        if (!running) break
                    }
                }
            } catch (e: Exception) {
                postStatus("Server error: ${e.message}")
            } finally {
                runCatching { serverSocket?.close() }
            }
            running = false
        }.also { it.start() }
    }

    private fun handleClient(socket: BluetoothSocket) {
        try {
            val out = socket.outputStream
            clients.add(out)
            postStatus("客户端已连接: ${socket.remoteDevice?.address ?: "?"} (总数=${clients.size})")
            // 保持线程直到 socket 关闭
            while (running && socket.isConnected) {
                try { Thread.sleep(500) } catch (_: InterruptedException) { break }
            }
        } catch (_: Exception) {
        } finally {
            try { clients.remove(socket.outputStream); socket.close() } catch (_: Exception) {}
            postStatus("客户端断开 (总数=${clients.size})")
        }
    }

    // ---------------- TCP Server（WiFi/TCP 输出） ----------------
    private fun startTcpServer() {
        tcpThread = Thread {
            try {
                tcpServerSocket = java.net.ServerSocket(TCP_PORT)
                postStatus("TCP 输出已启动: 端口 $TCP_PORT")
                while (running) {
                    try {
                        val client = tcpServerSocket!!.accept()
                        executor.execute {
                            try {
                                val out = client.outputStream
                                tcpClients.add(out)
                                postStatus("TCP 客户端已连接: ${client.inetAddress.hostAddress} (总数=${tcpClients.size})")
                                // 保持线程
                                while (running && client.isConnected) {
                                    try { Thread.sleep(500) } catch (_: InterruptedException) { break }
                                }
                            } catch (_: Exception) {
                            } finally {
                                try { tcpClients.remove(client.outputStream); client.close() } catch (_: Exception) {}
                                postStatus("TCP 客户端断开 (总数=${tcpClients.size})")
                            }
                        }
                    } catch (_: Exception) {
                        if (!running) break
                    }
                }
            } catch (e: Exception) {
                postStatus("TCP 启动失败: ${e.message}")
            }
        }.also { it.start() }
    }

    // ---------------- Location 监听 ----------------
    @Suppress("MissingPermission")
    private fun startLocation() {
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        gpsListener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                lastLoc = loc
                broadcastNmea(loc)
            }
            override fun onProviderDisabled(provider: String) {}
            override fun onProviderEnabled(provider: String) {}
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(p: String?, st: Int, extras: android.os.Bundle?) {}
        }
        locationManager?.requestLocationUpdates(
            LocationManager.GPS_PROVIDER,
            intervalMs,
            MIN_DIST_M,
            gpsListener!!,
            Looper.getMainLooper()
        )
        // 卫星数
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            locationManager?.registerGnssStatusCallback(object : GnssStatus.Callback() {
                override fun onSatelliteStatusChanged(status: GnssStatus) {
                    val list = ArrayList<Sat>(status.satelliteCount)
                    for (i in 0 until status.satelliteCount) {
                        list.add(Sat(
                            svid = status.getSvid(i),
                            constType = try { status.getConstellationType(i) } catch (_: Throwable) { GnssStatus.CONSTELLATION_GPS },
                            elevation = status.getElevationDegrees(i),
                            azimuth = status.getAzimuthDegrees(i),
                            snr = status.getCn0DbHz(i),
                            usedInFix = status.usedInFix(i)
                        ))
                    }
                    sats = list
                    satelliteCountActive = list.count { it.usedInFix }
                }
            }, android.os.Handler(Looper.getMainLooper()))
        }
        postStatus("GPS listener started")

        // 启动传感器（磁航向 + 气压计）
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensorManager?.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI)
        }
        sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let {
            sensorManager?.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    private fun stopLocation() {
        runCatching { gpsListener?.let { locationManager?.removeUpdates(it) } }
        runCatching { sensorManager?.unregisterListener(sensorListener) }
    }

    // ---------------- 时间滤波大圆 COG ----------------
    /**
     * 用最近 N 个位置点计算平滑航向（大圆几何），避免 GPS bearing 抖动。
     * 从队列最早一点到当前点计算初始方位角。
     */
    private fun computeSmoothedCourse(current: Location): Double {
        // 加入历史
        synchronized(recentPositions) {
            recentPositions.addLast(current)
            while (recentPositions.size > MAX_COG_HISTORY) {
                recentPositions.removeFirst()
            }
            if (recentPositions.size < 2) {
                // 点太少，回退到 GPS 自带 bearing
                return if (current.hasBearing()) current.bearing.toDouble() else 0.0
            }
            val oldest = recentPositions.peekFirst() ?: return 0.0
            val distM = FloatArray(1)
            Location.distanceBetween(
                oldest.latitude, oldest.longitude,
                current.latitude, current.longitude,
                distM
            )
            if (distM[0] < MIN_DISTANCE_M) {
                // 移动距离太短，保持上一次的航向（如果有）
                return if (current.hasBearing()) current.bearing.toDouble() else 0.0
            }
            // 计算大圆初始方位角
            val lat1 = Math.toRadians(oldest.latitude)
            val lon1 = Math.toRadians(oldest.longitude)
            val lat2 = Math.toRadians(current.latitude)
            val dLon = Math.toRadians(current.longitude - oldest.longitude)
            val y = Math.sin(dLon) * Math.cos(lat2)
            val x = Math.cos(lat1) * Math.sin(lat2) -
                    Math.sin(lat1) * Math.cos(lat2) * Math.cos(dLon)
            var bearing = Math.toDegrees(Math.atan2(y, x))
            if (bearing < 0) bearing += 360.0
            return bearing
        }
    }

    // ---------------- NMEA 拼装 ----------------
    private fun broadcastNmea(loc: Location) {
        val time = nmeaTime(loc.time)
        val date = nmeaDate(loc.time)
        val lat = toNmeaLat(loc.latitude)
        val lon = toNmeaLon(loc.longitude)
        val fixQ = if (loc.accuracy > 0) 1 else 0
        val hdop = if (loc.hasAccuracy()) (loc.accuracy / 5f) else 1f
        val pdop = hdop * 1.2f
        val vdop = hdop * 0.8f
        val alt = if (loc.hasAltitude()) loc.altitude else 0.0
        val geoidSep = 0.0  // WGS84 椭球与海平面差，简化
        val speedKn = if (loc.hasSpeed()) loc.speed * 1.9438445f else 0f  // m/s → kn
        // 使用时间滤波大圆计算的平滑航向，替代 loc.bearing
        val course = computeSmoothedCourse(loc)

        val out = StringBuilder(4096)

        fun emit(s: String) { out.append(s).append("\r\n") }

        // ---- 决定 Talker ID ----
        // 若参与 fix 的卫星来自 ≥2 个星座 → 用 "GN"（多星座通用）
        // 若只有单一星座 → 用对应前缀（GP/GL/GB/GA）
        val constellationsUsed = sats.filter { it.usedInFix }.map { it.constType }.toSet()
        val primaryTalker: String = when {
            constellationsUsed.size >= 2 -> "GN"
            constellationsUsed.size == 1 -> when (constellationsUsed.first()) {
                GnssStatus.CONSTELLATION_GPS -> "GP"
                GnssStatus.CONSTELLATION_GLONASS -> "GL"
                GnssStatus.CONSTELLATION_BEIDOU -> "GB"
                GnssStatus.CONSTELLATION_GALILEO -> "GA"
                else -> "GN"
            }
            else -> "GP"
        }

        // 1) GGA：定位/时间/卫星/HDOP/海拔（用 primaryTalker）
        emit(build(primaryTalker, "GGA",
            "$time,${lat.first},${lat.second},${lon.first},${lon.second},$fixQ,$satelliteCountActive," +
            "${"%.1f".format(hdop)},${"%.1f".format(alt)},M,${"%.1f".format(geoidSep)},M,,"))

        // 1b) GNS：多星座合并定位句（与 GGA 类似，talker 固定 GN）
        // GNS: $xxGNS,time,lat,N,lon,E,mode,sats,hdop,alt,geoidSep,age,refStation*cs
        // mode: 各星座定位模式字符，如 "N"=无, "A"=自主, "D"=差分, "F"=浮点, "R"=RTK
        val modeChar = if (fixQ > 0) "A" else "N"
        // 多星座时 mode 字段拼接（最多 4 个星座）
        val modeField = when (constellationsUsed.size) {
            0 -> "N,"
            1 -> "$modeChar,"
            else -> List(constellationsUsed.size) { modeChar }.joinToString("") + ","
        }
        emit(build("GN", "GNS",
            "$time,${lat.first},${lat.second},${lon.first},${lon.second}," +
            "$modeField$satelliteCountActive,${"%.1f".format(hdop)},${"%.1f".format(alt)},M,,"))

        // 2) GSA：按星座分组输出每组一句
        val byConstellation: Map<Int, List<Sat>> = sats.filter { it.usedInFix }.groupBy { it.constType }
        for ((con, group) in byConstellation) {
            val t = when (con) {
                GnssStatus.CONSTELLATION_GPS -> "GP"
                GnssStatus.CONSTELLATION_GLONASS -> "GL"
                GnssStatus.CONSTELLATION_BEIDOU -> "GB"
                GnssStatus.CONSTELLATION_GALILEO -> "GA"
                else -> "GN"
            }
            val usedField = StringBuilder()
            for (i in 0..11) {
                usedField.append(',')
                if (i < group.size) usedField.append("%02d".format(group[i].svid))
            }
            emit(build(t, "GSA",
                "A,3$usedField,${"%.1f".format(pdop)},${"%.1f".format(hdop)},${"%.1f".format(vdop)}"))
        }
        // 如果还没有 used satellites，但有卫星在天空，至少发一个 GP GSA（兼容老客户端）
        if (byConstellation.isEmpty()) {
            emit(build("GP", "GSA", "A,1,,,,,,,,,,,,,,${"%.1f".format(pdop)},${"%.1f".format(hdop)},${"%.1f".format(vdop)}"))
        }

        // 3) GSV：按星座分组，每组按 4 句分页输出
        val satsByTalker: Map<String, List<Sat>> = sats.groupBy { it.talker() }
        for ((t, group) in satsByTalker) {
            val total = group.size
            val sentences = (total + 3) / 4
            for (page in 0 until sentences) {
                val start = page * 4
                val end = minOf(start + 4, total)
                val body = StringBuilder("$total,$sentences,${page + 1}")
                for (i in start until end) {
                    val s = group[i]
                    body.append(",${"%02d".format(s.svid)},${"%02.0f".format(s.elevation)},${"%03.0f".format(s.azimuth)},${"%02.0f".format(s.snr)}")
                }
                emit(build(t, "GSV", body.toString()))
            }
        }

        // 4) RMC：推荐最小导航（用 primaryTalker）
        emit(build(primaryTalker, "RMC",
            "$time,A,${lat.first},${lat.second},${lon.first},${lon.second}," +
            "${"%.2f".format(speedKn)},${"%.2f".format(course)},$date,,A"))

        // 5) VTG：航迹/速度
        emit(build(primaryTalker, "VTG",
            "${"%.2f".format(course)},T,,M,${"%.2f".format(speedKn)},N,${"%.2f".format(speedKn * 1.852)},K,A"))

        // 6) GLL：地理位置（部分老设备需要）
        emit(build(primaryTalker, "GLL",
            "${lat.first},${lat.second},${lon.first},${lon.second},$time,A,A"))

        // 7) HDT：真航向
        emit(build(primaryTalker, "HDT", "${"%.2f".format(course)},T"))

        // 8) HDG：磁航向 + 磁偏角（需要磁力计）
        if (!magHeadingDeg.isNaN()) {
            // 用 GeomagneticField 计算当前位置的磁偏角 declination（东正西负）
            val declination = try {
                val gmf = GeomagneticField(
                    loc.latitude.toFloat(), loc.longitude.toFloat(), loc.altitude.toFloat(), loc.time
                )
                gmf.declination   // 度，东为正
            } catch (_: Exception) { 0f }

            // 磁航向 = 真航向 - 磁偏角（地磁北相对真北偏了 declination）
            // 简化：直接用磁力计输出 + 磁偏角修正
            val magHdg = magHeadingDeg
            val decStr = if (declination >= 0) "%.1f,E".format(declination) else "%.1f,W".format(-declination)
            emit(build(primaryTalker, "HDG", "${"%.2f".format(magHdg)},$decStr,,,"))
        }

        // 9) XDR：海拔占位 + 气压计（如果有）
        emit(build(primaryTalker, "XDR", "C,${"%.1f".format(alt)},M,ALT"))
        if (!pressureHpa.isNaN()) {
            emit(build(primaryTalker, "XDR", "P,${"%.2f".format(pressureHpa)},B,PRES"))

            // 9a) MDA：气象复合句（气压 + 温度）
            // MDA: $xxMDA,hang,hdec,mano,mdec,pressIn,presBar,airTempIn,airTempD,dewIn,dewD,hum,absHum,tend,history*cs
            val pressMbar = "%.1f".format(pressureHpa)
            val pressInHg = "%.2f".format(pressureHpa * 0.02953)   // hPa → inHg
            emit(build(primaryTalker, "MDA", ",,,$pressInHg,$pressMbar,,C,,,,,,"))

            // 9b) MMB：气压句（barometric）
            // MMB: $xxMMB,pressIn,presBar,I,B*cs
            emit(build(primaryTalker, "MMB", "$pressInHg,$pressMbar,I,B"))
        }

        // 10) ZDA：时间/日期/本地时区（航空/航海软件常用）
        val cal = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = loc.time
        val zdaDay = "%02d".format(cal.get(java.util.Calendar.DAY_OF_MONTH))
        val zdaMonth = "%02d".format(cal.get(java.util.Calendar.MONTH) + 1)
        val zdaYear = "%04d".format(cal.get(java.util.Calendar.YEAR))
        // 本地时区偏移（小时+分钟）
        val tzOffsetMs = java.util.TimeZone.getDefault().getOffset(loc.time)
        val tzHours = tzOffsetMs / 3600000
        val tzMinutes = Math.abs(tzOffsetMs % 3600000) / 60000
        emit(build(primaryTalker, "ZDA", "$time,$zdaDay,$zdaMonth,$zdaYear,$tzHours,$tzMinutes"))

        // 11) GST：伪距误差统计（基于 accuracy 估算）
        // GST: $xxGST,time,rms,sdevLat,sdevLon,sdevAlt,beta,alpha*cs
        // 用 loc.accuracy (68% 置信度半径) 近似标准差
        val sdev2d = if (loc.hasAccuracy()) loc.accuracy else 5.0f
        val sdevLat = sdev2d / 111320.0   // 度
        val sdevLon = sdev2d / (111320.0 * Math.cos(Math.toRadians(loc.latitude)))
        val sdevAlt = sdev2d * 1.5        // 高度通常差一些
        val rmsRange = "%.1f".format(sdev2d)
        val sdevLatStr = "%.4f".format(sdevLat)
        val sdevLonStr = "%.4f".format(sdevLon)
        val sdevAltStr = "%.1f".format(sdevAlt)
        emit(build(primaryTalker, "GST", "$time,$rmsRange,$sdevLatStr,$sdevLonStr,$sdevAltStr,,,"))

        val bytes = out.toString().toByteArray(Charsets.US_ASCII)

        val dead = mutableListOf<OutputStream>()
        clients.forEach { os ->
            try { os.write(bytes); os.flush() } catch (_: Exception) { dead.add(os) }
        }
        dead.forEach { clients.remove(it) }

        // 同步发送到 TCP 客户端
        if (tcpEnabled) {
            val tcpDead = mutableListOf<OutputStream>()
            tcpClients.forEach { os ->
                try { os.write(bytes); os.flush() } catch (_: Exception) { tcpDead.add(os) }
            }
            tcpDead.forEach { tcpClients.remove(it) }
        }
    }

    private fun build(talker: String, type: String, body: String): String {
        val content = "$talker$type,$body"
        var xor = 0
        for (c in content) xor = xor xor c.code
        return "$$content*%02X".format(xor)
    }

    private fun nmeaTime(ms: Long): String {
        val sdf = SimpleDateFormat("HHmmss.SS", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return sdf.format(Date(ms))
    }
    private fun nmeaDate(ms: Long): String {
        val sdf = SimpleDateFormat("ddMMyy", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return sdf.format(Date(ms))
    }
    private fun toNmeaLat(lat: Double): Pair<String,String> {
        val abs = Math.abs(lat)
        val deg = abs.toInt()
        val min = (abs - deg) * 60
        val dir = if (lat >= 0) "N" else "S"
        return "%02d%07.4f".format(deg, min) to dir
    }
    private fun toNmeaLon(lon: Double): Pair<String,String> {
        val abs = Math.abs(lon)
        val deg = abs.toInt()
        val min = (abs - deg) * 60
        val dir = if (lon >= 0) "E" else "W"
        return "%03d%07.4f".format(deg, min) to dir
    }

    // ---------------- 通知 ----------------
    private fun createChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "BT GPS Server", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(ch)
    }
    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("BT GPS Server")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun postStatus(msg: String) {
        Log.i(TAG, msg)
        mainHandler?.post { onStatusChange?.invoke(msg) }
    }
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
}
