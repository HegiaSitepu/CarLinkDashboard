package com.carlink.dashboard

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.carlink.dashboard.databinding.ActivityMainBinding
import com.carlink.dashboard.databinding.DialogDisplaySettingsBinding
import com.carlink.dashboard.databinding.DialogLogsBinding
import com.carlink.dashboard.service.HeadUnitSessionService
import com.carlink.dashboard.ui.CarDashboardActivity
import com.carlink.dashboard.util.AppPreferences
import com.carlink.dashboard.util.DisplayConfig
import com.carlink.dashboard.util.LocalLogBuffer
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: AppPreferences

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val granted = results.count { it.value }
            LocalLogBuffer.log("PERM", "Permissions updated: $granted/${results.size} granted")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = AppPreferences(this)

        refreshConfigUi()
        binding.tvLocalIp.text = resolveLocalIpv4()

        binding.btnOpenPreview.setOnClickListener {
            startActivity(Intent(this, CarDashboardActivity::class.java))
        }

        binding.btnToggleProjection.setOnClickListener {
            if (HeadUnitSessionService.state.value.active) {
                HeadUnitSessionService.stop(this)
            } else {
                HeadUnitSessionService.start(this)
            }
        }

        binding.btnDisplaySettings.setOnClickListener { showDisplaySettingsDialog() }
        binding.btnViewLogs.setOnClickListener { showLogsDialog() }
        binding.btnPermissions.setOnClickListener { requestNeededPermissions() }

        observeSessionState()
    }

    override fun onResume() {
        super.onResume()
        binding.tvLocalIp.text = resolveLocalIpv4()
    }

    private fun observeSessionState() {
        lifecycleScope.launch {
            HeadUnitSessionService.state.collectLatest { st ->
                if (st.active) {
                    binding.tvStatusHeadline.text = if (st.rfbConnected) {
                        "CONNECTED TO VIEWER"
                    } else {
                        "PROJECTION SESSION READY"
                    }
                    binding.tvStatusHeadline.setTextColor(
                        ContextCompat.getColor(
                            this@MainActivity,
                            if (st.rfbConnected) R.color.accent_green else R.color.accent_cyan
                        )
                    )
                    binding.tvStatusSub.text = getString(R.string.status_session_active)
                    binding.btnToggleProjection.text = getString(R.string.btn_stop_projection)
                } else {
                    binding.tvStatusHeadline.text = getString(R.string.status_waiting)
                    binding.tvStatusHeadline.setTextColor(
                        ContextCompat.getColor(this@MainActivity, R.color.accent_amber)
                    )
                    binding.tvStatusSub.text = getString(R.string.status_offline)
                    binding.btnToggleProjection.text = getString(R.string.btn_start_projection)
                }
                binding.tvRfbStatus.text = st.rfbStatus
                binding.tvUsbAoaStatus.text = st.usbAoaStatus
            }
        }
    }

    private fun refreshConfigUi() {
        val cfg = prefs.getDisplayConfig()
        binding.tvDisplayRes.text = "${cfg.width}×${cfg.height} @ ${cfg.dpi}dpi"
    }

    private fun showDisplaySettingsDialog() {
        val dlgBinding = DialogDisplaySettingsBinding.inflate(LayoutInflater.from(this))
        val cur = prefs.getDisplayConfig()
        when (cur.width) {
            1024 -> dlgBinding.rb1024x600.isChecked = true
            1280 -> dlgBinding.rb1280x720.isChecked = true
            else -> dlgBinding.rb800x480.isChecked = true
        }
        dlgBinding.cbAutoNight.isChecked = cur.autoNightMode

        AlertDialog.Builder(this)
            .setView(dlgBinding.root)
            .setPositiveButton("Simpan") { _, _ ->
                val next = when (dlgBinding.rgResolution.checkedRadioButtonId) {
                    R.id.rb1024x600 -> DisplayConfig(1024, 600, 160, dlgBinding.cbAutoNight.isChecked)
                    R.id.rb1280x720 -> DisplayConfig(1280, 720, 200, dlgBinding.cbAutoNight.isChecked)
                    else -> DisplayConfig(800, 480, 160, dlgBinding.cbAutoNight.isChecked)
                }
                prefs.saveDisplayConfig(next)
                refreshConfigUi()
                LocalLogBuffer.log("CONFIG", "Display updated to ${next.width}x${next.height}")
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showLogsDialog() {
        val dlgBinding = DialogLogsBinding.inflate(LayoutInflater.from(this))
        dlgBinding.tvLogContent.text = LocalLogBuffer.dump()
        AlertDialog.Builder(this)
            .setView(dlgBinding.root)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
            perms.add(Manifest.permission.READ_MEDIA_AUDIO)
            perms.add(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun resolveLocalIpv4(): String {
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress ?: "Unavailable"
                    }
                }
            }
            "Offline"
        }.getOrDefault("Unavailable")
    }
}
