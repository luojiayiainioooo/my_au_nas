package io.github.auconputer.app.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import io.github.auconputer.app.edition.BleBridgeUiState
import io.github.auconputer.app.edition.BleController
import io.github.auconputer.app.edition.BleDiscoveredDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 服务端专属：通用本地 BLE 蓝牙灯带控制中心 + 127.0.0.1:5248 HTTP 桥接服务
 * 1. 零硬编码 MAC：支持扫描绑定用户自己的任意蓝牙灯带，自动匹配 0xFFF0/0xFFF3 或首个可写 GATT 特征
 * 2. 内置 ELK-BLEDDM / ELK-BLEDOM 双兼容控制帧，同时开放 POST /ble/led (packets_hex) 供适配任意 BLE 灯带协议
 */
class BleLedBridge(private val context: Context) : BleController {
    companion object {
        private const val PREFS_BLE = "hub_ble_bridge_prefs"
        private const val KEY_BOUND_ADDR = "bound_addr"
        private const val KEY_BOUND_NAME = "bound_name"
        private const val KEY_BRIDGE_TOKEN = "bridge_token"
        private const val MAX_HTTP_BODY_BYTES = 64 * 1024

        @Volatile
        private var instance: BleLedBridge? = null

        fun getInstance(context: Context): BleLedBridge {
            return instance ?: synchronized(this) {
                instance ?: BleLedBridge(context.applicationContext).also { instance = it }
            }
        }
    }

    private val serviceUuid = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
    private val charUuid = UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb")

    private val prefs by lazy { context.getSharedPreferences(PREFS_BLE, Context.MODE_PRIVATE) }

    private val _state = MutableStateFlow(
        BleBridgeUiState(
            running = false,
            boundAddress = prefs.getString(KEY_BOUND_ADDR, "") ?: "",
            boundName = prefs.getString(KEY_BOUND_NAME, "") ?: ""
        )
    )
    override val state: StateFlow<BleBridgeUiState> = _state

    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var workerPool: ExecutorService? = null
    @Volatile
    private var bridgeToken: String = ""
    @Volatile
    private var cachedDevice: BluetoothDevice? = null

    fun setBridgeToken(token: String) {
        val clean = token.trim()
        if (clean.isNotEmpty()) {
            bridgeToken = clean
            prefs.edit().putString(KEY_BRIDGE_TOKEN, clean).apply()
        }
    }

    private fun currentBridgeToken(): String {
        val mem = bridgeToken
        if (mem.isNotEmpty()) return mem
        val saved = prefs.getString(KEY_BRIDGE_TOKEN, "")?.trim().orEmpty()
        if (saved.isNotEmpty()) bridgeToken = saved
        return saved
    }

    private fun isTokenAuthorized(provided: String): Boolean {
        val expected = currentBridgeToken()
        if (expected.isEmpty()) return true
        val h1 = MessageDigest.getInstance("SHA-256").digest(provided.trim().toByteArray(Charsets.UTF_8))
        val h2 = MessageDigest.getInstance("SHA-256").digest(expected.toByteArray(Charsets.UTF_8))
        return MessageDigest.isEqual(h1, h2)
    }

    // 热复用 GATT 长连接（连续切色/调亮 0ms 重连开销，5 分钟无操作自动断开释放灯带）
    private val gattLock = Any()
    private val idleTimeoutMs = 300_000L
    @Volatile
    private var activeGatt: BluetoothGatt? = null
    @Volatile
    private var activeChar: BluetoothGattCharacteristic? = null
    @Volatile
    private var activeAddr: String = ""
    @Volatile
    private var lastActivityMs: Long = 0L
    @Volatile
    private var idleWatcherStarted = false

