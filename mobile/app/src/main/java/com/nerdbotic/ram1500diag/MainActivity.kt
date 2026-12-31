package com.nerdbotic.ram1500diag

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.text.HtmlCompat
import android.text.TextUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private val actionUsbPerm = "com.nerdbotic.ram1500diag.USB_PERMISSION"
    private lateinit var usbManager: UsbManager
    private lateinit var usbReader: UsbObdReader
    private val uiScope = CoroutineScope(Dispatchers.Main + Job())

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private var currentSnapshot: ObdSnapshot? = null

    private lateinit var tvStatus: TextView
    private lateinit var tvLive: TextView
    private lateinit var tvDtcs: TextView
    private lateinit var tvAi: TextView
    private lateinit var tvRaw: TextView
    private lateinit var etServerUrl: EditText
    private lateinit var etQuestion: EditText

    private val presets = listOf(
        "Workstation (Tailscale)" to "http://100.x.x.x:8095",
        "Workstation (LAN)" to "http://192.168.1.100:8095",
        "Laptop (LAN)" to "http://192.168.1.101:8095",
        "Custom URL" to ""
    )

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == actionUsbPerm) {
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                if (granted) openUsbConnection()
                else tvStatus.text = "USB permission denied."
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        usbReader = UsbObdReader(usbManager)

        tvStatus = findViewById(R.id.tvStatus)
        tvLive = findViewById(R.id.tvLive)
        tvDtcs = findViewById(R.id.tvDtcs)
        tvAi = findViewById(R.id.tvAi)
        tvRaw = findViewById(R.id.tvRaw)
        etServerUrl = findViewById(R.id.etServerUrl)
        etQuestion = findViewById(R.id.etQuestion)

        val prefs = getSharedPreferences("ram_diag", MODE_PRIVATE)
        val savedUrl = prefs.getString("server_url", presets[0].second) ?: presets[0].second
        etServerUrl.setText(savedUrl)

        val spinner = findViewById<Spinner>(R.id.spEndpoint)
        spinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            presets.map { it.first }
        )
        val matchIdx = presets.indexOfFirst { it.second == savedUrl }.takeIf { it >= 0 } ?: 3
        spinner.setSelection(matchIdx)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val url = presets[pos].second
                if (url.isNotEmpty()) etServerUrl.setText(url)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val filter = IntentFilter(actionUsbPerm)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(usbReceiver, filter)
        }

        findViewById<Button>(R.id.btnUsb).setOnClickListener { requestUsbConnect() }
        findViewById<Button>(R.id.btnSim).setOnClickListener {
            usbReader.close()
            tvStatus.text = "Mode: Simulator (desk test)"
            applySnapshot(Simulator.sampleSnapshot())
        }
        findViewById<Button>(R.id.btnRead).setOnClickListener { readNow() }
        findViewById<Button>(R.id.btnAnalyze).setOnClickListener { analyzeWithAi() }
        findViewById<Button>(R.id.btnSave).setOnClickListener { saveSnapshot() }

        applySnapshot(Simulator.sampleSnapshot())
    }

    private fun requestUsbConnect() {
        val dev: UsbDevice? = usbReader.findFirstDevice()
        if (dev == null) {
            tvStatus.text = "No USB-serial OBD-II cable detected. Check USB-C adapter."
            return
        }
        if (usbManager.hasPermission(dev)) {
            openUsbConnection()
        } else {
            val pi = PendingIntent.getBroadcast(
                this, 0, Intent(actionUsbPerm),
                PendingIntent.FLAG_IMMUTABLE
            )
            usbManager.requestPermission(dev, pi)
        }
    }

    private fun openUsbConnection() {
        tvStatus.text = "Connecting to USB OBD-II adapter..."
        uiScope.launch {
            try {
                val name = withContext(Dispatchers.IO) { usbReader.connect() }
                tvStatus.text = "Connected USB: $name"
                tvRaw.text = usbReader.rawLog.toString().trim().ifEmpty { "(empty)" }
                readNow()
            } catch (e: Exception) {
                tvStatus.text = "USB error: ${e.message}"
            }
        }
    }

    private fun readNow() {
        if (!usbReader.isConnected()) {
            applySnapshot(Simulator.sampleSnapshot())
            return
        }
        tvStatus.text = "Reading live PIDs & DTCs from truck..."
        uiScope.launch {
            try {
                val snap = withContext(Dispatchers.IO) { usbReader.readSnapshot() }
                applySnapshot(snap)
                tvStatus.text = "Updated from ${snap.source}"
                tvRaw.text = usbReader.rawLog.toString().trim().ifEmpty { "(empty)" }
            } catch (e: Exception) {
                tvStatus.text = "Read error: ${e.message}"
            }
        }
    }

    private fun applySnapshot(snap: ObdSnapshot) {
        currentSnapshot = snap
        tvLive.text = snap.formatLive()
        tvDtcs.text = snap.formatDtcs()
    }

    private fun saveSnapshot() {
        val snap = currentSnapshot ?: return
        val dir = File(filesDir, "snapshots").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(snap.timestampMs))
        val file = File(dir, "ram1500_$stamp.json")
        val payload = JSONObject().apply {
            put("live", snap.toLiveJson())
            put("dtcs", snap.toDtcsJson())
        }
        file.writeText(payload.toString(2))
        Toast.makeText(this, "Saved ${file.name}", Toast.LENGTH_SHORT).show()
    }

    private fun analyzeWithAi() {
        val snap = currentSnapshot ?: Simulator.sampleSnapshot()
        val baseUrl = etServerUrl.text.toString().trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            tvAi.text = "Enter a valid server URL first."
            return
        }
        getSharedPreferences("ram_diag", MODE_PRIVATE).edit().putString("server_url", baseUrl).apply()

        val bodyJson = JSONObject().apply {
            put("question", etQuestion.text.toString().trim())
            put("live", snap.toLiveJson())
            put("dtcs", snap.toDtcsJson())
        }
        tvAi.text = "Sending snapshot to $baseUrl ..."

        uiScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val req = Request.Builder()
                        .url("$baseUrl/api/ai/analyze")
                        .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    http.newCall(req).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}: $text")
                        text
                    }
                }
                val json = JSONObject(result)
                val answer = json.optString("response", json.optString("answer", result)).trim()
                val modelName = json.optString("model", "")
                val evalCount = json.optInt("eval_count", 0)
                val evalMs = json.optDouble("eval_duration_ms", 0.0)
                val sources = json.optJSONArray("rag_sources") ?: json.optJSONArray("sources")
                val sb = StringBuilder()
                if (modelName.isNotEmpty()) {
                    sb.append("**Model:** ").append(modelName)
                    if (evalCount > 0 && evalMs > 0) {
                        sb.append(String.format(" • %d tok • %.1fs", evalCount, evalMs / 1000.0))
                    }
                    sb.append("\n\n")
                }
                sb.append(answer)
                if (sources != null && sources.length() > 0) {
                    sb.append("\n\n### Cited Manual Sources\n")
                    for (i in 0 until sources.length()) {
                        val s = sources.getJSONObject(i)
                        val name = s.optString("source", s.optString("file", "manual"))
                        val chunk = if (s.has("chunk")) " #${s.optInt("chunk")}" else ""
                        sb.append(String.format("- %s%s (score %.2f)\n", name, chunk, s.optDouble("score", 0.0)))
                    }
                }
                tvAi.text = formatMarkdown(sb.toString())
            } catch (e: Exception) {
                tvAi.text = "Could not reach AI host ($baseUrl):\n${e.message}\n\nSnapshot is still readable offline — tap Save Snapshot to store it."
            }
        }
    }


    private fun formatMarkdown(md: String): CharSequence {
        val html = StringBuilder()
        for (rawLine in md.replace("\r\n", "\n").split("\n")) {
            var line = TextUtils.htmlEncode(rawLine.trimEnd())
            // Convert **bold** and `code`
            line = Regex("\\*\\*(.+?)\\*\\*").replace(line) { "<b>${it.groupValues[1]}</b>" }
            line = Regex("`([^`]+)`").replace(line) { "<tt>${it.groupValues[1]}</tt>" }
            when {
                line.startsWith("### ") -> html.append("<br/><b><font color='#38BDF8'>").append(line.removePrefix("### ")).append("</font></b><br/>")
                line.startsWith("## ") -> html.append("<br/><b><font color='#38BDF8'>").append(line.removePrefix("## ")).append("</font></b><br/>")
                line.startsWith("# ") -> html.append("<br/><b><font color='#38BDF8'>").append(line.removePrefix("# ")).append("</font></b><br/>")
                line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ") -> {
                    val trimmed = line.trimStart().drop(2)
                    html.append("• ").append(trimmed).append("<br/>")
                }
                line.trim() == "---" -> html.append("<br/>")
                line.isBlank() -> html.append("<br/>")
                else -> html.append(line).append("<br/>")
            }
        }
        return HtmlCompat.fromHtml(html.toString(), HtmlCompat.FROM_HTML_MODE_COMPACT)
    }

    override fun onDestroy() {
        super.onDestroy()
        try { unregisterReceiver(usbReceiver) } catch (_: Exception) {}
        usbReader.close()
    }
}
