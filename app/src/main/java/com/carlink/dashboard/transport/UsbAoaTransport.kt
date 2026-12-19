package com.carlink.dashboard.transport

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.ParcelFileDescriptor
import com.carlink.dashboard.util.LocalLogBuffer
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Standard Android Open Accessory (USB AOA) session monitor.
 *
 * Detects USB accessories attached to the phone and manages permission + file descriptor lifecycle.
 * To connect to a proprietary OEM head unit protocol (such as VNC Automotive / T-Link),
 * plug an officially licensed OEM transport adapter into [onAccessoryOpened].
 */
class UsbAoaManager(
    private val context: Context,
    private val onStatusChanged: (String) -> Unit,
    private val onAccessoryOpened: ((UsbAccessory, FileInputStream, FileOutputStream) -> Unit)? = null
) {
    companion object {
        private const val ACTION_USB_PERMISSION = "com.carlink.dashboard.USB_AOA_PERMISSION"
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var pfd: ParcelFileDescriptor? = null
    private var receiverRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val acc = getAccessoryFromIntent(intent)
                    if (granted && acc != null) {
                        openAccessory(acc)
                    } else {
                        onStatusChanged("USB AOA permission denied")
                        LocalLogBuffer.log("AOA", "Permission denied by user")
                    }
                }
                UsbManager.ACTION_USB_ACCESSORY_DETACHED -> {
                    close()
                    onStatusChanged("Accessory detached")
                    LocalLogBuffer.log("AOA", "USB accessory detached")
                }
            }
        }
    }

    fun startMonitoring() {
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(ACTION_USB_PERMISSION)
                addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(usbReceiver, filter)
            }
            receiverRegistered = true
        }
        checkConnectedAccessories()
    }

    fun checkConnectedAccessories() {
        val list = usbManager.accessoryList
        if (list.isNullOrEmpty()) {
            onStatusChanged("No accessory attached")
            return
        }
        val acc = list[0]
        val label = "${acc.manufacturer ?: "Unknown"} / ${acc.model ?: "Accessory"}"
        LocalLogBuffer.log("AOA", "Detected USB accessory: $label (v${acc.version})")
        if (usbManager.hasPermission(acc)) {
            openAccessory(acc)
        } else {
            onStatusChanged("Requesting USB permission ($label)…")
            val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val pi = PendingIntent.getBroadcast(
                context,
                0,
                Intent(ACTION_USB_PERMISSION).setPackage(context.packageName),
                piFlags
            )
            usbManager.requestPermission(acc, pi)
        }
    }

    private fun openAccessory(acc: UsbAccessory) {
        val fd = usbManager.openAccessory(acc)
        if (fd == null) {
            onStatusChanged("Failed to open USB accessory")
            LocalLogBuffer.log("AOA", "openAccessory returned null")
            return
        }
        pfd = fd
        val label = "${acc.manufacturer ?: "USB"} ${acc.model ?: "Accessory"}"
        onStatusChanged("Connected: $label")
        LocalLogBuffer.log("AOA", "Opened USB accessory channel: $label")
        onAccessoryOpened?.invoke(
            acc,
            FileInputStream(fd.fileDescriptor),
            FileOutputStream(fd.fileDescriptor)
        )
    }

    fun close() {
        runCatching { pfd?.close() }
        pfd = null
    }

    fun stopMonitoring() {
        close()
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(usbReceiver) }
            receiverRegistered = false
        }
    }

    @Suppress("DEPRECATION")
    private fun getAccessoryFromIntent(intent: Intent): UsbAccessory? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY)
        }
    }
}
