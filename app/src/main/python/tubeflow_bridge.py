"""TubeFlow <-> yt-dlp bridge.

All functions accept a JSON request string and return a JSON response string:
    {"ok": true, "data": ...}
    {"ok": false, "error": {"code": "...", "message": "..."}}

Cookies and request headers are never printed or logged by this module.
"""

import gzip
import http.cookiejar
import json
import os
import platform
import re
import shutil
import ssl
import subprocess
import threading
import time
import urllib.error
import urllib.request
from concurrent.futures import FIRST_COMPLETED, ThreadPoolExecutor, wait
from urllib.parse import quote_plus, urlsplit, urlunsplit

import yt_dlp

try:
    import certifi
except Exception:  # pragma: no cover - certifi is bundled, but stay safe
    certifi = None


class BridgeError(Exception):
    def __init__(self, code, message):
        super().__init__(message)
        self.code = code
        self.message = message


class _SilentLogger:
    def debug(self, msg):
        pass

    def info(self, msg):
        pass

    def warning(self, msg):
        pass

    def error(self, msg):
        pass


def _ok(data):
    return json.dumps({"ok": True, "data": data}, ensure_ascii=False)


def _err(code, message):
    return json.dumps(
        {"ok": False, "error": {"code": code, "message": message}},
        ensure_ascii=False,
    )


def _sanitize(text):
    text = re.sub(r"\x1b\[[0-9;]*m", "", str(text or ""))
    text = re.sub(
        r"(?i)(cookie|authorization|set-cookie)\s*[:=]\s*[^\r\n]+",
        r"\1: [redacted]",
        text,
    )

    def _strip_query(match):
        parts = urlsplit(match.group(0))
        return urlunsplit((parts.scheme, parts.netloc, parts.path, "", ""))

    text = re.sub(r"https?://[^\s]+", _strip_query, text)
    text = re.sub(r"\s+", " ", text).strip()
    if len(text) > 500:
        text = text[:497] + "..."
    return text


def _classify(exc):
    name = type(exc).__name__
    raw = _sanitize(exc)
    lower = raw.lower()
    if "cookie" in lower or "cookie" in name.lower():
        return "COOKIE_ERROR", "The cookie file could not be loaded: " + raw
    if "sign in" in lower or "login required" in lower or "requires authentication" in lower:
        return "LOGIN_REQUIRED", "Authentication is required for this content. Import valid cookies in Settings."
    if "members-only" in lower or "members only" in lower or "join this channel" in lower:
        return "MEMBERS_ONLY", "This content is restricted to channel members. Valid cookies are required."
    if "private video" in lower or "this video is private" in lower:
        return "PRIVATE_VIDEO", "This video is private and cannot be accessed."
    if "age" in lower and ("restricted" in lower or "confirm" in lower or "sign in" in lower):
        return "AGE_RESTRICTED", "This content is age-restricted. TubeFlow does not bypass access controls."
    if "unsupported url" in lower:
        return "UNSUPPORTED_URL", "That URL is not supported by yt-dlp."
    if "http error 403" in lower or "forbidden" in lower:
        return "ACCESS_DENIED", "The server denied access to this media (HTTP 403)."
    if "http error 429" in lower or "too many requests" in lower:
        return "RATE_LIMITED", "The server is rate limiting requests. Try again later."
    if "video unavailable" in lower or "not available" in lower or "has been removed" in lower:
        return "VIDEO_UNAVAILABLE", "This video is unavailable."
    if "drm" in lower:
        return "DRM_PROTECTED", "This content is DRM protected and cannot be played."
    if "timed out" in lower or "timeout" in lower:
        return "NETWORK_ERROR", "The request timed out. Check your connection and try again."
    if any(k in lower for k in ("name resolution", "failed to resolve", "connection", "network", "unreachable", "temporarily failure")):
        return "NETWORK_ERROR", "A network error occurred while contacting the media service."
    if "requested format" in lower:
        return "FORMAT_UNAVAILABLE", "No playable format is available for the requested selection."
    if "no video formats" in lower or "no formats" in lower:
        return "FORMAT_UNAVAILABLE", "No playable media formats were found."
    msg = raw or name
    return "EXTRACTION_FAILED", "yt-dlp could not extract this content: " + msg


def _api(func):
    def wrapper(params_json):
        try:
            try:
                params = json.loads(params_json) if params_json else {}
            except Exception:
                raise BridgeError("BAD_REQUEST", "Invalid request payload.")
            if not isinstance(params, dict):
                raise BridgeError("BAD_REQUEST", "Request payload must be an object.")
            return _ok(func(params))
        except BridgeError as e:
            return _err(e.code, e.message)
        except Exception as e:  # noqa: BLE001 - conversion to structured error
            code, message = _classify(e)
            return _err(code, message)

    wrapper.__name__ = func.__name__
    return wrapper


def _resolve_js_runtime(value):
    """Return (runtime_name, path, explicit) for a configured JS runtime."""
    if not value or not str(value).strip():
        return None, None, False
    value = str(value).strip()
    name = None
    path = value
    if ":" in value:
        prefix, rest = value.split(":", 1)
        prefix_lower = prefix.strip().lower()
        if prefix_lower in ("node", "deno", "bun", "quickjs", "qjs") and (rest.startswith("/") or rest.startswith("~")):
            name = "quickjs" if prefix_lower == "qjs" else prefix_lower
            path = os.path.expanduser(rest.strip())
    path = os.path.expanduser(path)
    if name is None:
        base = os.path.basename(path).lower()
        if "deno" in base:
            name = "deno"
        elif "node" in base:
            name = "node"
        elif "bun" in base:
            name = "bun"
        elif "qjs" in base or "quickjs" in base:
            name = "quickjs"
    return name, path, True