    private fun ensureIdleWatcher() {
        if (idleWatcherStarted) return
        idleWatcherStarted = true
        thread(name = "BleGattIdleWatcher", isDaemon = true) {
            while (running) {
                Thread.sleep(5000)
                val idleMs = System.currentTimeMillis() - lastActivityMs
                if (activeGatt != null && idleMs > idleTimeoutMs) {
                    synchronized(gattLock) {
                        if (activeGatt != null && System.currentTimeMillis() - lastActivityMs > idleTimeoutMs) {
                            closeActiveGattLocked()
                        }
                    }
                }
            }
            idleWatcherStarted = false
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeActiveGattLocked() {
        runCatching { activeGatt?.disconnect() }
        runCatching { activeGatt?.close() }
        activeGatt = null
        activeChar = null
        activeAddr = ""
    }

    override fun start() {
        if (running) return
        running = true
        _state.value = _state.value.copy(running = true)
        val pool = Executors.newFixedThreadPool(4)
        workerPool = pool
        thread(name = "BleLedBridge", isDaemon = true) {
            runCatching {
                val ss = ServerSocket(5248, 8, InetAddress.getByName("127.0.0.1"))
                serverSocket = ss
                while (running) {
                    val sock = ss.accept()
                    runCatching {
                        pool.execute {
                            runCatching {
                                sock.soTimeout = 5000
                                sock.use { client ->
                                    val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                                    val reqLine = reader.readLine() ?: return@use
                                    var contentLen = 0
                                    var providedTok = ""
                                    var headerCount = 0
                                    while (headerCount < 32) {
                                        val line = reader.readLine() ?: break
                                        if (line.isEmpty()) break
                                        headerCount++
                                        val lower = line.lowercase()
                                        if (lower.startsWith("content-length:")) {
                                            contentLen = line.substringAfter(":").trim().toIntOrNull() ?: 0
                                        } else if (lower.startsWith("x-ble-token:") || lower.startsWith("x-hub-token:")) {
                                            providedTok = line.substringAfter(":").trim()
                                        }
                                    }
                                    val out = client.getOutputStream()
                                    if (!isTokenAuthorized(providedTok)) {
                                        val body = JSONObject().put("ok", false).put("error", "unauthorized").toString().toByteArray(Charsets.UTF_8)
                                        out.write("HTTP/1.1 401 Unauthorized\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8))
                                        out.write(body)
                                        out.flush()
                                        return@use
                                    }
                                    if (contentLen < 0 || contentLen > MAX_HTTP_BODY_BYTES) {
                                        val body = JSONObject().put("ok", false).put("error", "payload_too_large").toString().toByteArray(Charsets.UTF_8)
                                        out.write("HTTP/1.1 413 Payload Too Large\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8))
                                        out.write(body)
                                        out.flush()
                                        return@use
                                    }
                                    val bodyChars = CharArray(contentLen)
                                    var read = 0
                                    while (read < contentLen) {
                                        val n = reader.read(bodyChars, read, contentLen - read)
                                        if (n <= 0) break
                                        read += n
                                    }
                                    val bodyStr = String(bodyChars, 0, read)
                                    val path = reqLine.split(" ").getOrNull(1) ?: "/"

                                    val respJson = when {
                                        path.startsWith("/ble/status") -> JSONObject()
                                            .put("ok", true)
                                            .put("cached_device", cachedDevice?.name ?: _state.value.boundName)
                                            .put("bound_address", _state.value.boundAddress)
                                            .toString()
                                        path.startsWith("/ble/state") -> buildStateJson()
                                        path.startsWith("/ble/scan") -> handleScanCommand(bodyStr)
                                        path.startsWith("/ble/bind") -> handleBindCommand(bodyStr)
                                        path.startsWith("/ble/ctrl") -> handleCtrlCommand(bodyStr)
                                        path.startsWith("/ble/led") -> handleLedCommand(bodyStr)
                                        else -> JSONObject().put("ok", false).put("error", "not_found").toString()
                                    }
                                    val bytes = respJson.toByteArray(Charsets.UTF_8)
                                    val header = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                                    out.write(header.toByteArray(Charsets.UTF_8))
                                    out.write(bytes)
                                    out.flush()
                                }
                            }
                        }
                    }.onFailure { runCatching { sock.close() } }
                }
            }.onFailure {
                running = false
                _state.value = _state.value.copy(running = false)
            }
        }
    }

    override fun stop() {
        running = false
        synchronized(gattLock) { closeActiveGattLocked() }
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { workerPool?.shutdownNow() }
        workerPool = null
        _state.value = _state.value.copy(running = false)
    }

    @SuppressLint("MissingPermission")
    override fun scanNearby(timeoutMs: Long) {
        if (_state.value.scanning) return
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter
        if (adapter == null || !adapter.isEnabled) {
            _state.value = _state.value.copy(lastResult = "蓝牙未开启或无蓝牙适配器")
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            _state.value = _state.value.copy(lastResult = "当前无法获取 BLE 扫描器（请授予定位/蓝牙权限）")
            return
        }

        _state.value = _state.value.copy(scanning = true, lastResult = "正在扫描附近蓝牙设备...")
        thread(name = "BleScanThread", isDaemon = true) {
            val foundMap = ConcurrentHashMap<String, BleDiscoveredDevice>()
            // 先把已配对设备加入候选
            runCatching {
                adapter.bondedDevices?.forEach { dev ->
                    val name = dev.name ?: ""
                    if (name.isNotBlank()) {
                        foundMap[dev.address] = BleDiscoveredDevice(
                            address = dev.address,
                            name = "$name (已配对)",
                            rssi = -55,
                            isLedLikely = isLedName(name)
                        )
                    }
                }
            }
            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val dev = result.device ?: return
                    val name = (dev.name ?: result.scanRecord?.deviceName ?: "").trim()
                    if (name.isBlank()) return
                    foundMap[dev.address] = BleDiscoveredDevice(
                        address = dev.address,
                        name = name,
                        rssi = result.rssi,
                        isLedLikely = isLedName(name)
                    )
                }
            }
            runCatching {
                scanner.startScan(cb)
                Thread.sleep(timeoutMs.coerceIn(1500L, 8000L))
                scanner.stopScan(cb)
            }.onFailure { err ->
                _state.value = _state.value.copy(
                    scanning = false,
                    lastResult = "扫描失败：${err.message ?: "请检查蓝牙权限"}"
                )
                return@thread
            }

            val sorted = foundMap.values.sortedWith(
                compareByDescending<BleDiscoveredDevice> { it.isLedLikely }.thenByDescending { it.rssi }
            )
            // 若尚未绑定设备且扫到了疑似灯带，自动预填绑定方便一键控灯
            if (_state.value.boundAddress.isBlank()) {
                sorted.firstOrNull { it.isLedLikely }?.let { auto ->
                    bindDevice(auto.address, auto.name)
                }
            }
            _state.value = _state.value.copy(
                scanning = false,
                discovered = sorted,
                lastResult = if (sorted.isEmpty()) "未发现带名称的 BLE 设备" else "发现 ${sorted.size} 台附近蓝牙设备"
            )
        }
    }

    override fun bindDevice(address: String, name: String) {
        val cleanAddr = address.trim()
        val cleanName = name.removeSuffix(" (已配对)").trim()
        prefs.edit().putString(KEY_BOUND_ADDR, cleanAddr).putString(KEY_BOUND_NAME, cleanName).apply()
        cachedDevice = null
        synchronized(gattLock) { closeActiveGattLocked() }
        _state.value = _state.value.copy(
            boundAddress = cleanAddr,
            boundName = cleanName,
            lastResult = "已绑定目标设备：$cleanName ($cleanAddr)"
        )
    }

    override fun sendLedControl(
        power: Boolean?,
        rgb: Triple<Int, Int, Int>?,
        brightness: Int?,
        modeCode: Int?,
        onResult: ((Boolean, String) -> Unit)?
    ) {
        thread(name = "BleDirectCtrl", isDaemon = true) {
            val packets = buildElkPackets(power = power, rgb = rgb, brightness = brightness, modeCode = modeCode)
            if (packets.isEmpty()) {
                onResult?.invoke(false, "无有效蓝牙指令帧")
                return@thread
            }
            val (ok, msg) = sendRawPackets(packets)
            _state.value = _state.value.copy(lastResult = msg)
            onResult?.invoke(ok, msg)
        }
    }

    private fun buildElkPackets(
        power: Boolean?,
        rgb: Triple<Int, Int, Int>?,
        brightness: Int?,
        modeCode: Int?
    ): List<ByteArray> {
        val list = ArrayList<ByteArray>()
        if (power == false) {
            // ELK-BLEDDM + ELK-BLEDOM 双兼容关灯帧
            list.add(byteArrayOf(0x7E, 0x04, 0x04, 0x00, 0x00, 0x00, 0xFF.toByte(), 0x00, 0xEF.toByte()))
            list.add(byteArrayOf(0x7E, 0x00, 0x04, 0x00, 0x00, 0x00, 0xFF.toByte(), 0x00, 0xEF.toByte()))
            return list
        }
        // 仅在单独开灯时发送开灯帧；调色/调亮/模式时避免重发开灯帧打断某些 BLEDDM 固件状态
        if (power == true && rgb == null && brightness == null && modeCode == null) {
            list.add(byteArrayOf(0x7E, 0x04, 0x04, 0xF0.toByte(), 0x00, 0x01, 0xFF.toByte(), 0x00, 0xEF.toByte()))
            list.add(byteArrayOf(0x7E, 0x00, 0x04, 0xF0.toByte(), 0x00, 0x01, 0xFF.toByte(), 0x00, 0xEF.toByte()))
        }
        if (brightness != null) {
            val b = brightness.coerceIn(1, 100).toByte()
            list.add(byteArrayOf(0x7E, 0x04, 0x01, b, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00, 0xEF.toByte()))
            list.add(byteArrayOf(0x7E, 0x00, 0x01, b, 0x00, 0x00, 0x00, 0x00, 0xEF.toByte()))
        }
        if (rgb != null) {
            val r = rgb.first.coerceIn(0, 255).toByte()
            val g = rgb.second.coerceIn(0, 255).toByte()
            val b = rgb.third.coerceIn(0, 255).toByte()
            // 标准 ELK-BLEDDM (宝莲灯 Pro) RGB 帧 (长度字节 0x07, 尾标志 0x10) + 兼容旧版 BLEDOM 帧
            list.add(byteArrayOf(0x7E, 0x07, 0x05, 0x03, r, g, b, 0x10, 0xEF.toByte()))
            list.add(byteArrayOf(0x7E, 0x00, 0x05, 0x03, r, g, b, 0x00, 0xEF.toByte()))
        }
        if (modeCode != null) {
            list.add(byteArrayOf(0x7E, 0x05, 0x03, modeCode.toByte(), 0x03, 0xFF.toByte(), 0xFF.toByte(), 0x00, 0xEF.toByte()))
            list.add(byteArrayOf(0x7E, 0x00, 0x03, modeCode.toByte(), 0x03, 0x00, 0x00, 0x00, 0xEF.toByte()))
        }
        return list
    }

    @SuppressLint("MissingPermission")
    private fun findLedDevice(adapter: BluetoothAdapter): BluetoothDevice? {
        cachedDevice?.let { return it }
        val boundAddr = _state.value.boundAddress
        if (boundAddr.isNotBlank()) {
            runCatching { adapter.getRemoteDevice(boundAddr) }.getOrNull()?.let {
                cachedDevice = it
                return it
            }
        }
        adapter.bondedDevices?.firstOrNull { isLedName(it.name) }?.let {
            cachedDevice = it
            return it
        }
        val scanner = adapter.bluetoothLeScanner ?: return null
        val latch = CountDownLatch(1)
        var found: BluetoothDevice? = null
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.device?.name ?: result.scanRecord?.deviceName ?: ""
                if (isLedName(name)) {
                    found = result.device
                    cachedDevice = result.device
                    _state.value = _state.value.copy(
                        boundAddress = result.device.address,
                        boundName = name
                    )
                    latch.countDown()
                }
            }
        }
        runCatching {
            scanner.startScan(cb)
            latch.await(2200, TimeUnit.MILLISECONDS)
            scanner.stopScan(cb)
        }
        return found
    }

