<div align="center">
  <img src="docs/icon.svg" alt="Emre app icon" width="96" height="96" />
  <h1>Emre</h1>
  <p><code>Kotlin</code> · <code>Jetpack Compose</code> · <code>Material 3</code> · <code>Android 8.0+</code></p>
</div>

**Emre** is my dream project meant for creating a personal life companion that seamlessly tracks my daily journeys, wellness, reflections, media moments, and digital footprints. The name **Emre** has roots associated with two distinct linguistic traditions. It is commonly connected to the Turkish **Emre**, which is associated with the Old Turkic root *amraq / amran*, expressing **love, affection, longing, or being beloved**. Another etymological interpretation connects **Emreh** to the Persian **hamrāh (همراه)**, literally meaning **“companion” or “fellow traveler.”**

Together, these roots align closely with Emre’s purpose: **to preserve what you love, understand what matters to you, and remain your companion throughout your digital life.** It is still in its childhood, growing and cherishing every day.

---

## Screenshots

<table align="center">
  <tr><th align="center">Gallery</th><th align="center">Discover</th><th align="center">File Explorer</th><th align="center">Ask Emre</th></tr>
  <tr><td align="center"><img src="docs/screenshots/gallery.png" alt="Gallery" width="200" /></td><td align="center"><img src="docs/screenshots/discover.png" alt="Discover" width="200" /></td><td align="center"><img src="docs/screenshots/file_explorer.png" alt="File Explorer" width="200" /></td><td align="center"><img src="docs/screenshots/ask_emre.png" alt="Ask Emre" width="200" /></td></tr>
</table>

<table align="center">
  <tr><th align="center">Search Options</th><th align="center">Indexing Status</th><th align="center">Media Analysis</th><th align="center">Speech & Transcription</th></tr>
  <tr><td align="center"><img src="docs/screenshots/search_options.png" alt="Search Options" width="200" /></td><td align="center"><img src="docs/screenshots/indexing_status.png" alt="Indexing Status" width="200" /></td><td align="center"><img src="docs/screenshots/ai_settings.png" alt="Media Analysis" width="200" /></td><td align="center"><img src="docs/screenshots/transcription_settings.png" alt="Speech & Transcription" width="200" /></td></tr>
</table>

<table align="center">
  <tr><th align="center">Image Editor</th><th align="center">Metadata Editor</th><th align="center">Batch Organizer</th><th align="center">Backup & Restore</th></tr>
  <tr><td align="center"><img src="docs/screenshots/image_editor.png" alt="Image Editor" width="200" /></td><td align="center"><img src="docs/screenshots/metadata_editor.png" alt="Metadata Editor" width="200" /></td><td align="center"><img src="docs/screenshots/batch_organizer.png" alt="Batch Organizer" width="200" /></td><td align="center"><img src="docs/screenshots/backup_restore.png" alt="Backup & Restore" width="200" /></td></tr>
</table>

<table align="center">
  <tr><th align="center">Bookmarks</th><th align="center">Bookmark Detail</th></tr>
  <tr><td align="center"><img src="docs/screenshots/bookmarks.png" alt="Bookmarks" width="200" /></td><td align="center"><img src="docs/screenshots/bookmark_detail.png" alt="Bookmark Detail" width="200" /></td></tr>
</table>

## A Quiet Space for What Matters

Emre is built to feel calm, monochrome, and entirely yours—gathering your photos, videos, places, readings, voice notes, and files into a single local-first sanctuary where intelligence works silently on your device.

| Space | What Lives Inside |
| :--- | :--- |
| **Gallery & Viewer** | Home timeline, Library Overview, Albums & Album Catalogue, Device & Hidden Folders, Favourites, Archive, Bin, hierarchical Tag Tree, **Stack Similar** visual clustering, per-group Select All & slide-to-select, long-press context actions, live text selection & AI insights inside the viewer, pull-to-refresh across screens, and **Media3 / LibVLC** video & GIF playback |
| **People & Faces** | Fully on-device face detection, alignment, and clustering (**InsightFace `buffalo_l` SCRFD + ArcFace** via ONNX Runtime), People Catalogue, merge & split tools, bulk assignment, Hidden People management, and full correction history |
| **Vision, OCR & Semantic Search** | Multi-engine offline OCR (**Tesseract**, **ML Kit** across Latin, Chinese, Devanagari, Japanese & Korean, **Florence-2 ONNX**, **DeepRead VLM**, and local **`llama.cpp`** vision analysis), **CLIP ONNX** semantic search with on-device reranking, live indexing status monitor, and support for both local models and custom AI providers |
| **Knowledge, Voice & Assist** | **Ask Emre** personal vault chat with attachment parsing and context compaction, **Android Assist** system voice overlay, interactive **3D Constellation** and **Visual Graph**, **GLiNER ONNX** entity extraction & smart cross-linking, and **Speech-to-Text** (**Whisper ONNX**, **NeMo ONNX ASR**, and live Android speech) with searchable transcripts |
| **Maps, Metadata & Forensics** | Interactive **OSMDroid Photo Map** with custom places and GPX geotagging, full EXIF / IPTC / XMP explorer, embedded **Perl ExifTool (JNI)**, bulk metadata editor with reusable presets & undo history, XMP sidecar sync, **C2PA Content Credentials** inspector, one-tap **Metadata Privacy Scrubber**, and **Date Fixer** |
| **Media Craft & Automation** | Built-in **Video Editor** (Media3 Transformer & Effects with ONNX cutout), **Image Toolbox** integration, multi-format **File Converter**, and **Batch Organizer** with reusable presets, multi-step workflows, live folder watchers, filename date parsing, EXIF thumbnail injection, and run history |
| **Files & Cloud Remotes** | Full **File Explorer** with in-file content search and document viewer, **Storage Access (SAF)** mounted roots, **Disk Tree** storage visualizer, fast-hash **Duplicate Finder**, **Files Recycle Bin**, **App Manager**, and native **Rclone (JNI)** multi-provider browsing, background transfers, and local `rclone serve` |
| **Web Clips & Media Inbox** | Distraction-free **Web Clip Reader**, Bookmark Stacks, Highlights, headless web clipping, built-in browser with **Brave Adblock** filter lists, and **Media Inbox** powered by embedded Python (**`yt-dlp`** & **`gallery-dl`**) with download activity and search history |
| **Sanctuary & Continuity** | Biometric **Locked Folder Vault** (`androidx.biometric`) and portable **`.emrebak` (v2)** backups covering tags, albums, people, favourites, custom places, settings & workflows, transcripts, color index, URI remapping, and opt-in passphrase-encrypted vault archives |

