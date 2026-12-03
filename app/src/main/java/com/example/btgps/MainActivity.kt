package com.example.btgps

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvInfo = findViewById(R.id.tvInfo)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)

        btnStart.setOnClickListener {
            if (!hasAllPerms()) { requestPermissions(REQUIRED, REQ_PERMS); return@setOnClickListener }
            val bt = BluetoothAdapter.getDefaultAdapter()
            if (bt == null) { tvStatus.text = "Bluetooth not supported"; return@setOnClickListener }
            if (!bt.isEnabled) startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            startService(Intent(this, BtGpsService::class.java))
            tvStatus.text = "Service started"
        }
        btnStop.setOnClickListener {
            stopService(Intent(this, BtGpsService::class.java))
            tvStatus.text = "Service stopped"
        }

        tvInfo.text = ("工作流程：\n" +
            "1. 先在系统蓝牙设置里与目标设备配对 (PIN 0000)\n" +
            "2. 点 START 启动 SPP Server\n" +
            "3. 在客户端 (车机/电脑/另一台安卓) 连接本机蓝牙\n" +
            "4. 客户端应收到 \$GPGGA / \$GPRMC / \$GPVTG 流\n\n" +
            "UUID: 00001101-0000-1000-8000-00805F9B34FB (SPP)")
    }

    private fun hasAllPerms(): Boolean = REQUIRED.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS && hasAllPerms()) {
            startService(Intent(this, BtGpsService::class.java))
            tvStatus.text = "Service started"
        }
    }
}
