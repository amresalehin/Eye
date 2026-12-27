import json
import os
import sys
import time
import traceback
import hashlib
import re
import shutil
import threading
from functools import lru_cache
from urllib.parse import urlparse

_gdl_lock = threading.Lock()


def _clear_gdl_sensitive_config():
    if not GALLERY_DL_AVAILABLE:
        return
    for key in ("headers", "cookies"):
        try:
            if hasattr(gdl_config, "unset"):
                gdl_config.unset(("extractor",), key)
            else:
                gdl_config.set(("extractor",), key, None)
        except Exception:
            pass


def _parse_cookie_dict(cookies_str):
    if not cookies_str:
        return {}
    cookie_dict = {}
    for part in str(cookies_str).split(";"):
        part = part.strip()
        if "=" in part:
            k, v = part.split("=", 1)
            k = k.strip()
            if k:
                cookie_dict[k] = v.strip()
    return cookie_dict


def _parse_duration_millis(raw_val):
    if raw_val is None or isinstance(raw_val, bool):
        return None
    if isinstance(raw_val, (int, float)):
        val = float(raw_val)
        return int(round(val * 1000.0)) if val > 0 else None
    text = str(raw_val).strip()
    if not text:
        return None
    # Numeric string (seconds)
    try:
        val = float(text)
        return int(round(val * 1000.0)) if val > 0 else None
    except Exception:
        pass
    # HH:MM:SS or MM:SS
    if ":" in text:
        parts = text.split(":")
        if 2 <= len(parts) <= 3:
            try:
                nums = [float(p.strip()) for p in parts]
                total_sec = (nums[0] * 3600 + nums[1] * 60 + nums[2]) if len(nums) == 3 else (nums[0] * 60 + nums[1])
                return int(round(total_sec * 1000.0)) if total_sec > 0 else None
            except Exception:
                pass
    # ISO-8601 duration e.g. PT1H2M34S
    iso_match = re.match(r"^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?)?$", text, re.IGNORECASE)
    if iso_match and any(iso_match.groups()):
        days = float(iso_match.group(1) or 0)
        hours = float(iso_match.group(2) or 0)
        mins = float(iso_match.group(3) or 0)
        secs = float(iso_match.group(4) or 0)
        total_sec = days * 86400 + hours * 3600 + mins * 60 + secs
        return int(round(total_sec * 1000.0)) if total_sec > 0 else None
    return None


def _youtube_thumbnail_fallback(metadata):
    """Build a stable YouTube poster URL when the extractor omitted thumbnails."""
    if not isinstance(metadata, dict):
        return None

    from urllib.parse import parse_qs, urlparse

    extractor = " ".join((
        str(metadata.get("extractor") or ""),
        str(metadata.get("extractor_key") or "")
    )).lower()
    candidate_urls = [
        metadata.get("webpage_url"),
        metadata.get("original_url"),
        metadata.get("url")
    ]
    youtube_hosts = ("youtube.com", "youtube-nocookie.com", "youtu.be")
    is_youtube = "youtube" in extractor
    for value in candidate_urls:
        if not isinstance(value, str) or not value:
            continue
        try:
            host = (urlparse(value).hostname or "").lower()
            if any(host == domain or host.endswith("." + domain) for domain in youtube_hosts):
                is_youtube = True
                break
        except Exception:
            continue
    if not is_youtube:
        return None

    video_id = str(metadata.get("id") or "").strip()
    if not re.fullmatch(r"[A-Za-z0-9_-]{11}", video_id):
        video_id = ""
    if not video_id:
        for value in candidate_urls:
            if not isinstance(value, str) or not value:
                continue
            try:
                parsed = urlparse(value)
                host = (parsed.hostname or "").lower()
                query_id = parse_qs(parsed.query).get("v", [None])[0]
                path_parts = [part for part in parsed.path.split("/") if part]
                path_id = None
                if host.endswith("youtu.be"):
                    path_id = path_parts[0] if path_parts else None
                elif path_parts and path_parts[0] in ("embed", "shorts", "live", "v"):
                    path_id = path_parts[1] if len(path_parts) > 1 else None
                candidate_id = query_id or path_id
                if candidate_id and re.fullmatch(r"[A-Za-z0-9_-]{11}", candidate_id):
                    video_id = candidate_id
                    break
            except Exception:
                continue

    return f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg" if video_id else None


def _extract_thumbnail_url(metadata):
    """Return the best usable still-image URL exposed by gallery-dl or yt-dlp."""
    if not isinstance(metadata, dict):
        return None

    direct_keys = (
        "thumbnail", "thumbnail_url", "thumbnailUrl", "thumb", "thumb_url",
        "preview", "preview_url", "poster", "poster_url", "cover", "cover_url",
        "image_url", "image"
    )

    def add_url(value, output):
        if isinstance(value, str):
            value = value.strip()
            if value.startswith(("https://", "http://")) and value not in output:
                output.append(value)
        elif isinstance(value, dict):
            add_url(value.get("url") or value.get("src") or value.get("href"), output)

    candidates = []
    for key in direct_keys:
        add_url(metadata.get(key), candidates)

    # yt-dlp exposes a list of thumbnail variants on many extractors. Prefer
    # the largest actual image rather than relying on list order or a tiny icon.
    variants = metadata.get("thumbnails")
    if isinstance(variants, (list, tuple)):
        ranked = []
        for index, variant in enumerate(variants):
            if not isinstance(variant, dict):
                continue
            try:
                width = int(variant.get("width") or 0)
                height = int(variant.get("height") or 0)
            except Exception:
                width, height = 0, 0
            ranked.append((width * height, index, variant))
        ranked.sort(key=lambda value: (value[0], value[1]), reverse=True)
        for _, _, variant in ranked:
            add_url(variant, candidates)

    return candidates[0] if candidates else _youtube_thumbnail_fallback(metadata)


def _derive_extracted_video_title(entry, page_url, index, parent_title=""):
    """Create a stable, human-readable title when an extractor omits title/id."""
    if isinstance(entry, dict):
        for key in ("title", "fulltitle", "alt_title", "display_id", "id"):
            value = entry.get(key)
            if value is not None and str(value).strip():
                return str(value).strip()

    candidate_url = page_url or ""
    try:
        from urllib.parse import unquote, urlparse
        parts = [unquote(part) for part in urlparse(candidate_url).path.split("/") if part]
        ignored = {
            "watch", "video", "videos", "media", "embed", "player", "reel",
            "reels", "clip", "clips", "post", "posts", "comments", "status"
        }
        meaningful = [
            part for part in parts
            if part.lower() not in ignored and not part.isdigit()
            and len(part) > 2
        ]
        if meaningful:
            return meaningful[-1].replace("-", " ").replace("_", " ").strip()
    except Exception:
        pass

    if parent_title and str(parent_title).strip():
        return str(parent_title).strip()
    return f"video_{index + 1}"


try:
    import gallery_dl
    from gallery_dl import extractor as gdl_extractor, job as gdl_job, config as gdl_config, exception as gdl_exception
    GALLERY_DL_AVAILABLE = True
except Exception:
    GALLERY_DL_AVAILABLE = False

try:
    import yt_dlp
    YTDLP_AVAILABLE = True
except Exception:
    YTDLP_AVAILABLE = False

POPULAR_EXTRACTORS = [
    {"name": "Reddit", "domains": ["reddit.com", "redd.it", "i.redd.it", "v.redd.it"], "icon": "reddit"},
    {"name": "Imgur", "domains": ["imgur.com", "i.imgur.com"], "icon": "image"},
    {"name": "Twitter / X", "domains": ["twitter.com", "x.com", "pbs.twimg.com"], "icon": "tag"},
    {"name": "Pinterest", "domains": ["pinterest.com", "i.pinimg.com"], "icon": "pin"},
    {"name": "ArtStation", "domains": ["artstation.com"], "icon": "brush"},
    {"name": "DeviantArt", "domains": ["deviantart.com"], "icon": "palette"},
    {"name": "Flickr", "domains": ["flickr.com"], "icon": "camera"}
]

SOCIAL_VIDEO_HOSTS = [
    "youtube.com", "youtu.be", "vimeo.com", "tiktok.com", "dailymotion.com",
    "twitch.tv", "soundcloud.com", "bandcamp.com", "facebook.com", "fb.watch",
    "instagram.com", "reddit.com", "redd.it", "v.redd.it", "twitter.com", "x.com"
]

def _notify_progress(callback, bytes_read, total_bytes, speed=0):
    if callback is None:
        return
    try:
        b_read = int(bytes_read or 0)
        t_bytes = int(total_bytes if total_bytes is not None else -1)
        spd = int(speed or 0)
        if hasattr(callback, "onProgress"):
            callback.onProgress(b_read, t_bytes, spd)
        elif callable(callback):
            callback(b_read, t_bytes, spd)
    except Exception:
        pass

def _make_ydl_progress_hook(progress_callback, weight_offset=0.0, weight_span=1.0):
    last_emit = [0.0]
    def _hook(d):
        if progress_callback is None:
            return
        status = d.get("status")
        if status == "downloading":
            now = time.time()
            if now - last_emit[0] < 0.25:
                return
            last_emit[0] = now
            downloaded = int(d.get("downloaded_bytes") or 0)
            total = int(d.get("total_bytes") or d.get("total_bytes_estimate") or -1)
            speed = int(d.get("speed") or 0)
            if total > 0 and (weight_offset > 0.0 or weight_span < 1.0):
                virtual_total = int(total / weight_span) if weight_span > 0 else total
                virtual_read = int(weight_offset * virtual_total + downloaded)
                _notify_progress(progress_callback, virtual_read, virtual_total, speed)
            else:
                _notify_progress(progress_callback, downloaded, total, speed)
    return _hook

def _mux_with_android_media_muxer(video_path, audio_path, target_path):
    """Invokes AndroidMediaMuxer via Chaquopy if running on Android."""
    try:
        from java import jclass
        muxer_cls = jclass("com.amresalehin.emregallery.browser.downloader.AndroidMediaMuxer")
        return bool(muxer_cls.muxVideoAndAudioPaths(video_path, audio_path, target_path))
    except Exception:
        return False

