"""
Pure-Python trajectory reconstruction and timestamp location estimation from
sparse, noisy, and heterogeneous GPS observations (Google Maps Timeline JSON
or Takeout ZIP backups + EXIF/sensor anchors).

Designed for zero-native-dependency execution inside Chaquopy (Android Python 3.10+)
as well as desktop Python 3.10+.

Supported Google Maps backup schemas:
  1. Post-2024 Android on-device export (`Timeline.json` with `semanticSegments` / `rawSignals`)
  2. Post-2024 iOS on-device export (`location-history.json` top-level segment list)
  3. Legacy Google Takeout (`Records.json` / `Location History.json` with `locations`)
  4. Legacy Semantic Location History (`YYYY_MONTH.json` with `timelineObjects`, or a
     Takeout `.zip` / directory containing multiple monthly JSON files)

Core estimator:
  - Hard-locked stay-point / visit intervals (drops drifted raw fixes inside visits
    and floors reported accuracy by observed indoor scatter)
  - Outlier, burst-glitch & Null-Island filtering + full Mahalanobis innovation gating
  - Raw-signal temporal thinning and semantic-path deduplication
  - Automatic or manual camera clock-offset alignment against EXIF GPS anchors
  - Dateline-safe, spatially chunked (~50 km) Local ENU 4-state Constant-Velocity
    Heteroscedastic RTS Kalman Smoother
  - Honest continuous-time uncertainty (no long-gap noise deflation, reachable-distance
    error floor, opt-in boundary extrapolation only)
"""

from __future__ import annotations

import bisect
import json
import math
import os
import re
import zipfile
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Sequence, Tuple

EARTH_RADIUS_M = 6_371_000.0
# Isotropic 2D Gaussian 68% circular horizontal confidence radius factor: sqrt(-2 * ln(1 - 0.68)) ~= 1.51517
RAYLEIGH_68_FACTOR = math.sqrt(-2.0 * math.log(1.0 - 0.68))
DEG_TO_RAD = math.pi / 180.0
RAD_TO_DEG = 180.0 / math.pi

# Default 1-sigma accuracy (meters) by observation source when accuracy is absent
SOURCE_DEFAULT_ACCURACY_M: Dict[str, float] = {
    "exif_anchor": 10.0,
    "gps": 15.0,
    "raw_signal": 25.0,
    "visit": 25.0,
    "timeline_path": 35.0,
    "activity": 50.0,
    "wifi": 100.0,
    "cell": 500.0,
    "unknown": 75.0,
}

# Matches signed coordinates ("22.5°, 88.3°", "geo:22.5,88.3") and hemisphere strings ("22.5° N, 88.3° E")
_LATLNG_RE = re.compile(
    r"(-?\d+(?:\.\d+)?)\s*°?\s*([NnSs])?\s*,\s*(-?\d+(?:\.\d+)?)\s*°?\s*([EeWw])?"
)
_ISO_FRAC_RE = re.compile(r"(\.\d+)")

# Single-slot in-process parse cache keyed by (abs_path, mtime_ns, size, device_tag)
_PARSE_CACHE_KEY: Optional[Tuple[str, int, int, Optional[str]]] = None
_PARSE_CACHE_VAL: Optional[Tuple[str, List["Observation"], List["VisitInterval"], List[str]]] = None


@dataclass(frozen=True)
class Observation:
    timestamp_ms: int
    lat: float
    lon: float
    accuracy_m: float
    source: str
    altitude_m: Optional[float] = None
    device_tag: Optional[str] = None


@dataclass(frozen=True)
class VisitInterval:
    start_ms: int
    end_ms: int
    lat: float
    lon: float
    accuracy_m: float


# ---------------------------------------------------------------------------
# Timestamp & coordinate parsing helpers
# ---------------------------------------------------------------------------

def parse_timestamp_ms(value: Any) -> Optional[int]:
    if value is None or isinstance(value, bool):
        return None
    if isinstance(value, (int, float)):
        if not math.isfinite(value):
            return None
        iv = int(value)
        # Heuristic: values < 1e11 are seconds, otherwise milliseconds
        if abs(iv) < 100_000_000_000:
            return iv * 1000
        return iv
    if isinstance(value, str):
        s = value.strip()
        if not s:
            return None
        if s.isdigit() or (s[0] == "-" and s[1:].isdigit()):
            iv = int(s)
            return iv * 1000 if abs(iv) < 100_000_000_000 else iv
        try:
            iso = s[:-1] + "+00:00" if s.endswith("Z") or s.endswith("z") else s
            # Python 3.10 datetime.fromisoformat() only supports 3 or 6 fractional digits;
            # normalize arbitrary fractional precision (e.g. 9-digit nanoseconds) to 6 digits.
            def _norm_frac(match: re.Match) -> str:
                digits = match.group(1)[1:]
                if len(digits) > 6:
                    digits = digits[:6]
                else:
                    digits = digits.ljust(6, "0")
                return "." + digits

            iso = _ISO_FRAC_RE.sub(_norm_frac, iso, count=1)
            dt = datetime.fromisoformat(iso)
            if dt.tzinfo is None:
                dt = dt.replace(tzinfo=timezone.utc)
            return int(dt.timestamp() * 1000.0)
        except ValueError:
            return None
    return None


def _is_valid_lat_lon(lat: float, lon: float) -> bool:
    if not (math.isfinite(lat) and math.isfinite(lon)):
        return False
    if lat < -90.0 or lat > 90.0 or lon < -180.0 or lon > 180.0:
        return False
    # Reject Null Island (0, 0) glitches
    if abs(lat) < 1e-5 and abs(lon) < 1e-5:
        return False
    return True


def parse_lat_lng(raw: Any) -> Optional[Tuple[float, float]]:
    if raw is None:
        return None
    if isinstance(raw, str):
        s = raw.strip()
        if s.lower().startswith("geo:"):
            s = s[4:]
        m = _LATLNG_RE.search(s)
        if not m:
            return None
        lat = float(m.group(1))
        lat_hem = (m.group(2) or "").upper()
        lon = float(m.group(3))
        lon_hem = (m.group(4) or "").upper()
        if lat_hem == "S" and lat > 0.0:
            lat = -lat
        elif lat_hem == "N" and lat < 0.0:
            lat = abs(lat)
        if lon_hem == "W" and lon > 0.0:
            lon = -lon
        elif lon_hem == "E" and lon < 0.0:
            lon = abs(lon)
        return (lat, lon) if _is_valid_lat_lon(lat, lon) else None
    if isinstance(raw, dict):
        if "latLng" in raw:
            return parse_lat_lng(raw["latLng"])
        if "LatLng" in raw:
            return parse_lat_lng(raw["LatLng"])
        if "latitudeE7" in raw and "longitudeE7" in raw:
            try:
                lat = float(raw["latitudeE7"]) / 1e7
                lon = float(raw["longitudeE7"]) / 1e7
                return (lat, lon) if _is_valid_lat_lon(lat, lon) else None
            except (TypeError, ValueError):
                return None
        if "latE7" in raw and "lngE7" in raw:
            try:
                lat = float(raw["latE7"]) / 1e7
                lon = float(raw["lngE7"]) / 1e7
                return (lat, lon) if _is_valid_lat_lon(lat, lon) else None
            except (TypeError, ValueError):
                return None
        if "latitude" in raw and "longitude" in raw:
            try:
                lat = float(raw["latitude"])
                lon = float(raw["longitude"])
                return (lat, lon) if _is_valid_lat_lon(lat, lon) else None
            except (TypeError, ValueError):
                return None
        if "lat" in raw and ("lng" in raw or "lon" in raw):
            try:
                lat = float(raw["lat"])
                lon = float(raw["lng"] if "lng" in raw else raw["lon"])
                return (lat, lon) if _is_valid_lat_lon(lat, lon) else None
            except (TypeError, ValueError):
                return None
    return None


def _clamp_accuracy(val: Optional[float], source: str) -> float:
    default = SOURCE_DEFAULT_ACCURACY_M.get(source, 75.0)
    if val is None or not math.isfinite(val) or val <= 0.0:
        return default
    return max(5.0, min(2500.0, float(val)))


def _wrap_lon_delta(d_lon: float) -> float:
    """Wraps a longitude difference into [-180, 180] degrees (dateline safe)."""
    return ((d_lon + 180.0) % 360.0) - 180.0


