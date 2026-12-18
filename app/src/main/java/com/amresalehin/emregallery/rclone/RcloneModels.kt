package com.amresalehin.emregallery.rclone

import androidx.compose.runtime.Immutable

@Immutable
data class RcloneRpcResult(
    val status: Int,
    val output: String
) {
    val isSuccess: Boolean get() = status in 200..299
}

@Immutable
data class RcloneVersionInfo(
    val version: String,
    val goVersion: String,
    val os: String,
    val arch: String
)

@Immutable
data class RcloneRemote(
    val name: String,
    val type: String
)

@Immutable
data class RcloneEntry(
    val path: String,
    val name: String,
    val size: Long,
    val mimeType: String,
    val modTime: String,
    val isDir: Boolean
) {
    val isVideo: Boolean
        get() {
            if (isDir) return false
            if (mimeType.startsWith("video/", ignoreCase = true)) return true
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in VIDEO_EXTENSIONS
        }

    val isImage: Boolean
        get() {
            if (isDir) return false
            if (mimeType.startsWith("image/", ignoreCase = true)) return true
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in IMAGE_EXTENSIONS
        }

    val isStreamableMedia: Boolean
        get() = isVideo || isImage

    companion object {
        private val VIDEO_EXTENSIONS = setOf(
            "mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "ts", "m2ts", "flv", "wmv"
        )
        private val IMAGE_EXTENSIONS = setOf(
            "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp", "dng", "tiff", "tif"
        )
    }
}

@Immutable
data class RcloneAbout(
    val total: Long? = null,
    val used: Long? = null,
    val free: Long? = null,
    val trashed: Long? = null
)

@Immutable
data class RcloneJobStatus(
    val jobId: Long,
    val finished: Boolean,
    val success: Boolean,
    val error: String? = null,
    val durationSec: Double = 0.0,
    val outputJson: String? = null
)

@Immutable
data class RcloneTransferStats(
    val bytes: Long,
    val totalBytes: Long,
    val speed: Double,
    val transfers: Int,
    val totalTransfers: Int,
    val errors: Int,
    val etaSec: Long?
)

@Immutable
data class RcloneServeInstance(
    val id: String,
    val remoteName: String,
    val addr: String,
    val type: String = "http"
)

@Immutable
data class RcloneConfigExample(
    val value: String,
    val help: String
)

@Immutable
data class RcloneConfigStep(
    val state: String,
    val optionName: String = "",
    val optionHelp: String = "",
    val optionType: String = "string",
    val defaultValue: String = "",
    val examples: List<RcloneConfigExample> = emptyList(),
    val error: String = ""
) {
    val isComplete: Boolean get() = state.isBlank()
    val isOAuthLocalPrompt: Boolean
        get() = state.startsWith("*oauth-islocal") || optionName == "config_is_local"
}

enum class RcloneTransferMode(val label: String) {
    COPY("Copy"),
    SYNC("Sync"),
    BISYNC("Bisync"),
    DOWNLOAD("Download")
}