def _base_opts(params, flat=False):
    opts = {
        "quiet": True,
        "no_warnings": True,
        "noprogress": True,
        "no_color": True,
        "consoletitle": False,
        "skip_download": True,
        "noplaylist": True,
        "socket_timeout": 25,
        "retries": 2,
        "extractor_retries": 2,
        "cachedir": False,
        "logger": _SilentLogger(),
        "js_runtimes": {},
    }
    cookie_file = params.get("cookieFile")
    if cookie_file and os.path.isfile(cookie_file):
        opts["cookiefile"] = cookie_file
    name, path, explicit = _resolve_js_runtime(params.get("jsRuntime"))
    if explicit:
        if not path or not os.path.isfile(path) or not os.access(path, os.X_OK):
            raise BridgeError("JS_RUNTIME_INVALID", "The configured Node.js/Deno JavaScript runtime path is not executable.")
        if not name:
            raise BridgeError("JS_RUNTIME_INVALID", "Could not identify the JavaScript runtime. Use a Node.js or Deno executable.")
        opts["js_runtimes"] = {name: {"path": path}}
    if flat:
        opts["extract_flat"] = "in_playlist"
    return opts


def _as_int(value):
    if value is None or isinstance(value, bool):
        return None
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def _as_float(value):
    if value is None or isinstance(value, bool):
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def _pick_thumbnail(entry):
    thumb = entry.get("thumbnail")
    if isinstance(thumb, str) and thumb:
        return thumb
    thumbs = entry.get("thumbnails") or []
    if isinstance(thumbs, list):
        for t in reversed(thumbs):
            if isinstance(t, dict) and t.get("url"):
                return t["url"]
    return None


def _video_to_dict(entry):
    vid = str(entry.get("id") or "")
    url = entry.get("webpage_url") or entry.get("original_url") or ""
    if not isinstance(url, str) or not url.startswith("http"):
        raw_url = entry.get("url")
        if isinstance(raw_url, str) and raw_url.startswith("http"):
            url = raw_url
        elif vid:
            url = "https://www.youtube.com/watch?v=" + vid
        else:
            url = ""
    thumb = _pick_thumbnail(entry)
    if not thumb and re.fullmatch(r"[A-Za-z0-9_-]{11}", vid or ""):
        thumb = "https://i.ytimg.com/vi/%s/hqdefault.jpg" % vid
    channel_url = entry.get("channel_url") or entry.get("uploader_url")
    if not isinstance(channel_url, str) or not channel_url.startswith("http"):
        channel_url = None
    return {
        "id": vid,
        "title": entry.get("title") or entry.get("fulltitle") or "Untitled",
        "channel": entry.get("channel") or entry.get("uploader") or entry.get("creator"),
        "channelId": entry.get("channel_id"),
        "channelUrl": channel_url,
        "channelAvatarUrl": entry.get("channel_avatar_url") or entry.get("uploader_avatar") or None,
        "channelSubscriberText": entry.get("channel_subscriber_text") or None,
        "channelSubscriberCount": _as_int(entry.get("channel_follower_count")),
        "description": entry.get("description"),
        "durationSeconds": _as_int(entry.get("duration")),
        "viewCount": _as_int(entry.get("view_count")),
        "likeCount": _as_int(entry.get("like_count")),
        "commentCount": _as_int(entry.get("comment_count")),
        "uploadDate": entry.get("upload_date"),
        "thumbnailUrl": thumb,
        "webpageUrl": url,
        "isLive": bool(entry.get("is_live")),
        "playlistId": entry.get("playlist_id"),
        "playlistIndex": _as_int(entry.get("playlist_index")),
    }


_CHANNEL_META_CACHE = {}
_CHANNEL_META_LOCK = threading.Lock()


def _channel_meta_key(channel_id, channel_url):
    cid = str(channel_id or "").strip()
    if cid:
        return "id:" + cid
    curl = str(channel_url or "").strip()
    if curl:
        parts = urlsplit(curl)
        return "url:" + urlunsplit((parts.scheme, parts.netloc, parts.path.rstrip("/"), "", ""))
    return ""


def _fetch_channel_meta(channel_id, channel_url, timeout=8):
    key = _channel_meta_key(channel_id, channel_url)
    if not key:
        return None
    with _CHANNEL_META_LOCK:
        if key in _CHANNEL_META_CACHE:
            return _CHANNEL_META_CACHE[key]
    cid = str(channel_id or "").strip()
    curl = str(channel_url or "").strip()
    target = curl if curl.startswith("http") else (
        "https://www.youtube.com/channel/" + cid if cid else ""
    )
    meta = None
    if target:
        try:
            html = _http_get_text(target, timeout=timeout)
            parsed = _parse_channel_page(html, target)
            meta = {
                "title": parsed.get("title"),
                "avatarUrl": parsed.get("avatarUrl"),
                "subscriberText": parsed.get("subscriberText"),
                "subscriberCount": parsed.get("subscriberCount"),
                "handle": parsed.get("handle"),
                "id": parsed.get("id") or cid or None,
                "channelUrl": parsed.get("channelUrl") or target,
            }
        except Exception:
            meta = None
    with _CHANNEL_META_LOCK:
        _CHANNEL_META_CACHE[key] = meta
        if meta and meta.get("id"):
            _CHANNEL_META_CACHE["id:" + str(meta["id"])] = meta
        if meta and meta.get("channelUrl"):
            url_key = _channel_meta_key(None, meta.get("channelUrl"))
            if url_key:
                _CHANNEL_META_CACHE[url_key] = meta
    return meta


