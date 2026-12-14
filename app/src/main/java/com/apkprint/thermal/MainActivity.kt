package com.apkprint.thermal

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.apkprint.thermal.databinding.ActivityMainBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pairedDevices: List<BluetoothDevice> = emptyList()

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            loadPairedDevices()
        } else {
            Toast.makeText(this, R.string.error_bluetooth_permission, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        updateSelectedPrinterText()

        binding.btnRefresh.setOnClickListener {
            ensureBluetoothPermissionsAndLoad()
        }

        binding.btnTestPrint.setOnClickListener {
            runTestPrint()
        }

        binding.btnPrintSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_PRINT_SETTINGS))
        }

        binding.btnReceiptSettings.setOnClickListener {
            startActivity(Intent(this, ReceiptSettingsActivity::class.java))
        }

        binding.lvDevices.setOnItemClickListener { _, _, position, _ ->
            val device = pairedDevices.getOrNull(position) ?: return@setOnItemClickListener
            @SuppressLint("MissingPermission")
            val name = device.name ?: "Printer Thermal"
            PrinterPrefs.savePrinter(this, name, device.address)
            updateSelectedPrinterText()
            Toast.makeText(this, "Printer dipilih: $name", Toast.LENGTH_SHORT).show()
        }

        ensureBluetoothPermissionsAndLoad()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiScope.cancel()
    }

    private fun updateSelectedPrinterText() {
        val name = PrinterPrefs.getPrinterName(this)
        val address = PrinterPrefs.getPrinterAddress(this)
        binding.tvSelectedPrinter.text = if (name != null && address != null) {
            "Printer aktif: $name ($address)"
        } else {
            "Printer aktif: Belum dipilih"
        }
    }

    private fun ensureBluetoothPermissionsAndLoad() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val missing = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            ).filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) {
                bluetoothPermissionLauncher.launch(missing.toTypedArray())
                return
            }
        }
        loadPairedDevices()
    }

    @SuppressLint("MissingPermission")
    private fun loadPairedDevices() {
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bluetoothManager?.adapter
        if (adapter == null) {
            Toast.makeText(this, "Perangkat tidak mendukung Bluetooth", Toast.LENGTH_LONG).show()
            return
        }
        if (!adapter.isEnabled) {
            Toast.makeText(this, R.string.error_bluetooth_off, Toast.LENGTH_LONG).show()
            return
        }

        pairedDevices = adapter.bondedDevices?.toList().orEmpty()
        val labels = pairedDevices.map { "${it.name ?: "Unknown"}\n${it.address}" }
        binding.lvDevices.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            labels
        )
    }

    private fun runTestPrint() {
        val address = PrinterPrefs.getPrinterAddress(this)
        val name = PrinterPrefs.getPrinterName(this) ?: "Thermal 58mm"
        if (address.isNullOrBlank()) {
            Toast.makeText(this, R.string.error_no_printer_selected, Toast.LENGTH_SHORT).show()
            return
        }

        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bluetoothManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, R.string.error_bluetooth_off, Toast.LENGTH_SHORT).show()
            return
        }

        binding.btnTestPrint.isEnabled = false
        uiScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    EscPosPrinter.printTestPage(adapter, address, name)
                }
                Toast.makeText(this@MainActivity, "Tes cetak berhasil!", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "Gagal cetak: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                binding.btnTestPrint.isEnabled = true
            }
        }
    }
}