    private fun isLedName(name: String?): Boolean {
        val n = (name ?: "").uppercase()
        return n.contains("ELK") || n.contains("BLEDOM") || n.contains("MELK") ||
            n.contains("LOTUS") || n.contains("LED") || n.contains("TRIONES") ||
            n.contains("LEDNET") || n.contains("MAGIC") || n.contains("STRIP") ||
            n.contains("RGB") || n.contains("SP110") || n.contains("HAPPY") ||
            n.contains("LAMP") || n.contains("LIGHT")
    }

    private fun buildStateJson(): String {
        val st = _state.value
        val arr = JSONArray()
        st.discovered.forEach { d ->
            arr.put(
                JSONObject()
                    .put("address", d.address)
                    .put("name", d.name)
                    .put("rssi", d.rssi)
                    .put("is_led_likely", d.isLedLikely)
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("running", st.running)
            .put("bound_address", st.boundAddress)
            .put("bound_name", st.boundName)
            .put("last_result", st.lastResult)
            .put("scanning", st.scanning)
            .put("discovered", arr)
            .toString()
    }

    private fun handleScanCommand(bodyStr: String): String {
        val j = runCatching { JSONObject(bodyStr) }.getOrElse { JSONObject() }
        val timeoutMs = j.optLong("timeout_ms", 3500L)
        scanNearby(timeoutMs)
        return JSONObject().put("ok", true).put("scanning", true).toString()
    }

    private fun handleBindCommand(bodyStr: String): String {
        val j = runCatching { JSONObject(bodyStr) }.getOrElse { JSONObject() }
        val addr = j.optString("address", "")
        val name = j.optString("name", "")
        if (addr.isBlank()) {
            return JSONObject().put("ok", false).put("error", "empty_address").toString()
        }
        bindDevice(addr, name)
        return JSONObject().put("ok", true).toString()
    }

    private fun handleCtrlCommand(bodyStr: String): String {
        val j = runCatching { JSONObject(bodyStr) }.getOrElse { JSONObject() }
        val power = if (j.has("power") && !j.isNull("power")) j.optBoolean("power") else null
        val brightness = if (j.has("brightness") && !j.isNull("brightness")) j.optInt("brightness") else null
        val modeCode = if (j.has("mode_code") && !j.isNull("mode_code")) j.optInt("mode_code") else null
        val rgb = j.optJSONArray("rgb")?.takeIf { it.length() >= 3 }?.let {
            Triple(it.optInt(0), it.optInt(1), it.optInt(2))
        }
        val packets = buildElkPackets(power = power, rgb = rgb, brightness = brightness, modeCode = modeCode)
        if (packets.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "无有效蓝牙指令帧").toString()
        }
        val (ok, detail) = sendRawPackets(packets)
        _state.value = _state.value.copy(lastResult = detail)
        return if (ok) {
            JSONObject().put("ok", true).put("detail", detail).toString()
        } else {
            JSONObject().put("ok", false).put("error", detail).toString()
        }
    }

    private fun handleLedCommand(bodyStr: String): String {
        val j = runCatching { JSONObject(bodyStr) }.getOrElse { JSONObject() }
        val arr = j.optJSONArray("packets_hex")
        if (arr == null || arr.length() == 0) {
            return JSONObject().put("ok", false).put("error", "no_packets").toString()
        }
        val packets = ArrayList<ByteArray>(arr.length())
        for (i in 0 until arr.length()) {
            packets.add(hexToBytes(arr.optString(i)))
        }
        val (ok, detail) = sendRawPackets(packets)
        _state.value = _state.value.copy(lastResult = detail)
        return if (ok) {
            JSONObject().put("ok", true).put("detail", detail).toString()
        } else {
            JSONObject().put("ok", false).put("error", detail).toString()
        }
    }

    @SuppressLint("MissingPermission")
    private fun writePacketsOnGatt(
        g: BluetoothGatt,
        targetChar: BluetoothGattCharacteristic,
        packets: List<ByteArray>
    ): Int {
        val preferNoResp = (targetChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        val writeType = if (preferNoResp) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        var sentCount = 0
        for (idx in packets.indices) {
            val pkt = packets[idx]
            val dispatched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(targetChar, pkt, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                targetChar.value = pkt
                targetChar.writeType = writeType
                @Suppress("DEPRECATION")
                g.writeCharacteristic(targetChar)
            }
            if (dispatched) {
                sentCount++
                if (idx < packets.lastIndex) {
                    Thread.sleep(15)
                }
            }
        }
        return sentCount
    }

    @SuppressLint("MissingPermission")
    private fun warmUpDeviceCache(adapter: BluetoothAdapter, address: String, maxWaitMs: Long = 650L): BluetoothDevice? {
        val scanner = adapter.bluetoothLeScanner ?: return null
        val latch = CountDownLatch(1)
        var found: BluetoothDevice? = null
        val filter = runCatching { ScanFilter.Builder().setDeviceAddress(address).build() }.getOrNull()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                if (dev.address.equals(address, ignoreCase = true)) {
                    found = dev
                    cachedDevice = dev
                    latch.countDown()
                }
            }
        }
        runCatching {
            if (filter != null) {
                scanner.startScan(listOf(filter), settings, cb)
            } else {
                scanner.startScan(cb)
            }
            latch.await(maxWaitMs, TimeUnit.MILLISECONDS)
        }
        runCatching { scanner.stopScan(cb) }
        return found
    }