def _circular_mean_lon(lons: Sequence[float]) -> float:
    """Computes the circular mean of longitudes in [-180, 180] (safe across ±180°)."""
    if not lons:
        return 0.0
    sin_sum = sum(math.sin(lon * DEG_TO_RAD) for lon in lons)
    cos_sum = sum(math.cos(lon * DEG_TO_RAD) for lon in lons)
    if abs(sin_sum) < 1e-12 and abs(cos_sum) < 1e-12:
        return lons[0]
    return math.atan2(sin_sum, cos_sum) * RAD_TO_DEG


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    d_lat = (lat2 - lat1) * DEG_TO_RAD
    d_lon = _wrap_lon_delta(lon2 - lon1) * DEG_TO_RAD
    a = (
        math.sin(d_lat * 0.5) ** 2
        + math.cos(lat1 * DEG_TO_RAD)
        * math.cos(lat2 * DEG_TO_RAD)
        * math.sin(d_lon * 0.5) ** 2
    )
    return 2.0 * EARTH_RADIUS_M * math.atan2(math.sqrt(a), math.sqrt(max(0.0, 1.0 - a)))


def latlon_to_enu(lat: float, lon: float, ref_lat: float, ref_lon: float) -> Tuple[float, float]:
    cos_ref = max(0.05, math.cos(ref_lat * DEG_TO_RAD))
    north = (lat - ref_lat) * DEG_TO_RAD * EARTH_RADIUS_M
    east = _wrap_lon_delta(lon - ref_lon) * DEG_TO_RAD * EARTH_RADIUS_M * cos_ref
    return east, north


def enu_to_latlon(east: float, north: float, ref_lat: float, ref_lon: float) -> Tuple[float, float]:
    cos_ref = max(0.05, math.cos(ref_lat * DEG_TO_RAD))
    lat = ref_lat + (north / EARTH_RADIUS_M) * RAD_TO_DEG
    lon = ref_lon + (east / (EARTH_RADIUS_M * cos_ref)) * RAD_TO_DEG
    lat = max(-89.999999, min(89.999999, lat))
    lon = ((lon + 180.0) % 360.0) - 180.0
    return lat, lon


# ---------------------------------------------------------------------------
# Multi-schema Google Maps Timeline parser
# ---------------------------------------------------------------------------

def _extract_visit_probability(visit: Dict[str, Any], top: Dict[str, Any]) -> Optional[float]:
    probs: List[float] = []
    for raw in (top.get("probability"), visit.get("probability")):
        if isinstance(raw, (int, float)) and math.isfinite(raw):
            probs.append(float(raw))
        elif isinstance(raw, str):
            try:
                v = float(raw)
                if math.isfinite(v):
                    probs.append(v)
            except ValueError:
                pass
    return max(probs) if probs else None


def _parse_segment_list(
    segments: Sequence[Any],
    observations: List[Observation],
    visits: List[VisitInterval],
) -> None:
    for seg in segments:
        if not isinstance(seg, dict):
            continue
        seg_start = parse_timestamp_ms(seg.get("startTime"))
        seg_end = parse_timestamp_ms(seg.get("endTime"))

        # 1. Visit (on-device Android / iOS)
        visit = seg.get("visit")
        if isinstance(visit, dict):
            top = visit.get("topCandidate") or {}
            coords = parse_lat_lng(top.get("placeLocation")) or parse_lat_lng(visit.get("placeLocation"))
            if coords is not None:
                lat, lon = coords
                prob = _extract_visit_probability(visit, top)
                acc = 20.0 if (prob is not None and prob >= 0.7) else 35.0
                if seg_start is not None and seg_end is not None and seg_end >= seg_start:
                    visits.append(VisitInterval(seg_start, seg_end, lat, lon, acc))
                    observations.append(Observation(seg_start, lat, lon, acc, "visit"))
                    if seg_end > seg_start:
                        observations.append(Observation(seg_end, lat, lon, acc, "visit"))
                elif seg_start is not None:
                    observations.append(Observation(seg_start, lat, lon, acc, "visit"))

        # 2. Timeline path points (sparse waypoints along a trip)
        t_path = seg.get("timelinePath")
        if isinstance(t_path, list):
            for pt in t_path:
                if not isinstance(pt, dict):
                    continue
                coords = parse_lat_lng(pt.get("point")) or parse_lat_lng(pt)
                ts = parse_timestamp_ms(pt.get("time"))
                if ts is None and seg_start is not None:
                    offset_min = pt.get("durationMinutesOffsetFromStartTime")
                    if offset_min is not None:
                        try:
                            ts = seg_start + int(float(offset_min) * 60_000.0)
                        except (TypeError, ValueError):
                            ts = None
                if coords is not None and ts is not None:
                    observations.append(Observation(ts, coords[0], coords[1], 35.0, "timeline_path"))

        # 3. Activity start/end anchors
        activity = seg.get("activity")
        if isinstance(activity, dict):
            start_coords = parse_lat_lng(activity.get("start"))
            end_coords = parse_lat_lng(activity.get("end"))
            if start_coords is not None and seg_start is not None:
                observations.append(Observation(seg_start, start_coords[0], start_coords[1], 45.0, "activity"))
            if end_coords is not None and seg_end is not None:
                observations.append(Observation(seg_end, end_coords[0], end_coords[1], 45.0, "activity"))


def _parse_raw_signals(
    raw_signals: Sequence[Any],
    observations: List[Observation],
    device_tags: Optional[set] = None,
) -> None:
    for sig in raw_signals:
        if not isinstance(sig, dict):
            continue
        pos = sig.get("position")
        if not isinstance(pos, dict):
            continue
        coords = parse_lat_lng(pos)
        ts = parse_timestamp_ms(pos.get("timestamp")) or parse_timestamp_ms(sig.get("timestamp"))
        if coords is None or ts is None:
            continue
        raw_source = str(pos.get("source") or "raw_signal").strip().lower()
        if "gps" in raw_source:
            source = "gps"
        elif "wifi" in raw_source:
            source = "wifi"
        elif "cell" in raw_source:
            source = "cell"
        else:
            source = "raw_signal"
        acc_m: Optional[float] = None
        if "accuracyMeters" in pos:
            try:
                acc_m = float(pos["accuracyMeters"])
            except (TypeError, ValueError):
                acc_m = None
        elif "accuracyMm" in pos:
            try:
                acc_m = float(pos["accuracyMm"]) / 1000.0
            except (TypeError, ValueError):
                acc_m = None
        alt_m: Optional[float] = None
        if "altitudeMeters" in pos:
            try:
                alt_m = float(pos["altitudeMeters"])
            except (TypeError, ValueError):
                alt_m = None
        dev_raw = sig.get("deviceTag") if "deviceTag" in sig else pos.get("deviceTag")
        dev_tag = str(dev_raw) if dev_raw is not None else None
        if dev_tag and device_tags is not None:
            device_tags.add(dev_tag)
        observations.append(
            Observation(ts, coords[0], coords[1], _clamp_accuracy(acc_m, source), source, alt_m, dev_tag)
        )


def _parse_legacy_records(
    locations: Sequence[Any],
    observations: List[Observation],
    device_tags: Optional[set] = None,
) -> None:
    for rec in locations:
        if not isinstance(rec, dict):
            continue
        coords = parse_lat_lng(rec)
        ts = parse_timestamp_ms(rec.get("timestamp")) or parse_timestamp_ms(rec.get("timestampMs"))
        if coords is None or ts is None:
            continue
        raw_source = str(rec.get("source") or "gps").strip().lower()
        if "wifi" in raw_source:
            source = "wifi"
        elif "cell" in raw_source:
            source = "cell"
        else:
            source = "gps"
        acc_m: Optional[float] = None
        if "accuracy" in rec:
            try:
                acc_m = float(rec["accuracy"])
            except (TypeError, ValueError):
                acc_m = None
        alt_m: Optional[float] = None
        if "altitude" in rec:
            try:
                alt_m = float(rec["altitude"])
            except (TypeError, ValueError):
                alt_m = None
        dev_raw = rec.get("deviceTag")
        dev_tag = str(dev_raw) if dev_raw is not None else None
        if dev_tag and device_tags is not None:
            device_tags.add(dev_tag)
        observations.append(
            Observation(ts, coords[0], coords[1], _clamp_accuracy(acc_m, source), source, alt_m, dev_tag)
        )


