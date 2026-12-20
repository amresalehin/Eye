# Eye — Semantic Search Bug Fixes

Baseline commit: `4855fc3f13065740cc4c3417c668dd016c8871d1`

## Summary of Fixes (23 Modified Files: 19 Production + 4 Unit Tests)

### 1. Core Semantic Engines, Vector Math, Model Manager & Graph Engine
- **`semantic/SemanticVectorMath.kt`**
  - Guarded `quantizeInt8` against `NaN`/`Infinity` elements (previously `abs(Float.NaN) > maxAbs` evaluated false and threw `IllegalArgumentException` inside `roundToInt()`).
  - Made `dotProduct`, `dotProductQuantized`, and `dotProductFloatQuantized` return `0f` on dimension mismatch or empty vectors instead of silently truncating via `minOf(...)`.
  - Added `expectedDim > 0` validation in `fromByteArray` and finiteness check in `dequantizeInt8`.
- **`semantic/SemanticModelProfile.kt`**
  - Added `usePhotoPromptTemplate` (`true` for CLIP `FAST`, `false` for SigLIP 2 `ACCURATE_MULTILINGUAL`) and per-profile expected similarity ceilings (`visionMaxExpectedSimilarity`, `knowledgeMaxExpectedSimilarity`) for calibrated score fusion.
- **`semantic/ClipOnnxEngine.kt`**
  - Gated `"a photo of ..."` query prompt wrapping on `profile.usePhotoPromptTemplate` so SigLIP 2 queries are not degraded by CLIP-only templates.
  - Returned defensive `FloatArray.copyOf()` copies from `textEmbeddingCache` and stored defensive copies on cache insertion to prevent caller mutation.
  - Added `closeIfProfile(profile)` so deleting an inactive model profile does not tear down an active ONNX session.
- **`semantic/MediaKnowledgeEmbedder.kt`**
  - Fixed `embedQuery` cache key casing mismatch (preserving original case for case-sensitive prefixed models like Multilingual-E5-Base) and added defensive `.copyOf()` on cache reads/writes.
  - Hardened `meanPool` to safely handle both 2D `[1, dim]` and 3D `[1, seq, dim]` ONNX outputs.
  - Added `closeIfProfile(profile)` for targeted profile cleanup.
- **`semantic/SemanticModelManager.kt`**
  - Enforced HTTP `Content-Length` verification in `downloadFile` (deleting truncated staging files and throwing `IOException`) and added `currentCoroutineContext().ensureActive()` cancellation checks in the download loop.
  - Replaced non-atomic `stagingFile.copyTo(target, overwrite = true)` fallback with temp-sibling copy + atomic rename.
  - Scoped `deleteModel` session teardown to `closeIfProfile(profile)`.
- **`semantic/EmbeddingGraphEngine.kt`**
  - Updated `filterSnapshotToUris` to recompute surviving node `degree` from surviving edges and recompute surviving cluster `(centerX, centerY, centerZ)` centroids from surviving members.
  - Fixed `computeSubsampledPca3D` fallback axis reset to re-orthogonalize against prior components so PCA axes cannot become collinear.
  - Normalized zero-distance perturbation vectors in `refineForceLayout3D` and clamped spatial-grid coordinates to `[-524288, 524287]` in `packCell3D`.

### 2. Semantic Storage, Background Indexing, Similar Media & Backup Restore
- **`semantic/SemanticEmbeddingStore.kt`**
  - Rejected empty, non-finite, or zero-norm embeddings in `saveEmbedding` (recording a failure instead of persisting zero vectors).
  - Wrapped `TABLE_EMBEDDINGS` upsert + `TABLE_FAILED` deletion in an explicit SQLite transaction before updating `vectorCache` and emitting `SemanticStoreEvents`.
  - Marked `trimCache()` as `@Synchronized`.
- **`semantic/MediaKnowledgeStore.kt`**
  - Quantized in-memory `chunkCache` and `channelCache` to `QuantizedVector` (Int8, ~4x lower RAM) while preserving `getChannelVectors`'s `Map<String, FloatArray>` public API and adding `getQuantizedChannelVectors`.
  - Replaced unbounded `ArrayList<RawHit>` allocation in `searchSimilar` with bounded top-K insertion.
  - Added `media_knowledge_failed` table (DB version 3 -> 4 migration) with `recordFailure`, `getFailedHashes`, and `clearFailuresForModel`, plus validation of finite non-zero chunk embeddings in `saveDocumentWithEmbeddings`.
  - Added optional `modelId: String? = null` filter to `getDocumentText` / `getDocumentTexts`.
