package io.github.auconputer.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private val Context.hubClockDataStore: DataStore<Preferences> by preferencesDataStore(name = "hub_flip_clock_prefs")

data class HubClockConfig(
    val defaultLaunchClock: Boolean = true,
    val use24Hour: Boolean = true,
    val primaryZoneId: String = "",
    val worldZoneIds: List<String> = listOf("Asia/Shanghai", "Asia/Tokyo", "Europe/London", "America/New_York"),
    val bgImagePath: String = "",
    val bgScrimAlpha: Float = 0.42f,
    val clockTextColorHex: String = "#F5F5F7",
    val clockAccentColorHex: String = "#0A84FF",
    val cardTintColorHex: String = "#1C1C1E",
    val oledPixelShiftEnabled: Boolean = true,
    val autoAmbientBrightness: Boolean = true,
    val thermalGuardEnabled: Boolean = true,
    val petEnabled: Boolean = true,
    val petModelPath: String = "",
    val petModelName: String = "",
    val petScale: Float = 1.0f,
    val waterRemindEnabled: Boolean = true,
    val clockScale: Float = 1.0f,
    val clockFontWeight: Int = 800,
    val aiChimeEnabled: Boolean = true,
    val aiNightMuteEnabled: Boolean = true,
    val aiOverlayEnabled: Boolean = false,
    val petMode: String = "chibi",
    val petSkin: String = "classic"
)

class HubClockStore(private val context: Context) {
    private object Keys {
        val DEFAULT_LAUNCH = booleanPreferencesKey("default_launch_clock")
        val USE_24H = booleanPreferencesKey("use_24h")
        val PRIMARY_ZONE = stringPreferencesKey("primary_zone_id")
        val WORLD_ZONES = stringPreferencesKey("world_zone_ids")
        val BG_PATH = stringPreferencesKey("bg_image_path")
        val BG_SCRIM = floatPreferencesKey("bg_scrim_alpha")
        val TEXT_HEX = stringPreferencesKey("clock_text_hex")
        val ACCENT_HEX = stringPreferencesKey("clock_accent_hex")
        val CARD_HEX = stringPreferencesKey("card_tint_hex")
        val PIXEL_SHIFT = booleanPreferencesKey("oled_pixel_shift")
        val AUTO_AMBIENT = booleanPreferencesKey("auto_ambient_brightness")
        val THERMAL_GUARD = booleanPreferencesKey("thermal_guard")
        val PET_ENABLED = booleanPreferencesKey("pet_enabled")
        val PET_MODEL_PATH = stringPreferencesKey("pet_model_path")
        val PET_MODEL_NAME = stringPreferencesKey("pet_model_name")
        val PET_SCALE = floatPreferencesKey("pet_scale")
        val WATER_REMIND = booleanPreferencesKey("water_remind_30m")
        val CLOCK_SCALE = floatPreferencesKey("clock_scale")
        val FONT_WEIGHT = intPreferencesKey("clock_font_weight")
        val AI_CHIME = booleanPreferencesKey("ai_chime_enabled")
        val AI_NIGHT_MUTE = booleanPreferencesKey("ai_night_mute_enabled")
        val AI_OVERLAY = booleanPreferencesKey("ai_overlay_enabled")
        val PET_MODE = stringPreferencesKey("pet_mode")
        val PET_SKIN = stringPreferencesKey("pet_skin")
    }

    val configFlow: Flow<HubClockConfig> = context.hubClockDataStore.data.map { p ->
        val rawZones = p[Keys.WORLD_ZONES]
        val zones = if (rawZones == null) {
            listOf("Asia/Shanghai", "Asia/Tokyo", "Europe/London", "America/New_York")
        } else {
            rawZones.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        }
        HubClockConfig(
            defaultLaunchClock = p[Keys.DEFAULT_LAUNCH] ?: true,
            use24Hour = p[Keys.USE_24H] ?: true,
            primaryZoneId = p[Keys.PRIMARY_ZONE] ?: "",
            worldZoneIds = zones,
            bgImagePath = p[Keys.BG_PATH] ?: "",
            bgScrimAlpha = (p[Keys.BG_SCRIM] ?: 0.42f).coerceIn(0f, 0.92f),
            clockTextColorHex = p[Keys.TEXT_HEX] ?: "#F5F5F7",
            clockAccentColorHex = p[Keys.ACCENT_HEX] ?: "#0A84FF",
            cardTintColorHex = p[Keys.CARD_HEX] ?: "#1C1C1E",
            oledPixelShiftEnabled = p[Keys.PIXEL_SHIFT] ?: true,
            autoAmbientBrightness = p[Keys.AUTO_AMBIENT] ?: true,
            thermalGuardEnabled = p[Keys.THERMAL_GUARD] ?: true,
            petEnabled = p[Keys.PET_ENABLED] ?: true,
            petModelPath = (p[Keys.PET_MODEL_PATH] ?: "").ifBlank {
                val localOverride = File(File(context.filesDir, "hub_clock_pet"), "default_override.vrm")
                if (localOverride.exists() && localOverride.length() > 0L) localOverride.absolutePath else ""
            },
            petModelName = (p[Keys.PET_MODEL_NAME] ?: "").ifBlank {
                val localOverride = File(File(context.filesDir, "hub_clock_pet"), "default_override.vrm")
                if (localOverride.exists() && localOverride.length() > 0L) "Firefly.vrm (星铁流萤)" else ""
            },
            petScale = (p[Keys.PET_SCALE] ?: 1.0f).coerceIn(0.6f, 1.5f),
            waterRemindEnabled = p[Keys.WATER_REMIND] ?: true,
            clockScale = (p[Keys.CLOCK_SCALE] ?: 1.0f).coerceIn(0.65f, 1.38f),
            clockFontWeight = (p[Keys.FONT_WEIGHT] ?: 800).coerceIn(300, 900),
            aiChimeEnabled = p[Keys.AI_CHIME] ?: true,
            aiNightMuteEnabled = p[Keys.AI_NIGHT_MUTE] ?: true,
            aiOverlayEnabled = p[Keys.AI_OVERLAY] ?: false,
            petMode = p[Keys.PET_MODE] ?: "chibi",
            petSkin = p[Keys.PET_SKIN] ?: "classic"
        )
    }