def _parse_legacy_semantic_objects(
    timeline_objects: Sequence[Any],
    observations: List[Observation],
    visits: List[VisitInterval],
) -> None:
    for obj in timeline_objects:
        if not isinstance(obj, dict):
            continue
        pv = obj.get("placeVisit")
        if isinstance(pv, dict):
            loc = pv.get("location") or {}
            coords = parse_lat_lng(loc)
            dur = pv.get("duration") or {}
            start_ms = parse_timestamp_ms(dur.get("startTimestamp")) or parse_timestamp_ms(dur.get("startTimestampMs"))
            end_ms = parse_timestamp_ms(dur.get("endTimestamp")) or parse_timestamp_ms(dur.get("endTimestampMs"))
            if coords is not None and start_ms is not None:
                acc = 25.0
                if end_ms is not None and end_ms >= start_ms:
                    visits.append(VisitInterval(start_ms, end_ms, coords[0], coords[1], acc))
                    observations.append(Observation(start_ms, coords[0], coords[1], acc, "visit"))
                    if end_ms > start_ms:
                        observations.append(Observation(end_ms, coords[0], coords[1], acc, "visit"))
                else:
                    observations.append(Observation(start_ms, coords[0], coords[1], acc, "visit"))

        act = obj.get("activitySegment")
        if isinstance(act, dict):
            dur = act.get("duration") or {}
            start_ms = parse_timestamp_ms(dur.get("startTimestamp")) or parse_timestamp_ms(dur.get("startTimestampMs"))
            end_ms = parse_timestamp_ms(dur.get("endTimestamp")) or parse_timestamp_ms(dur.get("endTimestampMs"))
            sc = parse_lat_lng(act.get("startLocation"))
            ec = parse_lat_lng(act.get("endLocation"))
            if sc is not None and start_ms is not None:
                observations.append(Observation(start_ms, sc[0], sc[1], 45.0, "activity"))
            if ec is not None and end_ms is not None:
                observations.append(Observation(end_ms, ec[0], ec[1], 45.0, "activity"))

            # simplifiedRawPath points (commonly use latE7 / lngE7)
            raw_path = (act.get("simplifiedRawPath") or {}).get("points")
            has_raw_path = False
            if isinstance(raw_path, list):
                for pt in raw_path:
                    if not isinstance(pt, dict):
                        continue
                    c = parse_lat_lng(pt)
                    ts = parse_timestamp_ms(pt.get("timestamp")) or parse_timestamp_ms(pt.get("timestampMs"))
                    if c is not None and ts is not None:
                        acc = _clamp_accuracy(pt.get("accuracyMeters"), "gps")
                        observations.append(Observation(ts, c[0], c[1], acc, "gps"))
                        has_raw_path = True

            # waypointPath waypoints (latE7 / lngE7 without per-point timestamps)
            waypoints = (act.get("waypointPath") or {}).get("waypoints")
            if not has_raw_path and isinstance(waypoints, list) and start_ms is not None and end_ms is not None and end_ms > start_ms:
                valid_wp: List[Tuple[float, float]] = []
                for wp in waypoints:
                    if isinstance(wp, dict):
                        c = parse_lat_lng(wp)
                        if c is not None:
                            valid_wp.append(c)
                if len(valid_wp) >= 2:
                    # Distribute timestamps proportionally by cumulative path distance
                    cum_dist = [0.0]
                    for idx in range(1, len(valid_wp)):
                        cum_dist.append(
                            cum_dist[-1]
                            + haversine_m(
                                valid_wp[idx - 1][0], valid_wp[idx - 1][1],
                                valid_wp[idx][0], valid_wp[idx][1],
                            )
                        )
                    total_dist = cum_dist[-1]
                    span_ms = end_ms - start_ms
                    for idx, (wlat, wlon) in enumerate(valid_wp):
                        frac = (cum_dist[idx] / total_dist) if total_dist > 1.0 else (idx / max(1, len(valid_wp) - 1))
                        ts = start_ms + int(round(frac * span_ms))
                        observations.append(Observation(ts, wlat, wlon, 40.0, "timeline_path"))


def parse_timeline_data(
    data: Any,
    device_tags: Optional[set] = None,
) -> Tuple[str, List[Observation], List[VisitInterval]]:
    observations: List[Observation] = []
    visits: List[VisitInterval] = []

    if isinstance(data, list):
        fmt = "ios_timeline_json"
        _parse_segment_list(data, observations, visits)
    elif isinstance(data, dict):
        if "semanticSegments" in data or "rawSignals" in data:
            fmt = "android_timeline_json"
            if isinstance(data.get("semanticSegments"), list):
                _parse_segment_list(data["semanticSegments"], observations, visits)
            if isinstance(data.get("rawSignals"), list):
                _parse_raw_signals(data["rawSignals"], observations, device_tags)
        elif isinstance(data.get("locations"), list):
            fmt = "takeout_records_json"
            _parse_legacy_records(data["locations"], observations, device_tags)
        elif isinstance(data.get("timelineObjects"), list):
            fmt = "takeout_semantic_json"
            _parse_legacy_semantic_objects(data["timelineObjects"], observations, visits)
        else:
            fmt = "unknown"
    else:
        fmt = "unknown"

    return fmt, observations, visits


def _load_timeline_backup_uncached(
    file_path: str,
) -> Tuple[str, List[Observation], List[VisitInterval], List[str]]:
    device_tags: set = set()
    # Support Takeout ZIP archives or directories of monthly Semantic History JSON files
    if os.path.isdir(file_path):
        all_obs: List[Observation] = []
        all_visits: List[VisitInterval] = []
        formats: set = set()
        for root, _, files in os.walk(file_path):
            for fname in sorted(files):
                if not fname.lower().endswith(".json"):
                    continue
                full = os.path.join(root, fname)
                try:
                    with open(full, "r", encoding="utf-8") as fh:
                        data = json.load(fh)
                    fmt, obs, vis = parse_timeline_data(data, device_tags)
                    if fmt != "unknown":
                        formats.add(fmt)
                        all_obs.extend(obs)
                        all_visits.extend(vis)
                except Exception:
                    continue
        if not formats:
            return "unknown", [], [], []
        fmt_out = next(iter(formats)) if len(formats) == 1 else "takeout_bundle"
        return fmt_out, all_obs, all_visits, sorted(device_tags)

    if zipfile.is_zipfile(file_path):
        all_obs = []
        all_visits = []
        formats = set()
        with zipfile.ZipFile(file_path, "r") as zf:
            for name in sorted(zf.namelist()):
                if not name.lower().endswith(".json") or name.startswith("__MACOSX/"):
                    continue
                try:
                    with zf.open(name, "r") as fh:
                        data = json.load(fh)
                    fmt, obs, vis = parse_timeline_data(data, device_tags)
                    if fmt != "unknown":
                        formats.add(fmt)
                        all_obs.extend(obs)
                        all_visits.extend(vis)
                except Exception:
                    continue
        if not formats:
            return "unknown", [], [], []
        fmt_out = next(iter(formats)) if len(formats) == 1 else "takeout_bundle"
        return fmt_out, all_obs, all_visits, sorted(device_tags)

    with open(file_path, "r", encoding="utf-8") as fh:
        data = json.load(fh)
    fmt, obs, visits = parse_timeline_data(data, device_tags)
    return fmt, obs, visits, sorted(device_tags)


def load_timeline_backup(
    file_path: str,
    device_tag: Optional[str] = None,
) -> Tuple[str, List[Observation], List[VisitInterval]]:
    fmt, obs, visits, _ = load_timeline_backup_with_meta(file_path, device_tag=device_tag)
    return fmt, obs, visits


def load_timeline_backup_with_meta(
    file_path: str,
    device_tag: Optional[str] = None,
) -> Tuple[str, List[Observation], List[VisitInterval], List[str]]:
    global _PARSE_CACHE_KEY, _PARSE_CACHE_VAL
    abs_path = os.path.abspath(file_path)
    try:
        st = os.stat(abs_path)
        cache_key = (abs_path, st.st_mtime_ns, st.st_size, None)
    except OSError:
        cache_key = None

    if cache_key is not None and _PARSE_CACHE_KEY == cache_key and _PARSE_CACHE_VAL is not None:
        fmt, obs, visits, dev_tags = _PARSE_CACHE_VAL
    else:
        fmt, obs, visits, dev_tags = _load_timeline_backup_uncached(abs_path)
        if cache_key is not None:
            _PARSE_CACHE_KEY = cache_key
            _PARSE_CACHE_VAL = (fmt, obs, visits, dev_tags)

    if device_tag:
        filtered = [o for o in obs if o.device_tag is None or o.device_tag == device_tag]
        return fmt, filtered, visits, dev_tags
    return fmt, obs, visits, dev_tags


def clear_parse_cache() -> None:
    """Clears the in-memory parsed timeline cache (called on dialog close / file cleanup)."""
    global _PARSE_CACHE_KEY, _PARSE_CACHE_VAL
    _PARSE_CACHE_KEY = None
    _PARSE_CACHE_VAL = None


def parse_anchor_observations(anchors: Sequence[Dict[str, Any]]) -> List[Observation]:
    out: List[Observation] = []
    for item in anchors:
        if not isinstance(item, dict):
            continue
        ts = parse_timestamp_ms(item.get("timestampMs") if "timestampMs" in item else item.get("timestamp_ms"))
        coords = parse_lat_lng(item)
        if ts is None or coords is None:
            continue
        source = str(item.get("source") or "exif_anchor").strip().lower()
        # Never treat previously estimated locations as ground-truth EXIF anchors
        if source.startswith("estimated") or source in ("visit_lock", "rts_knot", "rts_interpolated", "rts_boundary"):
            continue
        acc = _clamp_accuracy(
            item.get("accuracyMeters") if "accuracyMeters" in item else item.get("accuracy_m"),
            source,
        )
        alt_raw = item.get("altitudeMeters") if "altitudeMeters" in item else item.get("altitude_m")
        alt_m: Optional[float] = None
        if alt_raw is not None:
            try:
                v = float(alt_raw)
                if math.isfinite(v):
                    alt_m = v
            except (TypeError, ValueError):
                pass
        out.append(Observation(ts, coords[0], coords[1], acc, source, alt_m))
    return out


