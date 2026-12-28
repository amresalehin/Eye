package com.amresalehin.emregallery.browser.downloader

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URL
import java.util.Locale
import com.amresalehin.emregallery.browser.adblock.AdBlockEngine
import com.amresalehin.emregallery.core.media.ContentAwareMediaFilter
import com.amresalehin.emregallery.core.media.ExtractionSource
import com.amresalehin.emregallery.core.media.MediaCategory
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.media.MediaKind
import com.amresalehin.emregallery.core.storage.OkHttpDownloader

/**
 * Unified Media Capture Engine.
 * Single source of truth for:
 * 1. Network request interception & stream/media classification.
 * 2. Deep JavaScript DOM, srcset, CSS background, and JSON-LD schema inspection.
 * 3. MutationObserver injection for dynamic DOM change detection.
 * 4. Adaptive scrolling logic.
 * 5. Media normalization, deduplication, and ScrapedMediaItem construction with headers.
 */
object MediaCaptureEngine {

    /**
     * Shared JavaScript DOM scan script that inspects:
     * - <img>, <picture source>, data-src, data-original, srcset, data-lazy-src
     * - <video>, <video source>, poster
     * - <audio>, <audio source>
     * - Schema.org JSON-LD (ImageObject, VideoObject, contentUrl)
     * - Content container CSS background-image
     * - IFrames pointing directly to media
     */
    private val IMAGE_FORMAT_QUERY_REGEX = Regex("""[?&](?:format|fmt|ext)=(?:jpg|jpeg|png|webp|avif)""")

