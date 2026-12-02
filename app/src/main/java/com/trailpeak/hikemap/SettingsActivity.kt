package com.trailpeak.hikemap

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import org.osmdroid.config.Configuration
import java.io.File

class SettingsActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("trailpeak_prefs", Context.MODE_PRIVATE) }

    private val restoreLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let {
            try {
                val txt = contentResolver.openInputStream(it)?.bufferedReader()?.readText().orEmpty()
                val (tCount, wCount) = LocalStore.restoreFullBackupJson(this, txt)
                Toast.makeText(this, "已恢复 $tCount 条轨迹与 $wCount 个路点", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "备份恢复失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        findViewById<ImageButton>(R.id.btnBackSettings).setOnClickListener { finish() }

        val btnTheme = findViewById<MaterialButton>(R.id.btnThemeMode)
        val swBaro = findViewById<SwitchMaterial>(R.id.swBarometer)
        val swOfflineFirst = findViewById<SwitchMaterial>(R.id.swOfflineFirst)
        val swMbtilesGcj = findViewById<SwitchMaterial>(R.id.swMbtilesGcj)

        val etPhone = findViewById<EditText>(R.id.etEmergencyPhone)
        val etOffTrack = findViewById<EditText>(R.id.etOffTrackMeters)
        val etAcc = findViewById<EditText>(R.id.etAccuracyThreshold)
        val etToken = findViewById<EditText>(R.id.etTiandituToken)

        swBaro.isChecked = prefs.getBoolean("use_barometer", true)
        swOfflineFirst.isChecked = prefs.getBoolean("offline_first", true)
        swMbtilesGcj.isChecked = prefs.getBoolean("mbtiles_gcj02", false)

        etPhone.setText(prefs.getString("emergency_phone", ""))
        etOffTrack.setText(prefs.getInt("off_track_meters", 60).toString())
        etAcc.setText(prefs.getInt("accuracy_threshold", 35).toString())
        etToken.setText(prefs.getString("tianditu_token", ""))

        swBaro.setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("use_barometer", v).apply() }
        swOfflineFirst.setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("offline_first", v).apply() }
        swMbtilesGcj.setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("mbtiles_gcj02", v).apply() }

        btnTheme.setOnClickListener {
            val labels = arrayOf("跟随系统", "浅色模式 (iOS Light)", "深色模式 (iOS Dark)")
            val modes = intArrayOf(
                AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                AppCompatDelegate.MODE_NIGHT_NO,
                AppCompatDelegate.MODE_NIGHT_YES
            )
            AlertDialog.Builder(this)
                .setTitle("选择外观主题")
                .setItems(labels) { _, w ->
                    prefs.edit().putInt("theme_mode", modes[w]).apply()
                    AppCompatDelegate.setDefaultNightMode(modes[w])
                    btnTheme.text = "主题模式：${labels[w]}"
                }
                .show()
        }

        findViewById<MaterialButton>(R.id.btnSaveSettings).setOnClickListener {
            prefs.edit()
                .putString("emergency_phone", etPhone.text.toString().trim())
                .putInt("off_track_meters", etOffTrack.text.toString().toIntOrNull() ?: 60)
                .putInt("accuracy_threshold", etAcc.text.toString().toIntOrNull() ?: 35)
                .putString("tianditu_token", etToken.text.toString().trim())
                .apply()
            Toast.makeText(this, "参数已保存", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnBackupJson).setOnClickListener {
            val json = LocalStore.exportFullBackupJson(this)
            val file = File(cacheDir, "TrailPeak_Backup_${System.currentTimeMillis()}.json")
            file.writeText(json, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "导出全量 JSON 备份"))
        }

        findViewById<MaterialButton>(R.id.btnRestoreJson).setOnClickListener {
            restoreLauncher.launch(arrayOf("application/json", "*/*"))
        }

        findViewById<MaterialButton>(R.id.btnClearTileCache).setOnClickListener {
            val cacheDir = Configuration.getInstance().osmdroidTileCache
            cacheDir?.deleteRecursively()
            Toast.makeText(this, "离线瓦片缓存已清空", Toast.LENGTH_SHORT).show()
        }
    }
}