@lru_cache(maxsize=1)
def _get_ytdlp_extractors():
    if not YTDLP_AVAILABLE:
        return []
    try:
        return list(yt_dlp.extractor.gen_extractors())
    except Exception:
        try:
            from yt_dlp.extractor import gen_extractors
            return list(gen_extractors())
        except Exception:
            return []


def _count_gallery_dl_extractors():
    if not GALLERY_DL_AVAILABLE:
        return 0
    try:
        return len(list(gdl_extractor.extractors()))
    except Exception:
        return 0


def _count_ytdlp_extractors():
    return sum(
        1 for extractor in _get_ytdlp_extractors()
        if (getattr(extractor, "IE_NAME", "") or "").lower() != "generic"
    )


def get_engine_status():
    """Return live engine versions and extractor counts from the installed runtimes."""
    gdl_ver = getattr(gallery_dl, "__version__", "Unknown") if GALLERY_DL_AVAILABLE else "Unavailable"
    ytdlp_ver = getattr(yt_dlp, "__version__", "Unknown") if YTDLP_AVAILABLE else "Unavailable"
    gdl_count = _count_gallery_dl_extractors()
    ytdlp_count = _count_ytdlp_extractors()
    available = GALLERY_DL_AVAILABLE or YTDLP_AVAILABLE
    engine_name = f"gallery-dl {gdl_ver} / yt-dlp {ytdlp_ver}" if available else "Python Engine Unavailable"

    return json.dumps({
        "available": available,
        "version": gdl_ver if GALLERY_DL_AVAILABLE else ytdlp_ver,
        "engine": engine_name,
        "gallery_dl_available": GALLERY_DL_AVAILABLE,
        "gallery_dl_version": gdl_ver,
        "gallery_dl_extractors_count": gdl_count,
        "yt_dlp_available": YTDLP_AVAILABLE,
        "yt_dlp_version": ytdlp_ver,
        "yt_dlp_extractors_count": ytdlp_count,
        "python_version": sys.version.split()[0],
        "supported_extractors_count": gdl_count + ytdlp_count,
        # Compatibility key for older Android builds; now sourced dynamically.
        "supported_categories_count": gdl_count + ytdlp_count,
        "popular_extractors": POPULAR_EXTRACTORS
    })


@lru_cache(maxsize=512)
def check_support(url):
    """
    Ask each installed engine's native extractor registry about the URL.

    The generic yt-dlp extractor is retained as a final fallback for ordinary
    HTTP(S) pages. A positive result means an extraction attempt is worthwhile,
    not that the remote site is guaranteed to expose downloadable media.
    """
    clean_url = (url or "").strip()
    if not clean_url:
        return json.dumps({
            "supported": False, "category": "", "extractor": "",
            "engine": "", "engines": [], "extractors": {}
        })

    engines = []
    extractors = {}
    category = ""
    subcategory = ""
    primary_extractor = ""

    # gallery-dl site-specific extractor. Direct links are handled by Emre's
    # direct-media provider and should not masquerade as a website extractor.
    if GALLERY_DL_AVAILABLE:
        try:
            ext = gdl_extractor.find(clean_url)
            if ext is not None:
                cat = getattr(ext, "category", "") or ext.__class__.__name__.lower().replace("extractor", "")
                if cat != "directlink":
                    subcat = getattr(ext, "subcategory", "") or ""
                    name = ext.__class__.__name__
                    engines.append("gallery-dl")
                    extractors["gallery-dl"] = {
                        "name": name, "category": cat, "subcategory": subcat
                    }
                    category = category or cat
                    subcategory = subcategory or subcat
                    primary_extractor = primary_extractor or name
        except Exception:
            pass

    # yt-dlp's registered site extractors are authoritative. Do not gate them
    # behind a manually curated host list: that list inevitably falls behind.
    if YTDLP_AVAILABLE:
        ytdlp_extractors = _get_ytdlp_extractors()
        site_match = None
        generic_match = None
        for ydl_ext in ytdlp_extractors:
            ie_name = (getattr(ydl_ext, "IE_NAME", "") or "").strip()
            try:
                if not ydl_ext.suitable(clean_url):
                    continue
            except Exception:
                continue
            if ie_name.lower() == "generic":
                generic_match = ydl_ext
            else:
                site_match = ydl_ext
                break

        if site_match is not None:
            name = getattr(site_match, "IE_NAME", "") or site_match.__class__.__name__
            extractors["yt-dlp"] = {
                "name": name, "category": "site", "subcategory": "extractor"
            }
            engines.append("yt-dlp")
            category = category or "media"
            subcategory = subcategory or "extractor"
            primary_extractor = primary_extractor or name
        elif generic_match is not None and clean_url.lower().startswith(("http://", "https://")):
            name = getattr(generic_match, "IE_NAME", "") or "generic"
            extractors["yt-dlp"] = {
                "name": name, "category": "generic", "subcategory": "fallback"
            }
            engines.append("yt-dlp")
            category = category or "generic"
            subcategory = subcategory or "fallback"
            primary_extractor = primary_extractor or name

    return json.dumps({
        "supported": bool(engines),
        "category": category,
        "subcategory": subcategory,
        "extractor": primary_extractor,
        "engine": engines[0] if engines else "",
        "engines": engines,
        "extractors": extractors
    })