    /**
     * Installs page-context hooks for media URLs returned by fetch/XHR APIs and for Blob object
     * URLs created by JavaScript. Blob bytes are streamed to the native bridge in bounded chunks;
     * the page's own fetch/XHR responses are never consumed or modified.
     */
    fun getDynamicMediaCaptureScript(bridgeToken: String? = null): String {
        val safeToken = bridgeToken?.replace(Regex("[^A-Za-z0-9_-]"), "").orEmpty()
        return """
            (function() {
                if (window.__emreDynamicMediaCaptureInstalled) {
                    if (window.__emreScanBlobElements) window.__emreScanBlobElements();
                    return;
                }
                window.__emreDynamicMediaCaptureInstalled = true;
                var __emreCaptureToken = '$safeToken';

                var seenBlobUrls = window.__emreSeenBlobUrls || new Set();
                var activeBlobUrls = window.__emreActiveBlobUrls || new Set();
                window.__emreSeenBlobUrls = seenBlobUrls;
                window.__emreActiveBlobUrls = activeBlobUrls;
                var MAX_API_BYTES = 1024 * 1024;
                var MAX_API_NODES = 5000;

                function isMediaMime(mime) {
                    return mime.indexOf('image/') === 0 ||
                        mime.indexOf('video/') === 0 ||
                        mime.indexOf('audio/') === 0 ||
                        /(?:mpegurl|mpeg-url|dash\+xml)/i.test(mime);
                }

                function isNonMediaUrl(url) {
                    return /\.(?:html?|xhtml|php|aspx?|jsp|cgi|js|mjs|cjs|css|map)(?:[?#]|$)/i.test(url);
                }

                function mimeFromHint(hint) {
                    var h = (hint || '').trim().toLowerCase();
                    if (!h) return '';
                    var cleanMime = h.split(';')[0].trim();
                    if (isMediaMime(cleanMime) && cleanMime.indexOf('*') === -1 && cleanMime.indexOf(',') === -1) {
                        return cleanMime;
                    }
                    if (/(?:^|[^a-z])(mpegurl|mpeg-url|m3u8|hls|hls manifest)(?:$|[^a-z])/.test(h)) return 'application/x-mpegURL';
                    if (/(?:^|[^a-z])(dash\+xml|\.mpd|dash manifest)(?:$|[^a-z])/.test(h)) return 'application/dash+xml';
                    if (/(?:^|[^a-z])(image|photo|picture|thumbnail|poster|cover|artwork)(?:$|[^a-z])/.test(h)) return 'image/jpeg';
                    if (/(?:^|[^a-z])(video|clip|movie|stream)(?:$|[^a-z])/.test(h)) return 'video/mp4';
                    if (/(?:^|[^a-z])(audio|audiourl|audio_url|podcast|mp3|m4a|aac|flac|opus|ogg|wav)(?:$|[^a-z])/.test(h) &&
                        !/(?:^|[^a-z])(has_?audio|audio_?(?:lang|language|channel|channels|codec|bitrate|config|info|label|name|id|track_?id|enabled|muted))(?:$|[^a-z])/.test(h)) {
                        return 'audio/mpeg';
                    }
                    return '';
                }

                function mediaUrlPattern(url) {
                    return /\.(?:jpe?g|png|webp|gif|avif|bmp|svg|heic|heif|ico|tiff?|mp4|m4v|mov|webm|mkv|avi|flv|3gp|mpeg|mpg|ogv|mp3|m4a|aac|wav|ogg|oga|opus|flac|wma|aiff?|alac|amr|midi?|m3u8|mpd|m4s|ts|m3u|pls|pdf|docx?|odt|rtf|csv|xlsx?|ods|pptx?|odp|epub|mobi|azw3?|zip|rar|7z|tar|gz|bz2|xz|zst|tgz|iso|srt|vtt|ass|ssa|ttml|dfxp|sub|ttf|otf|woff2?|obj|fbx|stl|gltf|glb|usdz|dae|3ds|blend|ply)(?:[?#]|$)/i.test(url) ||
                        /[?&](?:format|fmt|ext|mime|type|response-content-type)=(?:jpe?g|png|webp|gif|mp4|webm|mp3|m4a|m3u8|mpd|hls|dash|video|pdf|zip|epub|vtt|srt)/i.test(url);
                }

                function cleanApiUrlToken(raw) {
                    if (typeof raw !== 'string') return '';
                    var value = raw.trim();
                    value = value.split(String.fromCharCode(92) + '/').join('/');
                    value = value.replace(/^[([{]+/, '').replace(/[)\]},;]+$/, '');
                    if (value.indexOf('http://') === 0 || value.indexOf('https://') === 0) return value;
                    var httpsAt = value.indexOf('https://');
                    var httpAt = value.indexOf('http://');
                    var start = httpsAt < 0 ? httpAt : (httpAt < 0 ? httpsAt : Math.min(httpsAt, httpAt));
                    return start < 0 ? '' : value.substring(start).replace(/[)\]},;]+$/, '');
                }

                function reportApiUrl(raw, hint, authoritativeMime) {
                    if (typeof raw !== 'string' || raw.length < 6 || raw.length > 8192) return;
                    var value = raw.trim();
                    if (value.indexOf('blob:') === 0) {
                        if (window.__emreCaptureBlobUrl) {
                            window.__emreCaptureBlobUrl(value, mimeFromHint(hint), '');
                        }
                        return;
                    }

                    var candidate = cleanApiUrlToken(value);
                    if (!candidate) {
                        try {
                            if (value.indexOf('/') === 0 || value.indexOf('//') === 0) {
                                candidate = new URL(value, window.location.href).href;
                            }
                        } catch(e) {}
                    }
                    var mime = mimeFromHint(hint);
                    if (candidate.indexOf('http://') !== 0 && candidate.indexOf('https://') !== 0) {
                        if (value.indexOf('/') === 0 || mediaUrlPattern(value) || authoritativeMime) {
                            try {
                                candidate = new URL(value, window.location.href).href;
                            } catch(e) {
                                return;
                            }
                        } else {
                            return;
                        }
                    }

                    if (!authoritativeMime && isNonMediaUrl(candidate)) return;
                    var hasPattern = mediaUrlPattern(candidate);
                    if (!hasPattern && !authoritativeMime &&
                        mime !== 'application/x-mpegURL' && mime !== 'application/dash+xml') {
                        return;
                    }
                    var reportedMime = (hasPattern && !authoritativeMime) ? '' : mime;
                    if (window.EmreBridge && window.EmreBridge.reportMediaWithToken && __emreCaptureToken) {
                        window.EmreBridge.reportMediaWithToken(__emreCaptureToken, candidate, reportedMime || '');
                    } else if (window.EmreBridge && window.EmreBridge.reportMediaWithMime) {
                        window.EmreBridge.reportMediaWithMime(candidate, reportedMime);
                    } else if (window.EmreBridge && window.EmreBridge.reportMedia) {
                        window.EmreBridge.reportMedia(candidate);
                    }
                }

                function walkApiValue(value, hint, depth, budget) {
                    if (value === null || value === undefined || depth > 12 || budget.count++ > MAX_API_NODES) return;
                    if (typeof value === 'string') {
                        var normalized = value.split(String.fromCharCode(92) + '/').join('/');
                        var tokens = normalized.split(/[\s"'<>]+/);
                        var reported = false;
                        for (var i = 0; i < Math.min(tokens.length, 100); i++) {
                            if (tokens[i].indexOf('http://') === 0 || tokens[i].indexOf('https://') === 0 ||
                                tokens[i].indexOf('blob:') === 0 || tokens[i].indexOf('/') === 0) {
                                reportApiUrl(tokens[i], hint);
                                reported = true;
                            }
                        }
                        if (!reported) reportApiUrl(normalized, hint);
                        return;
                    }
                    if (Array.isArray(value)) {
                        for (var j = 0; j < Math.min(value.length, 500); j++) {
                            walkApiValue(value[j], hint, depth + 1, budget);
                        }
                        return;
                    }
                    if (typeof value === 'object') {
                        var typeHint = [
                            value.mimeType || value.mime_type || value.mediaType || value.media_type || '',
                            value.type || value.kind || ''
                        ].join(' ');
                        var keys = Object.keys(value);
                        for (var k = 0; k < Math.min(keys.length, 200); k++) {
                            var key = keys[k];
                            var localHint = (typeHint ? typeHint + ' ' : '') + key;
                            walkApiValue(value[key], localHint, depth + 1, budget);
                        }
                    }
                }

                function inspectApiText(text) {
                    if (!text || text.length > MAX_API_BYTES) return;
                    try {
                        walkApiValue(JSON.parse(text), '', 0, { count: 0 });
                    } catch(e) {
                        var tokens = text.split(/[\s"'<>]+/);
                        for (var i = 0; i < Math.min(tokens.length, 100); i++) {
                            reportApiUrl(tokens[i], '');
                        }
                    }
                }

                    function inspectApiResponse(response) {
                    try {
                        var contentType = (response.headers && response.headers.get('content-type') || '').toLowerCase();
                        if (isMediaMime(contentType)) {
                            if (response.url) reportApiUrl(response.url, contentType, true);
                            return;
                        }
                        if (contentType.indexOf('json') === -1 && contentType.indexOf('text/') !== 0) return;
                        var length = Number(response.headers.get('content-length') || 0);
                        if (length > MAX_API_BYTES || !response.clone) return;
                        var clone = response.clone();
                        if (!clone.body || !clone.body.getReader) {
                            if (length > 0 && length <= MAX_API_BYTES) {
                                clone.text().then(inspectApiText).catch(function() {});
                            }
                            return;
                        }
                        (async function() {
                            var reader = clone.body.getReader();
                            var chunks = [];
                            var total = 0;
                            try {
                                while (true) {
                                    var part = await reader.read();
                                    if (part.done) break;
                                    total += part.value.byteLength;
                                    if (total > MAX_API_BYTES) {
                                        try { await reader.cancel(); } catch(e) {}
                                        return;
                                    }
                                    chunks.push(part.value);
                                }
                                var merged = new Uint8Array(total);
                                var offset = 0;
                                for (var i = 0; i < chunks.length; i++) {
                                    merged.set(chunks[i], offset);
                                    offset += chunks[i].byteLength;
                                }
                                inspectApiText(new TextDecoder('utf-8').decode(merged));
                            } catch(e) {}
                        })();
                    } catch(e) {}
                }

                var pendingBlobCaptures = window.__emrePendingBlobCaptures || [];
                var queuedBlobUrls = window.__emreQueuedBlobUrls || new Set();
                window.__emrePendingBlobCaptures = pendingBlobCaptures;
                window.__emreQueuedBlobUrls = queuedBlobUrls;

                function captureBlobUrl(rawUrl, mimeHint, nameHint) {
                    if (typeof rawUrl !== 'string' || rawUrl.indexOf('blob:') !== 0) return;
                    if (seenBlobUrls.has(rawUrl) || activeBlobUrls.has(rawUrl) || queuedBlobUrls.has(rawUrl)) return;
                    if (pendingBlobCaptures.length >= 128) return;
                    queuedBlobUrls.add(rawUrl);
                    pendingBlobCaptures.push({
                        url: rawUrl,
                        mimeHint: mimeHint || '',
                        nameHint: nameHint || ''
                    });
                    pumpBlobCaptureQueue();
                }

                async function transferBlobCapture(request) {
                    var rawUrl = request.url;
                    var captureId = 'blob_' + Date.now().toString(36) + '_' + Math.random().toString(36).slice(2, 11);
                    var started = false;
                    try {
                        if (!window.EmreBridge || !window.EmreBridge.beginBlobCapture ||
                            !window.EmreBridge.appendBlobChunk || !window.EmreBridge.finishBlobCapture) return;
                        var response = await fetch(rawUrl);
                        if (!response || !response.ok || !response.body || !response.body.getReader) return;

                        var responseMime = (response.headers.get('content-type') || '').split(';')[0].trim().toLowerCase();
                        if (!isMediaMime(responseMime)) responseMime = request.mimeHint || responseMime;
                        if (!isMediaMime(responseMime)) return;

                        var contentLength = Number(response.headers.get('content-length') || 0);
                        var fileName = request.nameHint || 'captured_media';
                        started = (__emreCaptureToken && window.EmreBridge.beginBlobCaptureWithToken)
                            ? window.EmreBridge.beginBlobCaptureWithToken(__emreCaptureToken, captureId, responseMime, fileName, contentLength)
                            : window.EmreBridge.beginBlobCapture(captureId, responseMime, fileName, contentLength);
                        if (!started) return;

                        var reader = response.body.getReader();
                        while (true) {
                            var part = await reader.read();
                            if (part.done) break;
                            var bytes = part.value;
                            for (var offset = 0; offset < bytes.length; offset += 48 * 1024) {
                                var slice = bytes.subarray(offset, Math.min(offset + 48 * 1024, bytes.length));
                                var binary = '';
                                for (var i = 0; i < slice.length; i++) binary += String.fromCharCode(slice[i]);
                                if (!window.EmreBridge.appendBlobChunk(captureId, btoa(binary))) {
                                    throw new Error('Native Blob capture rejected a chunk');
                                }
                            }
                        }
                        if (!window.EmreBridge.finishBlobCapture(captureId, window.location.href)) {
                            throw new Error('Native Blob capture could not finalize the file');
                        }
                        started = false;
                        seenBlobUrls.add(rawUrl);
                    } catch(e) {
                        if (started && window.EmreBridge && window.EmreBridge.abortBlobCapture) {
                            try { window.EmreBridge.abortBlobCapture(captureId); } catch(ignore) {}
                        }
                    } finally {
                        activeBlobUrls.delete(rawUrl);
                        pumpBlobCaptureQueue();
                    }
                }

                function pumpBlobCaptureQueue() {
                    while (activeBlobUrls.size < 2 && pendingBlobCaptures.length > 0) {
                        var request = pendingBlobCaptures.shift();
                        queuedBlobUrls.delete(request.url);
                        if (seenBlobUrls.has(request.url) || activeBlobUrls.has(request.url)) continue;
                        activeBlobUrls.add(request.url);
                        transferBlobCapture(request);
                    }
                }

                window.__emreCaptureBlobUrl = captureBlobUrl;
                window.__emreWaitForBlobCaptures = function(timeoutMs) {
                    var timeout = Math.max(0, Math.min(Number(timeoutMs) || 12000, 30000));
                    return new Promise(function(resolve) {
                        var startedAt = Date.now();
                        function poll() {
                            if (activeBlobUrls.size === 0 && pendingBlobCaptures.length === 0) {
                                resolve(true);
                            } else if (Date.now() - startedAt >= timeout) {
                                resolve(false);
                            } else {
                                setTimeout(poll, 100);
                            }
                        }
                        poll();
                    });
                };
                window.__emreScanBlobElements = function() {
                    var selectors = 'img[src^="blob:"],video[src^="blob:"],audio[src^="blob:"],source[src^="blob:"],a[href^="blob:"]';
                    var nodes = document.querySelectorAll(selectors);
                    for (var i = 0; i < nodes.length; i++) {
                        var node = nodes[i];
                        var tag = (node.tagName || '').toUpperCase();
                        var name = node.getAttribute('download') || node.getAttribute('title') || node.getAttribute('alt') || '';
                        var nameLower = name.toLowerCase();
                        var mime = tag === 'VIDEO' ? 'video/mp4' :
                            tag === 'AUDIO' ? 'audio/mpeg' :
                            /\.(?:mp4|m4v|mov|webm|mkv|3gp)$/.test(nameLower) ? 'video/mp4' :
                            /\.(?:mp3|m4a|aac|wav|ogg|opus|flac)$/.test(nameLower) ? 'audio/mpeg' : 'image/jpeg';
                        captureBlobUrl(node.src || node.href, mime, name);
                    }
                };

                try {
                    if (window.URL && URL.createObjectURL && !URL.__emreBlobHookInstalled) {
                        var originalCreateObjectURL = URL.createObjectURL;
                        URL.createObjectURL = function(object) {
                            var createdUrl = originalCreateObjectURL.apply(this, arguments);
                            try {
                                if (typeof Blob !== 'undefined' && object instanceof Blob && isMediaMime((object.type || '').toLowerCase())) {
                                    captureBlobUrl(createdUrl, object.type, object.name || '');
                                }
                            } catch(e) {}
                            return createdUrl;
                        };
                        URL.__emreBlobHookInstalled = true;
                    }
                } catch(e) {}

                try {
                    if (window.fetch && !window.fetch.__emreMediaHooked) {
                        var originalFetch = window.fetch;
                        var wrappedFetch = function() {
                            return originalFetch.apply(this, arguments).then(function(response) {
                                inspectApiResponse(response);
                                return response;
                            });
                        };
                        wrappedFetch.__emreMediaHooked = true;
                        window.fetch = wrappedFetch;
                    }
                } catch(e) {}

                try {
                    if (window.XMLHttpRequest && !XMLHttpRequest.prototype.__emreMediaHooked) {
                        var xhrPrototype = XMLHttpRequest.prototype;
                        var originalSend = xhrPrototype.send;
                        xhrPrototype.send = function() {
                            this.addEventListener('load', function() {
                                try {
                                    var contentType = (this.getResponseHeader('content-type') || '').toLowerCase();
                                    if (isMediaMime(contentType)) {
                                        if (this.responseURL) reportApiUrl(this.responseURL, contentType);
                                        return;
                                    }
                                    if (contentType.indexOf('json') === -1 && contentType.indexOf('text/') !== 0) return;
                                    if (this.responseType === 'json' && this.response) {
                                        walkApiValue(this.response, '', 0, { count: 0 });
                                    } else if (typeof this.responseText === 'string' && this.responseText.length <= MAX_API_BYTES) {
                                        inspectApiText(this.responseText);
                                    }
                                } catch(e) {}
                            });
                            return originalSend.apply(this, arguments);
                        };
                        xhrPrototype.__emreMediaHooked = true;
                    }
                } catch(e) {}

                window.__emreScanBlobElements();
            })();
        """.trimIndent()
    }

