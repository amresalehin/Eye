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
)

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
    val durationSec: Double = 0.0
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
    val fields: List<RcloneFieldSpec>
)

object RcloneProviderPresets {
    val ALL: List<RcloneProviderPreset> = listOf(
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
