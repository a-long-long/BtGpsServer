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

        // 通道选择列表：1~10（"自动" = 0 表示由系统分配）
        val channels = listOf("自动") + (1..10).map { "RFCOMM 通道 $it" }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, channels)
        spChannel.adapter = adapter
        spChannel.setSelection(0)  // 默认自动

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
            tvStatus.text = "正在启动 SPP 服务 (通道=${if (channel == 0) "自动" else channel})..."
            try {
                val svcIntent = Intent(this, BtGpsService::class.java)
                svcIntent.putExtra("channel", channel)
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

        tvInfo.text = ("工作流程：\n" +
            "1. 先在系统蓝牙设置里与电脑配对\n" +
            "2. 点 START 启动 SPP 服务（按钮变绿=运行中）\n" +
            "3. 在电脑上用蓝牙串口工具连接本机蓝牙\n" +
            "4. 电脑端应收到 \$GPGGA / \$GPRMC / \$GPVTG 流\n\n" +
            "UUID: 00001101-0000-1000-8000-00805F9B34FB (SPP)")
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
        if (running) {
            // 绿色背景表示运行中
            btnStart.setBackgroundColor(ContextCompat.getColor(this, android.R.color.holo_green_dark))
            btnStart.setTextColor(ContextCompat.getColor(this, android.R.color.white))
        } else {
            // 恢复默认
            btnStart.setBackgroundColor(ContextCompat.getColor(this, android.R.color.darker_gray))
            btnStart.setTextColor(ContextCompat.getColor(this, android.R.color.black))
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
