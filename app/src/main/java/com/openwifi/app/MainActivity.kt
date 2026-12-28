package com.openwifi.app

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.openwifi.app.vpn.OpenWifiVpnService

class MainActivity : AppCompatActivity() {

    private lateinit var btnPower: FrameLayout
    private lateinit var tvPowerIcon: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvHint: TextView
    private lateinit var tvDnsInfo: TextView
    private lateinit var tvStrategyInfo: TextView
    private lateinit var tvLog: TextView
    private lateinit var btnSettings: Button
    private lateinit var btnAutoTune: Button

    @Volatile
    private var isTuning = false

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startVpnService()
        } else {
            Toast.makeText(this, "Нужно разрешить VPN-подключение для работы OpenWIFI", Toast.LENGTH_LONG).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        prepareAndStartVpn()
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val running = intent?.getBooleanExtra(OpenWifiVpnService.EXTRA_RUNNING, false) ?: false
            val log = intent?.getStringExtra(OpenWifiVpnService.EXTRA_LOG) ?: ""
            if (!isTuning) {
                updateUi(running, log)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnPower = findViewById(R.id.btnPower)
        tvPowerIcon = findViewById(R.id.tvPowerIcon)
        tvStatus = findViewById(R.id.tvStatus)
        tvHint = findViewById(R.id.tvHint)
        tvDnsInfo = findViewById(R.id.tvDnsInfo)
        tvStrategyInfo = findViewById(R.id.tvStrategyInfo)
        tvLog = findViewById(R.id.tvLog)
        btnSettings = findViewById(R.id.btnSettings)
        btnAutoTune = findViewById(R.id.btnAutoTune)

        btnPower.setOnClickListener {
            if (isTuning) return@setOnClickListener
            if (OpenWifiVpnService.isRunning) {
                stopVpnService()
            } else {
                checkPermissionsAndStart()
            }
        }

        btnSettings.setOnClickListener {
            if (isTuning) return@setOnClickListener
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnAutoTune.setOnClickListener {
            if (!isTuning) {
                startAutoTune()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(OpenWifiVpnService.BROADCAST_STATUS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statusReceiver, filter)
        }
        refreshInfoCards()
        if (!isTuning) {
            updateUi(OpenWifiVpnService.isRunning, OpenWifiVpnService.lastLog)
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {
        }
    }

    private fun startAutoTune() {
        isTuning = true
        if (OpenWifiVpnService.isRunning) {
            stopVpnService()
        }

        btnAutoTune.isEnabled = false
        btnAutoTune.text = "⏳ Идёт автоподбор..."
        btnPower.isEnabled = false
        btnSettings.isEnabled = false
        tvStatus.text = "Автоподбор..."
        tvStatus.setTextColor(Color.parseColor("#58A6FF"))
        tvHint.text = "Тестируем DNS и стратегии под вашего провайдера"

        Thread {
            // Give VPN a moment to fully stop if it was running
            Thread.sleep(400)
            val result = AutoTuner.run(this) { msg ->
                runOnUiThread {
                    tvLog.text = msg
                }
            }
            runOnUiThread {
                isTuning = false
                btnAutoTune.isEnabled = true
                btnAutoTune.text = "⚡ Автоподбор DNS и стратегии"
                btnPower.isEnabled = true
                btnSettings.isEnabled = true
                refreshInfoCards()
                tvLog.text = result.summary
                if (result.success) {
                    Toast.makeText(this, "Подобрано! Подключаем OpenWIFI...", Toast.LENGTH_SHORT).show()
                    checkPermissionsAndStart()
                } else {
                    updateUi(false, result.summary)
                    Toast.makeText(this, "Не удалось подтвердить обход автоматически", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun refreshInfoCards() {
        val dns1 = AppPrefs.getDns1(this)
        val dns2 = AppPrefs.getDns2(this)
        tvDnsInfo.text = if (dns2.isNotEmpty()) "DNS: $dns1  /  $dns2" else "DNS: $dns1"
        tvStrategyInfo.text = "Стратегия: ${AppPrefs.getPresetName(this)} (${AppPrefs.getCmdArgs(this)})"
    }

    private fun updateUi(running: Boolean, log: String) {
        if (running) {
            btnPower.setBackgroundResource(R.drawable.bg_power_on)
            tvPowerIcon.setTextColor(Color.parseColor("#3FB950"))
            tvStatus.text = "Подключено"
            tvStatus.setTextColor(Color.parseColor("#3FB950"))
            tvHint.text = "Обход DPI активен для всех приложений"
        } else {
            btnPower.setBackgroundResource(R.drawable.bg_power_off)
            tvPowerIcon.setTextColor(Color.parseColor("#8B949E"))
            tvStatus.text = "Отключено"
            tvStatus.setTextColor(Color.parseColor("#8B949E"))
            tvHint.text = "Нажмите на кнопку для запуска обхода DPI"
        }
        if (log.isNotEmpty()) {
            tvLog.text = log
        }
    }

    private fun checkPermissionsAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        prepareAndStartVpn()
    }

    private fun prepareAndStartVpn() {
        val intent = VpnService.prepare(this)
        if (intent != null) {
            vpnPermissionLauncher.launch(intent)
        } else {
            startVpnService()
        }
    }

    private fun startVpnService() {
        tvStatus.text = "Подключение..."
        tvStatus.setTextColor(Color.parseColor("#D29922"))
        val intent = Intent(this, OpenWifiVpnService::class.java).apply {
            action = OpenWifiVpnService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun stopVpnService() {
        val intent = Intent(this, OpenWifiVpnService::class.java).apply {
            action = OpenWifiVpnService.ACTION_STOP
        }
        startService(intent)
    }
}