def _enrich_channels(videos, shared_meta=None, timeout=8):
    """Attach channel avatar and subscriber info to video dicts (cached per process)."""
    if not isinstance(videos, list):
        return videos
    if shared_meta:
        for v in videos:
            if not isinstance(v, dict):
                continue
            if shared_meta.get("avatarUrl"):
                v["channelAvatarUrl"] = shared_meta.get("avatarUrl")
            if shared_meta.get("subscriberText") or shared_meta.get("subscriberCount") is not None:
                v["channelSubscriberText"] = shared_meta.get("subscriberText")
                v["channelSubscriberCount"] = shared_meta.get("subscriberCount")
            if not v.get("channel") and shared_meta.get("title"):
                v["channel"] = shared_meta.get("title")
        return videos
    pending = []
    seen = set()
    for v in videos:
        if not isinstance(v, dict):
            continue
        key = _channel_meta_key(v.get("channelId"), v.get("channelUrl"))
        if not key or key in seen:
            continue
        with _CHANNEL_META_LOCK:
            cached = key in _CHANNEL_META_CACHE
        if cached:
            continue
        seen.add(key)
        pending.append((v.get("channelId"), v.get("channelUrl")))
    if pending:
        with ThreadPoolExecutor(max_workers=8) as pool:
            list(pool.map(lambda pair: _fetch_channel_meta(pair[0], pair[1], timeout), pending))
    for v in videos:
        if not isinstance(v, dict):
            continue
        meta = _fetch_channel_meta(v.get("channelId"), v.get("channelUrl"), timeout)
        if not meta:
            continue
        if meta.get("avatarUrl"):
            v["channelAvatarUrl"] = meta.get("avatarUrl")
        if meta.get("subscriberText") or meta.get("subscriberCount") is not None:
            v["channelSubscriberText"] = meta.get("subscriberText")
            v["channelSubscriberCount"] = meta.get("subscriberCount")
        if not v.get("channel") and meta.get("title"):
            v["channel"] = meta.get("title")
    return videos


def _source_protocol(raw_protocol, url):
    proto = (raw_protocol or "").lower()
    if proto in ("https", "http", "http_dash_segments"):
        if proto == "http_dash_segments":
            return "UNKNOWN"
        return "PROGRESSIVE"
    if proto.startswith("m3u8"):
        return "HLS"
    if "dash" in proto or (isinstance(url, str) and ".mpd" in url.split("?")[0].lower()):
        return "DASH"
    if isinstance(url, str) and ".m3u8" in url.split("?")[0].lower():
        return "HLS"
    if isinstance(url, str) and ".mpd" in url.split("?")[0].lower():
        return "DASH"
    return "UNKNOWN"


def _mime_for(protocol, kind, container):
    if protocol == "HLS":
        return "application/x-mpegURL"
    if protocol == "DASH":
        return "application/dash+xml"
    ext = (container or "").lower()
    if kind == "AUDIO_ONLY":
        if ext in ("webm", "weba"):
            return "audio/webm"
        if ext in ("mp4", "m4a"):
            return "audio/mp4"
        return "audio/mp4"
    if ext == "webm":
        return "video/webm"
    if ext in ("mp4", "m4v", "mov"):
        return "video/mp4"
    return "video/mp4"


def _safe_headers(headers):
    if not isinstance(headers, dict):
        return {}
    allowed = {
        "User-Agent",
        "Referer",
        "Accept",
        "Accept-Language",
        "Origin",
        "Cookie",
    }
    out = {}
    for k, v in headers.items():
        if not isinstance(k, str) or not isinstance(v, str):
            continue
        for allowed_key in allowed:
            if k.lower() == allowed_key.lower():
                out[allowed_key] = v
                break
    return out


def _source_to_dict(fmt):
    if not isinstance(fmt, dict):
        return None
    url = fmt.get("url")
    if not isinstance(url, str) or not url:
        manifest_url = fmt.get("manifest_url")
        if isinstance(manifest_url, str) and manifest_url:
            url = manifest_url
        else:
            return None
    ext = (fmt.get("ext") or "").lower()
    if ext == "mhtml" or "storyboard" in (str(fmt.get("format_note") or "").lower()):
        return None
    vcodec = fmt.get("vcodec")
    acodec = fmt.get("acodec")
    height = _as_int(fmt.get("height"))
    width = _as_int(fmt.get("width"))
    resolution = str(fmt.get("resolution") or "").lower()
    if vcodec == "none" and "audio only" in resolution:
        kind = "AUDIO_ONLY"
    elif vcodec == "none":
        kind = "AUDIO_ONLY"
    elif acodec == "none":
        kind = "VIDEO_ONLY"
    elif vcodec and acodec:
        kind = "MUXED"
    elif vcodec and not acodec:
        kind = "VIDEO_ONLY"
    elif acodec and not vcodec:
        kind = "AUDIO_ONLY"
    elif (height or width) and str(fmt.get("protocol") or "") not in ("mhtml",):
        kind = "MUXED"
    else:
        return None
    if "audio only" in resolution:
        kind = "AUDIO_ONLY"
    protocol = _source_protocol(fmt.get("protocol"), url)
    if protocol == "UNKNOWN" and kind == "AUDIO_ONLY" and "audio only" not in resolution:
        # HLS manifests from yt-dlp can omit acodec; they still declare m3u8 internally.
        if fmt.get("protocol") and "m3u8" in str(fmt.get("protocol")).lower():
            protocol = "HLS"
    if protocol == "UNKNOWN":
        # Keep progressive URLs usable even when yt-dlp's protocol label is unusual.
        if isinstance(url, str) and url.startswith("http"):
            protocol = "PROGRESSIVE"
    drm = bool(fmt.get("has_drm"))
    return {
        "id": str(fmt.get("format_id") or ""),
        "url": url,
        "protocol": protocol,
        "mimeType": _mime_for(protocol, kind, ext),
        "container": ext or None,
        "kind": kind,
        "videoCodec": None if vcodec in (None, "none") else str(vcodec),
        "audioCodec": None if acodec in (None, "none") else str(acodec),
        "width": width,
        "height": height,
        "fps": _as_float(fmt.get("fps")),
        "totalBitrateKbps": _as_float(fmt.get("tbr")),
        "audioBitrateKbps": _as_float(fmt.get("abr")),
        "videoBitrateKbps": _as_float(fmt.get("vbr")),
        "fileSizeBytes": _as_int(fmt.get("filesize") or fmt.get("filesize_approx")),
        "formatNote": fmt.get("format_note"),
        "language": fmt.get("language"),
        "audioChannels": _as_int(fmt.get("audio_channels")),
        "headers": _safe_headers(fmt.get("http_headers")),
        "drmProtected": drm,
    }


