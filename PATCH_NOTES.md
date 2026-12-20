# Predictive Navigation & Test Fix Bundle (v2)

Contains **24 modified and added files** plus `predictive_navigation_fixes.patch` (`patch --dry-run --fuzz=0 -p1` verified):
- All 23 predictive navigation & back-gesture files (`GalleryApp.kt`, `GalleryDestinationHost.kt`, `GalleryChromeAndOverlays.kt`, `PredictiveBackSupport.kt`, `NavigationComponents.kt`, `ShareReceiverActivity.kt`, `PlayerPipActivity.kt`, `SearchScreen.kt`, `LockedFolderScreen.kt`, `MediaInboxScreen.kt`, `PeopleScreen.kt`, `FileViewerScreen.kt`, `FilesScreen.kt`, `FileConverterScreen.kt`, `FileExplorerToolScreens.kt`, `ImageToolboxScreen.kt`, `VideoEditorScreen.kt`, `BraveBrowserSettingsScreen.kt`, `DirectBrowserView.kt`, `DownloaderComponents.kt`, `DownloaderActivityComponents.kt`, `RcloneScreen.kt`, and `PredictiveNavigationFixesTest.kt`).
- Plus `app/src/test/java/com/amresalehin/emregallery/data/SearchQueryParserTest.kt:156` (escaped inner quotes in `"album:\"Trip: 2026\""`).

Apply via `git apply predictive_navigation_fixes.patch` or extract `app/` directly into your repository root.
