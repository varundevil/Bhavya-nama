package com.bhavyanamam.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.bhavyanamam.app.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results[Manifest.permission.RECORD_AUDIO] == true) {
            startListenerService()
        } else {
            Toast.makeText(this, "Microphone permission is required", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ChantRepository.init(this)

        lifecycleScope.launch {
            ChantRepository.stats.collect { stats ->
                binding.tvTodayCount.text = "%,d".format(stats.todayCount)
                binding.tvAllTimeCount.text = "∞ All-Time: %,d".format(stats.allTimeCount)
                binding.btnToggle.text = if (stats.isListening) "Stop Listening" else "Start Always-On Listening"
                binding.tvStatus.text = stats.statusText
            }
        }

        binding.btnToggle.setOnClickListener {
            if (ChantRepository.stats.value.isListening) {
                stopService(Intent(this, KrishnaListenerService::class.java))
            } else {
                checkPermissionsAndStart()
            }
        }

        binding.btnBatterySettings.setOnClickListener {
            requestBatteryOptimizationExemption()
        }
    }

    private fun checkPermissionsAndStart() {
        val required = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            required.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) {
            startListenerService()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun startListenerService() {
        val intent = Intent(this, KrishnaListenerService::class.java).apply {
            action = KrishnaListenerService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun requestBatteryOptimizationExemption() {
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } else {
            Toast.makeText(this, "Already allowed to run all day!", Toast.LENGTH_SHORT).show()
        }
    }
}