# ---------------------------------------------------------------------------
# Pure-Python 4x4 linear algebra for Constant-Velocity RTS Kalman Smoother
# ---------------------------------------------------------------------------

def _mat_mul(A: List[List[float]], B: List[List[float]]) -> List[List[float]]:
    rows = len(A)
    cols = len(B[0])
    inner = len(B)
    out = [[0.0] * cols for _ in range(rows)]
    for i in range(rows):
        ai = A[i]
        oi = out[i]
        for k in range(inner):
            aik = ai[k]
            if aik == 0.0:
                continue
            bk = B[k]
            for j in range(cols):
                oi[j] += aik * bk[j]
    return out


def _mat_t(A: List[List[float]]) -> List[List[float]]:
    return [[A[r][c] for r in range(len(A))] for c in range(len(A[0]))]


def _mat_add(A: List[List[float]], B: List[List[float]]) -> List[List[float]]:
    return [[A[r][c] + B[r][c] for c in range(len(A[0]))] for r in range(len(A))]


def _mat_sub(A: List[List[float]], B: List[List[float]]) -> List[List[float]]:
    return [[A[r][c] - B[r][c] for c in range(len(A[0]))] for r in range(len(A))]


def _mat_vec(A: List[List[float]], v: List[float]) -> List[float]:
    return [sum(row[j] * v[j] for j in range(len(v))) for row in A]


def _inv_2x2(M: List[List[float]]) -> Optional[List[List[float]]]:
    det = M[0][0] * M[1][1] - M[0][1] * M[1][0]
    if abs(det) < 1e-12:
        return None
    inv_det = 1.0 / det
    return [
        [M[1][1] * inv_det, -M[0][1] * inv_det],
        [-M[1][0] * inv_det, M[0][0] * inv_det],
    ]


def _inv_4x4(M: List[List[float]]) -> Optional[List[List[float]]]:
    """Gauss-Jordan inversion for a 4x4 matrix with partial pivoting."""
    aug = [M[i][:] + [1.0 if i == j else 0.0 for j in range(4)] for i in range(4)]
    for col in range(4):
        pivot = max(range(col, 4), key=lambda r: abs(aug[r][col]))
        if abs(aug[pivot][col]) < 1e-12:
            return None
        if pivot != col:
            aug[col], aug[pivot] = aug[pivot], aug[col]
        div = aug[col][col]
        for j in range(8):
            aug[col][j] /= div
        for r in range(4):
            if r == col:
                continue
            factor = aug[r][col]
            if factor != 0.0:
                for j in range(8):
                    aug[r][j] -= factor * aug[col][j]
    return [row[4:] for row in aug]


def _F_cv(dt: float) -> List[List[float]]:
    return [
        [1.0, 0.0, dt, 0.0],
        [0.0, 1.0, 0.0, dt],
        [0.0, 0.0, 1.0, 0.0],
        [0.0, 0.0, 0.0, 1.0],
    ]


def _Q_cv(dt: float, accel_var: float) -> List[List[float]]:
    """Continuous white-noise acceleration process noise matrix (full-rank, Bar-Shalom / filterpy)."""
    dt2 = dt * dt
    dt3 = dt2 * dt
    q = accel_var
    return [
        [(dt3 / 3.0) * q, 0.0, 0.5 * dt2 * q, 0.0],
        [0.0, (dt3 / 3.0) * q, 0.0, 0.5 * dt2 * q],
        [0.5 * dt2 * q, 0.0, dt * q, 0.0],
        [0.0, 0.5 * dt2 * q, 0.0, dt * q],
    ]


# ---------------------------------------------------------------------------
# Fast O(log N) Visit Index + Visit Hard-Locking & Scatter Calibration
# ---------------------------------------------------------------------------

class VisitIndex:
    """Sorted interval index for O(log N) visit lookup with calibrated scatter accuracy."""

    def __init__(self, visits: Sequence[VisitInterval]) -> None:
        self._visits: List[VisitInterval] = sorted(visits, key=lambda v: (v.start_ms, v.end_ms))
        self._starts: List[int] = [v.start_ms for v in self._visits]
        self._prefix_max_end: List[int] = []
        running_max = -1
        for v in self._visits:
            if v.end_ms > running_max:
                running_max = v.end_ms
            self._prefix_max_end.append(running_max)

    def __len__(self) -> int:
        return len(self._visits)

    def find(self, t_ms: int) -> Optional[VisitInterval]:
        if not self._visits:
            return None
        hi = bisect.bisect_right(self._starts, t_ms) - 1
        if hi < 0:
            return None
        best: Optional[VisitInterval] = None
        best_span = -1
        i = hi
        while i >= 0 and self._prefix_max_end[i] >= t_ms:
            v = self._visits[i]
            if v.start_ms <= t_ms <= v.end_ms:
                span = v.end_ms - v.start_ms
                if best is None or span < best_span:
                    best = v
                    best_span = span
            i -= 1
        return best


def _calibrate_visits_and_filter_observations(
    observations: Sequence[Observation],
    visits: Sequence[VisitInterval],
) -> Tuple[List[Observation], VisitIndex]:
    """
    Hard-locks visits:
      - Computes the RMS / 75th-percentile scatter of raw fixes that fall inside each visit
        and sets each visit's accuracy to at least `max(visit.accuracy_m, scatter_m)` so
        drifted indoor GPS never reports ~10 m confidence.
      - Drops non-EXIF raw observations strictly inside visit intervals so correlated
        indoor GPS bias cannot pull the RTS smoother away from the visit centroid.
    """
    if not visits:
        return list(observations), VisitIndex([])

    raw_index = VisitIndex(visits)
    scatter_by_visit: Dict[Tuple[int, int], List[float]] = {}
    filtered_obs: List[Observation] = []

    for obs in observations:
        if obs.source in ("visit", "exif_anchor"):
            filtered_obs.append(obs)
            continue
        v = raw_index.find(obs.timestamp_ms)
        if v is not None:
            d = haversine_m(obs.lat, obs.lon, v.lat, v.lon)
            scatter_by_visit.setdefault((v.start_ms, v.end_ms), []).append(d)
            # Drop drifted raw fixes inside visit intervals; the visit endpoints anchor the stay
            continue
        filtered_obs.append(obs)

    calibrated: List[VisitInterval] = []
    for v in visits:
        dists = scatter_by_visit.get((v.start_ms, v.end_ms))
        acc = v.accuracy_m
        if dists:
            dists.sort()
            p75 = dists[int(0.75 * (len(dists) - 1))]
            acc = max(acc, min(2500.0, p75))
        calibrated.append(VisitInterval(v.start_ms, v.end_ms, v.lat, v.lon, acc))

    return filtered_obs, VisitIndex(calibrated)


# ---------------------------------------------------------------------------
# Thinning, deduplication, outlier & burst filtering, segmentation, RTS smoothing
# ---------------------------------------------------------------------------

def _thin_and_deduplicate_sensors(
    observations: Sequence[Observation],
    thin_bucket_seconds: float = 15.0,
) -> List[Observation]:
    """
    1. Thins dense raw GPS/WiFi/cell fixes to one best-accuracy observation per
       `thin_bucket_seconds` window so correlated bursts don't collapse Kalman variance.
    2. Drops `timeline_path` observations within ±60 s of an actual raw sensor fix
       so semantic paths and rawSignals aren't double-counted as independent sensors.
    """
    if not observations:
        return []

    raw_sources = {"gps", "raw_signal", "wifi", "cell"}
    bucket_ms = int(max(1.0, thin_bucket_seconds) * 1000.0)
    raw_buckets: Dict[int, Observation] = {}
    non_raw: List[Observation] = []

    for obs in observations:
        if obs.source in raw_sources:
            b = obs.timestamp_ms // bucket_ms
            prev = raw_buckets.get(b)
            if prev is None or obs.accuracy_m < prev.accuracy_m:
                raw_buckets[b] = obs
        else:
            non_raw.append(obs)

    thinned_raw = sorted(raw_buckets.values(), key=lambda o: o.timestamp_ms)
    raw_ts = [o.timestamp_ms for o in thinned_raw]

    out: List[Observation] = list(thinned_raw)
    for obs in non_raw:
        if obs.source == "timeline_path" and raw_ts:
            pos = bisect.bisect_left(raw_ts, obs.timestamp_ms)
            near_raw = False
            if pos < len(raw_ts) and abs(raw_ts[pos] - obs.timestamp_ms) <= 60_000:
                near_raw = True
            elif pos > 0 and abs(raw_ts[pos - 1] - obs.timestamp_ms) <= 60_000:
                near_raw = True
            if near_raw:
                continue
        out.append(obs)
    return out


