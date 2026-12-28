package com.amresalehin.emregallery.files.rclone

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

    val isAudio: Boolean
        get() {
            if (isDir) return false
            if (mimeType.startsWith("audio/", ignoreCase = true)) return true
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in AUDIO_EXTENSIONS
        }

    val isStreamableMedia: Boolean
        get() = isVideo || isImage || isAudio

    companion object {
        private val VIDEO_EXTENSIONS = setOf(
            "mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "3g2", "ts", "m2ts", "flv", "wmv", "ogv", "mpeg", "mpg"
        )
        private val IMAGE_EXTENSIONS = setOf(
            "jpg", "jpeg", "jfif", "png", "webp", "gif", "heic", "heif", "avif", "bmp", "dng", "tiff", "tif", "svg", "ico", "cr2", "nef", "arw"
        )
        private val AUDIO_EXTENSIONS = setOf(
            "mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "amr", "mid", "midi"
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
data class RcloneOAuthStatus(
    val running: Boolean,
    val authUrl: String? = null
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
    val error: String = "",
    val exclusive: Boolean = false,
    val isPassword: Boolean = false,
    val required: Boolean = false
) {
    val isComplete: Boolean get() = state.isBlank()
    val isOAuthLocalPrompt: Boolean
        get() = state.startsWith("*oauth-islocal") || optionName == "config_is_local"
    val isBoolOption: Boolean
        get() = optionType.equals("bool", ignoreCase = true)
}

enum class RcloneTransferMode(val label: String) {
    COPY("Copy"),
    SYNC("Sync"),
    BISYNC("Bisync"),
    DOWNLOAD("Download")
}

enum class RcloneTaskDirection(val label: String) {
    UPLOAD("Local → Remote"),
    DOWNLOAD("Remote → Local"),
    BIDIRECTIONAL("Two-Way (Bisync)")
}

@Immutable
data class RcloneSavedTask(
    val id: String,
    val title: String,
    val remoteName: String,
    val remotePath: String,
    val localPath: String,
    val mode: RcloneTransferMode,
    val direction: RcloneTaskDirection = RcloneTaskDirection.UPLOAD,
    val bisyncResync: Boolean = false
)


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
    val defaultRemoteName: String,
    val category: String,
    val requiresOAuth: Boolean = false,
    val oauthHint: String? = null,
    val fields: List<RcloneFieldSpec> = emptyList()
)

object RcloneProviderPresets {
    val ALL: List<RcloneProviderPreset> = listOf(
        RcloneProviderPreset(
            type = "drive",
            displayName = "Google Drive",
            defaultRemoteName = "gdrive",
            category = "Cloud",
            requiresOAuth = true,
            oauthHint = "Google is retiring rclone's shared client_id in 2026 (which can trigger Error 403). Enter your own Google Cloud Desktop OAuth Client ID & Secret below, or import an existing rclone.conf.",
            fields = listOf(
                RcloneFieldSpec("scope", "Scope", "drive, drive.readonly, drive.file", defaultValue = "drive"),
                RcloneFieldSpec("client_id", "Client ID (recommended)", "xxxx.apps.googleusercontent.com"),
                RcloneFieldSpec("client_secret", "Client Secret (recommended)", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "onedrive",
            displayName = "OneDrive",
            defaultRemoteName = "onedrive",
            category = "Cloud",
            requiresOAuth = true,
            fields = listOf(
                RcloneFieldSpec("client_id", "Client ID (optional)"),
                RcloneFieldSpec("client_secret", "Client Secret (optional)", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "dropbox",
            displayName = "Dropbox",
            defaultRemoteName = "dropbox",
            category = "Cloud",
            requiresOAuth = true,
            fields = listOf(
                RcloneFieldSpec("client_id", "App Key / Client ID (optional)"),
                RcloneFieldSpec("client_secret", "App Secret (optional)", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "googlephotos",
            displayName = "Google Photos",
            defaultRemoteName = "gphotos",
            category = "Cloud",
            requiresOAuth = true,
            oauthHint = "Google removed legacy Photos read scopes in 2025 and is retiring rclone's shared client_id. Provide your own Google Cloud Client ID & Secret if sign-in shows Error 403.",
            fields = listOf(
                RcloneFieldSpec("client_id", "Client ID (recommended)", "xxxx.apps.googleusercontent.com"),
                RcloneFieldSpec("client_secret", "Client Secret (recommended)", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "box",
            displayName = "Box",
            defaultRemoteName = "box",
            category = "Cloud",
            requiresOAuth = true,
            fields = listOf(
                RcloneFieldSpec("client_id", "Client ID (optional)"),
                RcloneFieldSpec("client_secret", "Client Secret (optional)", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "pcloud",
            displayName = "pCloud",
            defaultRemoteName = "pcloud",
            category = "Cloud",
            requiresOAuth = true,
            fields = listOf(
                RcloneFieldSpec("hostname", "API Host", "api.pcloud.com or eapi.pcloud.com", defaultValue = "api.pcloud.com"),
                RcloneFieldSpec("client_id", "Client ID (optional)"),
                RcloneFieldSpec("client_secret", "Client Secret (optional)", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "yandex",
            displayName = "Yandex Disk",
            defaultRemoteName = "yandex",
            category = "Cloud",
            requiresOAuth = true,
            fields = listOf(
                RcloneFieldSpec("client_id", "Client ID (optional)"),
                RcloneFieldSpec("client_secret", "Client Secret (optional)", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "mega",
            displayName = "MEGA",
            defaultRemoteName = "mega",
            category = "Cloud",
            fields = listOf(
                RcloneFieldSpec("user", "Email", "you@example.com", required = true),
                RcloneFieldSpec("pass", "Password", required = true, isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "koofr",
            displayName = "Koofr",
            defaultRemoteName = "koofr",
            category = "Cloud",
            fields = listOf(
                RcloneFieldSpec("provider", "Provider", "koofr, digistorage, other", defaultValue = "koofr"),
                RcloneFieldSpec("user", "Username / Email", required = true),
                RcloneFieldSpec("password", "App Password", required = true, isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "s3",
            displayName = "S3 / R2 / MinIO",
            defaultRemoteName = "s3",
            category = "Self-Hosted / NAS",
            fields = listOf(
                RcloneFieldSpec("provider", "Provider", "AWS, Cloudflare, Minio, Other", defaultValue = "Other"),
                RcloneFieldSpec("access_key_id", "Access Key ID", required = true),
                RcloneFieldSpec("secret_access_key", "Secret Access Key", required = true, isSecret = true),
                RcloneFieldSpec("endpoint", "Endpoint URL", "https://..."),
                RcloneFieldSpec("region", "Region", "us-east-1 (or auto for Cloudflare R2)")
            )
        ),
        RcloneProviderPreset(
            type = "b2",
            displayName = "Backblaze B2",
            defaultRemoteName = "b2",
            category = "Self-Hosted / NAS",
            fields = listOf(
                RcloneFieldSpec("account", "Account / Key ID", required = true),
                RcloneFieldSpec("key", "Application Key", required = true, isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "webdav",
            displayName = "WebDAV",
            defaultRemoteName = "webdav",
            category = "Self-Hosted / NAS",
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
            defaultRemoteName = "sftp",
            category = "Self-Hosted / NAS",
            fields = listOf(
                RcloneFieldSpec("host", "Host", "192.168.1.10", required = true),
                RcloneFieldSpec("port", "Port", "22", defaultValue = "22"),
                RcloneFieldSpec("user", "Username", required = true),
                RcloneFieldSpec("pass", "Password", isSecret = true),
                RcloneFieldSpec("key_file", "SSH Private Key Path (optional)", "/storage/emulated/0/.ssh/id_ed25519")
            )
        ),
        RcloneProviderPreset(
            type = "ftp",
            displayName = "FTP",
            defaultRemoteName = "ftp",
            category = "Self-Hosted / NAS",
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
            defaultRemoteName = "nas",
            category = "Self-Hosted / NAS",
            fields = listOf(
                RcloneFieldSpec("host", "Host", "192.168.1.20", required = true),
                RcloneFieldSpec("user", "Username"),
                RcloneFieldSpec("pass", "Password", isSecret = true),
                RcloneFieldSpec("domain", "Domain", "WORKGROUP", defaultValue = "WORKGROUP")
            )
        ),
        RcloneProviderPreset(
            type = "http",
            displayName = "HTTP",
            defaultRemoteName = "http_remote",
            category = "Self-Hosted / NAS",
            fields = listOf(
                RcloneFieldSpec("url", "Base URL", "https://files.example.com/", required = true)
            )
        ),
        RcloneProviderPreset(
            type = "crypt",
            displayName = "Crypt (Encrypted)",
            defaultRemoteName = "crypt",
            category = "Virtual",
            fields = listOf(
                RcloneFieldSpec("remote", "Target Remote Path", "myremote:encrypted", required = true),
                RcloneFieldSpec("password", "Password", required = true, isSecret = true),
                RcloneFieldSpec("password2", "Salt Password (optional)", isSecret = true)
            )
        ),
        RcloneProviderPreset(
            type = "alias",
            displayName = "Alias",
            defaultRemoteName = "alias_remote",
            category = "Virtual",
            fields = listOf(
                RcloneFieldSpec("remote", "Target Remote Path", "myremote:subfolder", required = true)
            )
        ),
        RcloneProviderPreset(
            type = "union",
            displayName = "Union",
            defaultRemoteName = "union_remote",
            category = "Virtual",
            fields = listOf(
                RcloneFieldSpec("upstreams", "Upstreams (space-separated)", "remote1: remote2:", required = true)
            )
        ),
        RcloneProviderPreset(
            type = "combine",
            displayName = "Combine",
            defaultRemoteName = "combine_remote",
            category = "Virtual",
            fields = listOf(
                RcloneFieldSpec("upstreams", "Upstreams", "dir1=remote1: dir2=remote2:", required = true)
            )
        ),
        RcloneProviderPreset(
            type = "chunker",
            displayName = "Chunker",
            defaultRemoteName = "chunker_remote",
            category = "Virtual",
            fields = listOf(
                RcloneFieldSpec("remote", "Target Remote Path", "myremote:chunked", required = true),
                RcloneFieldSpec("chunk_size", "Chunk Size", "2G", defaultValue = "2G")
            )
        ),
        RcloneProviderPreset(
            type = "compress",
            displayName = "Compress",
            defaultRemoteName = "compress_remote",
            category = "Virtual",
            fields = listOf(
                RcloneFieldSpec("remote", "Target Remote Path", "myremote:compressed", required = true)
            )
        ),
        RcloneProviderPreset(
            type = "local",
            displayName = "Local Disk",
            defaultRemoteName = "local_disk",
            category = "Virtual"
        ),
        RcloneProviderPreset(
            type = "memory",
            displayName = "In-Memory",
            defaultRemoteName = "memory_disk",
            category = "Virtual"
        )
    )
}