    @SuppressLint("MissingPermission")
    private fun connectAndDiscoverOnceLocked(
        dev: BluetoothDevice,
        timeoutMs: Long
    ): Triple<BluetoothGatt?, BluetoothGattCharacteristic?, Int> {
        closeActiveGattLocked()
        val readyLatch = CountDownLatch(1)
        var discoveredChar: BluetoothGattCharacteristic? = null
        var lastStatus = -1

        val gatt = dev.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                lastStatus = status
                if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                    // 先完成服务发现，避免与廉价灯带芯片的 Connection Parameter Update 冲突
                    if (!g.discoverServices()) {
                        runCatching { g.disconnect() }
                        runCatching { g.close() }
                        readyLatch.countDown()
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                    if (activeGatt === g) {
                        activeGatt = null
                        activeChar = null
                        activeAddr = ""
                    }
                    runCatching { g.disconnect() }
                    runCatching { g.close() }
                    readyLatch.countDown()
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                lastStatus = status
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    discoveredChar = g.getService(serviceUuid)?.getCharacteristic(charUuid)
                        ?: g.services.flatMap { it.characteristics }.firstOrNull { c ->
                            (c.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0
                        }
                    // 服务发现成功后再请求高优先级低延迟连接间隔（7.5ms~15ms）
                    runCatching { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
                }
                readyLatch.countDown()
            }
        }, BluetoothDevice.TRANSPORT_LE)

        readyLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
        val ch = discoveredChar
        if (ch == null) {
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
            return Triple(null, null, lastStatus)
        }
        activeGatt = gatt
        activeChar = ch
        activeAddr = dev.address
        lastActivityMs = System.currentTimeMillis()
        ensureIdleWatcher()
        return Triple(gatt, ch, BluetoothGatt.GATT_SUCCESS)
    }

    @SuppressLint("MissingPermission")
    private fun connectAndDiscoverLocked(
        adapter: BluetoothAdapter,
        dev: BluetoothDevice
    ): Pair<Pair<BluetoothGatt, BluetoothGattCharacteristic>?, String> {
        var target = dev
        val timeouts = longArrayOf(1800L, 2000L, 2200L)
        var lastStatus = -1
        for (attempt in timeouts.indices) {
            val (g, ch, st) = connectAndDiscoverOnceLocked(target, timeouts[attempt])
            if (g != null && ch != null) {
                return (g to ch) to ""
            }
            lastStatus = st
            if (attempt < timeouts.lastIndex) {
                // 首次失败多为高通栈冷 MAC 错过广播窗口 (status=133 / reason=62)，定向扫描预热缓存后再秒连
                if (attempt == 0) {
                    warmUpDeviceCache(adapter, target.address, 650L)?.let { target = it }
                }
                Thread.sleep(if (attempt == 0) 100L else 150L)
            }
        }
        val err = if (lastStatus > 0) "GATT 建连失败 (status=$lastStatus，已自动重试3次)" else "GATT 连接超时（已重试3次，请确认灯带通电且未被其他手机占用）"
        return null to err
    }

    @SuppressLint("MissingPermission")
    private fun sendRawPackets(packets: List<ByteArray>): Pair<Boolean, String> {
        val t0 = System.currentTimeMillis()
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter ?: return false to "no_bt_adapter"
        if (!adapter.isEnabled) return false to "蓝牙未开启"
        val dev = findLedDevice(adapter) ?: return false to "附近未发现目标蓝牙灯带"

        synchronized(gattLock) {
            // 1. 优先复用已建立的热连接（实测仅 ~15ms，无重连/发现服务延迟）
            val hotGatt = activeGatt
            val hotChar = activeChar
            if (hotGatt != null && hotChar != null && activeAddr == dev.address) {
                val sent = writePacketsOnGatt(hotGatt, hotChar, packets)
                if (sent > 0) {
                    lastActivityMs = System.currentTimeMillis()
                    val cost = (lastActivityMs - t0).coerceAtLeast(1L)
                    return true to "⚡极速直控 ${dev.name?.trim() ?: dev.address}（${cost}ms · 热连接 $sent/${packets.size} 帧）"
                }
                closeActiveGattLocked()
            }

            // 2. 冷启动首次连接并缓存热连接（含定向扫描预热 + 快速重试）
            val (conn, connErr) = connectAndDiscoverLocked(adapter, dev)
            if (conn == null) return false to connErr
            val (g, ch) = conn
            val sent = writePacketsOnGatt(g, ch, packets)
            lastActivityMs = System.currentTimeMillis()
            val cost = (lastActivityMs - t0).coerceAtLeast(1L)
            return if (sent > 0) {
                true to "已直控 ${dev.name?.trim() ?: dev.address}（${cost}ms · 已建立热连接）"
            } else {
                closeActiveGattLocked()
                false to "GATT 写入被系统拒绝"
            }
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().replace(" ", "")
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }
}
