package com.amresalehin.emre.browser.downloader.capture

/**
 * JavaScript generators for HTML5 player activation, embedded player iframe discovery, and
 * rendered video/OpenGraph metadata snapshotting.
 */
internal object PlayerAndFrameScripts {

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
}