def deduplicate_and_filter_outliers(
    observations: Sequence[Observation],
    max_speed_mps: float = 300.0,
) -> List[Observation]:
    if not observations:
        return []
    # Sort by timestamp ascending, then EXIF anchors first, then best accuracy first
    ordered = sorted(
        observations,
        key=lambda o: (o.timestamp_ms, 0 if o.source == "exif_anchor" else 1, o.accuracy_m),
    )
    deduped: List[Observation] = []
    for obs in ordered:
        if deduped and deduped[-1].timestamp_ms == obs.timestamp_ms:
            continue
        deduped.append(obs)

    if len(deduped) < 3:
        return deduped

    def _effective_speed_limit(a: Observation, b: Observation) -> float:
        dt = max(1.0, abs(b.timestamp_ms - a.timestamp_ms) / 1000.0)
        return min(max_speed_mps, 120.0) if dt < 120.0 else max_speed_mps

    def _speed_between(a: Observation, b: Observation) -> float:
        dt = max(1.0, abs(b.timestamp_ms - a.timestamp_ms) / 1000.0)
        d = haversine_m(a.lat, a.lon, b.lat, b.lon)
        return (d - (a.accuracy_m + b.accuracy_m)) / dt

    # Check first point (if it teleports to point 1 while point 1->2 is normal)
    start_idx = 0
    if (
        deduped[0].source not in ("exif_anchor", "visit")
        and _speed_between(deduped[0], deduped[1]) > _effective_speed_limit(deduped[0], deduped[1])
        and _speed_between(deduped[1], deduped[2]) < _effective_speed_limit(deduped[1], deduped[2]) * 0.5
    ):
        start_idx = 1

    # Check last point (if point n-2->n-1 teleports while n-3->n-2 is normal)
    end_idx = len(deduped)
    if (
        end_idx - start_idx >= 3
        and deduped[end_idx - 1].source not in ("exif_anchor", "visit")
        and _speed_between(deduped[end_idx - 2], deduped[end_idx - 1]) > _effective_speed_limit(deduped[end_idx - 2], deduped[end_idx - 1])
        and _speed_between(deduped[end_idx - 3], deduped[end_idx - 2]) < _effective_speed_limit(deduped[end_idx - 3], deduped[end_idx - 2]) * 0.5
    ):
        end_idx -= 1

    pts = deduped[start_idx:end_idx]
    if len(pts) < 3:
        return pts

    # Remove isolated single-point and short multi-point (up to 3) teleport bursts
    cleaned: List[Observation] = [pts[0]]
    i = 1
    n = len(pts)
    while i < n - 1:
        prev_o = cleaned[-1]
        cur_o = pts[i]
        if cur_o.source in ("exif_anchor", "visit"):
            cleaned.append(cur_o)
            i += 1
            continue
        v1 = _speed_between(prev_o, cur_o)
        v_lim = _effective_speed_limit(prev_o, cur_o)
        if v1 > v_lim:
            # Look ahead up to 3 points to see if the track returns near prev_o
            skipped_burst = False
            for burst_len in (1, 2, 3):
                nxt_idx = i + burst_len
                if nxt_idx >= n:
                    break
                nxt_o = pts[nxt_idx]
                v_skip = _speed_between(prev_o, nxt_o)
                if v_skip < _effective_speed_limit(prev_o, nxt_o) * 0.5:
                    i = nxt_idx
                    skipped_burst = True
                    break
            if skipped_burst:
                continue
        cleaned.append(cur_o)
        i += 1
    cleaned.append(pts[-1])
    return cleaned


@dataclass
class SmoothedSegment:
    ref_lat: float
    ref_lon: float
    timestamps_ms: List[int]
    states: List[List[float]]       # [e, n, ve, vn]
    covs: List[List[List[float]]]   # 4x4 posterior covariances
    accel_var: float
    altitudes_m: List[Optional[float]]


def _smooth_segment(
    seg_obs: Sequence[Observation],
    accel_var: float = 0.05,
    mahalanobis_gate_sq: float = 36.0,
) -> SmoothedSegment:
    ref_lat = sum(o.lat for o in seg_obs) / len(seg_obs)
    ref_lon = _circular_mean_lon([o.lon for o in seg_obs])

    n = len(seg_obs)
    timestamps = [o.timestamp_ms for o in seg_obs]
    altitudes = [o.altitude_m for o in seg_obs]
    if n == 1:
        e0, n0 = latlon_to_enu(seg_obs[0].lat, seg_obs[0].lon, ref_lat, ref_lon)
        var0 = seg_obs[0].accuracy_m ** 2
        cov0 = [
            [var0, 0.0, 0.0, 0.0],
            [0.0, var0, 0.0, 0.0],
            [0.0, 0.0, 25.0, 0.0],
            [0.0, 0.0, 0.0, 25.0],
        ]
        return SmoothedSegment(ref_lat, ref_lon, timestamps, [[e0, n0, 0.0, 0.0]], [cov0], accel_var, altitudes)

    # Forward Kalman filter pass with heteroscedastic R_k and full Mahalanobis gating
    x_filt: List[List[float]] = []
    P_filt: List[List[List[float]]] = []
    x_pred_list: List[List[float]] = []
    P_pred_list: List[List[List[float]]] = []
    F_list: List[List[List[float]]] = []

    e0, n0 = latlon_to_enu(seg_obs[0].lat, seg_obs[0].lon, ref_lat, ref_lon)
    var0 = seg_obs[0].accuracy_m ** 2
    x = [e0, n0, 0.0, 0.0]
    P = [
        [var0, 0.0, 0.0, 0.0],
        [0.0, var0, 0.0, 0.0],
        [0.0, 0.0, 100.0, 0.0],
        [0.0, 0.0, 0.0, 100.0],
    ]
    x_filt.append(x)
    P_filt.append(P)

    for k in range(1, n):
        dt = max(0.05, (seg_obs[k].timestamp_ms - seg_obs[k - 1].timestamp_ms) / 1000.0)
        F = _F_cv(dt)
        # Keep process noise honest over long gaps (do NOT deflate accel_var)
        Q = _Q_cv(dt, accel_var)
        x_p = _mat_vec(F, x)
        P_p = _mat_add(_mat_mul(_mat_mul(F, P), _mat_t(F)), Q)

        F_list.append(F)
        x_pred_list.append(x_p)
        P_pred_list.append(P_p)

        zk_e, zk_n = latlon_to_enu(seg_obs[k].lat, seg_obs[k].lon, ref_lat, ref_lon)
        r_var = seg_obs[k].accuracy_m ** 2
        y0 = zk_e - x_p[0]
        y1 = zk_n - x_p[1]

        S = [
            [P_p[0][0] + r_var, P_p[0][1]],
            [P_p[1][0], P_p[1][1] + r_var],
        ]
        S_inv = _inv_2x2(S)
        if S_inv is None:
            x, P = x_p, P_p
            x_filt.append(x)
            P_filt.append(P)
            continue

        # Adaptive source-specific Mahalanobis gating across all observations:
        # raw GPS is gated tightly; EXIF anchors and visits have higher thresholds so valid
        # anchors still pull the track while mis-stamped/corrupt ones cannot hijack it.
        maha_sq = (
            y0 * (S_inv[0][0] * y0 + S_inv[0][1] * y1)
            + y1 * (S_inv[1][0] * y0 + S_inv[1][1] * y1)
        )
        src_k = seg_obs[k].source
        if src_k == "exif_anchor":
            eff_gate_sq = max(64.0, mahalanobis_gate_sq * 2.0)
        elif src_k == "visit":
            eff_gate_sq = max(100.0, mahalanobis_gate_sq * 3.0)
        else:
            eff_gate_sq = min(25.0, mahalanobis_gate_sq)
        if maha_sq > eff_gate_sq * 16.0:
            # Extreme outlier (>4x gate radius): reject update completely so corrupt fixes/anchors cannot hijack the track
            x, P = x_p, P_p
            x_filt.append(x)
            P_filt.append(P)
            continue
        if maha_sq > eff_gate_sq:
            ratio = maha_sq / eff_gate_sq
            inflate = min(1e6, max(4.0, ratio * ratio))
            r_eff = r_var * inflate
            S = [
                [P_p[0][0] + r_eff, P_p[0][1]],
                [P_p[1][0], P_p[1][1] + r_eff],
            ]
            S_inv = _inv_2x2(S) or S_inv

        PHt = [[P_p[r][0], P_p[r][1]] for r in range(4)]
        K = _mat_mul(PHt, S_inv)
        x = [x_p[r] + K[r][0] * y0 + K[r][1] * y1 for r in range(4)]

        I_KH = [[1.0 if r == c else 0.0 for c in range(4)] for r in range(4)]
        for r in range(4):
            I_KH[r][0] -= K[r][0]
            I_KH[r][1] -= K[r][1]
        P = _mat_mul(I_KH, P_p)
        for r in range(4):
            for c in range(r + 1, 4):
                avg = 0.5 * (P[r][c] + P[c][r])
                P[r][c] = avg
                P[c][r] = avg

        x_filt.append(x)
        P_filt.append(P)

    # Backward Rauch-Tung-Striebel (RTS) smoother pass
    x_smooth = [row[:] for row in x_filt]
    P_smooth = [[row[:] for row in mat] for mat in P_filt]

    for k in range(n - 2, -1, -1):
        F = F_list[k]
        P_p = P_pred_list[k]
        P_p_inv = _inv_4x4(P_p)
        if P_p_inv is None:
            continue
        C = _mat_mul(_mat_mul(P_filt[k], _mat_t(F)), P_p_inv)
        dx = [x_smooth[k + 1][r] - x_pred_list[k][r] for r in range(4)]
        cdx = _mat_vec(C, dx)
        x_smooth[k] = [x_filt[k][r] + cdx[r] for r in range(4)]
        dP = _mat_sub(P_smooth[k + 1], P_p)
        P_smooth[k] = _mat_add(P_filt[k], _mat_mul(_mat_mul(C, dP), _mat_t(C)))
        for r in range(4):
            P_smooth[k][r][r] = max(1.0, P_smooth[k][r][r])

    return SmoothedSegment(ref_lat, ref_lon, timestamps, x_smooth, P_smooth, accel_var, altitudes)


