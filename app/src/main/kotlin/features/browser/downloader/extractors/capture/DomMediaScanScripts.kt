package com.amresalehin.emre.browser.downloader.capture

/**
 * JavaScript generators for deep DOM scanning (images, srcset, videos, audio, JSON-LD, CSS
 * backgrounds, tracks, downloadable links), MutationObserver injection, and adaptive scrolling.
 */
internal object DomMediaScanScripts {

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
}