- **`IndexingForegroundService.kt`**
  - Added `cancelAndAwaitIdle(context, timeoutMs)` so backup restores wait for running indexing coroutines to stop before swapping SQLite files.
  - Added API 29+ `PowerManager.THERMAL_STATUS_SEVERE` cooldown pauses in `runSemantic`.
  - Recorded and skipped persistent `MediaKnowledgeStore` failures per `(media_uri, model_id, content_hash)` so broken documents are not re-embedded on every run.
- **`backup/BackupDatabaseRewriter.kt` & `backup/IntelligenceBackupManager.kt`**
  - Awaited `IndexingForegroundService.cancelAndAwaitIdle(appCtx)` before resetting store singletons and swapping databases on restore.
  - Prevented mixed chunk versions during `emre_media_knowledge.db` merge by skipping backup chunks for `(media_uri, model_id)` already present locally.
  - Pruned stale `semantic_failed` and `media_knowledge_failed` rows when a valid embedding/document exists after merge.
  - Cleared `EmbeddingGraphCacheStore` when restoring `BackupCategory.SEMANTIC`.
- **`data/SimilarMediaFinder.kt`**
  - Switched Tier 1 visual similarity search to `getAllQuantizedVectors` + `dotProductQuantized` instead of dequantizing the entire gallery to Float32.
  - Updated `computeDHash` to decode EXIF-oriented bitmaps via `FaceImageDecoder` with leak-safe `try/finally` recycling.

### 3. Search Engine, Query Parser, Fuzzy Matcher & Search UI
- **`data/SearchEngine.kt`**
  - Captured `activeSemanticProfile` once per `searchMedia()` call so query encoding and score fusion always use the same profile.
  - Added `normalizeSemanticSimilarity(sim, minSim, maxExpectedSim)` to normalize CLIP, SigLIP 2, MiniLM, and Multilingual-E5-Base scores to `[0, 1]` before fusing with lexical scores.
  - Introduced `hasRankingQuery = freeText.isNotBlank() || semanticScoresByUri.isNotEmpty() || knowledgeScoresByUri.isNotEmpty()` so semantic-only queries with empty `freeText` filter, score, and rank properly instead of returning the unfiltered library.
  - Replaced `runCatching` with `runCatchingNonCancellation` inside `suspend` paths so coroutine cancellations are never swallowed.
- **`data/FuzzySearchMatcher.kt`**
  - Kept Unicode combining marks (`NON_SPACING_MARK`, `COMBINING_SPACING_MARK`, `ENCLOSING_MARK`) attached to letters/digits in `tokenize()` so Indic/Bengali/Devanagari words are not fragmented.
- **`data/SearchQueryParser.kt`**
  - Tracked quote state in `inspectCompletion()` so colons inside quoted values (e.g. `album:"Trip: 2026"`) do not misparse as operator prefixes.
- **`ui/SearchScreen.kt`**
  - Debounced Phase 2 ONNX semantic search (`delay(180L)`) on new user input and paused `semanticUpdateTick` refreshes while actively typing.
  - Tracked `isSemanticEnrichmentRunning` so semantic-only queries do not flash "No results" while Phase 2 is still running.
- **`ui/IndexingStatusUiState.kt`, `ui/IndexingStatusViewModel.kt` & `ui/SemanticIndexingCard.kt`**
  - Exposed `failedCount` on `SemanticSearchIndexingState` and displayed skipped/failed item count in `SemanticIndexingCard`.
  - Immediately reset `processed`, `failedCount`, `downloadBytes`, `downloadTotalBytes`, and synced `isModelInstalled` in `setSemanticModelProfile()`.
  - Cleared stale model download errors once download finishes cleanly and reset download byte counters in `stopSemanticIndexing()`.
  - Disabled `SemanticModelPill` during active indexing/downloading, removed unexpected action-menu pop-up on active pill tap, and raised error text `maxLines` to 3.

### 4. Regression Unit Tests
- `SemanticVectorMathTest.kt`: `NaN`/`Infinity` quantization safety, dimension-mismatch dot products, `expectedDim <= 0`.
- `EmbeddingGraphEngineTest.kt`: surviving node `degree` and cluster centroid recomputation in `filterSnapshotToUris`.
- `FuzzySearchMatcherTest.kt`: Bengali combining-mark word matching (`কলকাতা`).
- `SearchQueryParserTest.kt`: quoted colon handling in `inspectCompletion` and cross-profile `SearchEngine.normalizeSemanticSimilarity` scaling.

## How to Apply
- **Option A (drop-in files):** Extract `app/` from this ZIP directly over your repository root.
- **Option B (git patch):** Run `git apply semantic_search_fixes.patch` from the repository root.