def build_smoothed_segments(
    observations: Sequence[Observation],
    max_gap_seconds: float = 7200.0,
    accel_var: float = 0.05,
    max_segment_span_m: float = 50_000.0,
    thin_bucket_seconds: float = 15.0,
    query_timestamps_ms: Optional[Sequence[int]] = None,
    query_margin_ms: int = 0,
) -> List[SmoothedSegment]:
    q_ts_sorted: Optional[List[int]] = None
    if query_timestamps_ms is not None:
        q_ts_sorted = sorted(query_timestamps_ms)
        if not q_ts_sorted:
            return []
        min_q = q_ts_sorted[0] - query_margin_ms
        max_q = q_ts_sorted[-1] + query_margin_ms
        observations = [o for o in observations if min_q <= o.timestamp_ms <= max_q]
        if not observations:
            return []

    thinned = _thin_and_deduplicate_sensors(observations, thin_bucket_seconds=thin_bucket_seconds)
    cleaned = deduplicate_and_filter_outliers(thinned)
    if not cleaned:
        return []
    max_gap_ms = int(max(60.0, max_gap_seconds) * 1000.0)
    groups: List[List[Observation]] = [[cleaned[0]]]
    group_origin = cleaned[0]
    for obs in cleaned[1:]:
        time_gap = obs.timestamp_ms - groups[-1][-1].timestamp_ms > max_gap_ms
        spatial_span = haversine_m(group_origin.lat, group_origin.lon, obs.lat, obs.lon) > max_segment_span_m
        if time_gap:
            groups.append([obs])
            group_origin = obs
        elif spatial_span:
            # Overlap previous knot so interpolation across the ~50 km tangent-frame split is continuous
            prev_knot = groups[-1][-1]
            groups.append([prev_knot, obs])
            group_origin = prev_knot
        else:
            groups[-1].append(obs)
    if q_ts_sorted is not None:
        filtered_groups: List[List[Observation]] = []
        for g in groups:
            lo = g[0].timestamp_ms - query_margin_ms
            hi = g[-1].timestamp_ms + query_margin_ms
            idx = bisect.bisect_left(q_ts_sorted, lo)
            if idx < len(q_ts_sorted) and q_ts_sorted[idx] <= hi:
                filtered_groups.append(g)
        groups = filtered_groups
    return [_smooth_segment(g, accel_var=accel_var) for g in groups]


def _interpolate_altitude(
    seg: SmoothedSegment,
    k: int,
    alpha: float,
) -> Optional[float]:
    a0 = seg.altitudes_m[k]
    a1 = seg.altitudes_m[k + 1] if k + 1 < len(seg.altitudes_m) else None
    if a0 is not None and a1 is not None:
        return (1.0 - alpha) * a0 + alpha * a1
    return a0 if a0 is not None else a1


def _query_segment_at_time(
    seg: SmoothedSegment,
    t_ms: int,
    max_extrapolation_seconds: float,
    allow_boundary_extrapolation: bool = False,
) -> Optional[Tuple[float, float, float, float, str, Optional[float]]]:
    """
    Returns (lat, lon, accuracy_m, nearest_gap_s, source, altitude_m) or None if out of range.
    Uses precision-weighted two-endpoint Gaussian bridge fusion between knots.
    """
    ts = seg.timestamps_ms
    idx = bisect.bisect_left(ts, t_ms)

    # Exact knot hit
    if idx < len(ts) and ts[idx] == t_ms:
        st = seg.states[idx]
        cov = seg.covs[idx]
        lat, lon = enu_to_latlon(st[0], st[1], seg.ref_lat, seg.ref_lon)
        sigma_1d = math.sqrt(max(1.0, 0.5 * (cov[0][0] + cov[1][1])))
        acc = sigma_1d * RAYLEIGH_68_FACTOR
        return lat, lon, acc, 0.0, "rts_knot", seg.altitudes_m[idx]

    # Boundary extrapolation: opt-in only, with honest reachable-distance error radius
    if idx == 0 or idx == len(ts):
        if not allow_boundary_extrapolation or max_extrapolation_seconds <= 0.0:
            return None
        edge = 0 if idx == 0 else len(ts) - 1
        gap_s = abs(t_ms - ts[edge]) / 1000.0
        if gap_s > max_extrapolation_seconds:
            return None
        st = seg.states[edge]
        cov = seg.covs[edge]
        lat, lon = enu_to_latlon(st[0], st[1], seg.ref_lat, seg.ref_lon)
        base_r68 = math.sqrt(max(1.0, 0.5 * (cov[0][0] + cov[1][1]))) * RAYLEIGH_68_FACTOR
        # Use observed speed or 15 m/s (~54 km/h) conservative travel-speed floor
        obs_speed = math.hypot(st[2], st[3])
        reachable_speed = max(15.0, obs_speed)
        acc = math.hypot(base_r68, gap_s * reachable_speed)
        return lat, lon, acc, gap_s, "rts_boundary", seg.altitudes_m[edge]

    # Continuous-time two-endpoint Gaussian bridge between knot k and knot k+1
    k = idx - 1
    t0 = ts[k]
    t1 = ts[k + 1]
    dt_f = max(0.001, (t_ms - t0) / 1000.0)
    dt_b = max(0.001, (t1 - t_ms) / 1000.0)
    total_dt = dt_f + dt_b
    eff_q = seg.accel_var

    Ff = _F_cv(dt_f)
    Qf = _Q_cv(dt_f, eff_q)
    xf = _mat_vec(Ff, seg.states[k])
    Pf = _mat_add(_mat_mul(_mat_mul(Ff, seg.covs[k]), _mat_t(Ff)), Qf)

    Fb = _F_cv(-dt_b)
    Qb = _Q_cv(dt_b, eff_q)
    xb = _mat_vec(Fb, seg.states[k + 1])
    Pb = _mat_add(_mat_mul(_mat_mul(Fb, seg.covs[k + 1]), _mat_t(Fb)), Qb)

    Pf2 = [[Pf[0][0], Pf[0][1]], [Pf[1][0], Pf[1][1]]]
    Pb2 = [[Pb[0][0], Pb[0][1]], [Pb[1][0], Pb[1][1]]]
    Pf_inv = _inv_2x2(Pf2)
    Pb_inv = _inv_2x2(Pb2)

    if Pf_inv is not None and Pb_inv is not None:
        prec = _mat_add(Pf_inv, Pb_inv)
        P_fused = _inv_2x2(prec)
    else:
        P_fused = None

    alpha = dt_f / total_dt
    if P_fused is not None and Pf_inv is not None and Pb_inv is not None:
        rhs0 = Pf_inv[0][0] * xf[0] + Pf_inv[0][1] * xf[1] + Pb_inv[0][0] * xb[0] + Pb_inv[0][1] * xb[1]
        rhs1 = Pf_inv[1][0] * xf[0] + Pf_inv[1][1] * xf[1] + Pb_inv[1][0] * xb[0] + Pb_inv[1][1] * xb[1]
        est_e = P_fused[0][0] * rhs0 + P_fused[0][1] * rhs1
        est_n = P_fused[1][0] * rhs0 + P_fused[1][1] * rhs1
        acc = math.sqrt(max(1.0, 0.5 * (P_fused[0][0] + P_fused[1][1]))) * RAYLEIGH_68_FACTOR
    else:
        est_e = (1.0 - alpha) * seg.states[k][0] + alpha * seg.states[k + 1][0]
        est_n = (1.0 - alpha) * seg.states[k][1] + alpha * seg.states[k + 1][1]
        acc = math.sqrt(max(25.0, (min(dt_f, dt_b) * 1.5) ** 2)) * RAYLEIGH_68_FACTOR

    # Floor uncertainty by reachable-distance uncertainty when gap is large (> 5 min)
    nearest_gap = min(dt_f, dt_b)
    if nearest_gap > 300.0:
        seg_dist = math.hypot(seg.states[k + 1][0] - seg.states[k][0], seg.states[k + 1][1] - seg.states[k][1])
        avg_speed = max(1.5, seg_dist / max(1.0, total_dt))
        reachable_err = nearest_gap * min(avg_speed, 30.0) * 0.5
        acc = max(acc, reachable_err)

    lat, lon = enu_to_latlon(est_e, est_n, seg.ref_lat, seg.ref_lon)
    alt = _interpolate_altitude(seg, k, alpha)
    return lat, lon, acc, nearest_gap, "rts_interpolated", alt