@Immutable
data class RcloneActiveTransfer(
    val jobId: Long,
    val group: String,
    val label: String,
    val mode: RcloneTransferMode,
    val bytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Double = 0.0,
    val transfers: Int = 0,
    val totalTransfers: Int = 0,
    val errors: Int = 0,
    val etaSec: Long? = null
) {
    val fraction: Float
        get() = when {
            totalBytes > 0L -> (bytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            totalTransfers > 0 -> (transfers.toFloat() / totalTransfers.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

@Immutable
data class RcloneTransferUiState(
    val activeTransfer: RcloneActiveTransfer? = null,
    val lastStatusMessage: String? = null
)

@Immutable
data class RcloneFieldSpec(
    val key: String,
    val label: String,
    val placeholder: String = "",
    val required: Boolean = false,
    val isSecret: Boolean = false,
    val defaultValue: String = ""
)

@Immutable
data class RcloneProviderPreset(
    val type: String,
    val displayName: String,
    val requiresOAuth: Boolean = false,
    val fields: List<RcloneFieldSpec> = emptyList()
)

object RcloneProviderPresets {
    val ALL: List<RcloneProviderPreset> = listOf(
        RcloneProviderPreset(
            type = "drive",
            displayName = "Google Drive",
            requiresOAuth = true,
            fields = listOf(
                RcloneFieldSpec("scope", "Scope", "drive, drive.readonly", defaultValue = "drive")
            )
        ),
        RcloneProviderPreset(
            type = "onedrive",
            displayName = "OneDrive",
            requiresOAuth = true
        ),
        RcloneProviderPreset(
            type = "dropbox",
            displayName = "Dropbox",
            requiresOAuth = true
        ),
        RcloneProviderPreset(
            type = "googlephotos",
            displayName = "Google Photos",
            requiresOAuth = true
        ),
        RcloneProviderPreset(
            type = "box",
            displayName = "Box",
            requiresOAuth = true
        ),
        RcloneProviderPreset(
            type = "pcloud",
            displayName = "pCloud",
            requiresOAuth = true
        ),
        RcloneProviderPreset(
            type = "s3",
            displayName = "S3 / R2 / MinIO",
            fields = listOf(
                RcloneFieldSpec("provider", "Provider", "AWS, Cloudflare, Minio, Other", defaultValue = "Other"),
                RcloneFieldSpec("access_key_id", "Access Key ID", required = true),
                RcloneFieldSpec("secret_access_key", "Secret Access Key", required = true, isSecret = true),
                RcloneFieldSpec("endpoint", "Endpoint URL", "https://..."),
                RcloneFieldSpec("region", "Region", "auto / us-east-1", defaultValue = "auto")
            )
        ),
        RcloneProviderPreset(
            type = "webdav",
            displayName = "WebDAV",
            fields = listOf(
                RcloneFieldSpec("url", "URL", "https://cloud.example.com/remote.php/dav/files/user/", required = true),
                RcloneFieldSpec("vendor", "Vendor", "nextcloud, owncloud, other", defaultValue = "other"),
                RcloneFieldSpec("user", "Username"),
                RcloneFieldSpec("pass", "Password", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "sftp",
            displayName = "SFTP / SSH",
            fields = listOf(
                RcloneFieldSpec("host", "Host", "192.168.1.10", required = true),
                RcloneFieldSpec("port", "Port", "22", defaultValue = "22"),
                RcloneFieldSpec("user", "Username", required = true),
                RcloneFieldSpec("pass", "Password", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "ftp",
            displayName = "FTP",
            fields = listOf(
                RcloneFieldSpec("host", "Host", "ftp.example.com", required = true),
                RcloneFieldSpec("port", "Port", "21", defaultValue = "21"),
                RcloneFieldSpec("user", "Username", defaultValue = "anonymous"),
                RcloneFieldSpec("pass", "Password", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "smb",
            displayName = "SMB / NAS",
            fields = listOf(
                RcloneFieldSpec("host", "Host", "192.168.1.20", required = true),
                RcloneFieldSpec("user", "Username"),
                RcloneFieldSpec("pass", "Password", isSecret = true),
                RcloneFieldSpec("domain", "Domain", "WORKGROUP", defaultValue = "WORKGROUP")
            )
        ),
        RcloneProviderPreset(
            type = "b2",
            displayName = "Backblaze B2",
            fields = listOf(
                RcloneFieldSpec("account", "Account / Key ID", required = true),
                RcloneFieldSpec("key", "Application Key", required = true, isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "crypt",
            displayName = "Crypt (Encrypted)",
            fields = listOf(
                RcloneFieldSpec("remote", "Target Remote Path", "myremote:encrypted", required = true),
                RcloneFieldSpec("password", "Password", required = true, isSecret = true),
                RcloneFieldSpec("password2", "Salt Password (optional)", isSecret = true)
            )
        )
    )
}
