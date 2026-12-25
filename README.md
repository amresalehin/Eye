<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" alt="Emre app icon" width="96" height="96" />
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
├── assist/                  # Android Assist system voice overlay & actions
├── backup/                  # Portable .emrebak (v2) backup, restore & URI remapping
├── batchorganizer/          # Batch workflows, presets, folder watchers & run history
├── browser/                 # Built-in browser & media downloader
│   ├── adblock/             # Brave Adblock filter engine & lists
│   ├── downloader/          # Media Inbox (yt-dlp & gallery-dl integration)
│   └── web/                 # Browser tabs, webview & navigation controls
├── core/                    # Shared foundations across all domains
│   ├── catalog/             # Media catalog & repository layer
│   ├── media/               # MediaStore models, playback & caching utilities
│   ├── preferences/         # DataStore & app-wide settings state
│   ├── storage/             # File I/O, SAF & persistence helpers
│   └── ui/                  # Monochrome Material 3 theme & reusable Compose components
├── datefixer/               # EXIF / filename date parser & timestamp fixer
├── files/                   # Local & cloud file management
│   ├── explorer/            # File Explorer, content search, SAF roots & Recycle Bin
│   ├── rclone/              # Native Rclone (JNI) remotes, transfers & local serve
│   └── tools/               # Disk Tree, Duplicate Finder, File Converter & App Manager
├── gallery/                 # Core photo & video library experience
│   ├── albums/              # Albums, Album Catalogue, Device & Hidden Folders
│   ├── collections/         # Favourites, Archive, Bin, Tag Tree & Stack Similar
│   ├── home/                # Home timeline & Library Overview
│   ├── map/                 # OSMDroid Photo Map, custom places & GPX geotagging
│   └── viewer/              # Media viewer, Media3/LibVLC playback & live overlays
├── imagetoolbox/            # Image Toolbox integration & editing bridge
├── intelligence/            # On-device AI, vision, graph & voice engines
│   ├── ask/                 # Ask Emre vault chat, attachments & context compaction
│   ├── graph/               # 3D Constellation, Visual Graph & GLiNER cross-linking
│   ├── indexing/            # Background indexing workers & live status monitor
│   ├── ocr/                 # Tesseract, ML Kit, Florence-2, DeepRead & llama.cpp vision
│   ├── semantic/            # CLIP ONNX embeddings & semantic reranking
│   └── speech/              # Whisper ONNX, NeMo ASR & live speech transcripts
├── metadata/                # EXIF/IPTC/XMP explorer, ExifTool (JNI), C2PA & Privacy Scrubber
├── navigation/              # Top-level app routes, nav graph & shell scaffolding
├── people/                  # On-device face recognition & people management
│   ├── data/                # Face embeddings, clusters & correction history
│   ├── engine/              # InsightFace SCRFD + ArcFace ONNX pipeline
│   └── ui/                  # People Catalogue, merge/split & Hidden People screens
├── search/                  # Unified search bar, filters & result ranking
├── settings/                # App preferences, model management & AI provider config
├── vault/                   # Biometric Locked Folder Vault & encrypted storage
├── video/                   # Media3 Transformer video editor & ONNX cutout effects
├── webclipper/              # Distraction-free Web Clip Reader, stacks & highlights
├── tests/                   # Unit tests mirroring each domain folder
├── app/                     # AndroidManifest, Compose resources, assets, Python & build.gradle.kts
├── gander/                  # Local network inspection library module
├── native/                  # C/C++ & JNI native sources
├── docs/                    # README screenshots
└── scripts/                 # Build and maintenance scripts
```

## Building Emre

Requires **JDK 21**, **Android SDK 37**, **NDK `27.2.12479018`**, **CMake `3.22.1`**, and **Python 3.10–3.15**.

```bash
git clone https://github.com/amresalehin/eye.git
cd eye
./gradlew :app:assembleDebug -PabiFilters=arm64-v8a
```

Optional local flags: `-PbuildLlamaNative=false` · `-PenableChaquopy=false` · `-PenableImageToolbox=false`