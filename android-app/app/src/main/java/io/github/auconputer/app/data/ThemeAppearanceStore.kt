package io.github.auconputer.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.FileOutputStream

private val Context.themeDataStore by preferencesDataStore(name = "my_au_nas_theme_appearance")

data class ThemeSkinPreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val isLight: Boolean,
    val bgTop: Long,
    val bgMid: Long,
    val bgBottom: Long,
    val orb1: Long,
    val orb2: Long,
    val orb3: Long,
    val deepSpace: Long,
    val midnightNavy: Long,
    val accent: Long,
    val secondary: Long,
    val tertiary: Long,
    val textPrimary: Long,
    val textSecondary: Long,
    val textMuted: Long,
    val glassFillTop: Long,
    val glassFillMid: Long,
    val glassFillBottom: Long,
    val glassRimBright: Long,
    val glassRimDim: Long
)

object ThemeSkinPresets {
    val AURORA_TEAL = ThemeSkinPreset(
        id = "aurora_teal",
        name = "星海极光",
        subtitle = "深邃夜空 · 青绿微金（默认）",
        isLight = false,
        bgTop = 0xFF071124,
        bgMid = 0xFF060B17,
        bgBottom = 0xFF04070F,
        orb1 = 0x552DD4BF,
        orb2 = 0x4838BDF8,
        orb3 = 0x36FBBF24,
        deepSpace = 0xFF060A14,
        midnightNavy = 0xFF0C1528,
        accent = 0xFF2DD4BF,
        secondary = 0xFF38BDF8,
        tertiary = 0xFFFBBF24,
        textPrimary = 0xFFF8FAFC,
        textSecondary = 0xFFB4C2D9,
        textMuted = 0xFF7B8CA8,
        glassFillTop = 0x2EFFFFFF,
        glassFillMid = 0x16FFFFFF,
        glassFillBottom = 0x0CFFFFFF,
        glassRimBright = 0x66FFFFFF,
        glassRimDim = 0x12FFFFFF
    )

    val AMOLED_OBSIDIAN = ThemeSkinPreset(
        id = "amoled_obsidian",
        name = "曜黑省电",
        subtitle = "AMOLED 纯黑 · 冰蓝极简",
        isLight = false,
        bgTop = 0xFF000000,
        bgMid = 0xFF030508,
        bgBottom = 0xFF000000,
        orb1 = 0x3338BDF8,
        orb2 = 0x266366F1,
        orb3 = 0x222DD4BF,
        deepSpace = 0xFF000000,
        midnightNavy = 0xFF0B0F17,
        accent = 0xFF38BDF8,
        secondary = 0xFF818CF8,
        tertiary = 0xFF34D399,
        textPrimary = 0xFFFFFFFF,
        textSecondary = 0xFFB8C4D8,
        textMuted = 0xFF76839B,
        glassFillTop = 0x22FFFFFF,
        glassFillMid = 0x12FFFFFF,
        glassFillBottom = 0x08FFFFFF,
        glassRimBright = 0x55FFFFFF,
        glassRimDim = 0x14FFFFFF
    )

    val SAKURA_DAWN = ThemeSkinPreset(
        id = "sakura_dawn",
        name = "樱落暮霞",
        subtitle = "暮色暗紫 · 樱粉暖金",
        isLight = false,
        bgTop = 0xFF1A0F24,
        bgMid = 0xFF120A1B,
        bgBottom = 0xFF0A0610,
        orb1 = 0x55F472B6,
        orb2 = 0x45FB923C,
        orb3 = 0x38C084FC,
        deepSpace = 0xFF100818,
        midnightNavy = 0xFF1E112B,
        accent = 0xFFF472B6,
        secondary = 0xFFFDA4AF,
        tertiary = 0xFFFBBF24,
        textPrimary = 0xFFFFF5F8,
        textSecondary = 0xFFD9BCD0,
        textMuted = 0xFFA2839B,
        glassFillTop = 0x2EFFE4F0,
        glassFillMid = 0x17FFE4F0,
        glassFillBottom = 0x0CFFE4F0,
        glassRimBright = 0x66FFD6E8,
        glassRimDim = 0x18FFFFFF
    )