## Crafted With

| Layer | Foundations |
| :--- | :--- |
| **Interface & Playback** | Kotlin, Jetpack Compose (`2024.12.01`), Material 3, Coil 2.7 (GIF, Video, SVG), AndroidX Media3 1.5.1, LibVLC 3.7.8 |
| **On-Device AI & Vision** | ONNX Runtime 1.24.2 (InsightFace, CLIP, Florence-2, Whisper, NeMo, GLiNER), Tesseract4Android 4.9.0, ML Kit Multi-Script OCR, `llama.cpp` (JNI) |
| **Maps, Metadata & Storage** | OSMDroid 6.1.20, AndroidX ExifInterface, `metadata-extractor`, Perl ExifTool (JNI), DataStore, WorkManager, Biometric |
| **Cloud, Web & Python** | Rclone (JNI), Brave Adblock lists, Chaquopy 17.2 (`yt-dlp`, `gallery-dl`), OkHttp, Jsoup |

## Folder Structure

```text
Emre/
├── app/                                 # Main Android application module
│   └── src/
│       ├── main/
│       │   ├── kotlin/
│       │   │   ├── app/                 # Entry point, MainActivity, intents, navigation, settings & assist
│       │   │   ├── core/                # Shared foundation (catalog, media, network, preferences, storage, ui)
│       │   │   └── features/            # Self-contained product features
│       │   │       ├── ai/              # Agent, chat, embeddings, graph, indexing, OCR/VLM, RAG, research & speech
│       │   │       ├── bookmarks/       # Web clip reader, parsers, enrichment & storage
│       │   │       ├── browser/         # Built-in browser, adblock & media downloader
│       │   │       ├── editor/          # Photo studio & develop pipeline (photo/), video & cinema editor (video/)
│       │   │       ├── files/           # File explorer, converter, disk tree, duplicates & Rclone remotes
│       │   │       ├── gallery/         # Home timeline, albums, collections, locked folder, map & media viewer
│       │   │       ├── notes/           # Markdown notes, frontmatter, sidecar tags & wikilinks
│       │   │       ├── people/          # On-device face recognition & people management
│       │   │       ├── search/          # Unified search bar, query parser & suggestions
│       │   │       └── tools/           # Utilities: backup/, datefixer/, metadata/ & organizer/
│       │   ├── cpp/                     # C/C++ JNI bridges (llama.cpp, ExifTool, Rclone)
│       │   ├── python/                  # Embedded Python runners (yt-dlp, gallery-dl, trajectory)
│       │   ├── res/                     # Android & Compose resources
│       │   └── assets/                  # Bundled assets & tessdata
│       ├── chaquopy/                    # Build flavor with embedded Python enabled
│       ├── noChaquopy/                  # Build flavor without embedded Python
│       └── test/
│           ├── kotlin/                  # Unit tests mirroring app/, core/ & features/
│           ├── python/                  # Python unit tests
│           └── resources/               # Test fixtures
├── gander/                              # Local network inspection library module
├── native/                              # Standalone Rust JNI crate (emre-adblock-jni)
├── scripts/                             # Asset & native build scripts
├── docs/                                # Documentation & screenshots
└── .github/                             # GitHub Actions CI workflows
```

## Building Emre

Requires **JDK 21**, **Android SDK 37**, **NDK `27.2.12479018`**, **CMake `3.22.1`**, and **Python 3.10–3.15**.

```bash
git clone https://github.com/amresalehin/eye.git
cd eye
./gradlew :app:assembleDebug -PabiFilters=arm64-v8a
```

Optional local flags: `-PbuildLlamaNative=false` · `-PenableChaquopy=false` · `-PenableImageToolbox=false`