def _solve_clock_offset(
    timeline_obs: Sequence[Observation],
    anchor_obs: Sequence[Observation],
    max_offset_hours: float = 18.0,
) -> Tuple[Optional[int], Optional[float]]:
    """
    Estimates a constant camera clock offset (in seconds, added to photo timestamps)
    by matching EXIF anchors against the timeline observations across ±max_offset_hours.
    Returns (offset_seconds, median_residual_meters) or (None, None) if insufficient overlap.
    """
    if len(anchor_obs) < 2 or len(timeline_obs) < 2:
        return None, None

    tl = sorted(timeline_obs, key=lambda o: o.timestamp_ms)
    tl_ts = [o.timestamp_ms for o in tl]
    anchors = list(anchor_obs[:200])  # Bound work on huge libraries

    def _eval_offset(offset_s: int) -> Tuple[int, float]:
        offset_ms = offset_s * 1000
        dists: List[float] = []
        for a in anchors:
            t = a.timestamp_ms + offset_ms
            pos = bisect.bisect_left(tl_ts, t)
            if pos < len(tl) and tl_ts[pos] == t:
                dists.append(haversine_m(a.lat, a.lon, tl[pos].lat, tl[pos].lon))
            elif 0 < pos < len(tl) and (tl_ts[pos] - tl_ts[pos - 1]) <= 1800_000:
                o0 = tl[pos - 1]
                o1 = tl[pos]
                alpha = (t - o0.timestamp_ms) / max(1.0, float(o1.timestamp_ms - o0.timestamp_ms))
                ilat = o0.lat + alpha * (o1.lat - o0.lat)
                ilon = o0.lon + alpha * _wrap_lon_delta(o1.lon - o0.lon)
                dists.append(haversine_m(a.lat, a.lon, ilat, ilon))
            else:
                best_obs: Optional[Observation] = None
                best_dt = 300_000  # 5 min max edge match
                for cand_idx in (pos - 1, pos):
                    if 0 <= cand_idx < len(tl):
                        dt = abs(tl_ts[cand_idx] - t)
                        if dt <= best_dt:
                            best_dt = dt
                            best_obs = tl[cand_idx]
                if best_obs is not None:
                    dists.append(haversine_m(a.lat, a.lon, best_obs.lat, best_obs.lon))
        if len(dists) < 2:
            return len(dists), float("inf")
        dists.sort()
        med = dists[len(dists) // 2]
        return len(dists), med

    # Coarse grid: every 15 minutes across [-18h, +18h] (catches timezone shifts cleanly)
    max_s = int(max_offset_hours * 3600)
    best_offset = 0
    best_count, best_med = _eval_offset(0)

    for offset_s in range(-max_s, max_s + 1, 900):
        cnt, med = _eval_offset(offset_s)
        if cnt >= 2 and (med < best_med - 5.0 or (abs(med - best_med) <= 5.0 and abs(offset_s) < abs(best_offset))):
            best_offset = offset_s
            best_count = cnt
            best_med = med

    if best_count < 2 or not math.isfinite(best_med):
        return None, None

    # Fine grid: every 10 seconds within ±10 minutes of best coarse offset
    coarse_center = best_offset
    for offset_s in range(coarse_center - 600, coarse_center + 601, 10):
        cnt, med = _eval_offset(offset_s)
        if cnt >= 2 and (med < best_med - 1.0 or (abs(med - best_med) <= 1.0 and abs(offset_s) < abs(best_offset))):
            best_offset = offset_s
            best_med = med

    # Only adopt a non-zero offset if it meaningfully improves over 0 s
    zero_cnt, zero_med = _eval_offset(0)
    if zero_cnt >= 2 and zero_med <= best_med + 15.0:
        return 0, round(zero_med, 1)
    return best_offset, round(best_med, 1)


def _confidence_bucket(accuracy_m: float) -> str:
    if accuracy_m <= 50.0:
        return "high"
    if accuracy_m <= 250.0:
        return "medium"
    return "low"


def _rdp_simplify(
    points: List[Tuple[float, float, int]],
    epsilon_m: float,
) -> List[Tuple[float, float, int]]:
    if len(points) <= 2 or epsilon_m <= 0.0:
        return points
    ref_lat, ref_lon = points[0][0], points[0][1]
    pts_xy = [latlon_to_enu(p[0], p[1], ref_lat, ref_lon) for p in points]

    def _perp_dist(idx: int, start: int, end: int) -> float:
        x0, y0 = pts_xy[idx]
        x1, y1 = pts_xy[start]
        x2, y2 = pts_xy[end]
        dx = x2 - x1
        dy = y2 - y1
        if dx == 0.0 and dy == 0.0:
            return math.hypot(x0 - x1, y0 - y1)
        t = max(0.0, min(1.0, ((x0 - x1) * dx + (y0 - y1) * dy) / (dx * dx + dy * dy)))
        return math.hypot(x0 - (x1 + t * dx), y0 - (y1 + t * dy))

    keep = [False] * len(points)
    keep[0] = True
    keep[-1] = True
    stack = [(0, len(points) - 1)]
    while stack:
        s, e = stack.pop()
        if e - s <= 1:
            continue
        max_d = -1.0
        max_i = -1
        for i in range(s + 1, e):
            d = _perp_dist(i, s, e)
            if d > max_d:
                max_d = d
                max_i = i
        if max_d > epsilon_m and max_i != -1:
            keep[max_i] = True
            stack.append((s, max_i))
            stack.append((max_i, e))
    return [points[i] for i, flag in enumerate(keep) if flag]


# ---------------------------------------------------------------------------
# Public Chaquopy / CLI JSON API
# ---------------------------------------------------------------------------

def inspect_timeline_json(file_path: str, device_tag: Optional[str] = None) -> str:
    """Inspects a Google Maps Timeline JSON or Takeout ZIP backup and returns summary metadata."""
    try:
        fmt, obs, visits, dev_tags = load_timeline_backup_with_meta(file_path, device_tag=device_tag)
        if fmt == "unknown":
            return json.dumps({
                "success": False,
                "format": "unknown",
                "error": "Unrecognized Google Maps Timeline JSON schema. Expected Timeline.json, iOS location-history.json, Takeout Records.json, or Semantic Location History.",
                "rawObservationCount": 0,
                "cleanObservationCount": 0,
                "visitCount": 0,
                "earliestTimestampMs": 0,
                "latestTimestampMs": 0,
                "deviceTags": [],
            })
        cleaned = deduplicate_and_filter_outliers(obs)
        earliest = cleaned[0].timestamp_ms if cleaned else 0
        latest = cleaned[-1].timestamp_ms if cleaned else 0
        return json.dumps({
            "success": True,
            "format": fmt,
            "rawObservationCount": len(obs),
            "cleanObservationCount": len(cleaned),
            "visitCount": len(visits),
            "earliestTimestampMs": earliest,
            "latestTimestampMs": latest,
            "deviceTags": dev_tags,
        })
    except Exception as exc:
        return json.dumps({
            "success": False,
            "error": str(exc),
        })


def estimate_locations_for_timestamps(
    timeline_path: str,
    queries_json: str,
    anchors_json: str = "[]",
    options_json: str = "{}",
) -> str:
    """
    Reconstructs trajectories from a Google Maps backup + optional EXIF anchors
    and estimates locations for each requested photo timestamp.
    """
    try:
        options = json.loads(options_json or "{}")
        device_tag = options.get("deviceTag") or None
        fmt, timeline_obs, visits, dev_tags = load_timeline_backup_with_meta(timeline_path, device_tag=device_tag)
        if fmt == "unknown":
            return json.dumps({
                "success": False,
                "format": "unknown",
                "error": "Unrecognized Google Maps Timeline JSON schema.",
                "estimates": [],
            })

        raw_queries = json.loads(queries_json or "[]")
        raw_anchors = json.loads(anchors_json or "[]")

        max_gap_s = float(options.get("maxGapSeconds", 7200.0))
        max_extrap_s = float(options.get("maxExtrapolationSeconds", 1800.0))
        allow_boundary = bool(options.get("allowBoundaryExtrapolation", False))
        accel_var = float(options.get("processNoiseAccelVar", 0.05))
        max_output_acc_m = float(options.get("maxAccuracyMeters", 1500.0))
        thin_bucket_s = float(options.get("thinBucketSeconds", 15.0))

        anchor_obs = parse_anchor_observations(raw_anchors)

        # Clock offset: explicit manual override OR automatic solve against EXIF anchors
        manual_offset = options.get("clockOffsetSeconds")
        auto_solve = bool(options.get("autoSolveClockOffset", True))
        solved_offset_s: Optional[int] = None
        solved_residual_m: Optional[float] = None
        if manual_offset is not None:
            applied_offset_s = int(round(float(manual_offset)))
        elif auto_solve and len(anchor_obs) >= 2 and len(timeline_obs) >= 2:
            solved_offset_s, solved_residual_m = _solve_clock_offset(timeline_obs, anchor_obs)
            applied_offset_s = solved_offset_s or 0
        else:
            applied_offset_s = 0

        # Shift anchor timestamps by applied_offset_s so anchors align with timeline time
        if applied_offset_s != 0 and anchor_obs:
            shift_ms = applied_offset_s * 1000
            aligned_anchors = [
                Observation(a.timestamp_ms + shift_ms, a.lat, a.lon, a.accuracy_m, a.source, a.altitude_m, a.device_tag)
                for a in anchor_obs
            ]
        else:
            aligned_anchors = anchor_obs

        # Hard-lock visits & calibrate visit accuracy against observed indoor scatter
        calibrated_tl, visit_index = _calibrate_visits_and_filter_observations(timeline_obs, visits)
        all_obs = calibrated_tl + aligned_anchors

        # Pre-parse query timestamps so we only RTS-smooth timeline segments near non-visit queries
        parsed_queries: List[Tuple[str, int]] = []
        non_visit_query_ts: List[int] = []
        for q in raw_queries:
            if not isinstance(q, dict):
                continue
            q_id = str(q.get("id") or q.get("uri") or "")
            raw_ts = parse_timestamp_ms(q.get("timestampMs") if "timestampMs" in q else q.get("timestamp_ms"))
            if not q_id or raw_ts is None:
                continue
            ts = raw_ts + applied_offset_s * 1000
            parsed_queries.append((q_id, ts))
            if visit_index.find(ts) is None:
                non_visit_query_ts.append(ts)

        query_margin_ms = int(max(max_gap_s, max_extrap_s) * 1000.0) + 60_000
        segments = build_smoothed_segments(
            all_obs,
            max_gap_seconds=max_gap_s,
            accel_var=accel_var,
            thin_bucket_seconds=thin_bucket_s,
            query_timestamps_ms=non_visit_query_ts,
            query_margin_ms=query_margin_ms,
        )

        # Index aligned EXIF anchors for fast lookup inside visit windows
        aligned_anchors_sorted = sorted(aligned_anchors, key=lambda o: o.timestamp_ms)
        anchor_ts = [a.timestamp_ms for a in aligned_anchors_sorted]

        seg_starts = [s.timestamps_ms[0] for s in segments]
        results: List[Dict[str, Any]] = []
        matched_count = 0

        for q_id, ts in parsed_queries:

            # 1. Hard-lock visit check (O(log N))
            visit = visit_index.find(ts)
            best_candidate: Optional[Tuple[float, float, float, float, str, Optional[float]]] = None

            if visit is not None:
                # Inside a visit, ALWAYS lock to the visit centroid with scatter-calibrated accuracy
                # unless an actual EXIF camera anchor is within 60 s of the photo.
                best_candidate = (visit.lat, visit.lon, visit.accuracy_m, 0.0, "visit_lock", None)
                if anchor_ts:
                    apos = bisect.bisect_left(anchor_ts, ts)
                    for ai in (apos - 1, apos):
                        if 0 <= ai < len(aligned_anchors_sorted):
                            anc = aligned_anchors_sorted[ai]
                            gap_s = abs(ts - anc.timestamp_ms) / 1000.0
                            if gap_s <= 60.0 and anc.accuracy_m < visit.accuracy_m:
                                anc_acc = math.hypot(anc.accuracy_m, gap_s * 1.5)
                                if anc_acc < best_candidate[2]:
                                    best_candidate = (anc.lat, anc.lon, anc_acc, gap_s, "exif_anchor_near", anc.altitude_m)
            elif segments:
                pos = bisect.bisect_right(seg_starts, ts)
                candidate_indices = []
                if pos - 1 >= 0:
                    candidate_indices.append(pos - 1)
                if pos < len(segments):
                    candidate_indices.append(pos)
                for si in candidate_indices:
                    cand = _query_segment_at_time(
                        segments[si],
                        ts,
                        max_extrap_s,
                        allow_boundary_extrapolation=allow_boundary,
                    )
                    if cand is not None:
                        if best_candidate is None or cand[2] < best_candidate[2]:
                            best_candidate = cand

            if best_candidate is None:
                continue

            lat, lon, acc_m, gap_s, source, alt_m = best_candidate
            if acc_m > max_output_acc_m:
                continue

            matched_count += 1
            entry: Dict[str, Any] = {
                "id": q_id,
                "latitude": round(lat, 7),
                "longitude": round(lon, 7),
                "accuracyMeters": round(acc_m, 1),
                "nearestGapSeconds": round(gap_s, 1),
                "confidence": _confidence_bucket(acc_m),
                "source": source,
            }
            if alt_m is not None and math.isfinite(alt_m):
                entry["altitudeMeters"] = round(alt_m, 1)
            results.append(entry)

        payload: Dict[str, Any] = {
            "success": True,
            "format": fmt,
            "observationCount": len(all_obs),
            "anchorCount": len(anchor_obs),
            "visitCount": len(visits),
            "segmentCount": len(segments),
            "queryCount": len(raw_queries),
            "matchedCount": matched_count,
            "appliedClockOffsetSeconds": applied_offset_s,
            "accuracyDefinition": "horizontal_68_percent_radius_m",
            "deviceTags": dev_tags,
            "estimates": results,
        }
        if solved_offset_s is not None:
            payload["solvedClockOffsetSeconds"] = solved_offset_s
        if solved_residual_m is not None:
            payload["clockOffsetResidualMeters"] = solved_residual_m
        return json.dumps(payload)
    except Exception as exc:
        return json.dumps({
            "success": False,
            "error": str(exc),
            "estimates": [],
        })


def reconstruct_trajectory_polylines(
    timeline_path: str,
    start_ms: int = 0,
    end_ms: int = 0,
    anchors_json: str = "[]",
    simplify_epsilon_m: float = 15.0,
    max_gap_seconds: float = 7200.0,
    device_tag: Optional[str] = None,
) -> str:
    """
    Returns smoothed, simplified trajectory polylines ready for Map View rendering.
    """
    try:
        fmt, timeline_obs, visits, _ = load_timeline_backup_with_meta(timeline_path, device_tag=device_tag)
        if fmt == "unknown":
            return json.dumps({
                "success": False,
                "format": "unknown",
                "error": "Unrecognized Google Maps Timeline JSON schema.",
                "segments": [],
            })
        anchor_obs = parse_anchor_observations(json.loads(anchors_json or "[]"))
        calibrated_tl, _ = _calibrate_visits_and_filter_observations(timeline_obs, visits)
        all_obs = calibrated_tl + anchor_obs
        if start_ms > 0:
            all_obs = [o for o in all_obs if o.timestamp_ms >= start_ms]
        if end_ms > 0:
            all_obs = [o for o in all_obs if o.timestamp_ms <= end_ms]

        segments = build_smoothed_segments(all_obs, max_gap_seconds=max_gap_seconds)
        out_segments: List[Dict[str, Any]] = []
        for seg in segments:
            pts: List[Tuple[float, float, int]] = []
            for ts, st in zip(seg.timestamps_ms, seg.states):
                lat, lon = enu_to_latlon(st[0], st[1], seg.ref_lat, seg.ref_lon)
                pts.append((lat, lon, ts))
            simplified = _rdp_simplify(pts, simplify_epsilon_m)
            out_segments.append({
                "startTimestampMs": seg.timestamps_ms[0],
                "endTimestampMs": seg.timestamps_ms[-1],
                "pointCount": len(simplified),
                "points": [
                    {"lat": round(p[0], 6), "lon": round(p[1], 6), "timestampMs": p[2]}
                    for p in simplified
                ],
            })

        return json.dumps({
            "success": True,
            "format": fmt,
            "segmentCount": len(out_segments),
            "segments": out_segments,
        })
    except Exception as exc:
        return json.dumps({
            "success": False,
            "error": str(exc),
            "segments": [],
        })
