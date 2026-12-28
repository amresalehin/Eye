package com.amresalehin.emregallery.files.explorer

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Installed app discovery cache, APK metadata inspection (API 26–36 safe),
 * and standalone/split-bundle APK backup.
 */
internal object InstalledAppTools {

    private val installedAppsCache = ConcurrentHashMap<Boolean, List<InstalledAppItem>>()

    fun invalidateToolScanCache() {
        installedAppsCache.clear()
    }

    // -------------------------------------------------------------------------
    // APK Inspection (API 26–36 Safe)
    // -------------------------------------------------------------------------

    fun inspectApk(context: Context, apkPath: String): ApkInfo? {
        val apkFile = File(apkPath)
        if (!apkFile.exists() || !apkFile.isFile) return null
        return runCatching {
            val pm = context.packageManager
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_PERMISSIONS)
            } ?: return null

            val appInfo = packageInfo.applicationInfo
            val appName = if (appInfo != null) {
                appInfo.sourceDir = apkPath
                appInfo.publicSourceDir = apkPath
                runCatching { appInfo.loadLabel(pm).toString() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: apkFile.nameWithoutExtension
            } else {
                apkFile.nameWithoutExtension
            }

            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                packageInfo.versionCode.toLong()
            }

            val permissions = packageInfo.requestedPermissions?.toList().orEmpty()

            ApkInfo(
                appName = appName,
                packageName = packageInfo.packageName ?: "",
                versionName = packageInfo.versionName ?: "",
                versionCode = versionCode,
                minSdk = appInfo?.minSdkVersion ?: 0,
                targetSdk = appInfo?.targetSdkVersion ?: 0,
                permissions = permissions,
                fileSizeBytes = apkFile.length()
            )
        }.getOrNull()
    }

    // -------------------------------------------------------------------------
    // Installed Apps Browser & APK / Split-Bundle Backup
    // -------------------------------------------------------------------------

    fun listInstalledApps(
        context: Context,
        includeSystemApps: Boolean = false,
        forceRefresh: Boolean = false
    ): List<InstalledAppItem> {
        if (!forceRefresh) installedAppsCache[includeSystemApps]?.let { return it }
        val pm = context.packageManager
        val apps = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())

        val result = apps.mapNotNull { appInfo ->
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (!includeSystemApps && isSystem) return@mapNotNull null
            val sourcePath = appInfo.publicSourceDir ?: appInfo.sourceDir ?: return@mapNotNull null
            val sourceFile = File(sourcePath)
            if (!sourceFile.exists()) return@mapNotNull null
            val splitPaths = appInfo.splitPublicSourceDirs?.toList()
                ?: appInfo.splitSourceDirs?.toList()
                ?: emptyList()
            val totalSize = runCatching { sourceFile.length() }.getOrDefault(0L) +
                splitPaths.sumOf { runCatching { File(it).length() }.getOrDefault(0L) }
            val label = runCatching { appInfo.loadLabel(pm).toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: appInfo.packageName
            val versionName = runCatching {
                val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(appInfo.packageName, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(appInfo.packageName, 0)
                }
                pInfo.versionName ?: ""
            }.getOrDefault("")

            InstalledAppItem(
                appName = label,
                packageName = appInfo.packageName,
                versionName = versionName,
                isSystemApp = isSystem,
                apkSizeBytes = totalSize,
                sourceApkPath = sourcePath,
                splitApkPaths = splitPaths
            )
        }.sortedBy { it.appName.lowercase(Locale.ROOT) }
        installedAppsCache[includeSystemApps] = result
        return result
    }

    fun backupInstalledAppApk(app: InstalledAppItem, destinationDirPath: String): FileOperationResult {
        val destDir = File(destinationDirPath)
        if (!destDir.exists() && !destDir.mkdirs()) {
            return FileOperationResult(0, 1, "Backup folder is unavailable")
        }
        val safeBase = FileBatchRenameTools.sanitizeName("${app.appName}_${app.versionName.ifBlank { "apk" }}")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val sourceFile = File(app.sourceApkPath)
        if (!sourceFile.exists()) {
            return FileOperationResult(0, 1, "Source APK is inaccessible")
        }

        return runCatching {
            if (app.splitApkPaths.isEmpty()) {
                val target = FileExplorerEngine.resolveNonConflictingTarget(destDir, "$safeBase.apk", isDirectory = false)
                sourceFile.inputStream().use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
                FileOperationResult(1, 0, "Backed up ${target.name}", listOf(target.absolutePath))
            } else {
                val target = FileExplorerEngine.resolveNonConflictingTarget(destDir, "$safeBase.apks", isDirectory = false)
                ZipOutputStream(BufferedOutputStream(FileOutputStream(target))).use { zos ->
                    val allApks = listOf(sourceFile) + app.splitApkPaths.map { File(it) }.filter { it.exists() }
                    for (apk in allApks) {
                        zos.putNextEntry(ZipEntry(apk.name))
                        BufferedInputStream(FileInputStream(apk)).use { bis ->
                            bis.copyTo(zos, bufferSize = 32 * 1024)
                        }
                        zos.closeEntry()
                    }
                }
                FileOperationResult(1, 0, "Backed up split bundle ${target.name}", listOf(target.absolutePath))
            }
        }.getOrElse {
            FileOperationResult(0, 1, "APK backup failed: ${it.message}")
        }
    }
}
