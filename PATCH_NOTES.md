# Emre Gallery — Full Consolidated Fix Bundle

This archive contains **all 77 modified and added files** across every subsystem fix in one clean, conflict-free bundle:

1. **OCR reliability & text selection** (plus JVM-compatible pure-Kotlin JSON codec in `OcrTextBox.kt` fixing `OcrEngineTest` Run #2750)
2. **Semantic search, indexing & backup reliability** (plus `EmbeddingGraphEngine.kt` `EmbeddingNode` → `EmbeddingGraphNode` compile fix from Run #2751)
3. **Face & People subsystem audit fixes (v2, CI-verified)** — including all 4 pre-push compile fixes (`FaceMaintenanceAndComparisonStore.kt`, `VideoFaceRecognizer.kt`, `IntelligenceBackupManager.kt`, `FaceAuditFixesRegressionTest.kt`) and clean merges of shared files (`BackupDatabaseRewriter.kt`, `IntelligenceBackupManager.kt`, `IndexingForegroundService.kt`, `IndexingStatusViewModel.kt`).

## How to Apply

- **Option A — Direct extract (easiest, works on top of `4855fc3f`, `d127ced`, or `463fb7e`):**
  Unzip the `app/` directory directly into your repository root, overwriting existing files.
- **Option B — `git apply` on top of commit `463fb7e` (recommended if OCR + Semantic are already committed):**
  ```bash
  git apply ci_hotfix_and_face.patch
  ```
- **Option C — `git apply` on top of baseline commit `4855fc3f`:**
  ```bash
  git apply all_fixes_from_baseline.patch
  ```