    suspend fun save(cfg: HubClockConfig) {
        context.hubClockDataStore.edit { p ->
            p[Keys.DEFAULT_LAUNCH] = cfg.defaultLaunchClock
            p[Keys.USE_24H] = cfg.use24Hour
            p[Keys.PRIMARY_ZONE] = cfg.primaryZoneId
            p[Keys.WORLD_ZONES] = cfg.worldZoneIds.joinToString(",")
            p[Keys.BG_PATH] = cfg.bgImagePath
            p[Keys.BG_SCRIM] = cfg.bgScrimAlpha
            p[Keys.TEXT_HEX] = cfg.clockTextColorHex
            p[Keys.ACCENT_HEX] = cfg.clockAccentColorHex
            p[Keys.CARD_HEX] = cfg.cardTintColorHex
            p[Keys.PIXEL_SHIFT] = cfg.oledPixelShiftEnabled
            p[Keys.AUTO_AMBIENT] = cfg.autoAmbientBrightness
            p[Keys.THERMAL_GUARD] = cfg.thermalGuardEnabled
            p[Keys.PET_ENABLED] = cfg.petEnabled
            p[Keys.PET_MODEL_PATH] = cfg.petModelPath
            p[Keys.PET_MODEL_NAME] = cfg.petModelName
            p[Keys.PET_SCALE] = cfg.petScale
            p[Keys.WATER_REMIND] = cfg.waterRemindEnabled
            p[Keys.CLOCK_SCALE] = cfg.clockScale
            p[Keys.FONT_WEIGHT] = cfg.clockFontWeight
            p[Keys.AI_CHIME] = cfg.aiChimeEnabled
            p[Keys.AI_NIGHT_MUTE] = cfg.aiNightMuteEnabled
            p[Keys.AI_OVERLAY] = cfg.aiOverlayEnabled
            p[Keys.PET_MODE] = cfg.petMode
            p[Keys.PET_SKIN] = cfg.petSkin
        }
    }

    /** 导入大面积时钟自定义背景图（自动下采样至 1920px 存私有目录，杜绝 OOM） */
    suspend fun importBackgroundImage(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1920) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: error("无法解码所选图片")
            val dir = File(context.filesDir, "hub_clock_bg").apply { mkdirs() }
            val out = File(dir, "clock_bg_${System.currentTimeMillis()}.jpg")
            FileOutputStream(out).use { fos -> bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos) }
            bmp.recycle()
            dir.listFiles()?.forEach { if (it.name != out.name && it.name.startsWith("clock_bg_")) it.delete() }
            out.absolutePath
        }
    }

    /** 导入用户自定义 3D 小人文件（支持 .glb / .gltf / .vrm）到私有目录供离线 WebGL 加载 */
    suspend fun importPetModel(uri: Uri, displayName: String): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = displayName.ifBlank { "custom_pet.glb" }
            val lower = clean.lowercase()
            val ext = when {
                lower.endsWith(".vrm") -> ".vrm"
                lower.endsWith(".gltf") -> ".gltf"
                else -> ".glb"
            }
            val dir = File(context.filesDir, "hub_clock_pet").apply { mkdirs() }
            val out = File(dir, "pet_${System.currentTimeMillis()}$ext")
            val maxBytes = 50L * 1024 * 1024
            var total = 0L
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(out).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > maxBytes) error("3D 模型文件超过 50MB 上限")
                            output.write(buf, 0, n)
                        }
                    }
                } ?: error("无法读取 3D 模型文件")
                if (total <= 0L) error("所选 3D 文件为空")
            } catch (e: Throwable) {
                out.delete()
                throw e
            }
            // 仅清理旧的自定义导入文件，绝对保留私有兜底模型 default_override.vrm
            dir.listFiles()?.forEach { if (it.name != out.name && it.name.startsWith("pet_")) it.delete() }
            out.absolutePath to clean
        }
    }
}
