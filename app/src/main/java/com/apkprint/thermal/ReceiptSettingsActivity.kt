package com.apkprint.thermal

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.apkprint.thermal.databinding.ActivityReceiptSettingsBinding

class ReceiptSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReceiptSettingsBinding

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
        binding = ActivityReceiptSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.etCompanyName.setText(PrinterPrefs.getCompanyName(this))
        binding.etCompanyAddress.setText(PrinterPrefs.getCompanyAddress(this))
        binding.etCompanyPhone.setText(PrinterPrefs.getCompanyPhone(this))
        binding.etFooterText.setText(PrinterPrefs.getFooterText(this))
        binding.ivLogoPreview.setImageBitmap(PrinterPrefs.loadLogo(this))

        binding.btnPickLogo.setOnClickListener {
            pickLogoLauncher.launch("image/*")
        }

        binding.btnClearLogo.setOnClickListener {
            PrinterPrefs.clearLogo(this)
            binding.ivLogoPreview.setImageDrawable(null)
            Toast.makeText(this, "Logo dihapus", Toast.LENGTH_SHORT).show()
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
            finish()
        }
    }
}
