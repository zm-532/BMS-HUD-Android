package com.bmshud.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * 将用户选择的壁纸保存到应用私有持久目录。
 *
 * 系统文档选择器提供的 content Uri 只代表访问原图的权限；原图从相册删除后，
 * 即使权限仍然存在也无法继续读取，因此选择后必须复制一份应用自己的文件。
 */
class WallpaperStore(context: Context) {
    private val appContext = context.applicationContext
    private val wallpaperDirectory = File(appContext.filesDir, DIRECTORY_NAME)

    /**
     * 导入并压缩壁纸。只有新文件完整写入后才清理旧文件，失败时不会破坏当前壁纸。
     */
    fun importWallpaper(sourceUri: Uri): String? = runCatching {
        wallpaperDirectory.mkdirs()
        check(wallpaperDirectory.isDirectory)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openInput(sourceUri)?.use { input -> BitmapFactory.decodeStream(input, null, bounds) }
        check(bounds.outWidth > 0 && bounds.outHeight > 0)

        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds, MAX_WALLPAPER_WIDTH, MAX_WALLPAPER_HEIGHT)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = openInput(sourceUri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        } ?: error("无法解码壁纸")

        val timestamp = System.currentTimeMillis()
        val temporaryFile = File(wallpaperDirectory, ".wallpaper-$timestamp.tmp")
        val targetFile = File(wallpaperDirectory, "wallpaper-$timestamp.jpg")
        try {
            FileOutputStream(temporaryFile).use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output))
                output.fd.sync()
            }
            check(temporaryFile.renameTo(targetFile) || copyTemporaryFile(temporaryFile, targetFile))
        } finally {
            bitmap.recycle()
            temporaryFile.delete()
        }

        // 新壁纸已经落盘后再移除旧副本，避免导入失败导致背景丢失。
        wallpaperDirectory.listFiles()?.forEach { file ->
            if (file != targetFile && file.isFile) file.delete()
        }
        Uri.fromFile(targetFile).toString()
    }.getOrNull()

    /**
     * 兼容升级前保存的 content Uri。已迁移的私有文件保持不变，失效旧 Uri 回退默认背景。
     */
    fun migrateLegacyWallpaper(uriText: String): String {
        if (uriText.isBlank()) return ""
        val uri = runCatching { Uri.parse(uriText) }.getOrNull() ?: return ""
        if (isManagedWallpaper(uri)) {
            return uriText.takeIf { File(requireNotNull(uri.path)).isFile }.orEmpty()
        }
        return if (uri.scheme.equals("content", ignoreCase = true)) {
            importWallpaper(uri).orEmpty()
        } else {
            uriText
        }
    }

    /** 清除应用私有壁纸；只删除本应用 wallpapers 目录内的文件。 */
    fun clearWallpaper() {
        wallpaperDirectory.listFiles()?.forEach { file ->
            if (file.isFile) file.delete()
        }
    }

    private fun openInput(uri: Uri) = when (uri.scheme?.lowercase()) {
        "file" -> uri.path?.let(::File)?.takeIf(File::isFile)?.let(::FileInputStream)
        else -> appContext.contentResolver.openInputStream(uri)
    }

    private fun isManagedWallpaper(uri: Uri): Boolean {
        if (!uri.scheme.equals("file", ignoreCase = true)) return false
        val file = uri.path?.let(::File) ?: return false
        return runCatching {
            file.canonicalFile.parentFile == wallpaperDirectory.canonicalFile
        }.getOrDefault(false)
    }

    private fun copyTemporaryFile(source: File, target: File): Boolean = runCatching {
        source.copyTo(target, overwrite = false)
        target.isFile && target.length() > 0L
    }.getOrDefault(false)

    private fun calculateInSampleSize(
        options: BitmapFactory.Options,
        requestedWidth: Int,
        requestedHeight: Int,
    ): Int {
        var sampleSize = 1
        var width = options.outWidth
        var height = options.outHeight
        while (width / 2 >= requestedWidth || height / 2 >= requestedHeight) {
            width /= 2
            height /= 2
            sampleSize *= 2
        }
        return sampleSize
    }

    private companion object {
        const val DIRECTORY_NAME = "wallpapers"
        const val MAX_WALLPAPER_WIDTH = 1440
        const val MAX_WALLPAPER_HEIGHT = 2560
        const val JPEG_QUALITY = 88
    }
}
