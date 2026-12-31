package com.nerdbotic.ram1500diag

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.io.ByteArrayOutputStream

class UsbObdReader(private val usbManager: UsbManager) {
    private var port: UsbSerialPort? = null
    private var deviceName: String = ""
    val rawLog = StringBuilder()

    fun findFirstDevice(): UsbDevice? {
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
        return drivers.firstOrNull()?.device
    }

    fun connect(baud: Int = 115200): String {
        close()
        rawLog.clear()
        val driver = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager).firstOrNull()
            ?: throw IllegalStateException("No compatible USB-serial OBD-II adapter found.")
        val conn = usbManager.openDevice(driver.device)
            ?: throw SecurityException("USB permission not granted yet.")
        val p = driver.ports[0]
        p.open(conn)
        p.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        p.dtr = true
        p.rts = true
        port = p
        deviceName = driver.device.productName ?: driver.device.deviceName

        // Wake & initialize OBDLink EX / ELM327 / STN
        sendCommand("ATZ", 2000)
        for (cmd in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATI", "ATSP0", "ATRV")) {
            sendCommand(cmd, 1200)
        }
        return deviceName
    }

    fun isConnected(): Boolean = port != null

    fun close() {
        try { port?.close() } catch (_: Exception) {}
        port = null
        deviceName = ""
    }

    private fun drainInput() {
        val p = port ?: return
        val tmp = ByteArray(128)
        for (i in 0 until 4) {
            val n = try { p.read(tmp, 30) } catch (_: Exception) { 0 }
            if (n <= 0) break
        }
    }

    fun sendCommand(cmd: String, timeoutMs: Int = 2500): String {
        val p = port ?: throw IllegalStateException("USB adapter not connected")
        drainInput()
        p.write("$cmd\r".toByteArray(Charsets.US_ASCII), 1000)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(256)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val n = try { p.read(buf, 150) } catch (_: Exception) { 0 }
            if (n > 0) {
                out.write(buf, 0, n)
                val s = out.toString("US-ASCII")
                if (s.contains(">")) break
            }
        }
        val clean = out.toString("US-ASCII")
            .replace("\r", " ")
            .replace("\n", " ")
            .replace(">", "")
            .trim()
        rawLog.append("$cmd -> ${if (clean.isEmpty()) "(empty)" else clean}\n")
        return clean
    }

    private fun hexBytes(raw: String, prefix: String): List<Int>? {
        val clean = raw.replace(" ", "").uppercase()
        val idx = clean.indexOf(prefix)
        if (idx < 0) return null
        val payload = clean.substring(idx + prefix.length)
        val bytes = mutableListOf<Int>()
        var i = 0
        while (i + 1 < payload.length) {
            val b = payload.substring(i, i + 2).toIntOrNull(16) ?: break
            bytes.add(b)
            i += 2
        }
        return bytes
    }

    private fun decodeDtcs(raw: String, prefix: String): List<DtcItem> {
        val bytes = hexBytes(raw, prefix) ?: return emptyList()
        val out = mutableListOf<DtcItem>()
        var i = 0
        val typeMap = arrayOf("P", "C", "B", "U")
        while (i + 1 < bytes.size) {
            val a = bytes[i]
            val b = bytes[i + 1]
            if (a != 0 || b != 0) {
                val letter = typeMap[(a shr 6) and 0x03]
                val d1 = (a shr 4) and 0x03
                val d2 = a and 0x0F
                val d3 = (b shr 4) and 0x0F
                val d4 = b and 0x0F
                val code = String.format("%s%d%X%X%X", letter, d1, d2, d3, d4)
                out.add(DtcItem(code))
            }
            i += 2
        }
        return out
    }

    fun readSnapshot(): ObdSnapshot {
        rawLog.clear()
        val live = linkedMapOf<String, String>()

        // Always read pin-16 battery voltage directly from the adapter (works even with key OFF)
        val rv = sendCommand("ATRV", 1000)
        if (rv.isNotEmpty() && rv.contains("V", ignoreCase = true)) {
            live["obd_pin16_voltage"] = rv
        }

        // First PID gets a generous timeout for ATSP0 auto-protocol search (CAN 11-bit 500k on Ram 1500)
        hexBytes(sendCommand("010C", 5000), "410C")?.takeIf { it.size >= 2 }?.let {
            live["rpm"] = "${((it[0] * 256) + it[1]) / 4} RPM"
        }
        hexBytes(sendCommand("010D", 1500), "410D")?.takeIf { it.isNotEmpty() }?.let {
            live["speed"] = "${(it[0] * 0.621371).toInt()} mph"
        }
        hexBytes(sendCommand("0105", 1500), "4105")?.takeIf { it.isNotEmpty() }?.let {
            live["coolant_temp"] = "${((it[0] - 40) * 9.0 / 5.0 + 32.0).toInt()} °F"
        }
        hexBytes(sendCommand("010F", 1500), "410F")?.takeIf { it.isNotEmpty() }?.let {
            live["intake_temp"] = "${((it[0] - 40) * 9.0 / 5.0 + 32.0).toInt()} °F"
        }
        hexBytes(sendCommand("0104", 1500), "4104")?.takeIf { it.isNotEmpty() }?.let {
            live["engine_load"] = String.format("%.1f %%", it[0] * 100.0 / 255.0)
        }
        hexBytes(sendCommand("0111", 1500), "4111")?.takeIf { it.isNotEmpty() }?.let {
            live["throttle"] = String.format("%.1f %%", it[0] * 100.0 / 255.0)
        }
        hexBytes(sendCommand("0106", 1500), "4106")?.takeIf { it.isNotEmpty() }?.let {
            live["stft_bank1"] = String.format("%+.1f %%", (it[0] - 128) * 100.0 / 128.0)
        }
        hexBytes(sendCommand("0107", 1500), "4107")?.takeIf { it.isNotEmpty() }?.let {
            live["ltft_bank1"] = String.format("%+.1f %%", (it[0] - 128) * 100.0 / 128.0)
        }
        hexBytes(sendCommand("0142", 1500), "4142")?.takeIf { it.size >= 2 }?.let {
            live["module_voltage"] = String.format("%.2f V", ((it[0] * 256) + it[1]) / 1000.0)
        }
        if (live.size <= 1) live["note"] = "No ECU PID responses (check ignition ON/RUN; see Adapter Debug below)"

        val stored = decodeDtcs(sendCommand("03", 2000), "43")
        val pending = decodeDtcs(sendCommand("07", 2000), "47")
        return ObdSnapshot("usb:$deviceName", live, stored, pending)
    }
}
