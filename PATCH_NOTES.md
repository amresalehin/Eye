# Emre Gallery — ImageToolbox Pro Expansion + Complete Fix Pack

This cumulative pack includes **all Image Editing bug fixes** plus **7 major ImageToolbox parity features** (zero new third-party dependencies — built on Android SDK & JDK APIs).

## New ImageToolbox Parity Features Added
1. **Grid Splitter / Image Slicer (`IMAGE_SPLITTER`)**
   - Slice any image into an R×C grid (`2×2`, `3×3`, `1×3`, `3×1`, `2×3`, `3×2`, or custom `1..6` rows × `1..6` cols) with live `GridSplitPreview` overlay and ordered tile export (`tile_r1c1`, `tile_r1c2`, …).
2. **PDF to Images Extractor (`PDF_TO_IMAGES`)**
   - Uses Android's built-in `PdfRenderer` + `OpenDocument` picker to preview page 1 + page count, choose render scale (`1.0x..3.0x`) and output format (JPEG/PNG/WebP), and extract all pages to the gallery.
3. **Batch ZIP Export (`ZIP_EXPORT`)**
   - Streams selected/edited images directly into a `.zip` archive in `Documents/EmreGallery` via `ZipOutputStream` + MediaStore `IS_PENDING` cleanup.
4. **Shape Crop & Auto-Trim Solid Borders**
   - Added `CropShape` (`Rect`, `Rounded` with corner radius slider, `Circle`, `Squircle`) with anti-aliased alpha masking (auto-switches Studio JPEG export to PNG so transparency is preserved), plus `Auto-trim solid borders` to remove uniform letterboxing/padding.
5. **Image/Logo Watermark & Date Stamp**
   - Pick any gallery image as a logo watermark overlay (with size, opacity, rotation, anchor, or tiled mode, live Studio preview, and batch export), plus a 1-tap `Date Stamp` shortcut using photo EXIF date.
6. **Blur Brush & Non-Destructive Eraser (`MarkupToolType.BLUR_BRUSH`, `ERASER`)**
   - Smooth interpolated privacy blur brush + true pixel-restoring eraser that restores pre-markup pixels along the stroke path.
7. **Highlights, Shadows & Matte Fade Tone Curve**
   - Fast 256-entry LUT tonal pass (`Highlights`, `Shadows`, `Fade`) wired into `FiltersAndAdjustControls` alongside `Tint` and `Pixelate`.

## Also Included (All Prior Bug Fixes)
- Target-KB format fallback integrity (`effectiveFormat`, `targetMet`) and non-compounding scale-down binary search
- JPEG white alpha matting for transparent inputs
- MediaStore `IS_PENDING` leak cleanup and streaming PDF export
- `decodeBitmap` 8192px cap + OOM retry and `decodeFromBase64` subsampling
- Zero-allocation 3×3 convolution, `HARDWARE` bitmap guards, rotate-before-flip, separated exposure/contrast `ColorMatrix`, proportional 12,000px stitch scaling, and millisecond/dedup filenames
- Stale gesture closure fixes (`rememberUpdatedState`), isotropic `28.dp` crop corner hit-testing + locked aspect ratio drag + `onCropChangeFinished`, arrowhead/dot markup parity, centered `SplitComparePreview` thumb handle
- `CancellationException` re-throw, safe Compose bitmap lifecycle, per-image state reset, scoped `resizeOptions`, `StudioHistoryPanel` Restore button, `.imePadding()`, and real `savedMimeType`/`savedWidth`/`savedHeight` in `GalleryDestinationHost.kt`
- Expanded Robolectric unit test suite in `ImageToolboxEngineTest.kt` and `ImageToolboxLauncherTest.kt`