def _dedupe_sources(sources):
    seen = set()
    out = []
    for s in sources:
        if not s:
            continue
        key = (s["url"], s["kind"], s.get("height"), s.get("audioCodec"), s.get("id"))
        if key in seen:
            continue
        seen.add(key)
        out.append(s)
    return out


def _normalize_url(url):
    url = (url or "").strip()
    if not url:
        raise BridgeError("BAD_REQUEST", "A URL is required.")
    if re.fullmatch(r"[A-Za-z0-9_-]{11}", url):
        return "https://www.youtube.com/watch?v=" + url
    return url


SEARCH_MAX_RESULTS = 250


@_api
def search(params):
    query = str(params.get("query") or "").strip()
    if not query:
        raise BridgeError("BAD_REQUEST", "A search query is required.")
    limit = max(1, min(_as_int(params.get("limit")) or 20, 100))
    offset = max(0, _as_int(params.get("offset")) or 0)
    total = min(offset + limit, SEARCH_MAX_RESULTS)
    if offset >= total:
        return {"query": query, "offset": offset, "hasMore": False, "videos": []}
    opts = _base_opts(params, flat=True)
    opts["playlistend"] = total
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info("ytsearch%d:%s" % (total, query), download=False)
    entries = (info or {}).get("entries") or []
    page = entries[offset:offset + limit]
    videos = []
    seen = set()
    for entry in page:
        if not entry:
            continue
        v = _video_to_dict(entry)
        if not v["id"] and not v["webpageUrl"]:
            continue
        if v["id"] in seen:
            continue
        seen.add(v["id"])
        videos.append(v)
    return {
        "query": query,
        "offset": offset,
        "hasMore": len(videos) >= limit and offset + limit < SEARCH_MAX_RESULTS,
        "videos": videos,
    }


_SHORTS_FILTER = "EgIYAQ%3D%3D"
_SHORTS_FALLBACK_TERMS = [
    "trending", "viral", "shorts", "diy", "baby", "drawing",
    "cute animals", "cooking", "dog", "cat", "car", "funny video",
    "art", "travel", "kids", "craft", "prank", "satisfying", "comedy", "asmr",
]


def _fetch_shorts_for_term(term, params, per_term):
    """Search YouTube's Shorts-filtered results and return only genuine Shorts."""
    query = term if "short" in term.lower() else term + " shorts"
    url = "https://www.youtube.com/results?search_query=%s&sp=%s" % (
        quote_plus(query), _SHORTS_FILTER)
    opts = _base_opts(params, flat=True)
    opts["playlistend"] = per_term
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(url, download=False)
    out = []
    for entry in (info or {}).get("entries") or []:
        if not isinstance(entry, dict):
            continue
        raw_url = str(entry.get("url") or entry.get("webpage_url") or "")
        vid = str(entry.get("id") or "")
        if not re.fullmatch(r"[A-Za-z0-9_-]{11}", vid):
            match = re.search(r"/shorts/([A-Za-z0-9_-]{11})", raw_url)
            vid = match.group(1) if match else ""
        if not re.fullmatch(r"[A-Za-z0-9_-]{11}", vid):
            continue
        # Only accept results that YouTube returned as a real Shorts URL.
        if "/shorts/" not in raw_url and "/shorts/" not in str(entry.get("webpage_url") or ""):
            continue
        if not entry.get("id"):
            entry = dict(entry)
            entry["id"] = vid
        v = _video_to_dict(entry)
        v["id"] = vid
        v["webpageUrl"] = "https://www.youtube.com/shorts/" + vid
        if not v.get("thumbnailUrl"):
            v["thumbnailUrl"] = "https://i.ytimg.com/vi/%s/hqdefault.jpg" % vid
        if v.get("isLive"):
            continue
        dur = v.get("durationSeconds")
        if dur is not None and dur > 190:
            continue
        out.append(v)
    return out


@_api
def shorts(params):
    limit = max(1, min(_as_int(params.get("limit")) or 12, 40))
    raw_queries = params.get("queries") or []
    if isinstance(raw_queries, str):
        raw_queries = [raw_queries]
    queries = []
    if isinstance(raw_queries, list):
        for q in raw_queries:
            if isinstance(q, str) and q.strip():
                queries.append(q.strip()[:100])

    # Respect the user's interest signals first, then top up with broad Shorts topics
    # so the vertical feed always has real Shorts to swipe through.
    raw_terms = list(queries[:4]) + list(_SHORTS_FALLBACK_TERMS)
    user_terms = set(q.lower() for q in queries[:4])
    terms = []
    seen_terms = set()
    for term in raw_terms:
        key = term.lower()
        if key not in seen_terms:
            seen_terms.add(key)
            terms.append(term)

    per_term = min(max(limit * 2, 20), 50)
    user_collected = []
    fallback_collected = []
    seen_ids = set()
    last_error = None

    def fetch(term):
        try:
            return _fetch_shorts_for_term(term, params, per_term), None
        except Exception as exc:  # one failed query should not kill the feed
            return [], exc

    iterator = iter(terms)
    with ThreadPoolExecutor(max_workers=6) as pool:
        pending = {}

        def submit(term):
            pending[pool.submit(fetch, term)] = term

        # Submit up to 6 terms first; all user interest terms fit in this batch.
        for _ in range(6):
            try:
                submit(next(iterator))
            except StopIteration:
                break

        while pending:
            done, _ = wait(list(pending.keys()), return_when=FIRST_COMPLETED)
            for future in done:
                term = pending.pop(future, "")
                try:
                    videos, error = future.result()
                except Exception as exc:
                    videos, error = [], exc
                if error is not None:
                    last_error = error
                    continue
                bucket = user_collected if term.lower() in user_terms else fallback_collected
                for video in videos:
                    vid = video.get("id") or ""
                    if not vid or vid in seen_ids:
                        continue
                    seen_ids.add(vid)
                    bucket.append(video)

            user_pending = any(t.lower() in user_terms for t in pending.values())
            if user_pending:
                continue
            if len(user_collected) + len(fallback_collected) >= limit:
                break
            while len(pending) < 6:
                try:
                    submit(next(iterator))
                except StopIteration:
                    break

    collected = (user_collected + fallback_collected)
    # Dedupe again in case a user term and fallback term overlapped while merging.
    final = []
    final_ids = set()
    for video in collected:
        vid = video.get("id") or ""
        if not vid or vid in final_ids:
            continue
        final_ids.add(vid)
        final.append(video)
        if len(final) >= limit:
            break
    if not final and last_error is not None:
        raise last_error
    return {"videos": final}