    val CYBER_VIOLET = ThemeSkinPreset(
        id = "cyber_violet",
        name = "赛博霓虹",
        subtitle = "深靛魅紫 · 电光青",
        isLight = false,
        bgTop = 0xFF100926,
        bgMid = 0xFF09061A,
        bgBottom = 0xFF050311,
        orb1 = 0x55A855F7,
        orb2 = 0x4822D3EE,
        orb3 = 0x34EC4899,
        deepSpace = 0xFF080518,
        midnightNavy = 0xFF150E30,
        accent = 0xFFA78BFA,
        secondary = 0xFF22D3EE,
        tertiary = 0xFFF472B6,
        textPrimary = 0xFFF5F3FF,
        textSecondary = 0xFFC4B5FD,
        textMuted = 0xFF8B7DB8,
        glassFillTop = 0x2CEEEBFF,
        glassFillMid = 0x16EEEBFF,
        glassFillBottom = 0x0CEEEBFF,
        glassRimBright = 0x66DDD6FE,
        glassRimDim = 0x16FFFFFF
    )

    val FROSTED_DAYLIGHT = ThemeSkinPreset(
        id = "frosted_daylight",
        name = "晴空浅玻璃",
        subtitle = "清新浅色 · 磨砂白高对比",
        isLight = true,
        bgTop = 0xFFEAF4FF,
        bgMid = 0xFFF2F7FC,
        bgBottom = 0xFFE6EFF9,
        orb1 = 0x5538BDF8,
        orb2 = 0x442DD4BF,
        orb3 = 0x36A78BFA,
        deepSpace = 0xFFF0F5FB,
        midnightNavy = 0xFFFFFFFF,
        accent = 0xFF0284C7,
        secondary = 0xFF0D9488,
        tertiary = 0xFFD97706,
        textPrimary = 0xFF0F172A,
        textSecondary = 0xFF334155,
        textMuted = 0xFF64748B,
        glassFillTop = 0xCCFFFFFF,
        glassFillMid = 0xAAFFFFFF,
        glassFillBottom = 0x99FFFFFF,
        glassRimBright = 0xFFFFFFFF,
        glassRimDim = 0x330F172A
    )

    val IOS26_LIQUID_DARK = ThemeSkinPreset(
        id = "ios26_liquid_dark",
        name = "iOS 26 液态玻璃 · 深色",
        subtitle = "OLED 真黑底座 · Apple 镜面磨砂玻璃 · 经典系统蓝",
        isLight = false,
        bgTop = 0xFF000000,
        bgMid = 0xFF05070C,
        bgBottom = 0xFF000000,
        orb1 = 0x240A84FF,
        orb2 = 0x1E5E5CE6,
        orb3 = 0x1830D158,
        deepSpace = 0xFF000000,
        midnightNavy = 0xFF1C1C1E,
        accent = 0xFF0A84FF,
        secondary = 0xFF64D2FF,
        tertiary = 0xFFFF9F0A,
        textPrimary = 0xFFFFFFFF,
        textSecondary = 0x99EBEBF5,
        textMuted = 0xFF8E8E93,
        glassFillTop = 0x26FFFFFF,
        glassFillMid = 0x14FFFFFF,
        glassFillBottom = 0x0AFFFFFF,
        glassRimBright = 0x52FFFFFF,
        glassRimDim = 0x18FFFFFF
    )