    /**
     * Starts only native HTML5 playback and well-known player controls. Muting and inline
     * playback are limited to this hidden extraction WebView; no generic page buttons are clicked.
     * This makes lazy HLS/DASH manifests observable without interacting with ads or navigation.
     */
    fun getPlayerActivationScript(): String {
        return """
            (function() {
                var activated = 0;
                var videos = document.querySelectorAll('video');
                for (var i = 0; i < videos.length; i++) {
                    var video = videos[i];
                    try {
                        video.muted = true;
                        video.defaultMuted = true;
                        video.playsInline = true;
                        video.setAttribute('playsinline', '');
                        video.preload = 'auto';
                        if (video.readyState === 0 && typeof video.load === 'function') video.load();
                        var result = video.play();
                        if (result && typeof result.catch === 'function') result.catch(function() {});
                        activated++;
                    } catch(e) {}
                }

                // Fallback for common player libraries whose video element is created only
                // after the explicit, semantically-labelled play control is activated.
                var controls = document.querySelectorAll(
                    '.vjs-big-play-button, .plyr__control[data-plyr="play"], ' +
                    '.jw-icon-playback, [data-action="play"], button[aria-label*="play video" i]'
                );
                for (var j = 0; j < controls.length && j < 2; j++) {
                    var control = controls[j];
                    if (!control || control.disabled) continue;
                    var marker = ((control.className || '') + ' ' +
                        (control.getAttribute('aria-label') || '') + ' ' +
                        (control.getAttribute('data-plyr') || '')).toLowerCase();
                    if (marker.indexOf('play') === -1) continue;
                    var parent = control.closest('[class*="ad"], [id*="ad"], [aria-label*="advert"]');
                    if (parent) continue;
                    try { control.click(); activated++; } catch(e) {}
                }
                return activated;
            })();
        """.trimIndent()
    }

    /**
     * Returns only visible, player-like iframe document URLs. These are navigation targets,
     * not media files: BrowserProvider opens them in a bounded secondary extraction pass.
     */
    fun getEmbeddedFrameScanScript(): String {
        return """
            (function() {
                var candidates = [];
                var seen = Object.create(null);
                var frames = document.querySelectorAll('iframe[src]');
                var adHost = /(^|\.)(doubleclick\.net|googlesyndication\.com|googleadservices\.com|adservice\.google\.com|adnxs\.com|outbrain\.com|taboola\.com)$/i;
                var adHint = /(^|[^a-z])(ad|ads|advert|banner|sponsor|tracking|analytics)([^a-z]|$)/i;
                var playerHint = /(player|video|stream|embed|media|watch|movie|film)/i;

                for (var i = 0; i < frames.length && candidates.length < 12; i++) {
                    var frame = frames[i];
                    var raw = frame.getAttribute('src') || frame.src || '';
                    if (!raw || /^(?:about:|javascript:|data:|blob:)/i.test(raw)) continue;
                    var resolved;
                    try { resolved = new URL(raw, document.baseURI || window.location.href); }
                    catch(e) { continue; }
                    if (resolved.protocol !== 'http:' && resolved.protocol !== 'https:') continue;
                    if (adHost.test(resolved.hostname)) continue;

                    var label = [
                        frame.id || '', frame.className || '', frame.title || '',
                        frame.name || '', frame.getAttribute('aria-label') || ''
                    ].join(' ');
                    if (adHint.test(label) && !playerHint.test(label)) continue;

                    var rect = frame.getBoundingClientRect();
                    var style = window.getComputedStyle(frame);
                    var visible = rect.width >= 160 && rect.height >= 90 &&
                        style.display !== 'none' && style.visibility !== 'hidden' &&
                        Number(style.opacity || 1) > 0;
                    var playerLike = playerHint.test(label) || playerHint.test(resolved.href);
                    if (!visible && !playerLike) continue;
                    if (resolved.href === window.location.href) continue;

                    var key = resolved.href.split('#')[0];
                    if (seen[key]) continue;
                    seen[key] = true;
                    candidates.push({
                        url: key,
                        score: (playerLike ? 100 : 0) + Math.min(40, Math.round(rect.width / 20)) +
                            Math.min(40, Math.round(rect.height / 20))
                    });
                }

                candidates.sort(function(a, b) { return b.score - a.score; });
                return JSON.stringify(candidates.slice(0, 8).map(function(item) { return item.url; }));
            })();
        """.trimIndent()
    }

    /**
     * Snapshot metadata from rendered video elements independently of their network source.
     * This is crucial for MediaSource players where video.src is a blob: URL but the browser
     * separately requests an HLS/DASH manifest. Poster and duration stay attached to the player.
     */
    fun getPlayerMetadataScanScript(): String {
        return """
            (function() {
                var result = [];
                var videos = document.querySelectorAll('video');
                function absolute(raw) {
                    if (!raw) return null;
                    try { return new URL(raw, document.baseURI || window.location.href).href; }
                    catch(e) { return null; }
                }
                function parseDurationMs(raw) {
                    if (raw === null || raw === undefined || raw === '') return null;
                    var numeric = Number(raw);
                    if (isFinite(numeric) && numeric > 0) {
                        return Math.round(numeric * 1000);
                    }
                    var value = String(raw).trim();
                    var iso = value.match(/^PT(?:(\d+(?:\.\d+)?)H)?(?:(\d+(?:\.\d+)?)M)?(?:(\d+(?:\.\d+)?)S)?$/i);
                    if (iso) {
                        var seconds = (Number(iso[1] || 0) * 3600) +
                            (Number(iso[2] || 0) * 60) + Number(iso[3] || 0);
                        return seconds > 0 ? Math.round(seconds * 1000) : null;
                    }
                    if (/^\d+(?:\.\d+)?(?::\d+(?:\.\d+)?){1,2}$/.test(value)) {
                        var parts = value.split(':').map(Number);
                        var seconds = parts.length === 3
                            ? parts[0] * 3600 + parts[1] * 60 + parts[2]
                            : parts[0] * 60 + parts[1];
                        return seconds > 0 ? Math.round(seconds * 1000) : null;
                    }
                    return null;
                }

                for (var i = 0; i < videos.length && result.length < 8; i++) {
                    var video = videos[i];
                    var rect = video.getBoundingClientRect();
                    var style = window.getComputedStyle(video);
                    var visible = rect.width >= 80 && rect.height >= 45 &&
                        style.display !== 'none' && style.visibility !== 'hidden' &&
                        Number(style.opacity || 1) > 0;
                    var poster = absolute(video.getAttribute('poster') || video.poster || '');
                    var durationMs = (typeof video.duration === 'number' &&
                        isFinite(video.duration) && video.duration > 0)
                        ? Math.round(video.duration * 1000)
                        : parseDurationMs(video.getAttribute('data-duration') ||
                            video.getAttribute('duration') ||
                            video.getAttribute('data-video-duration'));

                    var sources = [];
                    function addSource(raw) {
                        if (!raw) return;
                        var resolved = absolute(raw);
                        if (resolved && sources.indexOf(resolved) === -1) sources.push(resolved);
                        else if (String(raw).indexOf('blob:') === 0 && sources.indexOf(raw) === -1) sources.push(raw);
                    }
                    addSource(video.currentSrc);
                    addSource(video.src);
                    var sourceElements = video.querySelectorAll('source[src]');
                    for (var j = 0; j < sourceElements.length && sources.length < 12; j++) {
                        addSource(sourceElements[j].getAttribute('src'));
                    }

                    result.push({
                        poster: poster,
                        durationMs: durationMs,
                        sources: sources,
                        title: video.getAttribute('title') || video.getAttribute('aria-label') ||
                            document.title || '',
                        visible: visible
                    });
                }

                // Open Graph / Twitter / Schema metadata can supply a poster even when the
                // player is rendered in a custom canvas or has not created its <video> yet.
                if (result.length === 0) {
                    var imageMeta = document.querySelector(
                        'meta[property="og:image"], meta[name="twitter:image"], meta[property="og:image:secure_url"]'
                    );
                    var durationMeta = document.querySelector(
                        'meta[property="video:duration"], meta[itemprop="duration"]'
                    );
                    var poster = imageMeta ? absolute(imageMeta.getAttribute('content')) : null;
                    var durationMs = durationMeta
                        ? parseDurationMs(durationMeta.getAttribute('content') || durationMeta.getAttribute('value'))
                        : null;
                    if (poster || durationMs) {
                        result.push({
                            poster: poster,
                            durationMs: durationMs,
                            sources: [],
                            title: document.title || '',
                            visible: true
                        });
                    }
                }
                return JSON.stringify(result);
            })();
        """.trimIndent()
    }

