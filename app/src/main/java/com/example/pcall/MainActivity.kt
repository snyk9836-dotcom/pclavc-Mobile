package com.example.pcall
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File

class MainActivity : Activity(), CallEngine.Ui {
    private lateinit var status: TextView; private lateinit var code: TextView; private lateinit var list: ListView
    private lateinit var engine: CallEngine
    private var myName = "user"
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        engine = CallEngine(this, this)
        val name = EditText(this).apply { hint = "اسمك" }
        val go = Button(this).apply { text = "ابدأ البحث" }
        val end = Button(this).apply { text = "انهاء المكالمة"; setOnClickListener { engine.hangUp() } }
        status = TextView(this).apply { text = "نسخة رقم ${engine.version}" }
        code = TextView(this).apply { textSize = 26f }
        list = ListView(this).apply { setOnItemClickListener { _, _, i, _ -> engine.call(i) } }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32)
            listOf(name, go, status, code, list, end).forEach { addView(it) }
        })
        go.setOnClickListener {
            myName = name.text.toString().ifBlank { "user" }
            val p = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 31) p += listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
            else p += Manifest.permission.ACCESS_FINE_LOCATION
            if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.NEARBY_WIFI_DEVICES
            requestPermissions(p.toTypedArray(), 1)
        }
    }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r.all { it == PackageManager.PERMISSION_GRANTED }) engine.start(myName)
        else status("لازم توافق على كل الأذونات")
    }
    override fun status(s: String) = runOnUiThread { status.text = s }
    override fun code(s: String) = runOnUiThread { code.text = "رمز الأمان: $s\nقارنه بصوتك مع صديقك" }
    override fun peers(l: List<String>) = runOnUiThread { list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, l) }
    override fun askUpdate(yes: () -> Unit) = runOnUiThread {
        AlertDialog.Builder(this).setMessage("صديقك عنده نسخة أحدث. تريد تحدّث؟")
            .setPositiveButton("نعم") { _, _ -> yes() }.setNegativeButton("لا", null).show(); Unit
    }
    override fun install(f: File) = runOnUiThread {
        val u = FileProvider.getUriForFile(this, "$packageName.fp", f)
        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
