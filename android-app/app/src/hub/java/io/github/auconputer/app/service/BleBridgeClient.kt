package io.github.auconputer.app.service

import android.content.Context
import io.github.auconputer.app.edition.BleBridgeUiState
import io.github.auconputer.app.edition.BleController
import io.github.auconputer.app.edition.BleDiscoveredDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import io.github.auconputer.app.data.SharedHttpPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Hub 主 UI 进程使用的轻量 BLE 桥接客户端：
 * - 通过 127.0.0.1:5248 与独立 :ble 进程中的 BleBridgeService 通信
 * - 主 UI 进程不持有 BluetoothAdapter / ServerSocket，划掉界面即可完整释放渲染管线内存
 */
class BleBridgeClient(private val context: Context) : BleController {
    companion object {
        private const val BASE_URL = "http://127.0.0.1:5248"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        @Volatile
        private var instance: BleBridgeClient? = null

        fun getInstance(context: Context): BleBridgeClient {
            return instance ?: synchronized(this) {
                instance ?: BleBridgeClient(context.applicationContext).also { instance = it }
            }
        }
    }

    private val http = SharedHttpPool.baseClient.newBuilder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(8000, TimeUnit.MILLISECONDS)
        .writeTimeout(3000, TimeUnit.MILLISECONDS)
        .build()

    private val _state = MutableStateFlow(BleBridgeUiState())
    override val state: StateFlow<BleBridgeUiState> = _state

    override fun start() {
        BleBridgeService.startService(context)
        thread(name = "BleClientSync", isDaemon = true) {
            repeat(5) { idx ->
                if (refreshStateSync()) return@thread
                Thread.sleep(if (idx == 0) 250L else 400L)
            }
        }
    }

    override fun stop() {
        BleBridgeService.stopService(context)
        _state.value = _state.value.copy(running = false, scanning = false, lastResult = "BLE 独立桥接已停止")
    }

    fun refreshState() {
        thread(name = "BleStatePoll", isDaemon = true) {
            refreshStateSync()
        }
    }

    override fun scanNearby(timeoutMs: Long) {
        BleBridgeService.startService(context)
        _state.value = _state.value.copy(scanning = true, lastResult = "正在通知 :ble 进程扫描附近蓝牙设备...")
        thread(name = "BleScanRpc", isDaemon = true) {
            val payload = JSONObject().put("timeout_ms", timeoutMs).toString()
            val ok = postJson("/ble/scan", payload) != null
            if (!ok) {
                Thread.sleep(500)
                postJson("/ble/scan", payload)
            }
            val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(1500L, 8000L) + 1500L
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(450L)
                if (refreshStateSync() && !_state.value.scanning) {
                    break
                }
            }
            refreshStateSync()
        }
    }

    override fun bindDevice(address: String, name: String) {
        BleBridgeService.startService(context)
        thread(name = "BleBindRpc", isDaemon = true) {
            val payload = JSONObject()
                .put("address", address)
                .put("name", name)
                .toString()
            postJson("/ble/bind", payload)
            refreshStateSync()
        }
    }

    override fun sendLedControl(
        power: Boolean?,
        rgb: Triple<Int, Int, Int>?,
        brightness: Int?,
        modeCode: Int?,
        onResult: ((Boolean, String) -> Unit)?
    ) {
        BleBridgeService.startService(context)
        thread(name = "BleCtrlRpc", isDaemon = true) {
            val payload = JSONObject().apply {
                if (power != null) put("power", power)
                if (rgb != null) put("rgb", JSONArray().put(rgb.first).put(rgb.second).put(rgb.third))
                if (brightness != null) put("brightness", brightness)
                if (modeCode != null) put("mode_code", modeCode)
            }.toString()
            var resp = postJson("/ble/ctrl", payload)
            if (resp == null) {
                Thread.sleep(450)
                resp = postJson("/ble/ctrl", payload)
            }
            if (resp == null) {
                val msg = ":ble 独立桥接进程暂未响应"
                _state.value = _state.value.copy(running = false, lastResult = msg)
                onResult?.invoke(false, msg)
                return@thread
            }
            val ok = resp.optBoolean("ok", false)
            val msg = resp.optString("detail", resp.optString("error", if (ok) "控灯指令已送达" else "控灯失败"))
            refreshStateSync()
            _state.value = _state.value.copy(lastResult = msg)
            onResult?.invoke(ok, msg)
        }
    }

    private fun refreshStateSync(): Boolean {
        val tok = SharedHttpPool.currentHubToken()
        val req = Request.Builder()
            .url("$BASE_URL/ble/state")
            .apply { if (tok.isNotBlank()) header("X-Ble-Token", tok) }
            .get()
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val text = resp.body?.string() ?: return@use false
                val j = JSONObject(text)
                val list = mutableListOf<BleDiscoveredDevice>()
                val arr = j.optJSONArray("discovered")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        list += BleDiscoveredDevice(
                            address = item.optString("address"),
                            name = item.optString("name"),
                            rssi = item.optInt("rssi", -70),
                            isLedLikely = item.optBoolean("is_led_likely", false)
                        )
                    }
                }
                _state.value = BleBridgeUiState(
                    running = j.optBoolean("running", true),
                    boundAddress = j.optString("bound_address", ""),
                    boundName = j.optString("bound_name", ""),
                    lastResult = j.optString("last_result", ""),
                    scanning = j.optBoolean("scanning", false),
                    discovered = list
                )
                true
            }
        }.getOrElse {
            _state.value = _state.value.copy(running = false)
            false
        }
    }

    private fun postJson(path: String, body: String): JSONObject? {
        val tok = SharedHttpPool.currentHubToken()
        val req = Request.Builder()
            .url("$BASE_URL$path")
            .apply { if (tok.isNotBlank()) header("X-Ble-Token", tok) }
            .post(body.toRequestBody(JSON_MEDIA))
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val text = resp.body?.string() ?: return@use null
                JSONObject(text)
            }
        }.getOrNull()
    }
}