    val IOS26_LIQUID_LIGHT = ThemeSkinPreset(
        id = "ios26_liquid_light",
        name = "iOS 26 液态玻璃 · 浅色",
        subtitle = "iOS 系统分组白底 · 清透高光毛玻璃 · Apple 蓝",
        isLight = true,
        bgTop = 0xFFF2F2F7,
        bgMid = 0xFFF5F6FA,
        bgBottom = 0xFFECEEF5,
        orb1 = 0x24007AFF,
        orb2 = 0x1C5AC8FA,
        orb3 = 0x1634C759,
        deepSpace = 0xFFF2F2F7,
        midnightNavy = 0xFFFFFFFF,
        accent = 0xFF007AFF,
        secondary = 0xFF32ADE6,
        tertiary = 0xFFFF9500,
        textPrimary = 0xFF000000,
        textSecondary = 0x993C3C43,
        textMuted = 0xFF8E8E93,
        glassFillTop = 0xD8FFFFFF,
        glassFillMid = 0xBCFFFFFF,
        glassFillBottom = 0xA8FFFFFF,
        glassRimBright = 0xFFFFFFFF,
        glassRimDim = 0x1F000000
    )

    val all: List<ThemeSkinPreset> = listOf(
        IOS26_LIQUID_DARK,
        IOS26_LIQUID_LIGHT,
        AURORA_TEAL,
        AMOLED_OBSIDIAN,
        SAKURA_DAWN,
        CYBER_VIOLET,
        FROSTED_DAYLIGHT
    )

    fun findById(id: String): ThemeSkinPreset = all.firstOrNull { it.id == id } ?: IOS26_LIQUID_DARK
}

data class ThemeAppearanceConfig(
    val hasPickedInitialSkin: Boolean = false,
    val presetId: String = ThemeSkinPresets.IOS26_LIQUID_DARK.id,
    val customBgPath: String = "",
    val customIconPath: String = "",
    val bgScrimAlpha: Float = 0.42f,
    val glassOpacity: Float = 1.0f,
    val customAccentHex: String = "",
    val customTextPrimaryHex: String = "",
    val customTextSecondaryHex: String = ""
) {
    fun resolvedPreset(): ThemeSkinPreset = ThemeSkinPresets.findById(presetId)
}

fun parseHexColorOrNull(raw: String): Color? {
    val clean = raw.trim().removePrefix("#")
    val hex = when (clean.length) {
        6 -> "FF$clean"
        8 -> clean
        else -> return null
    }
    val v = hex.toLongOrNull(16) ?: return null
    return Color(v)
}

class ThemeAppearanceStore(private val context: Context) {
    private object Keys {
        val HAS_PICKED = booleanPreferencesKey("has_picked_initial_skin")
        val PRESET_ID = stringPreferencesKey("preset_id")
        val CUSTOM_BG_PATH = stringPreferencesKey("custom_bg_path")
        val CUSTOM_ICON_PATH = stringPreferencesKey("custom_icon_path")
        val BG_SCRIM_ALPHA = floatPreferencesKey("bg_scrim_alpha")
        val GLASS_OPACITY = floatPreferencesKey("glass_opacity")
        val CUSTOM_ACCENT_HEX = stringPreferencesKey("custom_accent_hex")
        val CUSTOM_TEXT_PRIMARY_HEX = stringPreferencesKey("custom_text_primary_hex")
        val CUSTOM_TEXT_SECONDARY_HEX = stringPreferencesKey("custom_text_secondary_hex")
    }

    val appearanceFlow: Flow<ThemeAppearanceConfig> = context.themeDataStore.data.map { p ->
        ThemeAppearanceConfig(
            hasPickedInitialSkin = p[Keys.HAS_PICKED] ?: false,
            presetId = p[Keys.PRESET_ID] ?: ThemeSkinPresets.IOS26_LIQUID_DARK.id,
            customBgPath = p[Keys.CUSTOM_BG_PATH] ?: "",
            customIconPath = p[Keys.CUSTOM_ICON_PATH] ?: "",
            bgScrimAlpha = (p[Keys.BG_SCRIM_ALPHA] ?: 0.42f).coerceIn(0f, 0.88f),
            glassOpacity = (p[Keys.GLASS_OPACITY] ?: 1.0f).coerceIn(0.35f, 1.6f),
            customAccentHex = p[Keys.CUSTOM_ACCENT_HEX] ?: "",
            customTextPrimaryHex = p[Keys.CUSTOM_TEXT_PRIMARY_HEX] ?: "",
            customTextSecondaryHex = p[Keys.CUSTOM_TEXT_SECONDARY_HEX] ?: ""
        )
    }

