package com.amresalehin.emre.files.explorer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class FileExplorerHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // --- validateFileName ---

    @Test
    fun validateFileNameAcceptsValidNamesAndTrimsWhitespace() {
        assertEquals("report.pdf", FileExplorerHardening.validateFileName("report.pdf").getOrThrow())
        assertEquals("notes.txt", FileExplorerHardening.validateFileName("  notes.txt  ").getOrThrow())
        assertEquals(".gitignore", FileExplorerHardening.validateFileName(".gitignore").getOrThrow())
        assertEquals("my folder (1)", FileExplorerHardening.validateFileName("my folder (1)").getOrThrow())
        assertEquals("日本語ファイル.txt", FileExplorerHardening.validateFileName("日本語ファイル.txt").getOrThrow())
    }

    @Test
    fun validateFileNameRejectsEmptyDotsSeparatorsAndControlChars() {
        assertTrue(FileExplorerHardening.validateFileName("").isFailure)
        assertTrue(FileExplorerHardening.validateFileName("   ").isFailure)
        assertTrue(FileExplorerHardening.validateFileName(".").isFailure)
        assertTrue(FileExplorerHardening.validateFileName("..").isFailure)
        assertTrue(FileExplorerHardening.validateFileName(" .. ").isFailure)
        assertTrue(FileExplorerHardening.validateFileName("a/b.txt").isFailure)
        assertTrue(FileExplorerHardening.validateFileName("a\\b.txt").isFailure)
        assertTrue(FileExplorerHardening.validateFileName("bad\u0000name.txt").isFailure)
        assertTrue(FileExplorerHardening.validateFileName("line\nbreak.txt").isFailure)
        assertTrue(FileExplorerHardening.validateFileName("tab\tchar.txt").isFailure)
        assertTrue(FileExplorerHardening.validateFileName("del\u007Fname.txt").isFailure)
    }

    @Test
    fun validateFileNameEnforces255Utf8ByteLimit() {
        val exactAscii = "a".repeat(255)
        assertTrue(FileExplorerHardening.validateFileName(exactAscii).isSuccess)

        val overAscii = "a".repeat(256)
        assertTrue(FileExplorerHardening.validateFileName(overAscii).isFailure)

        // Each 3-byte UTF-8 char ('あ'): 85 * 3 = 255 bytes (allowed), 86 * 3 = 258 bytes (rejected)
        val exactMultiByte = "あ".repeat(85)
        assertEquals(255, exactMultiByte.toByteArray(Charsets.UTF_8).size)
        assertTrue(FileExplorerHardening.validateFileName(exactMultiByte).isSuccess)

        val overMultiByte = "あ".repeat(86)
        assertEquals(258, overMultiByte.toByteArray(Charsets.UTF_8).size)
        assertTrue(FileExplorerHardening.validateFileName(overMultiByte).isFailure)
    }

    // --- isSafeToTraverse ---

    @Test
    fun isSafeToTraversePreventsSymlinkLoopsAndDuplicateVisits() {
        val root = tempFolder.newFolder("traverse_root")
        val sub = File(root, "sub").apply { mkdir() }
        val file = File(sub, "plain.txt").apply { writeText("hi") }
        val visited = HashSet<String>()

        assertTrue(FileExplorerHardening.isSafeToTraverse(root, visited))
        assertFalse(FileExplorerHardening.isSafeToTraverse(root, visited))
        assertTrue(FileExplorerHardening.isSafeToTraverse(sub, visited))
        assertFalse(FileExplorerHardening.isSafeToTraverse(file, visited))
        assertFalse(FileExplorerHardening.isSafeToTraverse(File(root, "nonexistent"), visited))

        // Create symlink cycle: sub/loop -> root
        val loopLink = File(sub, "loop").toPath()
        Files.createSymbolicLink(loopLink, root.toPath())

        // Attempting to traverse the symlink back to root must be rejected
        assertFalse(FileExplorerHardening.isSafeToTraverse(loopLink.toFile(), visited))

        // Broken symlink must also be rejected
        val brokenLink = File(sub, "broken").toPath()
        Files.createSymbolicLink(brokenLink, File(root, "missing_target").toPath())
        assertFalse(FileExplorerHardening.isSafeToTraverse(brokenLink.toFile(), visited))
    }

    // --- resolveRichMimeType ---

    @Test
    fun resolveRichMimeTypeCoversComprehensiveExtensions() {
        assertTrue(
            "Expected at least 120 MIME entries, got ${FileExplorerHardening.RICH_MIME_TYPES.size}",
            FileExplorerHardening.RICH_MIME_TYPES.size >= 120
        )

        // RAW photos
        assertEquals("image/x-adobe-dng", FileExplorerHardening.resolveRichMimeType("IMG_001.DNG"))
        assertEquals("image/x-canon-cr2", FileExplorerHardening.resolveRichMimeType("cr2"))
        assertEquals("image/x-nikon-nef", FileExplorerHardening.resolveRichMimeType(".nef"))
        assertEquals("image/x-sony-arw", FileExplorerHardening.resolveRichMimeType("/dcim/shot.arw"))
        assertEquals("image/x-fuji-raf", FileExplorerHardening.resolveRichMimeType("raf"))

        // Modern images
        assertEquals("image/avif", FileExplorerHardening.resolveRichMimeType("hero.avif"))
        assertEquals("image/heic", FileExplorerHardening.resolveRichMimeType("photo.HEIC"))
        assertEquals("image/heif", FileExplorerHardening.resolveRichMimeType("photo.heif"))
        assertEquals("image/webp", FileExplorerHardening.resolveRichMimeType("sticker.webp"))
        assertEquals("image/svg+xml", FileExplorerHardening.resolveRichMimeType("logo.svg"))

        // Video & Audio
        assertEquals("video/x-matroska", FileExplorerHardening.resolveRichMimeType("movie.mkv"))
        assertEquals("video/webm", FileExplorerHardening.resolveRichMimeType("clip.webm"))
        assertEquals("video/mp2t", FileExplorerHardening.resolveRichMimeType("stream.ts"))
        assertEquals("video/quicktime", FileExplorerHardening.resolveRichMimeType("clip.mov"))
        assertEquals("video/x-flv", FileExplorerHardening.resolveRichMimeType("legacy.flv"))
        assertEquals("audio/flac", FileExplorerHardening.resolveRichMimeType("track.flac"))
        assertEquals("audio/opus", FileExplorerHardening.resolveRichMimeType("voice.opus"))
        assertEquals("audio/mp4", FileExplorerHardening.resolveRichMimeType("song.m4a"))
        assertEquals("audio/ogg", FileExplorerHardening.resolveRichMimeType("fx.ogg"))
        assertEquals("audio/wav", FileExplorerHardening.resolveRichMimeType("sample.wav"))

        // Docs & Code
        assertEquals("application/pdf", FileExplorerHardening.resolveRichMimeType("doc.pdf"))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            FileExplorerHardening.resolveRichMimeType("spec.docx")
        )
        assertEquals("application/epub+zip", FileExplorerHardening.resolveRichMimeType("book.epub"))
        assertEquals("text/x-kotlin", FileExplorerHardening.resolveRichMimeType("MainActivity.kt"))
        assertEquals("text/x-python", FileExplorerHardening.resolveRichMimeType("script.py"))
        assertEquals("text/tsx", FileExplorerHardening.resolveRichMimeType("App.tsx"))
        assertEquals("text/x-rust", FileExplorerHardening.resolveRichMimeType("lib.rs"))
        assertEquals("application/sql", FileExplorerHardening.resolveRichMimeType("schema.sql"))
        assertEquals("application/yaml", FileExplorerHardening.resolveRichMimeType("config.yaml"))
        assertEquals("application/toml", FileExplorerHardening.resolveRichMimeType("Cargo.toml"))
        assertEquals("application/x-sh", FileExplorerHardening.resolveRichMimeType("build.sh"))
        assertEquals("text/x-gradle", FileExplorerHardening.resolveRichMimeType("build.gradle"))

        // Archives, APKs, Subtitles, DBs, Fonts
        assertEquals("application/zip", FileExplorerHardening.resolveRichMimeType("bundle.zip"))
        assertEquals("application/vnd.rar", FileExplorerHardening.resolveRichMimeType("bundle.rar"))
        assertEquals("application/x-7z-compressed", FileExplorerHardening.resolveRichMimeType("bundle.7z"))
        assertEquals("application/zstd", FileExplorerHardening.resolveRichMimeType("data.zst"))
        assertEquals("application/x-iso9660-image", FileExplorerHardening.resolveRichMimeType("linux.iso"))
        assertEquals("application/vnd.android.package-archive", FileExplorerHardening.resolveRichMimeType("app.apk"))
        assertEquals("application/vnd.android.package-archive", FileExplorerHardening.resolveRichMimeType("app.xapk"))
        assertEquals("application/x-subrip", FileExplorerHardening.resolveRichMimeType("subs.srt"))
        assertEquals("text/vtt", FileExplorerHardening.resolveRichMimeType("captions.vtt"))
        assertEquals("application/vnd.sqlite3", FileExplorerHardening.resolveRichMimeType("cache.sqlite"))
        assertEquals("font/ttf", FileExplorerHardening.resolveRichMimeType("Inter.ttf"))
        assertEquals("font/otf", FileExplorerHardening.resolveRichMimeType("Inter.otf"))
        assertEquals("font/woff2", FileExplorerHardening.resolveRichMimeType("Inter.woff2"))

        // Unknown & empty fallback
        assertEquals("application/octet-stream", FileExplorerHardening.resolveRichMimeType(""))
        assertEquals("application/octet-stream", FileExplorerHardening.resolveRichMimeType("   "))
        assertEquals("application/octet-stream", FileExplorerHardening.resolveRichMimeType("unknown.zzzz"))
    }

    // --- resolveOpenStrategy ---

    @Test
    fun resolveOpenStrategyRoutesAllFileTypesAccurately() {
        fun entry(
            name: String,
            ext: String = name.substringAfterLast('.', ""),
            mime: String = FileExplorerHardening.resolveRichMimeType(name),
            category: FileCategory = FileExplorerEngine.classifyCategory(ext),
            isDir: Boolean = false
        ) = FileEntry(
            path = "/storage/emulated/0/$name",
            name = name,
            isDirectory = isDir,
            sizeBytes = 1024L,
            lastModifiedMillis = 0L,
            extension = ext,
            mimeType = mime,
            category = category
        )

        assertEquals(FileOpenStrategy.GALLERY_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("photo.jpg")))
        assertEquals(FileOpenStrategy.GALLERY_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("raw.cr2")))
        assertEquals(FileOpenStrategy.GALLERY_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("clip.mkv")))
        assertEquals(FileOpenStrategy.PDF_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("manual.pdf")))
        assertEquals(FileOpenStrategy.AUDIO_PLAYER, FileExplorerHardening.resolveOpenStrategy(entry("song.flac")))
        assertEquals(FileOpenStrategy.AUDIO_PLAYER, FileExplorerHardening.resolveOpenStrategy(entry("note.opus")))
        assertEquals(FileOpenStrategy.TEXT_EDITOR, FileExplorerHardening.resolveOpenStrategy(entry("Main.kt")))
        assertEquals(FileOpenStrategy.TEXT_EDITOR, FileExplorerHardening.resolveOpenStrategy(entry("captions.srt")))
        assertEquals(FileOpenStrategy.TEXT_EDITOR, FileExplorerHardening.resolveOpenStrategy(entry("Cargo.toml")))
        assertEquals(FileOpenStrategy.ZIP_BROWSER, FileExplorerHardening.resolveOpenStrategy(entry("backup.zip")))
        assertEquals(FileOpenStrategy.ZIP_BROWSER, FileExplorerHardening.resolveOpenStrategy(entry("lib.jar")))
        assertEquals(FileOpenStrategy.APK_INSPECTOR, FileExplorerHardening.resolveOpenStrategy(entry("release.apk")))
        assertEquals(FileOpenStrategy.APK_INSPECTOR, FileExplorerHardening.resolveOpenStrategy(entry("bundle.xapk")))
        assertEquals(FileOpenStrategy.HEX_OR_EXTERNAL, FileExplorerHardening.resolveOpenStrategy(entry("archive.7z")))
        assertEquals(FileOpenStrategy.HEX_OR_EXTERNAL, FileExplorerHardening.resolveOpenStrategy(entry("data.sqlite")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("sheet.xlsx")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("report.docx")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("legacy.doc")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("notes.odt")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("memo.rtf")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("budget.ods")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("deck.pptx")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("book.epub")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("README.md")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("page.html")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("part.stl")))
        assertEquals(FileOpenStrategy.DOCUMENT_VIEWER, FileExplorerHardening.resolveOpenStrategy(entry("plan.dxf")))
        assertEquals(FileOpenStrategy.HEX_OR_EXTERNAL, FileExplorerHardening.resolveOpenStrategy(entry("unknown.bin")))
        assertEquals(
            FileOpenStrategy.HEX_OR_EXTERNAL,
            FileExplorerHardening.resolveOpenStrategy(entry("Folder", ext = "", mime = "inode/directory", isDir = true))
        )
    }

    // --- isWithinRoot ---

    @Test
    fun isWithinRootEnforcesCanonicalPathBoundaries() {
        val base = tempFolder.newFolder("storage")
        val root0 = File(base, "0").apply { mkdir() }
        val root02 = File(base, "02").apply { mkdir() }
        val dcim = File(root0, "DCIM").apply { mkdir() }
        val siblingFile = File(root02, "secret.txt").apply { writeText("nope") }

        // Exact root and descendant
        assertTrue(FileExplorerHardening.isWithinRoot(root0.absolutePath, root0.absolutePath))
        assertTrue(FileExplorerHardening.isWithinRoot(dcim.absolutePath, root0.absolutePath))
        assertTrue(FileExplorerHardening.isWithinRoot("${root0.absolutePath}/", root0.absolutePath))
        assertTrue(FileExplorerHardening.isWithinRoot(dcim.absolutePath, "${root0.absolutePath}/"))

        // Prefix-match trap: /.../02 must NOT match /.../0
        assertFalse(FileExplorerHardening.isWithinRoot(root02.absolutePath, root0.absolutePath))
        assertFalse(FileExplorerHardening.isWithinRoot(siblingFile.absolutePath, root0.absolutePath))

        // Path traversal escape via ..
        assertFalse(FileExplorerHardening.isWithinRoot("${root0.absolutePath}/../02/secret.txt", root0.absolutePath))
        assertTrue(FileExplorerHardening.isWithinRoot("${dcim.absolutePath}/..", root0.absolutePath))

        // Symlink inside root pointing outside root must be rejected
        val escapeLink = File(dcim, "escape").toPath()
        Files.createSymbolicLink(escapeLink, root02.toPath())
        assertFalse(FileExplorerHardening.isWithinRoot(escapeLink.toFile().absolutePath, root0.absolutePath))

        // Blank inputs rejected; root "/" accepts absolute paths
        assertFalse(FileExplorerHardening.isWithinRoot("", root0.absolutePath))
        assertFalse(FileExplorerHardening.isWithinRoot(dcim.absolutePath, ""))
        assertTrue(FileExplorerHardening.isWithinRoot(dcim.absolutePath, "/"))
    }
}
