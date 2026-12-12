package com.example.pcall
import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.widget.*

class MainActivity : Activity(), CallEngine.Ui {
    private lateinit var status: TextView; private lateinit var code: TextView; private lateinit var list: ListView
    private lateinit var engine: CallEngine
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        engine = CallEngine(this, this)
        val name = EditText(this).apply { hint = "اسمك" }
        val go = Button(this).apply { text = "ابدأ البحث" }
        val end = Button(this).apply { text = "انهاء المكالمة"; setOnClickListener { engine.hangUp() } }
        status = TextView(this); code = TextView(this).apply { textSize = 26f }
        list = ListView(this).apply { setOnItemClickListener { _, _, i, _ -> engine.call(i) } }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32)
            listOf(name, go, status, code, list, end).forEach { addView(it) }
        })
        go.setOnClickListener {
            val p = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 31) p += listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
            else p += Manifest.permission.ACCESS_FINE_LOCATION
            if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.NEARBY_WIFI_DEVICES
            requestPermissions(p.toTypedArray(), 1)
            engine.start(name.text.toString().ifBlank { "user" })
        }
    }
    override fun status(s: String) = runOnUiThread { status.text = s }
    override fun code(s: String) = runOnUiThread { code.text = "رمز الأمان: $s\nقارنه بصوتك مع صديقك" }
    override fun peers(l: List<String>) = runOnUiThread { list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, l) }
}