    suspend fun save(config: ThemeAppearanceConfig) {
        context.themeDataStore.edit { p ->
            p[Keys.HAS_PICKED] = config.hasPickedInitialSkin
            p[Keys.PRESET_ID] = config.presetId
            p[Keys.CUSTOM_BG_PATH] = config.customBgPath
            p[Keys.CUSTOM_ICON_PATH] = config.customIconPath
            p[Keys.BG_SCRIM_ALPHA] = config.bgScrimAlpha.coerceIn(0f, 0.88f)
            p[Keys.GLASS_OPACITY] = config.glassOpacity.coerceIn(0.35f, 1.6f)
            p[Keys.CUSTOM_ACCENT_HEX] = config.customAccentHex.trim()
            p[Keys.CUSTOM_TEXT_PRIMARY_HEX] = config.customTextPrimaryHex.trim()
            p[Keys.CUSTOM_TEXT_SECONDARY_HEX] = config.customTextSecondaryHex.trim()
        }
    }

    suspend fun markInitialPicked() {
        context.themeDataStore.edit { p -> p[Keys.HAS_PICKED] = true }
    }
}

/**
 * 零 Coil 依赖的原生轻量图片导入与缓存器（Hub & Client 双端通用）
 */
object ThemeImageManager {
    private val cacheLock = Any()
    private val bitmapCache = LinkedHashMap<String, ImageBitmap>(4, 0.75f, true)

    fun importImageToPrivateStorage(
        context: Context,
        uri: Uri,
        prefix: String,
        maxDimension: Int,
        jpegQuality: Int = 88
    ): String? {
        return runCatching {
            val dir = File(context.filesDir, "custom_theme").apply { mkdirs() }
            // 清理同前缀旧文件
            dir.listFiles()?.forEach { f ->
                if (f.name.startsWith("${prefix}_")) runCatching { f.delete() }
            }

            // 第一遍仅读宽高，计算下采样倍率避免原图 OOM
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sample = 1
            while ((bounds.outWidth / sample) > maxDimension * 2 || (bounds.outHeight / sample) > maxDimension * 2) {
                sample *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = if (prefix == "bg") Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return@runCatching null

            val finalBmp = if (decoded.width > maxDimension || decoded.height > maxDimension) {
                val ratio = minOf(maxDimension.toFloat() / decoded.width, maxDimension.toFloat() / decoded.height)
                val tw = (decoded.width * ratio).toInt().coerceAtLeast(1)
                val th = (decoded.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, tw, th, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val ext = if (prefix == "icon") "png" else "jpg"
            val outFile = File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
            FileOutputStream(outFile).use { fos ->
                if (ext == "png") {
                    finalBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                } else {
                    finalBmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality, fos)
                }
            }
            finalBmp.recycle()
            synchronized(cacheLock) { bitmapCache.clear() }
            outFile.absolutePath
        }.getOrNull()
    }

    fun clearCustomImage(context: Context, prefix: String) {
        runCatching {
            val dir = File(context.filesDir, "custom_theme")
            dir.listFiles()?.forEach { f ->
                if (f.name.startsWith("${prefix}_")) runCatching { f.delete() }
            }
        }
        synchronized(cacheLock) { bitmapCache.clear() }
    }

    fun loadImageBitmap(path: String): ImageBitmap? {
        if (path.isBlank()) return null
        synchronized(cacheLock) {
            bitmapCache[path]?.let { return it }
        }
        val file = File(path)
        if (!file.isFile) return null
        val bmp = runCatching { BitmapFactory.decodeFile(path) }.getOrNull() ?: return null
        val img = bmp.asImageBitmap()
        synchronized(cacheLock) {
            if (bitmapCache.size >= 4) {
                bitmapCache.keys.firstOrNull()?.let { bitmapCache.remove(it) }
            }
            bitmapCache[path] = img
        }
        return img
    }
}