@_api
def related(params):
    raw = str(params.get("videoId") or params.get("url") or "").strip()
    if not raw:
        raise BridgeError("BAD_REQUEST", "A video id is required.")
    match = re.search(
        r"(?:v=|youtu\.be/|youtube\.com/shorts/|youtube\.com/embed/)([A-Za-z0-9_-]{11})",
        raw,
    )
    video_id = match.group(1) if match else raw
    if not re.fullmatch(r"[A-Za-z0-9_-]{11}", video_id):
        raise BridgeError("BAD_REQUEST", "A valid YouTube video id is required.")
    limit = max(1, min(_as_int(params.get("limit")) or 20, 60))
    offset = max(0, _as_int(params.get("offset")) or 0)
    opts = _base_opts(params, flat=True)
    opts["noplaylist"] = False
    # Playlist position 1 of the Mix is the seed video itself; related videos start at 2.
    opts["playliststart"] = offset + 2
    opts["playlistend"] = offset + limit + 1
    url = "https://www.youtube.com/watch?v=%s&list=RD%s" % (video_id, video_id)
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(url, download=False)
    entries = (info or {}).get("entries") or []
    if not entries and info and info.get("id") and offset == 0:
        entries = [info]
    videos = []
    seen = set()
    for entry in entries:
        if not entry:
            continue
        v = _video_to_dict(entry)
        vid = v.get("id") or ""
        if not vid or vid in seen or vid == video_id:
            continue
        if not v.get("webpageUrl"):
            continue
        seen.add(vid)
        videos.append(v)
        if len(videos) >= limit:
            break
    return {"videoId": video_id, "offset": offset, "videos": videos}


# ---- Channel page -----------------------------------------------------------

_CHANNEL_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
)


def _http_get_text(url, timeout=20):
    req = urllib.request.Request(
        url,
        headers={
            "User-Agent": _CHANNEL_UA,
            "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language": "en-US,en;q=0.9",
        },
    )
    ctx = None
    if certifi is not None:
        try:
            ctx = ssl.create_default_context(cafile=certifi.where())
        except Exception:
            ctx = None
    try:
        resp = urllib.request.urlopen(req, timeout=timeout, context=ctx) if ctx is not None else urllib.request.urlopen(req, timeout=timeout)
    except TypeError:
        # Older urllib on some builds does not accept context for non-HTTPS URLs.
        resp = urllib.request.urlopen(req, timeout=timeout)
    with resp:
        raw = resp.read()
        if (resp.headers.get("Content-Encoding") or "").lower() == "gzip":
            raw = gzip.decompress(raw)
        return raw.decode("utf-8", "replace")


def _find_key(obj, key):
    """Depth-first search for the first dict value stored under `key`."""
    stack = [obj]
    while stack:
        current = stack.pop()
        if isinstance(current, dict):
            if key in current and isinstance(current[key], dict):
                return current[key]
            stack.extend(reversed(list(current.values())))
        elif isinstance(current, list):
            stack.extend(reversed(current))
    return None


def _parse_compact_number(text):
    if not text:
        return None
    lowered = str(text).lower().replace(",", ".")
    match = re.search(r"(\d+(?:\.\d+)?)\s*(thousand|million|billion|k|m|b)\b", lowered)
    if match:
        units = {
            "k": 1_000, "thousand": 1_000,
            "m": 1_000_000, "million": 1_000_000,
            "b": 1_000_000_000, "billion": 1_000_000_000,
        }
        try:
            return int(float(match.group(1)) * units[match.group(2)])
        except (TypeError, ValueError):
            return None
    match = re.search(r"(\d[\d\s.,]*)", str(text))
    if match:
        digits = re.sub(r"[^\d]", "", match.group(1))
        try:
            return int(digits) if digits else None
        except ValueError:
            return None
    return None


