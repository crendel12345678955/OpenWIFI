package com.openwifi.app

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat

class SettingsActivity : AppCompatActivity() {

    private var selectedPresetName = AppPrefs.DEFAULT_PRESET_NAME

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val btnBack = findViewById<Button>(R.id.btnBack)
        val etDns1 = findViewById<EditText>(R.id.etDns1)
        val etDns2 = findViewById<EditText>(R.id.etDns2)
        val etCmdArgs = findViewById<EditText>(R.id.etCmdArgs)
        val swIpv6 = findViewById<SwitchCompat>(R.id.swIpv6)
        val btnSave = findViewById<Button>(R.id.btnSave)

        // Load saved values
        etDns1.setText(AppPrefs.getDns1(this))
        etDns2.setText(AppPrefs.getDns2(this))
        etCmdArgs.setText(AppPrefs.getCmdArgs(this))
        selectedPresetName = AppPrefs.getPresetName(this)
        swIpv6.isChecked = AppPrefs.isIpv6Enabled(this)

        btnBack.setOnClickListener { finish() }

        // DNS Presets
        findViewById<Button>(R.id.btnDnsQuad9).setOnClickListener {
            etDns1.setText("9.9.9.9")
            etDns2.setText("149.112.112.112")
        }
        findViewById<Button>(R.id.btnDnsAdGuard).setOnClickListener {
            etDns1.setText("94.140.14.14")
            etDns2.setText("94.140.15.15")
        }
        findViewById<Button>(R.id.btnDnsYandex).setOnClickListener {
            etDns1.setText("77.88.8.8")
            etDns2.setText("77.88.8.1")
        }
        findViewById<Button>(R.id.btnDnsComss).setOnClickListener {
            etDns1.setText("83.220.169.155")
            etDns2.setText("212.109.195.93")
        }
        findViewById<Button>(R.id.btnDnsCloudflare).setOnClickListener {
            etDns1.setText("1.1.1.1")
            etDns2.setText("1.0.0.1")
        }
        findViewById<Button>(R.id.btnDnsGoogle).setOnClickListener {
            etDns1.setText("8.8.8.8")
            etDns2.setText("8.8.4.4")
        }

        // DPI Strategy Presets
        findViewById<Button>(R.id.btnPresetUniversal).setOnClickListener {
            selectedPresetName = "Универсальная"
            etCmdArgs.setText("-s1 -o1 -Ar -o1 -At -f-1 -r1+s -As")
        }
        findViewById<Button>(R.id.btnPresetYoutube).setOnClickListener {
            selectedPresetName = "YouTube / Discord"
            etCmdArgs.setText("-o1 -o25+s -T3 -At -f-1 -r1+s -As -s1 -o1+s -s-1")
        }
        findViewById<Button>(R.id.btnPresetDisorder).setOnClickListener {
            selectedPresetName = "Агрессивная"
            etCmdArgs.setText("-d1 -o1 -f-1 -t3 -r1+s")
        }
        findViewById<Button>(R.id.btnPresetTls).setOnClickListener {
            selectedPresetName = "TLS Split"
            etCmdArgs.setText("-s1 -r1+s")
        }

        btnSave.setOnClickListener {
            val dns1 = etDns1.text.toString().trim()
            val dns2 = etDns2.text.toString().trim()
            val args = etCmdArgs.text.toString().trim()

            if (dns1.isEmpty()) {
                Toast.makeText(this, "Укажите основной DNS-сервер", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            AppPrefs.save(
                context = this,
                dns1 = dns1,
                dns2 = dns2,
                cmdArgs = args,
                presetName = selectedPresetName,
                ipv6Enabled = swIpv6.isChecked
            )
            Toast.makeText(this, "Настройки сохранены. Переподключите OpenWIFI.", Toast.LENGTH_LONG).show()
            finish()
        }
    }
}
