package com.example.btgps

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.widget.ArrayAdapter
import android.widget.Button
<<<<<<< HEAD
import android.widget.CheckBox
=======
>>>>>>> origin/main
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private val REQ_PERMS = 1001
    private val REQUIRED = mutableListOf(
        Manifest.permission.BLUETOOTH,
        Manifest.permission.BLUETOOTH_ADMIN,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE)
        }
    }.toTypedArray()

    private lateinit var tvStatus: TextView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var tvInfo: TextView
    private lateinit var spChannel: Spinner
    private lateinit var spRate: Spinner
<<<<<<< HEAD
    private lateinit var cbTcp: CheckBox
=======
>>>>>>> origin/main

    private var service: BtGpsService? = null
    private var isBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? BtGpsService.LocalBinder ?: return
            service = localBinder.getService()
            isBound = true
            service?.onStatusChange = { msg ->
                runOnUiThread { tvStatus.text = msg }
            }
            // 同步当前运行状态
            updateButtonState(service?.running == true)
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            isBound = false
            updateButtonState(false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvInfo = findViewById(R.id.tvInfo)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)
        spChannel = findViewById(R.id.spChannel)
        spRate = findViewById(R.id.spRate)
<<<<<<< HEAD
        cbTcp = findViewById(R.id.cbTcp)
=======
>>>>>>> origin/main

        // 通道选择列表：1~10（"自动" = 0 表示由系统分配）
        val channels = listOf("自动") + (1..10).map { "RFCOMM 通道 $it" }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, channels)
        spChannel.adapter = adapter
        spChannel.setSelection(0)  // 默认自动

        // 输出速率：1Hz / 5Hz / 10Hz
        val rates = listOf("1 Hz（1000ms）", "5 Hz（200ms）", "10 Hz（100ms）")
        val rateAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, rates)
        spRate.adapter = rateAdapter
        spRate.setSelection(0)  // 默认 1Hz

        btnStart.setOnClickListener {
            if (!hasAllPerms()) {
                requestPermissions(REQUIRED, REQ_PERMS)
                return@setOnClickListener
            }
            val bt = BluetoothAdapter.getDefaultAdapter()
            if (bt == null) {
                tvStatus.text = "Bluetooth not supported"
                return@setOnClickListener
            }
            if (!bt.isEnabled) {
                tvStatus.text = "请先开启蓝牙"
                startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                return@setOnClickListener
            }
            updateButtonState(true)
            val channel = spChannel.selectedItemPosition  // 0=自动, 1~10=通道号
            // 速率索引 → 毫秒：0→1000, 1→200, 2→100
            val rateMs = when (spRate.selectedItemPosition) {
                1 -> 200L
                2 -> 100L
                else -> 1000L
            }
            tvStatus.text = "正在启动 SPP (通道=${if (channel == 0) "自动" else channel}, ${1000/rateMs}Hz)..."
            try {
                val svcIntent = Intent(this, BtGpsService::class.java)
                svcIntent.putExtra("channel", channel)
                svcIntent.putExtra("rate_ms", rateMs)
<<<<<<< HEAD
                svcIntent.putExtra("tcp_enabled", cbTcp.isChecked)
=======
>>>>>>> origin/main
                startForegroundService(svcIntent)
                bindService(svcIntent, serviceConnection, BIND_AUTO_CREATE)
            } catch (e: Exception) {
                updateButtonState(false)
                tvStatus.text = "启动失败: ${e.message}"
            }
        }
        btnStop.setOnClickListener {
            unbindServiceSafely()
            stopService(Intent(this, BtGpsService::class.java))
            service = null
            isBound = false
            updateButtonState(false)
            tvStatus.text = "Service stopped"
        }

        tvInfo.text = ("使用说明\n" +
            "━━━━━━━━━━━━━━━━━━\n" +
            "1. 在系统蓝牙设置中与电脑配对\n" +
            "2. 选择 RFCOMM 通道（默认自动）\n" +
<<<<<<< HEAD
            "3. 选择输出速率（1/5/10 Hz）\n" +
            "4. 可选：启用 TCP 输出（端口 50008）\n" +
            "5. 点 START 启动服务\n" +
            "6. 电脑端用蓝牙串口或 TCP 连接\n\n" +
            "发送的 NMEA 语句：\n" +
            "GGA GNS GSA GSV RMC VTG GLL HDT HDG\n" +
            "XDR MDA MMB ZDA GST\n\n" +
            "BT UUID: 00001101-0000-1000-8000-00805F9B34FB\n" +
            "TCP: 手机IP:50008")
=======
            "3. 点 START 启动 SPP 服务\n" +
            "4. 电脑端用蓝牙串口工具连接本机\n\n" +
            "发送的 NMEA 语句：\n" +
            "GGA / GSA / GSV / RMC / VTG / GLL / HDT / HDG / XDR\n\n" +
            "UUID: 00001101-0000-1000-8000-00805F9B34FB")
>>>>>>> origin/main
    }

    override fun onStart() {
        super.onStart()
        // Activity 回到前台时，如果服务已在运行则绑定以同步状态
        val intent = Intent(this, BtGpsService::class.java)
        bindService(intent, serviceConnection, BIND_AUTO_CREATE)
    }

    override fun onStop() {
        super.onStop()
        unbindServiceSafely()
    }

    private fun unbindServiceSafely() {
        if (isBound) {
            try { unbindService(serviceConnection) } catch (_: Exception) {}
            isBound = false
        }
    }

    private fun updateButtonState(running: Boolean) {
        // 使用 selector drawable，通过 activated 状态切换绿/灰
        btnStart.isActivated = running
        if (running) {
            btnStart.text = "RUNNING"
        } else {
            btnStart.text = "START"
        }
    }

    private fun showDevicePicker() {
        // 已改回服务端模式，此方法保留空实现避免编译错误
    }

    private fun hasAllPerms(): Boolean = REQUIRED.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS && hasAllPerms()) {
            val svcIntent = Intent(this, BtGpsService::class.java)
            startForegroundService(svcIntent)
            bindService(svcIntent, serviceConnection, BIND_AUTO_CREATE)
        }
    }
}