def _parse_channel_page(html, fallback_url):
    data = None
    match = re.search(r"var ytInitialData\s*=\s*(\{.*?\});</script>", html, re.S)
    if not match:
        match = re.search(r'window\["ytInitialData"\]\s*=\s*(\{.*?\});', html, re.S)
    if match:
        try:
            data = json.loads(match.group(1))
        except Exception:
            data = None
    result = {
        "id": None,
        "title": None,
        "handle": None,
        "description": None,
        "subscriberCount": None,
        "subscriberText": None,
        "videoCount": None,
        "avatarUrl": None,
        "bannerUrl": None,
        "channelUrl": None,
    }
    if not isinstance(data, dict):
        return result
    cmr = _find_key(data, "channelMetadataRenderer") or {}
    ph = _find_key(data, "pageHeaderViewModel") or {}
    c4 = _find_key(data, "c4TabbedHeaderRenderer") or {}

    result["id"] = cmr.get("externalId") or (c4.get("channelId") if isinstance(c4, dict) else None)
    title = ""
    if isinstance(ph, dict):
        title = (((ph.get("title") or {}).get("dynamicTextViewModel") or {}).get("text") or {}).get("content") or ""
    if not title:
        title = cmr.get("title") or (c4.get("title") if isinstance(c4, dict) else None) or ""
    result["title"] = title or None
    result["description"] = cmr.get("description") or None
    if not result["description"] and isinstance(ph, dict):
        desc = ((ph.get("description") or {}).get("descriptionPreviewViewModel") or {}).get("description") or {}
        result["description"] = desc.get("content") or None

    avatar = cmr.get("avatar") or {}
    thumbs = avatar.get("thumbnails") if isinstance(avatar, dict) else None
    if isinstance(thumbs, list) and thumbs:
        result["avatarUrl"] = thumbs[-1].get("url")
    if not result["avatarUrl"] and isinstance(ph, dict):
        image = _find_key(ph.get("image") or {}, "image")
        if isinstance(image, dict):
            sources = image.get("sources") or []
            if sources:
                result["avatarUrl"] = sources[-1].get("url")

    handle = None
    subscriber_text = None
    video_count = None
    if isinstance(ph, dict):
        cvm = _find_key(ph, "contentMetadataViewModel") or {}
        rows = cvm.get("metadataRows") if isinstance(cvm, dict) else None
        for row in (rows or []):
            for part in (row.get("metadataParts") or []):
                text_obj = part.get("text") or {}
                if not isinstance(text_obj, dict):
                    continue
                content = str(text_obj.get("content") or "").strip()
                label = str(
                    part.get("accessibilityLabel") or text_obj.get("accessibilityLabel") or ""
                ).strip()
                if content.startswith("@") and handle is None:
                    handle = content.split()[0]
                for candidate in (label, content):
                    if not candidate:
                        continue
                    lower = candidate.lower()
                    if "subscriber" in lower and subscriber_text is None:
                        part_text = candidate.split(",")[0].strip()
                        subscriber_text = part_text
                    if video_count is None and "video" in lower:
                        m = re.search(r"([\d][\d.,]*\s*(?:K|M|B)?)\s+videos?", candidate, re.I)
                        if m:
                            video_count = _parse_compact_number(m.group(1))
    if isinstance(c4, dict):
        if not handle:
            sub_text = c4.get("subscriberCountText") or {}
            if isinstance(sub_text, dict):
                subscriber_text = subscriber_text or sub_text.get("simpleText")
            vc_text = c4.get("videosCountText") or {}
            if isinstance(vc_text, dict) and video_count is None:
                runs = (vc_text.get("runs") or [])
                if runs:
                    video_count = _parse_compact_number(runs[0].get("text"))
    vanity = cmr.get("vanityChannelUrl")
    if isinstance(vanity, str) and vanity.startswith("http"):
        vanity = re.sub(r"^http://", "https://", vanity)
        result["handle"] = handle or vanity.rstrip("/").split("/")[-1]
        result["channelUrl"] = vanity
    else:
        result["handle"] = handle
    if not result["channelUrl"] and result["id"]:
        result["channelUrl"] = "https://www.youtube.com/channel/" + result["id"]
    if not result["channelUrl"]:
        result["channelUrl"] = fallback_url
    if result["handle"] is None and isinstance(vanity, str):
        result["handle"] = vanity.rstrip("/").split("/")[-1]

    result["subscriberText"] = subscriber_text
    if subscriber_text:
        result["subscriberCount"] = 0 if "no subscriber" in subscriber_text.lower() else _parse_compact_number(subscriber_text)
    result["videoCount"] = video_count
    return result


def _resolve_channel_url(params):
    channel_id = str(params.get("channelId") or "").strip()
    channel_url = str(params.get("channelUrl") or params.get("url") or "").strip()
    channel_name = str(params.get("channelName") or "").strip()
    handle = str(params.get("handle") or "").strip()
    if channel_url.startswith("http"):
        parts = urlsplit(channel_url)
        return urlunsplit((parts.scheme, parts.netloc, parts.path, "", ""))
    if channel_id:
        if channel_id.startswith("@"):
            return "https://www.youtube.com/" + channel_id
        return "https://www.youtube.com/channel/" + channel_id
    if handle:
        return "https://www.youtube.com/" + (handle if handle.startswith("@") else "@" + handle)
    if channel_name:
        # Last-resort lookup: resolve the channel id from a real YouTube search result.
        opts = _base_opts(params, flat=True)
        opts["playlistend"] = 3
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info("ytsearch3:%s" % channel_name, download=False)
        for entry in (info or {}).get("entries") or []:
            if not entry:
                continue
            cid = entry.get("channel_id")
            curl = entry.get("channel_url") or entry.get("uploader_url")
            if cid:
                return "https://www.youtube.com/channel/" + str(cid)
            if isinstance(curl, str) and curl.startswith("http"):
                return curl
        raise BridgeError("CHANNEL_NOT_FOUND", "Could not find that channel on YouTube.")
    raise BridgeError("BAD_REQUEST", "A channel id, URL or name is required.")