    fun parsePlayerMetadataScanResult(
        resultJson: String?,
        baseUrl: String
    ): List<PlayerMediaMetadata> {
        if (resultJson.isNullOrBlank() || resultJson == "null") return emptyList()
        return runCatching {
            val unescaped = if (resultJson.startsWith("\"") && resultJson.endsWith("\"")) {
                org.json.JSONTokener(resultJson).nextValue().toString()
            } else resultJson
            val array = JSONArray(unescaped)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val rawPoster = obj.optString("poster").takeIf { it.isNotBlank() && it != "null" }
                    val poster = rawPoster?.let { MediaClassifier.resolveUrl(it, baseUrl) }
                        ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                    val sources = obj.optJSONArray("sources")?.let { sourceArray ->
                        buildList {
                            for (j in 0 until sourceArray.length()) {
                                val value = sourceArray.optString(j).takeIf { it.isNotBlank() && it != "null" }
                                if (value != null) add(value)
                            }
                        }
                    }.orEmpty()
                    val duration = obj.optLong("durationMs", 0L).takeIf { it > 0L }
                    if (poster != null || duration != null || sources.isNotEmpty()) {
                        add(
                            PlayerMediaMetadata(
                                posterUrl = poster,
                                durationMillis = duration,
                                sourceUrls = sources,
                                title = obj.optString("title").takeIf { it.isNotBlank() && it != "null" },
                                isVisible = obj.optBoolean("visible", true)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Match a manifest/network URL to the player that requested it. Exact source matches win;
     * when the page contains a single visible player its poster/duration are safe fallbacks.
     */
    fun matchPlayerMetadata(
        mediaUrl: String,
        playerMetadata: List<PlayerMediaMetadata>
    ): PlayerMediaMetadata? {
        if (playerMetadata.isEmpty()) return null
        val target = mediaUrl.substringBefore('#')
        val targetWithoutQuery = target.substringBefore('?')
        val exact = playerMetadata.firstOrNull { metadata ->
            metadata.sourceUrls.any { source ->
                source.substringBefore('#') == target ||
                    source.substringBefore('?').substringBefore('#') == targetWithoutQuery
            }
        }
        if (exact != null) return exact
        val visible = playerMetadata.filter { it.isVisible && (it.posterUrl != null || it.durationMillis != null) }
        return visible.singleOrNull()
            ?: playerMetadata.singleOrNull()
    }

    fun getJsDomScanScript(): String {
        return """
            (function() {
                var list = [];
                var seen = Object.create(null);
                var baseHref = document.baseURI || window.location.href;
                function resolveAbs(u, mimeHint, nameHint) {
                    if (!u || u.indexOf('data:') === 0) return null;
                    if (u.indexOf('blob:') === 0) {
                        if (window.__emreCaptureBlobUrl) window.__emreCaptureBlobUrl(u, mimeHint || '', nameHint || '');
                        return null;
                    }
                    try {
                        return new URL(u, baseHref).href;
                    } catch(e) {
                        if (u.indexOf('//') === 0) return 'https:' + u;
                        return u;
                    }
                }
                function pushCandidate(entry) {
                    if (!entry || !entry.u) return;
                    var key = entry.u + '|' + (entry.s || '');
                    if (seen[key]) return;
                    seen[key] = true;
                    list.push(entry);
                }

                function isChromeElement(el) {
                    if (!el) return false;
                    var chromeParent = el.closest('header, nav, footer, aside, menu, form, [role="banner"], [role="navigation"], [role="contentinfo"], .header, .site-header, .nav, .navbar, .site-nav, .menu, #header, #nav, #navbar, #footer, #mw-navigation, #p-logo, .footer, .site-footer, .breadcrumb, .breadcrumbs, .pagination, .toolbar, .ad, .ads, .advertisement, .cookie, .cookie-banner, .consent');
                    if (chromeParent) {
                        var contentParent = el.closest('article, main, [role="main"], #content, #main-content, .mw-parser-output, figure, .gallery, .shots-grid, .shots, .dribbble-shot, .entry-content, .post-content');
                        if (!contentParent || chromeParent.contains(contentParent) === false) {
                            return true;
                        }
                    }
                    var idAndClass = ((el.id || '') + ' ' + (el.className || '') + ' ' + (el.getAttribute('alt') || '')).toLowerCase();
                    if (/logo|favicon|avatar_default|badge|donate|donation|fundraising|paypal|magnifying-glass|nav-icon|menu-icon|close-icon|arrow-|chevron|bullet|spinner|1x1/.test(idAndClass)) {
                        return true;
                    }
                    return false;
                }

                // 1. Deep Image Inspection (img, picture, data attributes, srcset)
                var images = document.querySelectorAll('img, picture source');
                for (var i = 0; i < images.length; i++) {
                    var img = images[i];
                    if (isChromeElement(img)) continue;

                    // Extract srcset highest resolution candidates
                    var srcset = img.getAttribute('srcset') || img.getAttribute('data-srcset');
                    if (srcset) {
                        var parts = srcset.split(',');
                        for (var p = 0; p < parts.length; p++) {
                            var trimmed = parts[p].trim();
                            if (trimmed) {
                                var splitBits = trimmed.split(/\s+/);
                                var u = splitBits[0];
                                var descriptor = splitBits[1] || '';
                                var absSrcset = resolveAbs(u, 'image/jpeg', img.getAttribute('alt') || '');
                                if (absSrcset) {
                                    pushCandidate({u: absSrcset, s: 'SRCSET', r: descriptor, m: 'image/jpeg'});
                                }
                            }
                        }
                    }

                    // Direct src & data-lazy attributes
                    var dataSrc = img.getAttribute('data-src') || img.getAttribute('data-original') ||
                                  img.getAttribute('data-lazy-src') || img.getAttribute('data-large-file') ||
                                  img.getAttribute('data-hi-res-src') || img.getAttribute('data-zoom-image');
                    if (dataSrc) {
                        var absData = resolveAbs(dataSrc, 'image/jpeg', img.getAttribute('alt') || '');
                        if (absData) pushCandidate({u: absData, s: 'DATA_SRC', m: 'image/jpeg'});
                    }
                    var rawSrc = img.src || img.getAttribute('src');
                    if (rawSrc) {
                        var absRaw = resolveAbs(rawSrc, 'image/jpeg', img.getAttribute('alt') || '');
                        if (absRaw) pushCandidate({u: absRaw, s: 'DOM', m: 'image/jpeg'});
                    }
                }

                // 2. Video Elements & Sources
                var videos = document.querySelectorAll('video');
                for (var v = 0; v < videos.length; v++) {
                    var vid = videos[v];
                    var poster = resolveAbs(vid.getAttribute('poster') || vid.poster, 'image/jpeg', vid.getAttribute('title') || '');
                    var vDur = (typeof vid.duration === 'number' && isFinite(vid.duration) && vid.duration > 0)
                        ? vid.duration
                        : (vid.getAttribute('duration') || vid.getAttribute('data-duration') || null);
                    var chosenVideo = resolveAbs(vid.src, vid.getAttribute('type') || 'video/mp4', vid.getAttribute('title') || vid.getAttribute('download') || '');
                    if (!chosenVideo) {
                        var vsources = vid.querySelectorAll('source');
                        for (var j = 0; j < vsources.length; j++) {
                            chosenVideo = resolveAbs(vsources[j].src, vsources[j].type || 'video/mp4', vid.getAttribute('title') || '');
                            if (chosenVideo) break;
                        }
                    }
                    if (chosenVideo) {
                        pushCandidate({u: chosenVideo, s: 'DOM', p: poster, r: 'video', d: vDur, m: (vid.getAttribute('type') || (vid.querySelector('source') && vid.querySelector('source').type) || 'video/mp4')});
                    } else if (poster) {
                        pushCandidate({u: poster, s: 'POSTER', r: 'poster'});
                    }
                }

                // 3. Audio Elements
                var audios = document.querySelectorAll('audio');
                for (var a = 0; a < audios.length; a++) {
                    var au = audios[a];
                    var aDur = (typeof au.duration === 'number' && isFinite(au.duration) && au.duration > 0)
                        ? au.duration
                        : (au.getAttribute('duration') || au.getAttribute('data-duration') || null);
                    var chosenAudio = resolveAbs(au.src, au.getAttribute('type') || 'audio/mpeg', au.getAttribute('title') || au.getAttribute('download') || '');
                    if (!chosenAudio) {
                        var asources = au.querySelectorAll('source');
                        for (var k = 0; k < asources.length; k++) {
                            chosenAudio = resolveAbs(asources[k].src, asources[k].type || 'audio/mpeg', au.getAttribute('title') || '');
                            if (chosenAudio) break;
                        }
                    }
                    if (chosenAudio) {
                        pushCandidate({u: chosenAudio, s: 'DOM', r: 'audio', d: aDur, m: (au.getAttribute('type') || (au.querySelector('source') && au.querySelector('source').type) || 'audio/mpeg')});
                    }
                }

                // 4. Schema.org JSON-LD (ImageObject, VideoObject)
                var jsonLdScripts = document.querySelectorAll('script[type="application/ld+json"]');
                for (var jl = 0; jl < jsonLdScripts.length; jl++) {
                    try {
                        var parsed = JSON.parse(jsonLdScripts[jl].innerText);
                        var arr = Array.isArray(parsed) ? parsed : [parsed];
                        for (var idx = 0; idx < arr.length; idx++) {
                            var item = arr[idx];
                            if (item.contentUrl) {
                                var cu = resolveAbs(item.contentUrl);
                                if (cu) pushCandidate({u: cu, s: 'DOM', r: 'json-ld', d: item.duration || null, m: item.encodingFormat || item.fileFormat || ''});
                            }
                            if (item.thumbnailUrl) {
                                var tu = resolveAbs(item.thumbnailUrl);
                                if (tu) pushCandidate({u: tu, s: 'DOM', r: 'json-ld-thumb'});
                            }
                            if (item.image && typeof item.image === 'string') {
                                var iu = resolveAbs(item.image);
                                if (iu) pushCandidate({u: iu, s: 'DOM', r: 'json-ld-image'});
                            }
                        }
                    } catch(e) {}
                }

                // 5. CSS background-image in content containers (check inline style before forced getComputedStyle)
                var bgElements = document.querySelectorAll('main, article, figure, [role="main"], #content, .gallery, .shots-grid, .shots, .photo, .hero');
                var count = Math.min(bgElements.length, 24);
                for (var b = 0; b < count; b++) {
                    var bEl = bgElements[b];
                    if (!isChromeElement(bEl)) {
                        var inlineBg = bEl.style ? bEl.style.backgroundImage : '';
                        var bg = (inlineBg && inlineBg.indexOf('url(') !== -1)
                            ? inlineBg
                            : ((bEl.clientWidth >= 120 && bEl.clientHeight >= 120) ? window.getComputedStyle(bEl).backgroundImage : '');
                        if (bg && bg.indexOf('url(') !== -1) {
                            var match = bg.match(/url\(['"]?(.*?)['"]?\)/);
                            if (match && match[1]) {
                                var bgu = resolveAbs(match[1], 'image/jpeg', bEl.getAttribute('title') || '');
                                if (bgu) pushCandidate({u: bgu, s: 'CSS', r: 'background'});
                            }
                        }
                    }
                }

                // 6. Direct media IFrames
                var iframes = document.querySelectorAll('iframe');
                for (var f = 0; f < iframes.length; f++) {
                    var ifr = resolveAbs(iframes[f].src);
                    if (ifr && /\.(?:mp4|webm|mkv|mov|mp3|m4a|wav|jpe?g|png|webp|gif|avif|pdf)(?:[?#]|$)/i.test(ifr)) {
                        pushCandidate({u: ifr, s: 'IFRAME', r: 'iframe'});
                    }
                }

                // 7. Subtitle / Caption <track> elements
                var tracks = document.querySelectorAll('track[src]');
                for (var tr = 0; tr < tracks.length; tr++) {
                    var trackUrl = resolveAbs(tracks[tr].src);
                    if (trackUrl) {
                        pushCandidate({u: trackUrl, s: 'DOM', r: 'track', m: tracks[tr].getAttribute('type') || 'text/vtt'});
                    }
                }

                // 8. Direct downloadable file links (documents, archives, subtitles, playlists, fonts, 3D models, media)
                var downloadableLinkRe = /\.(?:pdf|docx?|odt|rtf|txt|md|csv|xlsx?|ods|pptx?|odp|epub|mobi|azw3?|json|xml|ya?ml|zip|rar|7z|tar|gz|bz2|xz|zst|tgz|iso|srt|vtt|ass|ssa|ttml|dfxp|sub|m3u|pls|ttf|otf|woff2?|obj|fbx|stl|gltf|glb|usdz|dae|3ds|blend|ply|mp4|m4v|webm|mov|mkv|avi|flv|3gp|mp3|m4a|aac|wav|ogg|oga|opus|flac|wma|aiff?|alac|amr|midi?|jpe?g|png|webp|gif|avif|bmp|svg|heic|heif|tiff?)(?:[?#]|$)/i;
                var anchors = document.querySelectorAll('a[href]');
                var maxAnchors = Math.min(anchors.length, 500);
                for (var an = 0; an < maxAnchors; an++) {
                    var anchorHref = anchors[an].getAttribute('href') || '';
                    if (!anchorHref || anchorHref.indexOf('#') === 0 || anchorHref.indexOf('javascript:') === 0) continue;
                    var resolvedAnchor = resolveAbs(anchorHref, '', anchors[an].getAttribute('download') || anchors[an].getAttribute('title') || '');
                    if (resolvedAnchor && downloadableLinkRe.test(resolvedAnchor)) {
                        pushCandidate({u: resolvedAnchor, s: 'DOM', r: 'link'});
                    }
                }

                return JSON.stringify(list);
            })();
        """.trimIndent()
    }

    /**
     * Shared JavaScript MutationObserver injection for dynamic DOM additions.
     */
    fun getMutationObserverScript(bridgeToken: String? = null): String {
        val safeToken = bridgeToken?.replace(Regex("[^A-Za-z0-9_-]"), "").orEmpty()
        return """
            (function() {
                if (window.__emreObserverInstalled) {
                    if (window.__emreScanBlobElements) window.__emreScanBlobElements();
                    return;
                }
                window.__emreObserverInstalled = true;
                var __emreCaptureToken = '$safeToken';
                var seenUrls = new Set();
                var pendingNodes = new Set();
                var flushTimer = null;

                function report(u, mimeHint, nameHint) {
                    if (!u || u.indexOf('data:') === 0) return;
                    if (u.indexOf('blob:') === 0) {
                        if (window.__emreCaptureBlobUrl) window.__emreCaptureBlobUrl(u, mimeHint || '', nameHint || '');
                        return;
                    }
                    if (seenUrls.has(u)) return;
                    try {
                        var abs = new URL(u, document.baseURI || window.location.href).href;
                        if (seenUrls.has(abs)) return;
                        if (seenUrls.size > 2500) seenUrls.clear();
                        seenUrls.add(u);
                        seenUrls.add(abs);
                        if (window.EmreBridge && window.EmreBridge.reportMediaWithToken && __emreCaptureToken) {
                            window.EmreBridge.reportMediaWithToken(__emreCaptureToken, abs, mimeHint || '');
                        } else if (window.EmreBridge && window.EmreBridge.reportMediaWithMime && mimeHint) {
                            window.EmreBridge.reportMediaWithMime(abs, mimeHint);
                        } else if (window.EmreBridge && window.EmreBridge.reportMedia) {
                            window.EmreBridge.reportMedia(abs);
                        }
                    } catch(e) {}
                }

                function inspectSingleElement(node) {
                    if (!node || node.nodeType !== 1) return false;
                    var tag = node.tagName ? node.tagName.toUpperCase() : '';
                    if (tag === 'IMG') {
                        var imageName = node.getAttribute('alt') || node.getAttribute('title') || '';
                        report(node.src, 'image/jpeg', imageName);
                        report(node.getAttribute('data-src'), 'image/jpeg', imageName);
                        report(node.getAttribute('data-original'), 'image/jpeg', imageName);
                        report(node.getAttribute('data-lazy-src'), 'image/jpeg', imageName);
                        report(node.getAttribute('data-large-file'), 'image/jpeg', imageName);
                        report(node.getAttribute('data-hi-res-src'), 'image/jpeg', imageName);
                        var srcset = node.getAttribute('srcset') || node.getAttribute('data-srcset');
                        if (srcset) {
                            var parts = srcset.split(',');
                            for (var i = 0; i < parts.length; i++) {
                                var bit = parts[i].trim().split(/\s+/)[0];
                                if (bit) report(bit, 'image/jpeg', imageName);
                            }
                        }
                        return true;
                    } else if (tag === 'VIDEO') {
                        var videoName = node.getAttribute('title') || node.getAttribute('download') || '';
                        if (node.src && node.src.indexOf('data:') !== 0) {
                            report(node.src, node.getAttribute('type') || 'video/mp4', videoName);
                        } else if (node.querySelectorAll) {
                            var vSources = node.querySelectorAll('source');
                            for (var vs = 0; vs < vSources.length; vs++) {
                                var vsSrc = vSources[vs].src;
                                if (vsSrc && vsSrc.indexOf('data:') !== 0) {
                                    report(vsSrc, vSources[vs].type || 'video/mp4', videoName);
                                    break;
                                }
                            }
                        }
                        report(node.getAttribute('poster'), 'image/jpeg', videoName);
                        return true;
                    } else if (tag === 'AUDIO') {
                        var audioName = node.getAttribute('title') || node.getAttribute('download') || '';
                        if (node.src && node.src.indexOf('data:') !== 0) {
                            report(node.src, node.getAttribute('type') || 'audio/mpeg', audioName);
                        } else if (node.querySelectorAll) {
                            var aSources = node.querySelectorAll('source');
                            for (var as = 0; as < aSources.length; as++) {
                                var asSrc = aSources[as].src;
                                if (asSrc && asSrc.indexOf('data:') !== 0) {
                                    report(asSrc, aSources[as].type || 'audio/mpeg', audioName);
                                    break;
                                }
                            }
                        }
                        return true;
                    } else if (tag === 'A') {
                        var blobHref = node.href || node.getAttribute('href') || '';
                        if (blobHref.indexOf('blob:') === 0 && window.__emreCaptureBlobUrl) {
                            var anchorName = node.getAttribute('download') || node.getAttribute('title') || '';
                            var anchorNameLower = anchorName.toLowerCase();
                            var anchorMime = /\.(?:mp4|m4v|mov|webm|mkv|3gp)$/.test(anchorNameLower)
                                ? 'video/mp4'
                                : /\.(?:mp3|m4a|aac|wav|ogg|opus|flac)$/.test(anchorNameLower)
                                    ? 'audio/mpeg'
                                    : 'image/jpeg';
                            window.__emreCaptureBlobUrl(blobHref, anchorMime, anchorName);
                        }
                        return true;
                    } else if (tag === 'SOURCE') {
                        var parentTag = node.parentNode ? (node.parentNode.tagName || '').toUpperCase() : '';
                        if (parentTag !== 'VIDEO' && parentTag !== 'AUDIO') {
                            report(node.src, node.getAttribute('type') || 'image/jpeg', node.getAttribute('title') || '');
                            var sSrcset = node.getAttribute('srcset');
                            if (sSrcset) {
                                var sParts = sSrcset.split(',');
                                for (var si = 0; si < sParts.length; si++) {
                                    var sBit = sParts[si].trim().split(/\s+/)[0];
                                    if (sBit) report(sBit, node.getAttribute('type') || 'image/jpeg', node.getAttribute('title') || '');
                                }
                            }
                        }
                        return true;
                    }

                    // Some sites attach media as CSS backgrounds after hydration or scrolling.
                    if (node.style || node.getBoundingClientRect) {
                        try {
                            var bounds = node.getBoundingClientRect();
                            if (bounds.width >= 120 && bounds.height >= 120) {
                                var background = node.style ? node.style.backgroundImage : '';
                                if (!background || background === 'none') {
                                    background = window.getComputedStyle(node).backgroundImage || '';
                                }
                                if (background.indexOf('url(') !== -1) {
                                    var bgMatch = background.match(/url\(['"]?(.*?)['"]?\)/);
                                    if (bgMatch && bgMatch[1]) {
                                        report(bgMatch[1], 'image/jpeg', node.getAttribute('aria-label') || node.getAttribute('title') || '');
                                    }
                                }
                            }
                        } catch(e) {}
                    }
                    return false;
                }

                function flushPending() {
                    flushTimer = null;
                    if (pendingNodes.size === 0) return;
                    var batch = Array.from(pendingNodes);
                    pendingNodes.clear();
                    for (var idx = 0; idx < batch.length; idx++) {
                        var node = batch[idx];
                        if (!node || !node.isConnected) continue;
                        var isLeaf = inspectSingleElement(node);
                        if (!isLeaf && node.querySelectorAll) {
                            var children = node.querySelectorAll('img, video, audio, source');
                            for (var c = 0; c < children.length; c++) {
                                inspectSingleElement(children[c]);
                            }
                        }
                    }
                }

                var observer = new MutationObserver(function(mutations) {
                    for (var m = 0; m < mutations.length; m++) {
                        var mut = mutations[m];
                        if (mut.type === 'childList') {
                            for (var i = 0; i < mut.addedNodes.length; i++) {
                                var added = mut.addedNodes[i];
                                if (added && added.nodeType === 1) pendingNodes.add(added);
                            }
                        } else if (mut.type === 'attributes' && mut.target && mut.target.nodeType === 1) {
                            pendingNodes.add(mut.target);
                        }
                    }
                    if (pendingNodes.size > 0 && !flushTimer) {
                        flushTimer = setTimeout(flushPending, 250);
                    }
                });

                if (window.__emreScanBlobElements) window.__emreScanBlobElements();
                observer.observe(document.body || document.documentElement, {
                    childList: true,
                    subtree: true,
                    attributes: true,
                    attributeFilter: ['src', 'href', 'data-src', 'data-original', 'data-lazy-src', 'srcset', 'data-srcset', 'poster', 'style']
                });
            })();
        """.trimIndent()
    }

    /**
     * Shared JavaScript adaptive scrolling script using `behavior: 'instant'` to avoid
     * 500ms smooth-scroll animation overhead during automated background scraping.
     */
    fun getAdaptiveScrollScript(): String {
        return """
            (function() {
                var doc = document.documentElement || document.body;
                var scrollY = Math.round(window.pageYOffset || doc.scrollTop || 0);
                var innerHeight = window.innerHeight || 0;
                var scrollHeight = doc.scrollHeight || 0;
                var remaining = scrollHeight - (scrollY + innerHeight);

                var scrollDelta = Math.max(innerHeight * 0.85, 400);
                window.scrollBy({ top: scrollDelta, behavior: 'instant' });
                window.dispatchEvent(new Event('scroll'));

                return JSON.stringify({
                    scrollY: scrollY,
                    scrollHeight: scrollHeight,
                    remaining: remaining
                });
            })();
        """.trimIndent()
    }

    /**
     * Parses duration values expressed as numeric seconds, "MM:SS"/"HH:MM:SS", or ISO-8601 ("PT1M24S")
     * into positive milliseconds, or null if invalid/non-positive.
     */
    fun parseDurationToMillis(raw: Any?): Long? {
        if (raw == null || raw == JSONObject.NULL || raw is Boolean) return null
        if (raw is Number) {
            val sec = raw.toDouble()
            return if (sec.isFinite() && sec > 0.0) (sec * 1000.0).toLong().takeIf { it > 0L } else null
        }
        val text = raw.toString().trim()
        if (text.isBlank() || text.equals("null", ignoreCase = true) || text.equals("NaN", ignoreCase = true)) {
            return null
        }

        // Plain numeric seconds string (e.g., "84" or "12.5")
        text.toDoubleOrNull()?.let { sec ->
            return if (sec.isFinite() && sec > 0.0) (sec * 1000.0).toLong().takeIf { it > 0L } else null
        }

        // Colon-separated MM:SS or HH:MM:SS
        if (text.contains(':')) {
            val parts = text.split(':')
            if (parts.size in 2..3) {
                val nums = parts.mapNotNull { it.trim().toDoubleOrNull() }
                if (nums.size == parts.size) {
                    val totalSec = if (nums.size == 3) {
                        nums[0] * 3600.0 + nums[1] * 60.0 + nums[2]
                    } else {
                        nums[0] * 60.0 + nums[1]
                    }
                    return if (totalSec.isFinite() && totalSec > 0.0) (totalSec * 1000.0).toLong().takeIf { it > 0L } else null
                }
            }
        }

        // ISO-8601 duration (e.g., "PT1M24S", "PT1H2M3.5S", "P0DT0H1M5S")
        val isoRegex = Regex("""^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?)?$""", RegexOption.IGNORE_CASE)
        val match = isoRegex.matchEntire(text)
        if (match != null && match.groupValues.drop(1).any { it.isNotEmpty() }) {
            val days = match.groupValues[1].toDoubleOrNull() ?: 0.0
            val hours = match.groupValues[2].toDoubleOrNull() ?: 0.0
            val mins = match.groupValues[3].toDoubleOrNull() ?: 0.0
            val secs = match.groupValues[4].toDoubleOrNull() ?: 0.0
            val totalSec = days * 86400.0 + hours * 3600.0 + mins * 60.0 + secs
            return if (totalSec.isFinite() && totalSec > 0.0) (totalSec * 1000.0).toLong().takeIf { it > 0L } else null
        }

        return null
    }

    /**
     * Builds and validates a ScrapedMediaItem with provenance, clean titles,
     * download headers (User-Agent, Referer, Cookie), and thumbnail classification.
     */
    private val DOWNLOAD_HEADER_NAMES = setOf(
        "referer", "origin", "user-agent", "accept-language", "cookie", "authorization", "accept",
        "sec-fetch-site", "sec-fetch-mode", "sec-fetch-dest", "sec-fetch-user",
        "sec-ch-ua", "sec-ch-ua-mobile", "sec-ch-ua-platform", "priority",
        "x-requested-with", "x-csrf-token", "x-auth-token", "x-api-key"
    )

    /**
     * Keeps only request headers that are useful to reproduce an authenticated media request.
     * Range and Chromium navigation headers are intentionally excluded.
     */
    fun filterDownloadHeaders(requestHeaders: Map<String, String>): Map<String, String> {
        val normalized = linkedMapOf<String, String>()
        for ((name, value) in requestHeaders) {
            val key = name.trim().lowercase(Locale.ROOT)
            if (key !in DOWNLOAD_HEADER_NAMES || value.isBlank() || value.length > 2048) continue
            val canonicalName = when (key) {
                "referer" -> "Referer"
                "origin" -> "Origin"
                "user-agent" -> "User-Agent"
                "accept-language" -> "Accept-Language"
                "sec-fetch-site" -> "Sec-Fetch-Site"
                "sec-fetch-mode" -> "Sec-Fetch-Mode"
                "sec-fetch-dest" -> "Sec-Fetch-Dest"
                "sec-fetch-user" -> "Sec-Fetch-User"
                "sec-ch-ua" -> "Sec-CH-UA"
                "sec-ch-ua-mobile" -> "Sec-CH-UA-Mobile"
                "sec-ch-ua-platform" -> "Sec-CH-UA-Platform"
                "priority" -> "Priority"
                "cookie" -> "Cookie"
                "authorization" -> "Authorization"
                "accept" -> "Accept"
                "x-requested-with" -> "X-Requested-With"
                "x-csrf-token" -> "X-CSRF-Token"
                "x-auth-token" -> "X-Auth-Token"
                "x-api-key" -> "X-Api-Key"
                else -> continue
            }
            normalized[canonicalName] = value.trim()
        }
        return normalized
    }

    /**
     * Parses frame URLs returned by getEmbeddedFrameScanScript, resolving them against the
     * document URL and rejecting non-web, duplicate, self-referential, and known ad targets.
     */
    fun parseEmbeddedFrameUrls(
        resultJson: String?,
        baseUrl: String,
        maxResults: Int = 8
    ): List<String> {
        if (resultJson.isNullOrBlank() || resultJson == "null" || maxResults <= 0) return emptyList()
        return runCatching {
            val unescaped = if (resultJson.startsWith("\"") && resultJson.endsWith("\"")) {
                org.json.JSONTokener(resultJson).nextValue().toString()
            } else {
                resultJson
            }
            val frames = JSONArray(unescaped)
            val baseUri = URI(baseUrl.trim())
            val baseKey = runCatching {
                URI(baseUri.scheme, null, baseUri.host, baseUri.port, baseUri.path, baseUri.query, null)
                    .normalize().toASCIIString()
            }.getOrNull()
            val results = LinkedHashMap<String, String>()
            for (i in 0 until frames.length()) {
                if (results.size >= maxResults) break
                val raw = frames.optString(i, "").trim()
                if (raw.isBlank()) continue
                val resolved = MediaClassifier.resolveUrl(raw, baseUrl) ?: continue
                val uri = runCatching { URI(resolved) }.getOrNull() ?: continue
                val scheme = uri.scheme?.lowercase(Locale.ROOT)
                val host = uri.host?.lowercase(Locale.ROOT)
                if (scheme !in setOf("http", "https") || host.isNullOrBlank()) continue
                val canonical = runCatching {
                    URI(scheme, null, host, uri.port, uri.path, uri.query, null).normalize().toASCIIString()
                }.getOrNull() ?: continue
                if (canonical == baseKey || AdBlockEngine.isAdOrTracker(canonical, host)) continue
                val lower = canonical.lowercase(Locale.ROOT)
                if (lower.endsWith(".js") || lower.endsWith(".css") ||
                    lower.contains("/analytics/") || lower.contains("/tracking/")
                ) continue
                results.putIfAbsent(canonical, canonical)
            }
            results.values.toList()
        }.getOrDefault(emptyList())
    }

    /**
     * Canonical page key keeps query tokens (which may identify a video) but ignores fragments.
     */
    fun canonicalWebPageKey(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        return runCatching {
            URI(scheme, null, host, uri.port, uri.path.ifEmpty { "/" }, uri.query, null)
                .normalize().toASCIIString()
        }.getOrNull()
    }

    fun buildMediaItem(
        rawUrl: String,
        source: ExtractionSource,
        baseUrl: String,
        poster: String? = null,
        resolutionHint: String? = null,
        mimeHint: String? = null,
        indexHint: Int = 0,
        durationMillis: Long? = null,
        precomputedCookieHeader: String? = null,
        additionalHeaders: Map<String, String> = emptyMap()
    ): ScrapedMediaItem? {
        val trimmed = rawUrl.trim()
        if (trimmed.startsWith("blob:", ignoreCase = true)) return null
        if (trimmed.startsWith("data:", ignoreCase = true) && !MediaClassifier.isSubstantialDataUri(trimmed)) return null
        if (MediaClassifier.isMediaFragment(trimmed)) return null
        if (AdBlockEngine.isAdOrTracker(trimmed)) return null

        val resolved = MediaClassifier.resolveUrl(trimmed, baseUrl) ?: return null
        val normalizedMimeHint = mimeHint?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val hasMediaMimeHint = normalizedMimeHint.startsWith("image/") ||
            normalizedMimeHint.startsWith("video/") ||
            normalizedMimeHint.startsWith("audio/") ||
            normalizedMimeHint.contains("mpegurl") ||
            normalizedMimeHint.contains("dash+xml")
        if (!MediaClassifier.isValidMedia(resolved) && !hasMediaMimeHint) return null
        if (MediaClassifier.isMediaFragment(resolved)) return null

        val resolvedInfo = MediaClassifier.resolveOriginalMedia(resolved)
        val cleanedUrl = MediaClassifier.cleanMediaUrl(resolvedInfo.mediaUrl)
        if (MediaClassifier.isMediaFragment(cleanedUrl)) return null

        val classification = MediaClassifier.classify(cleanedUrl, mimeHint)
        val isVidAudStream = classification.isVideo || classification.isAudio || classification.isStream
        val title = resolvedInfo.cleanTitle ?: MediaClassifier.deriveFileName(cleanedUrl, classification.format, indexHint)

        if (ContentAwareMediaFilter.isUiChromeUrl(
                url = cleanedUrl,
                title = title,
                isVideoOrAudioOrStream = isVidAudStream
            )
        ) {
            return null
        }

        val thumb = resolvedInfo.thumbnailUrl ?: poster ?: if (classification.category == MediaCategory.IMAGES) resolved else poster

        val headers = mutableMapOf<String, String>()
        headers["Referer"] = baseUrl
        headers["User-Agent"] = OkHttpDownloader.DEFAULT_USER_AGENT
        headers.putAll(filterDownloadHeaders(additionalHeaders))
        // CookieManager can return an empty string for a CDN URL before its cookie
        // synchronization completes. Never let that blank value suppress a real captured
        // Cookie header or the cookie jar's host-specific fallback.
        val cookieStr = sequenceOf(
            headers["Cookie"],
            precomputedCookieHeader,
            OkHttpDownloader.sharedCookieJar.getCookieString(resolved),
            OkHttpDownloader.sharedCookieJar.getCookieString(baseUrl)
        ).firstOrNull { !it.isNullOrBlank() }
        if (!cookieStr.isNullOrBlank()) {
            headers["Cookie"] = cookieStr
        } else {
            headers.remove("Cookie")
        }

        val metadataMap = mutableMapOf<String, String>()
        resolutionHint?.let { metadataMap["resolution"] = it }
        mimeHint?.let { metadataMap["mime_hint"] = it }
        durationMillis?.takeIf { it > 0L }?.let { metadataMap["duration_ms"] = it.toString() }
        metadataMap["source_url"] = baseUrl

        return ScrapedMediaItem(
            id = "captured_${indexHint}_${System.currentTimeMillis()}_${cleanedUrl.hashCode()}",
            url = cleanedUrl,
            title = title,
            isVideo = classification.isVideo,
            isAudio = classification.isAudio,
            isStream = classification.isStream,
            category = classification.category,
            format = classification.format,
            mediaKind = classification.mediaKind,
            deliveryProtocol = classification.deliveryProtocol,
            liveStatus = classification.liveStatus,
            thumbnailUrl = thumb,
            source = source.label,
            mimeType = classification.mimeType,
            resolutionHint = resolutionHint,
            durationMillis = durationMillis?.takeIf { it > 0L },
            provenance = MediaProvenance(
                extractorEngine = "MediaCaptureEngine (${source.label})",
                pageUrl = baseUrl,
                domSelector = if (source == ExtractionSource.NETWORK_INTERCEPT) "network_request" else null
            ),
            metadata = metadataMap,
            downloadHeaders = headers
        )
    }

    /**
     * Fast-path network request inspection suitable for Chromium's IO thread.
     * Performs zero CookieManager IPC, zero Regex compilation, and zero URI allocations.
     */
    fun matchCandidateMediaUrl(request: WebResourceRequest): String? {
        val reqUrl = request.url.toString()
        if (MediaClassifier.isMediaFragment(reqUrl)) return null

        val reqLower = reqUrl.lowercase()
        val cleanReqPath = reqLower.substringBefore("?").substringBefore("#")
        val headers = request.requestHeaders ?: emptyMap()
        fun header(name: String): String = headers.entries.firstOrNull {
            it.key.equals(name, ignoreCase = true)
        }?.value.orEmpty().lowercase(Locale.ROOT)
        val acceptHeader = header("Accept")
        val destination = header("Sec-Fetch-Dest")
        val looksLikeManifest = reqLower.contains(".m3u8") || reqLower.contains(".mpd") ||
            reqLower.contains("chunklist") || reqLower.contains("manifest.mpd") ||
            reqLower.contains("format=hls") || reqLower.contains("type=m3u8")
        val videoRequestHint = destination == "video" ||
            (acceptHeader.startsWith("video/") && !acceptHeader.contains("text/html") && !acceptHeader.contains("*/*"))
        val audioRequestHint = destination == "audio" ||
            (acceptHeader.startsWith("audio/") && !acceptHeader.contains("video/") &&
                !acceptHeader.contains("image/") && !acceptHeader.contains("text/html") &&
                !acceptHeader.contains("*/*"))

        // Do not discard extensionless PHP/ASP playlist endpoints when their URL or request
        // metadata explicitly identifies a media manifest or a native video resource.
        if ((cleanReqPath.endsWith(".html") || cleanReqPath.endsWith(".htm") ||
            cleanReqPath.endsWith(".php") || cleanReqPath.endsWith(".js") || cleanReqPath.endsWith(".css") ||
            cleanReqPath.endsWith(".do") || cleanReqPath.endsWith(".asp") || cleanReqPath.endsWith(".aspx")) &&
            !looksLikeManifest && !videoRequestHint && !audioRequestHint
        ) {
            return null
        }

        if (cleanReqPath.contains("/api/") || cleanReqPath.contains("/apis/") ||
            cleanReqPath.contains("/youtubei/") || cleanReqPath.contains("/stats/") ||
            cleanReqPath.contains("/log") || cleanReqPath.contains("/logging") ||
            cleanReqPath.contains("/ptracking") || cleanReqPath.contains("/beacon") ||
            cleanReqPath.contains("/telemetry") || cleanReqPath.contains("/metrics") ||
            cleanReqPath.contains("generate_204") || cleanReqPath.contains("/recaptcha") ||
            (cleanReqPath.contains("/embed/") && !looksLikeManifest && !videoRequestHint) ||
            cleanReqPath.contains("play.google.com/log") ||
            cleanReqPath.contains("youtube.com/api/") || cleanReqPath.contains("/wiki/") ||
            cleanReqPath.contains("/geohack") || cleanReqPath.contains("centralautologin")
        ) {
            return null
        }

        val isStream = looksLikeManifest || cleanReqPath.endsWith(".m3u8") ||
                cleanReqPath.endsWith(".mpd") || cleanReqPath.contains("chunklist") ||
                acceptHeader.contains("mpegurl") || acceptHeader.contains("dash+xml")
        val isVideo = isStream || cleanReqPath.endsWith(".mp4") || cleanReqPath.endsWith(".webm") ||
                cleanReqPath.endsWith(".mov") || cleanReqPath.endsWith(".mkv") ||
                videoRequestHint

        val isAudio = cleanReqPath.endsWith(".mp3") || cleanReqPath.endsWith(".m4a") ||
                cleanReqPath.endsWith(".aac") || cleanReqPath.endsWith(".wav") ||
                cleanReqPath.endsWith(".ogg") || cleanReqPath.endsWith(".flac") ||
                cleanReqPath.endsWith(".opus") || audioRequestHint

        val hasImageExt = cleanReqPath.endsWith(".jpg") || cleanReqPath.endsWith(".jpeg") ||
                cleanReqPath.endsWith(".png") || cleanReqPath.endsWith(".webp") ||
                cleanReqPath.endsWith(".gif") || cleanReqPath.endsWith(".avif") ||
                cleanReqPath.endsWith(".svg") || cleanReqPath.endsWith(".bmp") ||
                cleanReqPath.contains("/vi/") || cleanReqPath.contains("/vi_webp/") ||
                IMAGE_FORMAT_QUERY_REGEX.containsMatchIn(reqLower)

        val isImage = hasImageExt && !acceptHeader.contains("text/html")

        val inferredKind = MediaClassifier.classify(reqUrl, null).mediaKind
        return when {
            isVideo || isStream -> MediaClassifier.cleanMediaUrl(reqUrl)
            isAudio || isImage -> reqUrl
            inferredKind != MediaKind.OTHER -> reqUrl
            else -> null
        }
    }

    /**
     * Unified network request interception for both BrowserMediaExtractor and DirectBrowserView.
     */
    fun shouldInterceptRequest(
        request: WebResourceRequest?,
        baseUrl: String,
        onMediaDiscovered: (ScrapedMediaItem) -> Unit
    ): WebResourceResponse? {
        if (request == null) return null
        val reqUrl = request.url.toString()

        // 1. Instant zero-payload response for ad/tracker networks (Brave adblock-rust)
        if (AdBlockEngine.shouldBlockRequest(request, baseUrl)) {
            return AdBlockEngine.createEmptyResponse()
        }

        // 2. Candidate media matching
        val candidateUrl = matchCandidateMediaUrl(request) ?: return null
        val destination = request.requestHeaders?.entries?.firstOrNull {
            it.key.equals("Sec-Fetch-Dest", ignoreCase = true)
        }?.value.orEmpty().lowercase(Locale.ROOT)
        val accept = request.requestHeaders?.entries?.firstOrNull {
            it.key.equals("Accept", ignoreCase = true)
        }?.value.orEmpty().lowercase(Locale.ROOT)
        val isStrictAudioAccept = accept.startsWith("audio/") && !accept.contains("video/") &&
            !accept.contains("image/") && !accept.contains("text/html") && !accept.contains("*/*")
        val isStrictVideoAccept = accept.startsWith("video/") && !accept.contains("text/html") &&
            !accept.contains("*/*")
        val mimeHint = when {
            candidateUrl.contains(".m3u8", true) && (destination == "audio" || isStrictAudioAccept) -> "audio/mpegurl"
            candidateUrl.contains(".mpd", true) && (destination == "audio" || isStrictAudioAccept) -> "audio/dash+xml"
            destination == "audio" -> "audio/mpeg"
            isStrictAudioAccept -> accept.substringBefore(',').substringBefore(';').trim().takeIf { !it.contains('*') }
            destination == "video" -> "video/mp4"
            isStrictVideoAccept -> accept.substringBefore(',').substringBefore(';').trim().takeIf { !it.contains('*') }
            else -> null
        }
        val item = buildMediaItem(
            rawUrl = candidateUrl,
            source = ExtractionSource.NETWORK_INTERCEPT,
            baseUrl = baseUrl,
            mimeHint = mimeHint
        )
        if (item != null) {
            onMediaDiscovered(item)
        }

        return null
    }

    /**
     * Parses the JSON array returned by getJsDomScanScript().
     */
    fun parseJsDomScanResult(
        resultJson: String?,
        baseUrl: String
    ): List<ScrapedMediaItem> {
        if (resultJson.isNullOrBlank() || resultJson == "null") return emptyList()

        return try {
            val unescaped = if (resultJson.startsWith("\"") && resultJson.endsWith("\"")) {
                org.json.JSONTokener(resultJson).nextValue().toString()
            } else {
                resultJson
            }

            val jsonArray = JSONArray(unescaped)
            if (jsonArray.length() == 0) return emptyList()
            val batchCookieHeader = OkHttpDownloader.sharedCookieJar.getCookieString(baseUrl)
            val results = ArrayList<ScrapedMediaItem>(jsonArray.length())
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val rawUrl = obj.optString("u", "")
                if (rawUrl.isNotBlank()) {
                    val sTag = obj.optString("s", "DOM")
                    val source = when (sTag) {
                        "CSS" -> ExtractionSource.CSS_BACKGROUND
                        "SRCSET" -> ExtractionSource.SRCSET
                        "IFRAME" -> ExtractionSource.IFRAME
                        else -> ExtractionSource.DOM_SCRAPE
                    }
                    val poster = obj.optString("p", "").ifBlank { null }
                    val res = obj.optString("r", "").ifBlank { null }
                    val durationMs = parseDurationToMillis(obj.opt("d"))
                    val mimeHint = obj.optString("m", "").ifBlank { null }
                    val item = buildMediaItem(
                        rawUrl = rawUrl,
                        source = source,
                        baseUrl = baseUrl,
                        poster = poster,
                        resolutionHint = res,
                        mimeHint = mimeHint,
                        indexHint = i,
                        durationMillis = durationMs,
                        precomputedCookieHeader = batchCookieHeader
                    )
                    if (item != null) {
                        results.add(item)
                    }
                }
            }
            results
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaCaptureEngine", "Suppressed exception: ${e.message}", e) }
            emptyList()
        }
    }
}