def extract_gallery_dl(url, options_json="{}"):
    """
    Extracts media items using gallery-dl exclusively.
    """
    clean_url = url.strip() if url else ""
    if not clean_url or not GALLERY_DL_AVAILABLE:
        return json.dumps({"success": False, "items": [], "error": "gallery-dl not available or empty URL"})

    try:
        opts = json.loads(options_json) if options_json else {}
    except Exception:
        opts = {}

    user_agent = opts.get("user_agent") or "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    cookies = opts.get("cookies")

    items = []
    page_title = ""
    seen_urls = set()

    try:
        with _gdl_lock:
            gdl_config.clear()
            try:
                gdl_config.set(("extractor",), "user-agent", user_agent)
                gdl_config.set(("output",), "mode", "null")
                if cookies:
                    gdl_config.set(("extractor",), "headers", {"Cookie": cookies})
                    cookie_dict = _parse_cookie_dict(cookies)
                    if cookie_dict:
                        gdl_config.set(("extractor",), "cookies", cookie_dict)

                ext = gdl_extractor.find(clean_url)
                if ext:
                    data_job = gdl_job.DataJob(ext, file=None, resolve=True)
                    data_job.run()

                    for post in getattr(data_job, "data_post", []):
                        if isinstance(post, dict):
                            candidate_title = post.get("title") or post.get("gallery_title") or post.get("album_title") or post.get("post_title") or post.get("name")
                            if candidate_title and not page_title:
                                page_title = str(candidate_title)

                    for entry in getattr(data_job, "data", []):
                        if not isinstance(entry, (list, tuple)) or len(entry) < 2:
                            continue

                        item_url = None
                        kwdict = {}

                        if len(entry) >= 3 and isinstance(entry[1], str) and (entry[1].startswith("http://") or entry[1].startswith("https://")):
                            item_url = entry[1]
                            if isinstance(entry[2], dict):
                                kwdict = entry[2]
                        elif isinstance(entry[1], dict):
                            kwdict = entry[1]
                            item_url = kwdict.get("url") or kwdict.get("file_url")

                        if not item_url or item_url in seen_urls:
                            continue

                        seen_urls.add(item_url)

                        fn = kwdict.get("filename") or kwdict.get("name") or kwdict.get("title") or ""
                        ext_suffix = str(kwdict.get("extension") or "").lstrip(".")
                        if fn and ext_suffix and not str(fn).lower().endswith("." + ext_suffix.lower()):
                            item_title = f"{fn}.{ext_suffix}"
                        elif fn:
                            item_title = str(fn)
                        else:
                            clean_path = item_url.split("?")[0].split("#")[0]
                            path_name = os.path.basename(clean_path)
                            identity = (
                                kwdict.get("id") or kwdict.get("post_id") or
                                kwdict.get("num") or kwdict.get("filename")
                            )
                            if path_name and path_name.lower() not in {"video", "media", "download", "file", "index"}:
                                item_title = path_name
                            elif identity:
                                item_title = f"video_{identity}.{ext_suffix}" if ext_suffix else f"video_{identity}"
                            else:
                                item_title = f"video_{len(items) + 1}.{ext_suffix or 'mp4'}"

                        if not page_title:
                            page_title = kwdict.get("gallery_title") or kwdict.get("album_title") or kwdict.get("title") or kwdict.get("author") or ""

                        lower_url = item_url.lower()
                        lower_ext = ext_suffix.lower().lstrip(".") if ext_suffix else ""
                        clean_path = lower_url.split("?")[0].split("#")[0]
                        path_ext = os.path.splitext(clean_path)[1].lstrip(".").lower()
                        video_extensions = {"mp4", "m4v", "webm", "mkv", "mov", "avi", "flv", "3gp", "ts"}
                        image_extensions = {"jpg", "jpeg", "png", "webp", "gif", "avif", "bmp"}
                        is_reddit_video = "v.redd.it/" in lower_url
                        mime_hint = str(kwdict.get("mime_type") or kwdict.get("mimetype") or kwdict.get("content_type") or "").lower()
                        metadata_video_hint = (
                            kwdict.get("is_video") is True
                            or kwdict.get("video") is True
                            or mime_hint.startswith("video/")
                        )
                        reddit_metadata_video_hint = (
                            ("reddit" in lower_url or "reddit" in ext.__class__.__name__.lower())
                            and (_parse_duration_millis(kwdict.get("duration")) is not None or metadata_video_hint)
                        )
                        is_video = (
                            lower_ext in video_extensions
                            or path_ext in video_extensions
                            or any(f".{video_ext}?" in lower_url for video_ext in video_extensions)
                            or is_reddit_video
                            or metadata_video_hint
                            or reddit_metadata_video_hint
                        )
                        is_stream = lower_ext in ["m3u8", "mpd"] or lower_url.endswith(".m3u8") or ".m3u8?" in lower_url or lower_url.endswith(".mpd")
                        audio_extensions = {"mp3", "m4a", "aac", "wav", "flac", "ogg", "oga", "opus", "wma", "aiff", "aif", "alac", "amr", "mid", "midi"}
                        document_extensions = {"pdf", "doc", "docx", "odt", "rtf", "txt", "md", "csv", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "epub", "mobi", "azw", "azw3", "json", "xml", "yaml", "yml"}
                        archive_extensions = {"zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "tgz", "iso"}
                        subtitle_extensions = {"srt", "vtt", "ass", "ssa", "ttml", "dfxp", "sub"}
                        playlist_extensions = {"m3u", "pls"}
                        font_extensions = {"ttf", "otf", "woff", "woff2"}
                        model_3d_extensions = {"obj", "fbx", "stl", "gltf", "glb", "usdz", "dae", "3ds", "blend", "ply"}
                        resolved_ext = lower_ext or path_ext
                        is_audio = lower_ext in audio_extensions or path_ext in audio_extensions

                        if is_stream:
                            category = "STREAMS"
                            format_label = "HLS/DASH"
                            mime_type = "application/x-mpegURL"
                        elif is_video:
                            # Reddit's video extractor can report the preview's .gif extension
                            # even though v.redd.it delivers an MP4/DASH video. Never propagate
                            # an image extension into a video item or its suggested filename.
                            video_ext = lower_ext if lower_ext in video_extensions else (
                                path_ext if path_ext in video_extensions else "mp4"
                            )
                            title_root, title_ext = os.path.splitext(item_title)
                            if title_ext.lstrip(".").lower() in image_extensions:
                                item_title = f"{title_root}.{video_ext}"
                            category = "VIDEOS"
                            format_label = video_ext.upper()
                            mime_type = f"video/{video_ext}"
                        elif is_audio:
                            category = "AUDIO"
                            format_label = resolved_ext.upper() if resolved_ext else "MP3"
                            mime_type = f"audio/{resolved_ext or 'mpeg'}"
                        elif resolved_ext in document_extensions:
                            category = "DOCUMENTS"
                            format_label = resolved_ext.upper()
                            mime_type = "application/pdf" if resolved_ext == "pdf" else "application/octet-stream"
                        elif resolved_ext in archive_extensions:
                            category = "ARCHIVES"
                            format_label = resolved_ext.upper()
                            mime_type = "application/zip" if resolved_ext == "zip" else "application/octet-stream"
                        elif resolved_ext in subtitle_extensions:
                            category = "SUBTITLES"
                            format_label = resolved_ext.upper()
                            mime_type = "text/vtt" if resolved_ext == "vtt" else "application/x-subrip"
                        elif resolved_ext in playlist_extensions:
                            category = "PLAYLISTS"
                            format_label = resolved_ext.upper()
                            mime_type = "application/x-playlist"
                        elif resolved_ext in font_extensions:
                            category = "FONTS"
                            format_label = resolved_ext.upper()
                            mime_type = f"font/{resolved_ext}"
                        elif resolved_ext in model_3d_extensions:
                            category = "MODELS_3D"
                            format_label = resolved_ext.upper()
                            mime_type = "model/gltf-binary" if resolved_ext == "glb" else "application/octet-stream"
                        elif not resolved_ext or resolved_ext in image_extensions:
                            category = "IMAGES"
                            format_label = resolved_ext.upper() if resolved_ext else "IMAGE"
                            image_ext = lower_ext if lower_ext in image_extensions else path_ext
                            mime_type = f"image/{image_ext}" if image_ext in image_extensions else "image/jpeg"
                        else:
                            category = "OTHER"
                            format_label = resolved_ext.upper()
                            mime_type = "application/octet-stream"

                        width = kwdict.get("width")
                        height = kwdict.get("height")
                        resolution_hint = f"{width}x{height}" if width and height else None
                        size_bytes = kwdict.get("filesize") or kwdict.get("size")
                        try:
                            size_bytes = int(size_bytes) if size_bytes else None
                        except Exception:
                            size_bytes = None

                        thumb = _extract_thumbnail_url(kwdict) or (item_url if category == "IMAGES" else None)
                        duration_ms = _parse_duration_millis(kwdict.get("duration"))
                        if duration_ms is None and kwdict.get("duration_ms") is not None:
                            try:
                                d_ms = int(kwdict.get("duration_ms"))
                                if d_ms > 0:
                                    duration_ms = d_ms
                            except Exception:
                                pass

                        # Route Reddit DASH videos extracted by gallery-dl through yt-dlp so audio is muxed
                        item_source = "yt-dlp" if ("v.redd.it/" in lower_url and is_video) else "gallery-dl"

                        # Preserve useful native extractor metadata without serializing
                        # arbitrary Python objects returned by individual extractors.
                        item_metadata = {
                            "extractor": ext.__class__.__name__,
                            "category": getattr(ext, "category", "") or "",
                            "subcategory": getattr(ext, "subcategory", "") or "",
                        }
                        for metadata_key in (
                            "id", "post_id", "num", "filename", "extension",
                            "title", "description", "date", "timestamp", "author",
                            "width", "height", "filesize", "duration"
                        ):
                            metadata_value = kwdict.get(metadata_key)
                            if isinstance(metadata_value, (str, int, float, bool)):
                                item_metadata[metadata_key] = metadata_value

                        url_hash = hashlib.sha256(item_url.encode('utf-8')).hexdigest()[:12]
                        items.append({
                            "id": f"gdl_{len(items)}_{url_hash}",
                            "url": item_url,
                            "title": item_title,
                            "category": category,
                            "format": format_label,
                            "mimeType": mime_type,
                            "isVideo": is_video or is_stream,
                            "isAudio": is_audio,
                            "isStream": is_stream,
                            "thumbnailUrl": thumb,
                            "resolutionHint": resolution_hint,
                            "sizeBytes": size_bytes,
                            "durationMillis": duration_ms,
                            "source": item_source,
                            "metadata": item_metadata
                        })
            finally:
                _clear_gdl_sensitive_config()
    except Exception as e:
        return json.dumps({
            "success": False,
            "error": f"{e.__class__.__name__}: {str(e)}",
            "items": []
        })

    return json.dumps({
        "success": len(items) > 0,
        "engine": "gallery-dl",
        "pageTitle": str(page_title) if page_title else "",
        "itemsCount": len(items),
        "items": items
    })

def _get_android_sdk_int():
    try:
        from java import jclass
        ver_cls = jclass("android.os.Build$VERSION")
        return int(getattr(ver_cls, "SDK_INT", 34))
    except Exception:
        return 34

def _is_webm_pair(video_fmt, audio_fmt=None):
    v_ext = ((video_fmt or {}).get("ext") or "").lower()
    v_codec = ((video_fmt or {}).get("vcodec") or "").lower()
    a_codec = ((audio_fmt or {}).get("acodec") or "").lower()
    return (
        v_ext == "webm"
        or v_codec.startswith(("vp9", "vp09", "vp8"))
        or a_codec.startswith(("opus", "vorbis"))
    )

def _select_best_ytdlp_formats(formats, max_height=None, sdk_int=None):
    """
    Analyzes yt-dlp formats list across all resolutions (up to 2K/4K/8K) and selects either:
    - ('muxed', muxed_fmt, None) when a pre-muxed stream matches the highest available resolution, or
    - ('split', video_fmt, audio_fmt) pairing either:
        * MP4 container family: H.264/HEVC (and AV1 on Android 14+ / API 34+) video + M4A/AAC audio, or
        * WebM container family: VP9/VP8 2K/4K/8K video + Opus/Vorbis audio (supported via MUXER_OUTPUT_WEBM on API 26+).
    Never selects a silent video-only format when audio tracks exist.
    """
    if not formats:
        return ("default", None, None)

    if sdk_int is None:
        sdk_int = _get_android_sdk_int()

    def _height_ok(f):
        h = f.get("height")
        if max_height and int(max_height) > 0 and h and int(h) > int(max_height):
            return False
        return True

    _AUDIO_ONLY_EXTS = ("m4a", "mp3", "opus", "ogg", "wav", "flac", "aac", "weba")

    muxed_known = [
        f for f in formats
        if f.get("vcodec") not in (None, "none")
        and f.get("acodec") not in (None, "none")
        and _height_ok(f)
    ]
    # Many HLS/m3u8, social, and generic extractors leave vcodec and/or acodec as None (unknown, not absent).
    # Treat formats that do not explicitly exclude video or audio as muxed candidates when known muxed streams are absent.
    muxed_unknown = [
        f for f in formats
        if f.get("vcodec") != "none"
        and f.get("acodec") != "none"
        and (f.get("ext") or "").lower() not in _AUDIO_ONLY_EXTS
        and (f.get("vcodec") is None or f.get("acodec") is None)
        and _height_ok(f)
    ]
    muxed = muxed_known or muxed_unknown

    video_only = [
        f for f in formats
        if f.get("vcodec") not in (None, "none")
        and f.get("acodec") == "none"
        and _height_ok(f)
    ]

    audio_only = [
        f for f in formats
        if f.get("acodec") not in (None, "none")
        and f.get("vcodec") == "none"
    ]

    # 1. MP4 Family (MUXER_OUTPUT_MPEG_4): AVC, HEVC, MP4V, plus AV1 on Android 14+ (API 34+)
    def _is_mp4_compatible_video(f):
        ext = (f.get("ext") or "").lower()
        vc = (f.get("vcodec") or "").lower()
        if vc.startswith(("vp9", "vp09", "vp8")):
            return False
        if vc.startswith("av01"):
            return int(sdk_int) >= 34
        return ext in ("mp4", "m4v", "mov") or vc.startswith(("avc", "h264", "hev", "hvc", "mp4v"))

    def _is_mp4_compatible_audio(f):
        ext = (f.get("ext") or "").lower()
        ac = (f.get("acodec") or "").lower()
        if ac.startswith(("opus", "vorbis")):
            return False
        return ext in ("m4a", "mp4", "aac") or ac.startswith(("mp4a", "aac"))

    # 2. WebM Family (MUXER_OUTPUT_WEBM): VP9 / VP09 / VP8 video + Opus / Vorbis audio (4K/8K YouTube/Vimeo)
    def _is_webm_compatible_video(f):
        ext = (f.get("ext") or "").lower()
        vc = (f.get("vcodec") or "").lower()
        return vc.startswith(("vp9", "vp09", "vp8")) or (ext == "webm" and not vc.startswith("av01"))

    def _is_webm_compatible_audio(f):
        ext = (f.get("ext") or "").lower()
        ac = (f.get("acodec") or "").lower()
        return ac.startswith(("opus", "vorbis")) or ext in ("webm", "ogg")

    mp4_videos = [f for f in video_only if _is_mp4_compatible_video(f)]
    mp4_audios = [f for f in audio_only if _is_mp4_compatible_audio(f)]
    webm_videos = [f for f in video_only if _is_webm_compatible_video(f)]
    webm_audios = [f for f in audio_only if _is_webm_compatible_audio(f)]

    def _video_score(f):
        return (
            int(f.get("height") or 0),
            int(f.get("width") or 0),
            float(f.get("fps") or 0.0),
            float(f.get("tbr") or f.get("vbr") or 0.0),
            int(f.get("filesize") or f.get("filesize_approx") or 0)
        )

    def _audio_language_preference(f):
        # yt-dlp assigns the original-language audio a higher preference than
        # alternate dubs and descriptive audio. Keep bitrate as the tie-breaker.
        try:
            value = f.get("language_preference")
            return float(value) if value is not None else -1.0
        except (TypeError, ValueError):
            return -1.0

    def _audio_score(f):
        return (
            _audio_language_preference(f),
            float(f.get("abr") or f.get("tbr") or 0.0),
            int(f.get("asr") or 0),
            int(f.get("filesize") or f.get("filesize_approx") or 0)
        )

    best_muxed = max(
        muxed,
        key=lambda f: (_audio_language_preference(f), _video_score(f))
    ) if muxed else None
    best_mp4_video = max(mp4_videos, key=_video_score) if mp4_videos else None
    best_mp4_audio = max(mp4_audios, key=_audio_score) if mp4_audios else None
    best_webm_video = max(webm_videos, key=_video_score) if webm_videos else None
    best_webm_audio = max(webm_audios, key=_audio_score) if webm_audios else None

    # Choose the best audio track by original-language preference first, then
    # retain the existing highest-resolution and MP4/WebM tie-break behavior.
    split_candidates = []
    if best_mp4_video and best_mp4_audio:
        # Tie-breaker +1 prefers MP4 when MP4 and WebM have identical video quality.
        split_candidates.append((
            (_video_score(best_mp4_video) + (1,), _audio_score(best_mp4_audio)),
            best_mp4_video, best_mp4_audio
        ))
    if best_webm_video and best_webm_audio:
        split_candidates.append((
            (_video_score(best_webm_video) + (0,), _audio_score(best_webm_audio)),
            best_webm_video, best_webm_audio
        ))
    if not split_candidates and best_mp4_video and audio_only:
        fallback_audio = max(audio_only, key=_audio_score)
        split_candidates.append((
            (_video_score(best_mp4_video) + (0,), _audio_score(fallback_audio)),
            best_mp4_video, fallback_audio
        ))

    best_split_pair = max(split_candidates, key=lambda candidate: (
        candidate[1] and _audio_language_preference(candidate[2]),
        candidate[0][0],
        candidate[0][1]
    )) if split_candidates else None

    if best_split_pair:
        _, split_v, split_a = best_split_pair
        muxed_h = int(best_muxed.get("height") or 0) if best_muxed else 0
        split_h = int(split_v.get("height") or 0)
        split_language_preference = _audio_language_preference(split_a)
        muxed_language_preference = _audio_language_preference(best_muxed) if best_muxed else -1.0
        # An original-language audio track takes precedence over a dubbed muxed
        # track even when its paired video is the same resolution.
        if (
            not best_muxed
            or split_language_preference > muxed_language_preference
            or (
                split_language_preference == muxed_language_preference
                and split_h > muxed_h
            )
        ):
            return ("split", split_v, split_a)

    if best_muxed:
        return ("muxed", best_muxed, None)

    if best_split_pair:
        _, split_v, split_a = best_split_pair
        return ("split", split_v, split_a)

    # Only if the media genuinely has no audio tracks on the server (e.g. silent GIF/clip)
    if not audio_only and video_only:
        best_silent = max(mp4_videos or webm_videos or video_only, key=_video_score)
        return ("muxed", best_silent, None)

    return ("default", None, None)

def extract_yt_dlp(url, options_json="{}"):
    """
    Extracts media items using yt-dlp exclusively.
    Inspects both pre-muxed and split DASH formats so full resolution and audio availability are preserved.
    """
    clean_url = url.strip() if url else ""
    if not clean_url or not YTDLP_AVAILABLE:
        return json.dumps({"success": False, "items": [], "error": "yt-dlp not available or empty URL"})

    try:
        opts = json.loads(options_json) if options_json else {}
    except Exception:
        opts = {}

    user_agent = opts.get("user_agent") or "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    cookies = opts.get("cookies")
    max_height = opts.get("max_height")

    items = []
    page_title = ""
    seen_urls = set()

    try:
        http_headers = {"User-Agent": user_agent}
        if cookies:
            http_headers["Cookie"] = cookies

        ydl_opts = {
            "quiet": True,
            "no_warnings": True,
            "skip_download": True,
            "socket_timeout": 20,
            "nocheckcertificate": True,
            "geo_bypass": True,
            "retries": 5,
            "fragment_retries": 5,
            "hls_prefer_native": True,
            "noplaylist": True,
            "user_agent": user_agent,
            "http_headers": http_headers
        }
        info = None
        try:
            with yt_dlp.YoutubeDL(ydl_opts) as ydl:
                info = ydl.extract_info(clean_url, download=False)
        except Exception as first_err:
            if _is_youtube_url(clean_url):
                yt_fallback_opts = {
                    **ydl_opts,
                    "extractor_args": _merge_extractor_args(
                        ydl_opts.get("extractor_args"),
                        {"youtube": {"player_client": ["android_vr", "ios", "tv_embedded", "web"]}}
                    )
                }
                with yt_dlp.YoutubeDL(yt_fallback_opts) as ydl_yt:
                    info = ydl_yt.extract_info(clean_url, download=False)
            else:
                raise first_err
            if info:
                entries = info.get("entries") or [info]
                for entry in entries:
                    if not entry or not isinstance(entry, dict):
                        continue

                    # Preserve each playlist entry's own webpage URL so yt-dlp can
                    # resolve fresh, non-expired formats at download time. Never map
                    # every URL-less playlist entry back to the parent page URL.
                    page_url = entry.get("webpage_url") or entry.get("original_url")
                    if not page_url:
                        candidate_url = entry.get("url")
                        if isinstance(candidate_url, str) and candidate_url.lower().startswith(("http://", "https://")):
                            page_url = candidate_url
                    if not isinstance(page_url, str) or not page_url.lower().startswith(("http://", "https://")):
                        continue
                    direct_url = page_url

                    if direct_url in seen_urls:
                        continue

                    seen_urls.add(direct_url)

                    formats = entry.get("formats") or []
                    mode, primary_fmt, secondary_fmt = _select_best_ytdlp_formats(formats, max_height=max_height)

                    v_title = _derive_extracted_video_title(
                        entry,
                        page_url,
                        len(items),
                        parent_title=info.get("title") or entry.get("playlist_title") or ""
                    )
                    if mode == "split":
                        v_ext = "webm" if _is_webm_pair(primary_fmt, secondary_fmt) else "mp4"
                    else:
                        v_ext = (primary_fmt or entry).get("ext") or "mp4"
                    if v_ext in ("m3u8", "mpd", "unknown_video"):
                        v_ext = "mp4"
                    item_title = f"{v_title}.{v_ext}" if not v_title.endswith(f".{v_ext}") else v_title

                    if not page_title:
                        page_title = info.get("title") or entry.get("playlist_title") or v_title

                    width = (primary_fmt or {}).get("width") or entry.get("width")
                    height = (primary_fmt or {}).get("height") or entry.get("height")
                    resolution_hint = f"{width}x{height}" if width and height else None
                    thumb = _extract_thumbnail_url(entry)

                    if mode == "split" and primary_fmt and secondary_fmt:
                        v_size = primary_fmt.get("filesize") or primary_fmt.get("filesize_approx") or 0
                        a_size = secondary_fmt.get("filesize") or secondary_fmt.get("filesize_approx") or 0
                        filesize = (v_size + a_size) if (v_size and a_size) else (entry.get("filesize") or entry.get("filesize_approx"))
                    elif primary_fmt:
                        filesize = primary_fmt.get("filesize") or primary_fmt.get("filesize_approx") or entry.get("filesize") or entry.get("filesize_approx")
                    else:
                        filesize = entry.get("filesize") or entry.get("filesize_approx")

                    is_audio_only = (entry.get("vcodec") == "none" and mode != "split") or v_ext in ["mp3", "m4a", "opus", "aac"]
                    is_stream = (".m3u8" in clean_url) or (".mpd" in clean_url)
                    category = "AUDIO" if is_audio_only else ("STREAMS" if is_stream else "VIDEOS")
                    duration_ms = _parse_duration_millis(
                        entry.get("duration")
                        if entry.get("duration") is not None
                        else entry.get("duration_string")
                    )

                    # Keep a compact, selectable description of available formats
                    # rather than discarding everything except the preferred one.
                    selected_ids = set()
                    if primary_fmt and primary_fmt.get("format_id") is not None:
                        selected_ids.add(str(primary_fmt.get("format_id")))
                    if secondary_fmt and secondary_fmt.get("format_id") is not None:
                        selected_ids.add(str(secondary_fmt.get("format_id")))

                    compact_formats = []
                    for fmt in formats:
                        if not isinstance(fmt, dict) or fmt.get("format_id") is None:
                            continue
                        compact = {}
                        for field in (
                            "format_id", "format", "format_note", "ext",
                            "width", "height", "fps", "filesize",
                            "filesize_approx", "vcodec", "acodec",
                            "tbr", "vbr", "abr", "asr", "language", "language_preference", "protocol"
                        ):
                            value = fmt.get(field)
                            if isinstance(value, (str, int, float, bool)):
                                compact[field] = value
                        compact["selected"] = str(fmt.get("format_id")) in selected_ids
                        compact_formats.append(compact)

                    compact_formats.sort(
                        key=lambda f: (
                            1 if f.get("selected") else 0,
                            int(f.get("height") or 0),
                            float(f.get("tbr") or f.get("vbr") or f.get("abr") or 0)
                        ),
                        reverse=True
                    )
                    compact_formats = compact_formats[:30]
                    metadata = {
                        "extractor": entry.get("extractor") or info.get("extractor") or "",
                        "extractor_key": entry.get("extractor_key") or info.get("extractor_key") or "",
                        "webpage_url": page_url,
                        "original_url": entry.get("original_url") or "",
                        "format_id": (primary_fmt or {}).get("format_id") or "",
                        "audio_format_id": (secondary_fmt or {}).get("format_id") or "",
                        "available_formats_count": len(formats),
                        "format_options": compact_formats,
                    }
                    if info.get("_type") == "playlist":
                        metadata["playlist_id"] = info.get("id") or ""
                        metadata["playlist_title"] = info.get("title") or ""

                    url_hash = hashlib.sha256(direct_url.encode('utf-8')).hexdigest()[:12]
                    items.append({
                        "id": f"ytdlp_{len(items)}_{url_hash}",
                        "url": direct_url,
                        "title": item_title,
                        "category": category,
                        "format": v_ext.upper(),
                        "mimeType": f"audio/{v_ext}" if is_audio_only else ("application/x-mpegURL" if is_stream else f"video/{v_ext}"),
                        "isVideo": not is_audio_only,
                        "isAudio": is_audio_only,
                        "isStream": is_stream,
                        "thumbnailUrl": thumb,
                        "resolutionHint": resolution_hint,
                        "sizeBytes": filesize,
                        "durationMillis": duration_ms,
                        "source": "yt-dlp",
                        "metadata": metadata
                    })
    except Exception as e:
        return json.dumps({
            "success": False,
            "error": f"{e.__class__.__name__}: {str(e)}",
            "items": []
        })

    return json.dumps({
        "success": len(items) > 0,
        "engine": "yt-dlp",
        "pageTitle": str(page_title) if page_title else "",
        "itemsCount": len(items),
        "items": items
    })

def extract_media(url, options_json="{}"):
    """
    Extracts all media items using gallery-dl AND yt-dlp progressively.
    Does not allow partial gallery-dl results to prevent yt-dlp from running.
    """
    clean_url = url.strip() if url else ""
    if not clean_url:
        return json.dumps({
            "success": False,
            "error": "URL cannot be empty",
            "items": []
        })

    all_items = []
    seen_urls = set()
    page_title = ""

    # 1. Run gallery-dl
    gdl_res_str = extract_gallery_dl(clean_url, options_json)
    try:
        gdl_res = json.loads(gdl_res_str)
        if gdl_res.get("pageTitle"):
            page_title = gdl_res["pageTitle"]
        for itm in gdl_res.get("items", []):
            u = itm.get("url")
            if u and u not in seen_urls:
                seen_urls.add(u)
                all_items.append(itm)
    except Exception:
        pass

    # 2. Run yt-dlp (ALWAYS run, even if gallery-dl found items, e.g. embedded video in social post)
    ytdlp_res_str = extract_yt_dlp(clean_url, options_json)
    try:
        ytdlp_res = json.loads(ytdlp_res_str)
        if not page_title and ytdlp_res.get("pageTitle"):
            page_title = ytdlp_res["pageTitle"]
        for itm in ytdlp_res.get("items", []):
            u = itm.get("url")
            if u and u not in seen_urls:
                seen_urls.add(u)
                all_items.append(itm)
    except Exception:
        pass

    return json.dumps({
        "success": len(all_items) > 0,
        "engine": "hybrid (gallery-dl + yt-dlp)",
        "pageTitle": str(page_title) if page_title else "",
        "itemsCount": len(all_items),
        "items": all_items
    })


def fetch_page_html(url, options_json="{}"):
    """
    Fetches webpage HTML (or headers for direct media URLs) for static DOM scraping
    using the Python engines (yt-dlp urlopen and gallery-dl session).
    """
    clean_url = url.strip() if url else ""
    if not clean_url:
        return json.dumps({
            "success": False,
            "status_code": -1,
            "content_type": "",
            "final_url": "",
            "body": None,
            "error": "URL cannot be empty",
            "engine": ""
        })

    if not YTDLP_AVAILABLE and not GALLERY_DL_AVAILABLE:
        return json.dumps({
            "success": False,
            "status_code": -1,
            "content_type": "",
            "final_url": clean_url,
            "body": None,
            "error": "Python yt-dlp / gallery-dl engine is not available",
            "engine": ""
        })

    try:
        opts = json.loads(options_json) if options_json else {}
    except Exception:
        opts = {}

    user_agent = opts.get("user_agent") or "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    cookies = opts.get("cookies")
    timeout_sec = int(opts.get("timeout") or 20)
    max_bytes = int(opts.get("max_bytes") or (2 * 1024 * 1024))

    http_headers = {
        "User-Agent": user_agent,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,image/*;q=0.8,video/*;q=0.8,audio/*;q=0.8,*/*;q=0.7"
    }
    if cookies:
        http_headers["Cookie"] = cookies

    last_code = -1
    last_err = "Network request failed"
    last_final_url = clean_url

    # 1. Try yt-dlp networking stack (urlopen handles cookies, redirects, compression, TLS)
    if YTDLP_AVAILABLE:
        try:
            ydl_opts = {
                "quiet": True,
                "no_warnings": True,
                "socket_timeout": timeout_sec,
                "user_agent": user_agent,
                "http_headers": http_headers
            }
            with yt_dlp.YoutubeDL(ydl_opts) as ydl:
                resp = ydl.urlopen(clean_url)
                try:
                    code = int(getattr(resp, "status", None) or getattr(resp, "code", None) or 200)
                    final_url = str(getattr(resp, "url", None) or clean_url)
                    last_final_url = final_url
                    headers_obj = getattr(resp, "headers", None)
                    raw_ct = ""
                    if headers_obj is not None:
                        raw_ct = str(headers_obj.get("Content-Type") or headers_obj.get("content-type") or "").lower()

                    if 200 <= code < 300:
                        if raw_ct.startswith(("image/", "video/", "audio/")) or "mpegurl" in raw_ct or "dash" in raw_ct:
                            return json.dumps({
                                "success": True,
                                "status_code": code,
                                "content_type": raw_ct,
                                "final_url": final_url,
                                "body": "",
                                "error": None,
                                "engine": "yt-dlp"
                            })
                        raw_bytes = resp.read(max_bytes)
                        charset = "utf-8"
                        m = re.search(r"charset=([a-zA-Z0-9._-]+)", raw_ct)
                        if m:
                            charset = m.group(1)
                        try:
                            text = raw_bytes.decode(charset, errors="replace")
                        except Exception:
                            text = raw_bytes.decode("utf-8", errors="replace")
                        return json.dumps({
                            "success": True,
                            "status_code": code,
                            "content_type": raw_ct,
                            "final_url": final_url,
                            "body": text,
                            "error": None,
                            "engine": "yt-dlp"
                        })
                    else:
                        last_code = code
                        last_err = f"Server returned HTTP status {code}"
                finally:
                    try:
                        resp.close()
                    except Exception:
                        pass
        except Exception as e:
            err_str = f"{e.__class__.__name__}: {e}"
            direct_code = getattr(e, "status", None) or getattr(e, "code", None)
            if direct_code is not None:
                try:
                    last_code = int(direct_code)
                except Exception:
                    pass
            else:
                extracted_code = _extract_http_status_from_error(err_str)
                if extracted_code != -1:
                    last_code = extracted_code
            last_err = err_str

    # 2. Fallback to gallery-dl extractor session
    if GALLERY_DL_AVAILABLE:
        owned_session = None
        try:
            gdl_session = None
            with _gdl_lock:
                gdl_config.clear()
                try:
                    gdl_config.set(("extractor",), "user-agent", user_agent)
                    gdl_config.set(("extractor",), "headers", dict(http_headers))
                    gdl_config.set(("output",), "mode", "null")
                    if cookies:
                        cookie_dict = _parse_cookie_dict(cookies)
                        if cookie_dict:
                            gdl_config.set(("extractor",), "cookies", cookie_dict)
                    ext = gdl_extractor.find(clean_url)
                    if ext is not None:
                        try:
                            ext.initialize()
                        except Exception:
                            pass
                        gdl_session = getattr(ext, "session", None)
                finally:
                    _clear_gdl_sensitive_config()

            if gdl_session is None:
                import requests
                owned_session = requests.Session()
                gdl_session = owned_session
                gdl_session.headers.update(http_headers)
                if cookies:
                    gdl_session.cookies.update(_parse_cookie_dict(cookies))

            resp = gdl_session.get(clean_url, headers=http_headers, stream=True, timeout=timeout_sec)
            try:
                code = int(resp.status_code)
                final_url = str(resp.url or clean_url)
                last_final_url = final_url
                raw_ct = (resp.headers.get("content-type") or "").lower()

                if 200 <= code < 300:
                    if raw_ct.startswith(("image/", "video/", "audio/")) or "mpegurl" in raw_ct or "dash" in raw_ct:
                        return json.dumps({
                            "success": True,
                            "status_code": code,
                            "content_type": raw_ct,
                            "final_url": final_url,
                            "body": "",
                            "error": None,
                            "engine": "gallery-dl"
                        })
                    chunks = []
                    total_read = 0
                    for chunk in resp.iter_content(chunk_size=32768):
                        if not chunk:
                            continue
                        remaining = max_bytes - total_read
                        if remaining <= 0:
                            break
                        if len(chunk) > remaining:
                            chunks.append(chunk[:remaining])
                            break
                        chunks.append(chunk)
                        total_read += len(chunk)
                    raw_bytes = b"".join(chunks)
                    charset = getattr(resp, "encoding", None) or "utf-8"
                    try:
                        text = raw_bytes.decode(charset, errors="replace")
                    except Exception:
                        text = raw_bytes.decode("utf-8", errors="replace")
                    return json.dumps({
                        "success": True,
                        "status_code": code,
                        "content_type": raw_ct,
                        "final_url": final_url,
                        "body": text,
                        "error": None,
                        "engine": "gallery-dl"
                    })
                else:
                    last_code = code
                    last_err = f"Server returned HTTP status {code}"
            finally:
                try:
                    resp.close()
                except Exception:
                    pass
        except Exception as e:
            err_str = f"{e.__class__.__name__}: {e}"
            extracted_code = _extract_http_status_from_error(err_str)
            if extracted_code != -1:
                last_code = extracted_code
            last_err = err_str
        finally:
            if owned_session is not None:
                try:
                    owned_session.close()
                except Exception:
                    pass

    return json.dumps({
        "success": False,
        "status_code": last_code,
        "content_type": "",
        "final_url": last_final_url,
        "body": None,
        "error": last_err,
        "engine": ""
    })

def _validate_media_file_payload(file_path):
    """
    Verifies a downloaded file is non-empty and does not contain HTML, Cloudflare challenges,
    JSON error objects, or raw HLS/DASH playlist manifests.
    Returns (is_valid, error_message).
    """
    if not file_path or not os.path.exists(file_path):
        return False, "Downloaded file missing"
    if os.path.getsize(file_path) <= 0:
        return False, "Downloaded file was empty"
    try:
        with open(file_path, "rb") as f:
            raw_prefix = f.read(1024)
    except Exception as e:
        return False, f"Failed to read downloaded file: {e}"

    if (
        raw_prefix.startswith(b"\xff\xd8\xff")
        or raw_prefix.startswith(b"\x89PNG\r\n\x1a\n")
        or raw_prefix.startswith((b"GIF87a", b"GIF89a"))
        or (len(raw_prefix) >= 12 and raw_prefix[:4] == b"RIFF" and raw_prefix[8:12] == b"WEBP")
        or (len(raw_prefix) >= 8 and raw_prefix[4:8] == b"ftyp")
        or raw_prefix.startswith(b"\x1a\x45\xdf\xa3")
        or raw_prefix.startswith(b"BM")
        or raw_prefix.startswith((b"II*\x00", b"MM\x00*"))
        or raw_prefix.startswith(b"fLaC")
        or raw_prefix.startswith(b"OggS")
        or raw_prefix.startswith((b"ID3", b"\xff\xfb", b"\xff\xf3", b"\xff\xf2"))
        or raw_prefix.startswith(b"FLV")
        or (len(raw_prefix) >= 189 and raw_prefix[0] == 0x47 and raw_prefix[188] == 0x47)
    ):
        return True, None

    prefix = raw_prefix.lower()

    if (
        b"<!doctype html" in prefix
        or b"<html" in prefix
        or b"<head" in prefix
        or b"<body" in prefix
        or b"cloudflare" in prefix
        or b"ray id:" in prefix
        or b"just a moment..." in prefix
        or b"ddos protection" in prefix
        or b"challenge-running" in prefix
        or b"403 forbidden" in prefix
        or b"404 not found" in prefix
        or b"access denied" in prefix
        or b"502 bad gateway" in prefix
        or b"503 service" in prefix
    ):
        return False, "Downloaded file contains HTML webpage content instead of media"

    trimmed = prefix.strip()
    if (trimmed.startswith(b"{") or trimmed.startswith(b"[")) and (
        b'"error"' in trimmed
        or b'"message"' in trimmed
        or b'"status"' in trimmed
        or b'"code"' in trimmed
        or b'"forbidden"' in trimmed
        or b'"unauthorized"' in trimmed
        or b'"success":false' in trimmed
    ):
        return False, "Downloaded file contains JSON error response instead of media"

    if b"#extm3u" in prefix or b"<mpd" in prefix or b"urn:mpeg:dash:schema" in prefix:
        return False, "Cannot save streaming playlist text (.m3u8/.mpd) as finished media file"

    return True, None


def _extract_http_status_from_error(err_msg):
    if not err_msg:
        return -1
    m = re.search(r"HTTP\s*(?:Error|Status)?\s*(\d{3})", str(err_msg), re.IGNORECASE)
    if m:
        try:
            return int(m.group(1))
        except Exception:
            pass
    return -1


def _stream_with_gallery_dl_session(session, media_url, target_path, http_headers, progress_callback=None):
    """
    Streams media_url to target_path using a gallery-dl extractor session with HTTP Range
    resumability, byte-level progress callbacks, and HTML/JSON/manifest payload rejection.
    Returns (success, status_code, error_message, retry_after_seconds).
    """
    os.makedirs(os.path.dirname(target_path), exist_ok=True)
    part_path = target_path + ".downloading"
    existing_bytes = os.path.getsize(part_path) if os.path.exists(part_path) else 0

    req_headers = dict(http_headers or {})
    if existing_bytes > 0:
        req_headers["Range"] = f"bytes={existing_bytes}-"

    resp = None
    try:
        resp = session.get(media_url, headers=req_headers, stream=True, timeout=35)
        if resp.status_code == 416 and existing_bytes > 0:
            content_range = resp.headers.get("Content-Range") or resp.headers.get("content-range") or ""
            total_len = None
            if "/" in content_range:
                try:
                    total_len = int(content_range.rsplit("/", 1)[-1].strip())
                except Exception:
                    total_len = None
            resp.close()
            resp = None
            if total_len and total_len > 0 and existing_bytes == total_len and os.path.exists(part_path):
                valid, v_err = _validate_media_file_payload(part_path)
                if valid:
                    os.replace(part_path, target_path)
                    _notify_progress(progress_callback, total_len, total_len, 0)
                    return True, 200, None, None
            if os.path.exists(part_path):
                os.remove(part_path)
            existing_bytes = 0
            req_headers.pop("Range", None)
            resp = session.get(media_url, headers=req_headers, stream=True, timeout=35)

        if resp.status_code not in (200, 206):
            code = int(resp.status_code)
            retry_after = None
            ra_raw = resp.headers.get("Retry-After")
            if ra_raw:
                try:
                    retry_after = max(1, min(300, int(str(ra_raw).strip())))
                except Exception:
                    retry_after = None
            resp.close()
            return False, code, f"Server returned HTTP status {code}", retry_after

        content_type = (resp.headers.get("content-type") or "").lower()
        lower_url = media_url.lower()
        is_hls_manifest = ".m3u8" in lower_url
        if (
            "text/html" in content_type
            or "application/json" in content_type
            or ("text/plain" in content_type and not is_hls_manifest and "playlist" not in lower_url)
        ):
            resp.close()
            if os.path.exists(part_path):
                os.remove(part_path)
            return False, int(resp.status_code), f"Server returned {content_type} webpage or error response instead of media content", None

        is_partial = (resp.status_code == 206 and existing_bytes > 0)
        if not is_partial and existing_bytes > 0:
            existing_bytes = 0

        content_length = 0
        try:
            content_length = int(resp.headers.get("content-length") or 0)
        except Exception:
            content_length = 0

        if is_partial:
            cr = resp.headers.get("Content-Range") or ""
            range_total = None
            if "/" in cr:
                try:
                    range_total = int(cr.rsplit("/", 1)[-1].strip())
                except Exception:
                    range_total = None
            total_bytes = range_total if (range_total and range_total > 0) else ((existing_bytes + content_length) if content_length > 0 else -1)
        else:
            total_bytes = content_length if content_length > 0 else -1

        downloaded = existing_bytes
        last_emit_time = time.time()
        last_emit_bytes = downloaded
        mode_str = "ab" if is_partial else "wb"

        with open(part_path, mode_str) as f:
            for chunk in resp.iter_content(chunk_size=65536):
                if chunk:
                    f.write(chunk)
                    downloaded += len(chunk)
                    now = time.time()
                    if now - last_emit_time >= 0.25:
                        dt = now - last_emit_time
                        speed = int((downloaded - last_emit_bytes) / dt) if dt > 0 else 0
                        last_emit_time = now
                        last_emit_bytes = downloaded
                        _notify_progress(progress_callback, downloaded, total_bytes, speed)

        resp.close()

        if total_bytes > 0 and os.path.exists(part_path) and os.path.getsize(part_path) != total_bytes:
            actual = os.path.getsize(part_path)
            return False, 200, f"Download interrupted or size mismatch ({actual} of {total_bytes} bytes)", None

        valid, v_err = _validate_media_file_payload(part_path)
        if not valid:
            if os.path.exists(part_path):
                os.remove(part_path)
            return False, 200, v_err, None

        os.replace(part_path, target_path)
        final_size = os.path.getsize(target_path)
        _notify_progress(progress_callback, final_size, total_bytes if total_bytes > 0 else final_size, 0)
        return True, 200, None, None
    except Exception as e:
        err_str = f"{e.__class__.__name__}: {e}"
        return False, _extract_http_status_from_error(err_str), err_str, None
    finally:
        if resp is not None:
            try:
                resp.close()
            except Exception:
                pass


def _download_with_gallery_dl(media_url, target_path, http_headers, cookies=None, progress_callback=None):
    """
    Resolves and downloads media through gallery-dl (supporting 280+ site extractors,
    directlink extractor, gallery-dl session cookies/headers, and DownloadJob staging fallback).
    Returns (success, status_code, error_message, retry_after_seconds).
    """
    if not GALLERY_DL_AVAILABLE:
        return False, -1, "gallery-dl is not available", None

    ua = http_headers.get("User-Agent") or "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    candidates = []
    gdl_session = None
    has_extractor = False

    try:
        with _gdl_lock:
            gdl_config.clear()
            try:
                gdl_config.set(("extractor",), "user-agent", ua)
                gdl_config.set(("extractor",), "headers", dict(http_headers))
                gdl_config.set(("output",), "mode", "null")
                if cookies:
                    cookie_dict = _parse_cookie_dict(cookies)
                    if cookie_dict:
                        gdl_config.set(("extractor",), "cookies", cookie_dict)

                ext = gdl_extractor.find(media_url)
                if ext is not None:
                    has_extractor = True
                    gdl_session = getattr(ext, "session", None)
                    cat = getattr(ext, "category", "")
                    if cat == "directlink":
                        # Direct media link matched by gallery-dl DirectlinkExtractor: resolve immediately with ext.session
                        try:
                            ext.initialize()
                        except Exception:
                            pass
                        gdl_session = getattr(ext, "session", None) or gdl_session
                        candidates.append((media_url, {}))
                    else:
                        # Site extractor: resolve canonical media URL + site-specific referer/headers via DataJob
                        try:
                            data_job = gdl_job.DataJob(ext, file=None, resolve=True)
                            data_job.run()
                            gdl_session = getattr(ext, "session", None) or gdl_session
                            for entry in getattr(data_job, "data", []):
                                if not isinstance(entry, (list, tuple)) or len(entry) < 2:
                                    continue
                                resolved_u = None
                                kwdict = {}
                                if len(entry) >= 3 and isinstance(entry[1], str) and (entry[1].startswith("http://") or entry[1].startswith("https://")):
                                    resolved_u = entry[1]
                                    if isinstance(entry[2], dict):
                                        kwdict = entry[2]
                                elif isinstance(entry[1], dict):
                                    kwdict = entry[1]
                                    resolved_u = kwdict.get("url") or kwdict.get("file_url")
                                if resolved_u:
                                    item_hdrs = kwdict.get("_http_headers") if isinstance(kwdict.get("_http_headers"), dict) else {}
                                    candidates.append((resolved_u, item_hdrs))
                        except Exception:
                            pass
                if not candidates:
                    candidates.append((media_url, {}))
            finally:
                _clear_gdl_sensitive_config()
    except Exception as e:
        return False, _extract_http_status_from_error(str(e)), f"gallery-dl init failed: {e}", None

    owned_session = None
    if gdl_session is None:
        # Use gallery-dl's HTTP requests session configured with our headers/cookies
        import requests
        owned_session = requests.Session()
        gdl_session = owned_session
        gdl_session.headers.update(http_headers)
        if cookies:
            gdl_session.cookies.update(_parse_cookie_dict(cookies))

    last_code = -1
    last_err = "gallery-dl download failed"
    last_retry = None

    try:
        for cand_url, extra_item_hdrs in candidates:
            merged_hdrs = dict(http_headers)
            if extra_item_hdrs:
                merged_hdrs.update({str(k): str(v) for k, v in extra_item_hdrs.items()})
            ok, code, err, retry_after = _stream_with_gallery_dl_session(
                gdl_session,
                cand_url,
                target_path,
                merged_hdrs,
                progress_callback=progress_callback,
            )
            if ok:
                return True, 200, None, None
            last_code, last_err, last_retry = code, (err or last_err), retry_after
    finally:
        if owned_session is not None:
            try:
                owned_session.close()
            except Exception:
                pass

    # Fallback inside gallery-dl: DownloadJob into an isolated staging directory for special extractors (e.g., ugoira)
    if has_extractor:
        staging_dir = target_path + ".gdl_stage"
        try:
            if os.path.exists(staging_dir):
                shutil.rmtree(staging_dir, ignore_errors=True)
            os.makedirs(staging_dir, exist_ok=True)
            with _gdl_lock:
                gdl_config.clear()
                try:
                    gdl_config.set(("extractor",), "base-directory", staging_dir)
                    gdl_config.set(("extractor",), "directory", [])
                    gdl_config.set(("extractor",), "skip", False)
                    gdl_config.set(("extractor",), "user-agent", ua)
                    gdl_config.set(("extractor",), "headers", dict(http_headers))
                    gdl_config.set(("downloader",), "retries", 3)
                    gdl_config.set(("downloader",), "timeout", 30.0)
                    gdl_config.set(("downloader",), "part", True)
                    gdl_config.set(("output",), "mode", "null")
                    if cookies:
                        cookie_dict = _parse_cookie_dict(cookies)
                        if cookie_dict:
                            gdl_config.set(("extractor",), "cookies", cookie_dict)
                    dl_job = gdl_job.DownloadJob(media_url)
                    dl_job.run()
                finally:
                    _clear_gdl_sensitive_config()

            downloaded_files = []
            for root_dir, _, files in os.walk(staging_dir):
                for fname in files:
                    if not fname.endswith(".part"):
                        fpath = os.path.join(root_dir, fname)
                        if os.path.getsize(fpath) > 0:
                            downloaded_files.append(fpath)
            if downloaded_files:
                best_file = max(downloaded_files, key=lambda p: os.path.getsize(p))
                valid, v_err = _validate_media_file_payload(best_file)
                if valid:
                    os.makedirs(os.path.dirname(target_path), exist_ok=True)
                    shutil.move(best_file, target_path)
                    size = os.path.getsize(target_path)
                    _notify_progress(progress_callback, size, size, 0)
                    return True, 200, None, None
                last_err = v_err or last_err
        except Exception as e:
            err_str = f"{e.__class__.__name__}: {e}"
            code = _extract_http_status_from_error(err_str)
            if code != -1:
                last_code = code
            last_err = err_str
        finally:
            shutil.rmtree(staging_dir, ignore_errors=True)

    return False, last_code, last_err, last_retry


def _generic_hls_query_extractor_args(media_url):
    """
    Keep signed HLS master-playlist query parameters on every child request.

    Many embedded players put short-lived authorization values on master.m3u8
    but omit them from relative variant, fragment, and AES-key URIs. yt-dlp's
    Generic extractor supports explicit query passthrough for those three
    request types. Empty values mean "reuse the query from the master URL".
    """
    path = str(media_url or "").split("#", 1)[0].split("?", 1)[0].lower()
    if not path.endswith(".m3u8"):
        return {}

    return {
        "extractor_args": {
            "generic": {
                "fragment_query": [""],
                "variant_query": [""],
                "key_query": [""],
            }
        }
    }


def _is_youtube_url(url):
    low = (url or "").lower()
    return any(host in low for host in ("youtube.com/", "youtu.be/", "music.youtube.com/"))


def _merge_extractor_args(base_args, extra_args):
    merged = {}
    if isinstance(base_args, dict):
        for k, v in base_args.items():
            merged[k] = dict(v) if isinstance(v, dict) else v
    if isinstance(extra_args, dict):
        for k, v in extra_args.items():
            if isinstance(v, dict) and isinstance(merged.get(k), dict):
                combined = dict(merged[k])
                combined.update(v)
                merged[k] = combined
            else:
                merged[k] = dict(v) if isinstance(v, dict) else v
    return merged


def _download_with_ytdlp_and_mux(media_url, target_path, http_headers, referer=None, progress_callback=None, max_height=0, audio_only=False):
    """
    Downloads a video/audio/stream with yt-dlp, ensuring audio is always preserved:
    1. Probes available formats for media_url (or referer if media_url is a raw v.redd.it DASH video).
    2. If split DASH video + audio tracks are needed, downloads video_part and audio_part
       and muxes them with AndroidMediaMuxer (or leaves the parts for GalleryDlEngine to mux).
    3. Otherwise downloads a verified pre-muxed format or best available file.
    Returns (success, status_code, error_message, retry_after_seconds).
    """
    if not YTDLP_AVAILABLE:
        return False, -1, "yt-dlp is not available", None

    os.makedirs(os.path.dirname(target_path), exist_ok=True)
    probe_url = referer if ("v.redd.it/" in media_url.lower() and referer and ("reddit.com" in referer.lower() or "redd.it" in referer.lower())) else media_url

    manifest_args = _generic_hls_query_extractor_args(probe_url)
    common_resilient_opts = {
        "nocheckcertificate": True,
        "geo_bypass": True,
        "retries": 5,
        "fragment_retries": 5,
        "hls_prefer_native": True,
        "noplaylist": True,
    }
    probe_opts = {
        "quiet": True,
        "no_warnings": True,
        "skip_download": True,
        "socket_timeout": 25,
        "http_headers": http_headers,
        **common_resilient_opts,
        **manifest_args
    }

    info = None
    active_extra_args = manifest_args
    try:
        with yt_dlp.YoutubeDL(probe_opts) as ydl:
            extracted = ydl.extract_info(probe_url, download=False)
            if extracted:
                entries = extracted.get("entries") or [extracted]
                info = next((e for e in entries if isinstance(e, dict)), None)
    except Exception:
        info = None

    if info is None and _is_youtube_url(probe_url):
        yt_extractor_args = _merge_extractor_args(
            manifest_args.get("extractor_args"),
            {"youtube": {"player_client": ["android_vr", "ios", "tv_embedded", "web"]}}
        )
        yt_probe_opts = {**probe_opts, "extractor_args": yt_extractor_args}
        try:
            with yt_dlp.YoutubeDL(yt_probe_opts) as ydl_yt:
                extracted = ydl_yt.extract_info(probe_url, download=False)
                if extracted:
                    entries = extracted.get("entries") or [extracted]
                    info = next((e for e in entries if isinstance(e, dict)), None)
                    if info is not None:
                        active_extra_args = {"extractor_args": yt_extractor_args}
        except Exception:
            info = None

    formats = (info or {}).get("formats") or []
    try:
        if audio_only:
            a_opts = {
                "outtmpl": target_path.replace("%", "%%"),
                "quiet": True,
                "no_warnings": True,
                "continuedl": True,
                "overwrites": True,
                "format": "bestaudio[ext=m4a]/bestaudio[ext=mp3]/bestaudio/best",
                "socket_timeout": 30,
                "http_headers": http_headers,
                **common_resilient_opts,
                **active_extra_args,
                "progress_hooks": [_make_ydl_progress_hook(progress_callback, 0.0, 1.0)]
            }
            with yt_dlp.YoutubeDL(a_opts) as ydl_a:
                ydl_a.download([probe_url])
            valid, v_err = _validate_media_file_payload(target_path)
            if valid:
                return True, 200, None, None
            if os.path.exists(target_path):
                os.remove(target_path)
            return False, -1, v_err or "yt-dlp audio-only download produced invalid file", None

        if max_height and max_height > 0:
            capped = [f for f in formats if not f.get("height") or int(f.get("height") or 0) <= max_height]
            if capped:
                formats = capped
        mode, primary_fmt, secondary_fmt = _select_best_ytdlp_formats(formats)

        # Case A: Split DASH video + audio tracks (up to 2K/4K/8K MP4 or WebM VP9+Opus, Reddit v.redd.it, YouTube, Reels)
        if mode == "split" and primary_fmt and secondary_fmt:
            video_fmt_id = primary_fmt.get("format_id")
            audio_fmt_id = secondary_fmt.get("format_id")
            is_webm = _is_webm_pair(primary_fmt, secondary_fmt)
            video_part_path = target_path + (".video_part.webm" if is_webm else ".video_part.mp4")
            audio_part_path = target_path + (".audio_part.webm" if is_webm else ".audio_part.m4a")
            try:
                for p in (video_part_path, audio_part_path):
                    if os.path.exists(p):
                        os.remove(p)

                v_fallback = "bestvideo[ext=webm]/bestvideo" if is_webm else "bestvideo[ext=mp4]/bestvideo"
                v_opts = {
                    "outtmpl": video_part_path.replace("%", "%%"),
                    "quiet": True,
                    "no_warnings": True,
                    "continuedl": True,
                    "overwrites": True,
                    "format": f"{video_fmt_id}/{v_fallback}",
                    "socket_timeout": 30,
                    "http_headers": http_headers,
                    **common_resilient_opts,
                    **active_extra_args,
                    "progress_hooks": [_make_ydl_progress_hook(progress_callback, 0.0, 0.78)]
                }
                with yt_dlp.YoutubeDL(v_opts) as ydl_v:
                    ydl_v.download([probe_url])

                a_fallback = "bestaudio[acodec^=opus]/bestaudio[ext=webm]/bestaudio" if is_webm else "bestaudio[ext=m4a]/bestaudio[ext=mp4]/bestaudio"
                a_opts = {
                    "outtmpl": audio_part_path.replace("%", "%%"),
                    "quiet": True,
                    "no_warnings": True,
                    "continuedl": True,
                    "overwrites": True,
                    "format": f"{audio_fmt_id}/{a_fallback}",
                    "socket_timeout": 30,
                    "http_headers": http_headers,
                    **common_resilient_opts,
                    **active_extra_args,
                    "progress_hooks": [_make_ydl_progress_hook(progress_callback, 0.78, 0.20)]
                }
                with yt_dlp.YoutubeDL(a_opts) as ydl_a:
                    ydl_a.download([probe_url])

                if os.path.exists(video_part_path) and os.path.getsize(video_part_path) > 0 and os.path.exists(audio_part_path) and os.path.getsize(audio_part_path) > 0:
                    muxed = _mux_with_android_media_muxer(video_part_path, audio_part_path, target_path)
                    if muxed and os.path.exists(target_path) and os.path.getsize(target_path) > 0:
                        return True, 200, None, None
                    # If running outside Android JVM or if Kotlin side will mux, keep both part files so GalleryDlEngine can mux them
                    if os.path.exists(video_part_path) and os.path.exists(audio_part_path):
                        return True, 200, None, None
            except Exception:
                for p in (video_part_path, audio_part_path):
                    try:
                        if os.path.exists(p):
                            os.remove(p)
                    except Exception:
                        pass

        # Case B: Prefer pre-muxed video+audio, always ending with /b/best fallback so sites with
        # unreported/unknown codecs (HLS, social, generic extractors) never fail with 'Requested format is not available'.
        if mode == "muxed" and primary_fmt and primary_fmt.get("format_id"):
            fmt_spec = f"{primary_fmt['format_id']}/b[vcodec!=none][acodec!=none]/best[vcodec!=none][acodec!=none]/b/best"
        else:
            fmt_spec = "b[vcodec!=none][acodec!=none]/best[vcodec!=none][acodec!=none]/b/best"

        ydl_opts = {
            "outtmpl": target_path.replace("%", "%%"),
            "quiet": True,
            "no_warnings": True,
            "continuedl": True,
            "overwrites": True,
            "format": fmt_spec,
            "socket_timeout": 30,
            "http_headers": http_headers,
            **common_resilient_opts,
            **active_extra_args,
            "progress_hooks": [_make_ydl_progress_hook(progress_callback, 0.0, 1.0)]
        }
        try:
            with yt_dlp.YoutubeDL(ydl_opts) as ydl:
                ydl.download([probe_url])
        except Exception as dl_err:
            if _is_youtube_url(probe_url) and "youtube" not in (ydl_opts.get("extractor_args") or {}):
                yt_dl_opts = {
                    **ydl_opts,
                    "extractor_args": _merge_extractor_args(
                        ydl_opts.get("extractor_args"),
                        {"youtube": {"player_client": ["android_vr", "ios", "tv_embedded", "web"]}}
                    )
                }
                with yt_dlp.YoutubeDL(yt_dl_opts) as ydl_yt:
                    ydl_yt.download([probe_url])
            else:
                raise dl_err

        valid, v_err = _validate_media_file_payload(target_path)
        if valid:
            return True, 200, None, None
        if os.path.exists(target_path):
            os.remove(target_path)
        return False, -1, v_err or "yt-dlp produced empty or invalid file", None
    except Exception as e:
        err_str = f"{e.__class__.__name__}: {e}"
        if os.path.exists(target_path):
            try:
                os.remove(target_path)
            except Exception:
                pass
        return False, _extract_http_status_from_error(err_str), err_str, None


def download_media_file_detailed(media_url, target_path, referer=None, user_agent=None, cookies=None, headers_json=None, progress_callback=None):
    """
    Routes EVERY media download exclusively through yt-dlp and gallery-dl (with zero OkHttp direct download).
    Returns a JSON summary with success, file_path, bytes_downloaded, status_code, error, retry_after_seconds, and engine.
    """
    extra_headers = {}
    max_height = 0
    audio_only = False
    source_engine = ""
    is_video_hint = False
    is_audio_hint = False
    is_stream_hint = False

    if headers_json:
        try:
            parsed = json.loads(headers_json)
            if isinstance(parsed, dict):
                max_height = int(parsed.pop("__max_height", 0) or 0)
                audio_only = bool(parsed.pop("__audio_only", False))
                source_engine = str(parsed.pop("__source_engine", "") or "")
                is_video_hint = bool(parsed.pop("__is_video", False))
                is_audio_hint = bool(parsed.pop("__is_audio", False))
                is_stream_hint = bool(parsed.pop("__is_stream", False))
                extra_headers = {str(k): str(v) for k, v in parsed.items() if not str(k).startswith("__")}
        except Exception:
            pass

    ua = user_agent or "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    http_headers = {"User-Agent": ua}
    if referer:
        http_headers["Referer"] = referer
    if cookies:
        http_headers["Cookie"] = cookies
    http_headers.update(extra_headers)

    lower_url = media_url.lower()
    clean_path = lower_url.split("?")[0].split("#")[0]
    is_stream = is_stream_hint or (".m3u8" in lower_url) or (".mpd" in lower_url)
    host = (urlparse(media_url).hostname or "").lower()
    is_social_host = any(host == h or host.endswith("." + h) for h in SOCIAL_VIDEO_HOSTS)
    is_image_ext = any(clean_path.endswith(ext) for ext in [".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif", ".bmp", ".svg", ".ico"])
    is_av_ext = any(clean_path.endswith(ext) for ext in [".mp4", ".m4v", ".webm", ".mkv", ".mov", ".avi", ".flv", ".3gp", ".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".flac"])
    prefer_ytdlp = (
        is_stream
        or (is_social_host and not is_image_ext)
        or audio_only
        or ("yt-dlp" in source_engine.lower())
        or ((is_video_hint or is_audio_hint or is_av_ext) and not is_image_ext)
    )

    last_code = -1
    last_err = "Download failed"
    last_retry = None
    engine_used = ""

    def _result_json(ok, code, err, retry_after, eng):
        size = os.path.getsize(target_path) if (ok and os.path.exists(target_path)) else 0
        return json.dumps({
            "success": bool(ok),
            "file_path": target_path if ok else None,
            "bytes_downloaded": int(size),
            "status_code": int(code if code is not None else -1),
            "error": err,
            "retry_after_seconds": retry_after,
            "engine": eng
        })

    if prefer_ytdlp:
        if YTDLP_AVAILABLE:
            ok, code, err, retry_after = _download_with_ytdlp_and_mux(
                media_url, target_path, http_headers, referer=referer,
                progress_callback=progress_callback, max_height=max_height, audio_only=audio_only
            )
            if ok:
                return _result_json(True, 200, None, None, "yt-dlp")
            last_code, last_err, last_retry = code, (err or last_err), retry_after

        if GALLERY_DL_AVAILABLE and not is_stream:
            ok, code, err, retry_after = _download_with_gallery_dl(
                media_url, target_path, http_headers, cookies=cookies, progress_callback=progress_callback
            )
            if ok:
                return _result_json(True, 200, None, None, "gallery-dl")
            if code != -1:
                last_code = code
            if err:
                last_err = err
            if retry_after is not None:
                last_retry = retry_after
    else:
        if GALLERY_DL_AVAILABLE:
            ok, code, err, retry_after = _download_with_gallery_dl(
                media_url, target_path, http_headers, cookies=cookies, progress_callback=progress_callback
            )
            if ok:
                return _result_json(True, 200, None, None, "gallery-dl")
            last_code, last_err, last_retry = code, (err or last_err), retry_after

        if YTDLP_AVAILABLE and not is_image_ext:
            ok, code, err, retry_after = _download_with_ytdlp_and_mux(
                media_url, target_path, http_headers, referer=referer,
                progress_callback=progress_callback, max_height=max_height, audio_only=audio_only
            )
            if ok:
                return _result_json(True, 200, None, None, "yt-dlp")
            if code != -1:
                last_code = code
            if err:
                last_err = err
            if retry_after is not None:
                last_retry = retry_after

    # Final fallback: if a direct/captured CDN media_url failed (403/410/expired/unsupported),
    # retry yt-dlp against the source page referer URL so yt-dlp can freshly extract video + audio.
    clean_referer = (referer or "").strip()
    if (
        YTDLP_AVAILABLE
        and not is_image_ext
        and clean_referer.lower().startswith(("http://", "https://"))
        and clean_referer != media_url.strip()
    ):
        ok, code, err, retry_after = _download_with_ytdlp_and_mux(
            clean_referer, target_path, http_headers, referer=clean_referer,
            progress_callback=progress_callback, max_height=max_height, audio_only=audio_only
        )
        if ok:
            return _result_json(True, 200, None, None, "yt-dlp")
        if code != -1:
            last_code = code
        if err:
            last_err = err
        if retry_after is not None:
            last_retry = retry_after

    return _result_json(False, last_code, last_err, last_retry, engine_used)


def download_media_file(media_url, target_path, referer=None, user_agent=None, cookies=None, headers_json=None, progress_callback=None):
    """
    Boolean wrapper around download_media_file_detailed for backwards-compatible callers.
    All downloads run exclusively through yt-dlp and gallery-dl.
    """
    try:
        res_str = download_media_file_detailed(
            media_url=media_url,
            target_path=target_path,
            referer=referer,
            user_agent=user_agent,
            cookies=cookies,
            headers_json=headers_json,
            progress_callback=progress_callback
        )
        res = json.loads(res_str)
        return bool(res.get("success", False))
    except Exception:
        return False