@_api
def channel(params):
    offset = max(0, _as_int(params.get("offset")) or 0)
    limit = max(1, min(_as_int(params.get("limit")) or 24, 60))
    target_url = _resolve_channel_url(params)

    info = {
        "id": None, "title": None, "handle": None, "description": None,
        "subscriberCount": None, "subscriberText": None, "videoCount": None,
        "avatarUrl": None, "bannerUrl": None, "channelUrl": target_url,
    }
    base_url = target_url
    html_ok = False
    try:
        html = _http_get_text(target_url, timeout=20)
        parsed = _parse_channel_page(html, target_url)
        for key, value in parsed.items():
            if value is not None:
                info[key] = value
        if parsed.get("id"):
            base_url = "https://www.youtube.com/channel/" + parsed["id"]
        html_ok = True
    except Exception:
        html_ok = False

    videos_url = base_url.rstrip("/")
    if not re.search(r"/(videos|shorts|streams)$", videos_url):
        videos_url += "/videos"
    opts = _base_opts(params, flat=True)
    opts["noplaylist"] = False
    opts["playliststart"] = offset + 1
    opts["playlistend"] = offset + limit
    with yt_dlp.YoutubeDL(opts) as ydl:
        listing = ydl.extract_info(videos_url, download=False)

    if not isinstance(listing, dict):
        raise BridgeError("CHANNEL_UNAVAILABLE", "yt-dlp returned no information for this channel.")
    # yt-dlp still gives us enough metadata to show a useful channel header when the HTML
    # page could not be fetched or some fields were missing from it.
    fallback_title = listing.get("channel") or listing.get("uploader") or listing.get("title") or ""
    if isinstance(fallback_title, str) and fallback_title.endswith(" - Videos"):
        fallback_title = fallback_title[:-len(" - Videos")]
    info["title"] = info["title"] or fallback_title or None
    info["id"] = info["id"] or listing.get("channel_id") or listing.get("id")
    info["description"] = info["description"] or listing.get("description")
    info["channelUrl"] = info["channelUrl"] or (
        "https://www.youtube.com/channel/" + str(info["id"]) if info.get("id") else base_url
    )
    if not info.get("avatarUrl"):
        thumbs = listing.get("thumbnails") or []
        if isinstance(thumbs, list):
            for thumb in thumbs:
                if isinstance(thumb, dict) and thumb.get("url"):
                    info["avatarUrl"] = thumb.get("url")
                    break
    if not info.get("handle"):
        uploader_id = listing.get("uploader_id") or listing.get("channel_id")
        if isinstance(uploader_id, str) and uploader_id.startswith("@"):
            info["handle"] = uploader_id
    if info.get("subscriberCount") is None:
        info["subscriberCount"] = _as_int(listing.get("channel_follower_count"))

    entries = listing.get("entries") or []
    raw_entries = [e for e in entries if isinstance(e, dict)]
    videos = []
    seen = set()
    for entry in raw_entries:
        v = _video_to_dict(entry)
        vid = v.get("id") or ""
        if not vid or vid in seen:
            continue
        seen.add(vid)
        videos.append(v)
    _enrich_channels(videos, shared_meta={
        "title": info.get("title"),
        "avatarUrl": info.get("avatarUrl"),
        "subscriberText": info.get("subscriberText"),
        "subscriberCount": info.get("subscriberCount"),
    })
    next_offset = offset + len(raw_entries)
    has_more = len(raw_entries) >= limit
    info.update({
        "videos": videos,
        "offset": offset,
        "nextOffset": next_offset,
        "hasMore": has_more,
    })
    return info


@_api
def get_video(params):
    url = _normalize_url(params.get("url"))
    opts = _base_opts(params)
    opts["noplaylist"] = True
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(url, download=False)
    if not info:
        raise BridgeError("EXTRACTION_FAILED", "yt-dlp returned no information for this URL.")
    if info.get("_type") == "playlist":
        entries = [e for e in (info.get("entries") or []) if e]
        if not entries:
            raise BridgeError("EMPTY_PLAYLIST", "The playlist contains no videos.")
        info = entries[0]
    video = _video_to_dict(info)
    try:
        _enrich_channels([video], timeout=4)
    except Exception:
        pass
    raw_formats = info.get("formats") or []
    if not raw_formats and info.get("url"):
        raw_formats = [info]
    sources = _dedupe_sources([_source_to_dict(f) for f in raw_formats])
    if not sources:
        if any(isinstance(f, dict) and f.get("has_drm") for f in raw_formats):
            raise BridgeError("DRM_PROTECTED", "This content is DRM protected and cannot be played.")
        raise BridgeError("FORMAT_UNAVAILABLE", "No playable media formats were found for this video.")
    return {"video": video, "sources": sources}


@_api
def comments(params):
    raw = str(params.get("url") or params.get("videoId") or "").strip()
    match = re.search(
        r"(?:v=|youtu\.be/|youtube\.com/shorts/|youtube\.com/embed/)([A-Za-z0-9_-]{11})",
        raw,
    )
    video_id = match.group(1) if match else (raw if re.fullmatch(r"[A-Za-z0-9_-]{11}", raw) else "")
    if not video_id:
        raise BridgeError("BAD_REQUEST", "A valid YouTube video id is required.")
    limit = max(1, min(_as_int(params.get("limit")) or 20, 40))
    opts = _base_opts(params)
    opts["noplaylist"] = True
    opts["getcomments"] = True
    opts["extractor_args"] = {
        "youtube": {
            "max_comments": [str(limit), str(limit), "3", "2", "2"],
            "comment_sort": ["top"],
        }
    }
    url = "https://www.youtube.com/watch?v=" + video_id
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(url, download=False)
    if not info:
        raise BridgeError("EXTRACTION_FAILED", "yt-dlp returned no information for these comments.")
    out = []
    seen = set()
    for c in info.get("comments") or []:
        if not isinstance(c, dict):
            continue
        text = c.get("text")
        text = text.strip() if isinstance(text, str) else ""
        author = c.get("author")
        author = str(author).strip() if author else "Unknown"
        if not text and not author:
            continue
        cid = str(c.get("id") or "")
        key = cid or (author + "|" + text[:80])
        if key in seen:
            continue
        seen.add(key)
        parent = c.get("parent")
        out.append({
            "id": cid,
            "author": author,
            "text": text,
            "likeCount": _as_int(c.get("like_count")),
            "publishedTime": c.get("relative_time") or None,
            "isReply": bool(parent and parent != "root"),
            "isUploader": bool(c.get("author_is_uploader")),
            "isPinned": bool(c.get("is_pinned")),
        })
        if len(out) >= limit:
            break
    return {"videoId": video_id, "comments": out}


@_api
def get_playlist(params):
    url = _normalize_url(params.get("url"))
    opts = _base_opts(params, flat=True)
    opts["noplaylist"] = False
    opts["playlistend"] = 100
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(url, download=False)
    if not info:
        raise BridgeError("EXTRACTION_FAILED", "yt-dlp returned no information for this URL.")
    if info.get("_type") != "playlist":
        v = _video_to_dict(info)
        return {
            "id": v.get("playlistId"),
            "title": v.get("title") or "Video",
            "uploader": v.get("channel"),
            "description": v.get("description"),
            "thumbnailUrl": v.get("thumbnailUrl"),
            "webpageUrl": v.get("webpageUrl") or url,
            "videoCount": 1,
            "entries": [v],
        }
    entries = []
    for e in info.get("entries") or []:
        if not e:
            continue
        entries.append(_video_to_dict(e))
    if not entries:
        raise BridgeError("EMPTY_PLAYLIST", "The playlist contains no videos.")
    thumb = None
    for e in entries:
        if e.get("thumbnailUrl"):
            thumb = e["thumbnailUrl"]
            break
    count = _as_int(info.get("playlist_count"))
    return {
        "id": None if info.get("id") is None else str(info.get("id")),
        "title": info.get("title") or "Playlist",
        "uploader": info.get("uploader") or info.get("channel"),
        "description": info.get("description"),
        "thumbnailUrl": thumb,
        "webpageUrl": info.get("webpage_url") or url,
        "videoCount": count if count is not None else len(entries),
        "entries": entries,
    }


