package com.amresalehin.emre.browser.downloader.capture

/**
 * Page-context JavaScript hooks for media URLs returned by fetch/XHR APIs and for Blob object
 * URLs created by JavaScript. Blob bytes are streamed to the native bridge in bounded chunks;
 * the page's own fetch/XHR responses are never consumed or modified.
 */
internal object DynamicMediaCaptureScript {

    fun build(bridgeToken: String? = null): String {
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
}
