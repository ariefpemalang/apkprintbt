package com.apkprint.thermal

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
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

    private val pickReceiptImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val intent = Intent(this, SharePrintActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        }
    }

    private val pickLogoLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            contentResolver.openInputStream(uri)?.use { stream ->
                val bmp = BitmapFactory.decodeStream(stream)
                if (bmp != null) {
                    PrinterPrefs.saveLogo(this, bmp)
                    binding.ivLogoPreview.setImageBitmap(bmp)
                    Toast.makeText(this, "Logo disimpan", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupBottomNav()
        setupHomeTab()
        setupPrinterTab()
        setupSettingsTab()

        updateSelectedPrinterText()
        ensureBluetoothPermissionsAndLoad()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiScope.cancel()
    }

    private fun setupBottomNav() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            binding.tabHome.visibility = if (item.itemId == R.id.nav_home) View.VISIBLE else View.GONE
            binding.tabPrinter.visibility = if (item.itemId == R.id.nav_printer) View.VISIBLE else View.GONE
            binding.tabSettings.visibility = if (item.itemId == R.id.nav_settings) View.VISIBLE else View.GONE
            true
        }
    }

    private fun setupHomeTab() {
        binding.cardTransfer.setOnClickListener { pickReceiptImageLauncher.launch("image/*") }
        binding.cardToken.setOnClickListener { pickReceiptImageLauncher.launch("image/*") }
        binding.cardTagihan.setOnClickListener { pickReceiptImageLauncher.launch("image/*") }
        binding.btnPrintSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_PRINT_SETTINGS))
        }
    }

    private fun setupPrinterTab() {
        binding.btnRefresh.setOnClickListener { ensureBluetoothPermissionsAndLoad() }
        binding.btnTestPrint.setOnClickListener { runTestPrint() }
        binding.lvDevices.setOnItemClickListener { _, _, position, _ ->
            val device = pairedDevices.getOrNull(position) ?: return@setOnItemClickListener
            @SuppressLint("MissingPermission")
            val name = device.name ?: "Printer Thermal"
            PrinterPrefs.savePrinter(this, name, device.address)
            updateSelectedPrinterText()
            Toast.makeText(this, "Printer dipilih: $name", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupSettingsTab() {
        binding.etCompanyName.setText(PrinterPrefs.getCompanyName(this))
        binding.etCompanyAddress.setText(PrinterPrefs.getCompanyAddress(this))
        binding.etCompanyPhone.setText(PrinterPrefs.getCompanyPhone(this))
        binding.etFooterText.setText(PrinterPrefs.getFooterText(this))
        binding.ivLogoPreview.setImageBitmap(PrinterPrefs.loadLogo(this))

        binding.btnPickLogo.setOnClickListener { pickLogoLauncher.launch("image/*") }
        binding.btnClearLogo.setOnClickListener {
            PrinterPrefs.clearLogo(this)
            binding.ivLogoPreview.setImageBitmap(PrinterPrefs.loadLogo(this))
            Toast.makeText(this, "Logo kembali ke default", Toast.LENGTH_SHORT).show()
        }
        binding.btnSaveSettings.setOnClickListener {
            PrinterPrefs.saveReceiptSettings(
                this,
                binding.etCompanyName.text.toString(),
                binding.etCompanyAddress.text.toString(),
                binding.etCompanyPhone.text.toString(),
                binding.etFooterText.text.toString()
            )
            Toast.makeText(this, "Pengaturan struk disimpan!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateSelectedPrinterText() {
        val name = PrinterPrefs.getPrinterName(this)
        val address = PrinterPrefs.getPrinterAddress(this)
        if (name != null && address != null) {
            binding.tvSelectedPrinter.text = "$name\n$address"
            binding.tvTopStatus.text = "● $name"
        } else {
            binding.tvSelectedPrinter.text = "Belum Dipilih"
            binding.tvTopStatus.text = "● Belum Pilih"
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
        val adapter = bluetoothManager?.adapter ?: return
        if (!adapter.isEnabled) return

        pairedDevices = adapter.bondedDevices?.toList().orEmpty()
        val labels = pairedDevices.map { "${it.name ?: "Unknown"}\n${it.address}" }
        binding.lvDevices.adapter = object : ArrayAdapter<String>(
            this,
            android.R.layout.simple_list_item_1,
            labels
        ) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val view = super.getView(position, convertView, parent) as android.widget.TextView
                view.setTextColor(android.graphics.Color.parseColor("#0F172A"))
                return view
            }
        }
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
                Toast.makeText(this@MainActivity, "Gagal cetak: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                binding.btnTestPrint.isEnabled = true
            }
        }
    }
}