@_api
def validate_cookies(params):
    path = params.get("cookieFile")
    result = {
        "valid": False,
        "cookieCount": 0,
        "expiredCount": 0,
        "hasLoginCookie": False,
        "domainCount": 0,
        "message": "",
    }
    if not path or not os.path.isfile(path):
        result["message"] = "No cookie file found."
        return result
    try:
        if os.path.getsize(path) == 0:
            result["message"] = "The cookie file is empty."
            return result
        jar = http.cookiejar.MozillaCookieJar(path)
        jar.load(ignore_discard=True, ignore_expires=True)
    except Exception:
        result["message"] = "The file is not a valid Netscape cookies.txt file."
        return result
    now = time.time()
    cookies = list(jar)
    if not cookies:
        result["message"] = "The cookie file contains no cookies."
        return result
    expired = 0
    login_names = {
        "SID",
        "HSID",
        "SSID",
        "APISID",
        "SAPISID",
        "LOGIN_INFO",
        "__Secure-1PSID",
        "__Secure-3PSID",
        "__Secure-1PAPISID",
        "__Secure-3PAPISID",
    }
    has_login = False
    domains = set()
    for c in cookies:
        if c.expires and c.expires < now:
            expired += 1
            continue
        if c.domain:
            domains.add(c.domain.lstrip(".").lower())
        if c.name in login_names:
            has_login = True
    result["cookieCount"] = len(cookies)
    result["expiredCount"] = expired
    result["hasLoginCookie"] = has_login
    result["domainCount"] = len(domains)
    active = len(cookies) - expired
    if active <= 0:
        result["message"] = "All cookies in the file are expired."
    elif not has_login:
        result["valid"] = True
        result["message"] = "%d cookie(s) loaded, but no YouTube login cookie was found." % len(cookies)
    else:
        result["valid"] = True
        result["message"] = "%d cookie(s) loaded with a YouTube login session (%d expired)." % (len(cookies), expired)
    return result


def _version_of(path, args):
    try:
        proc = subprocess.run(
            [path] + args,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            timeout=4,
            check=False,
        )
        out = proc.stdout.decode("utf-8", errors="replace")
        out = re.sub(r"\x1b\[[0-9;]*m", "", out)
        return out[:300]
    except Exception:
        return ""


def _probe_js_runtime(configured):
    info = {
        "jsRuntimePath": "",
        "jsRuntimeAvailable": False,
        "jsRuntimeName": None,
        "jsRuntimeVersion": None,
        "jsRuntimeError": None,
    }
    name, path, explicit = _resolve_js_runtime(configured)
    if not explicit:
        for candidate in ("deno", "node"):
            found = shutil.which(candidate)
            if found:
                name, path, explicit = candidate, found, True
                break
    if not explicit:
        info["jsRuntimeError"] = "No Node.js or Deno runtime configured. Some YouTube formats may be limited."
        return info
    info["jsRuntimePath"] = path or ""
    if not path or not os.path.isfile(path) or not os.access(path, os.X_OK):
        info["jsRuntimeError"] = "Runtime path is not an executable file."
        return info
    base = os.path.basename(path).lower()
    if not name:
        if "deno" in base:
            name = "deno"
        elif "node" in base:
            name = "node"
        elif "quickjs" in base or "qjs" in base:
            name = "quickjs"
        else:
            name = "node"
    info["jsRuntimeName"] = name
    if name == "deno":
        out = _version_of(path, ["--version"])
        m = re.search(r"deno\s+(\S+)", out, re.I)
    elif name == "node":
        out = _version_of(path, ["--version"])
        m = re.search(r"v?(\d+\.\d+\.\d+\S*)", out)
    else:
        out = _version_of(path, ["--help"])
        m = re.search(r"QuickJS(?:-ng)?\s+version\s+(\S+)", out, re.I) or re.search(r"(\d+\.\d+\.\d+\S*)", out)
    if not out:
        info["jsRuntimeError"] = "The runtime could not be executed."
        return info
    info["jsRuntimeVersion"] = m.group(1) if m else None
    if name == "node":
        version_tuple = tuple(int(x) for x in re.findall(r"\d+", (info["jsRuntimeVersion"] or "0"))[:3]) if info["jsRuntimeVersion"] else (0,)
        if version_tuple < (22, 0, 0):
            info["jsRuntimeError"] = "Node.js 22 or newer is required for yt-dlp-ejs."
            return info
    if name == "deno":
        version_tuple = tuple(int(x) for x in re.findall(r"\d+", (info["jsRuntimeVersion"] or "0"))[:3]) if info["jsRuntimeVersion"] else (0,)
        if version_tuple < (2, 3, 0):
            info["jsRuntimeError"] = "Deno 2.3 or newer is required for yt-dlp-ejs."
            return info
    info["jsRuntimeAvailable"] = True
    return info


@_api
def runtime_status(params):
    try:
        import yt_dlp_ejs

        ejs_version = getattr(getattr(yt_dlp_ejs, "__version__", None), "__version__", None) or getattr(yt_dlp_ejs, "__version__", None)
        if not isinstance(ejs_version, str):
            ejs_version = "installed"
    except Exception:
        ejs_version = None
    js = _probe_js_runtime(params.get("jsRuntime"))
    cookie_file = params.get("cookieFile")
    data = {
        "pythonVersion": platform.python_version(),
        "ytDlpVersion": getattr(yt_dlp.version, "__version__", "unknown"),
        "ejsVersion": ejs_version,
        "cookieFilePresent": bool(cookie_file and os.path.isfile(cookie_file)),
    }
    data.update(js)
    return data


def ping():
    return "pong"
