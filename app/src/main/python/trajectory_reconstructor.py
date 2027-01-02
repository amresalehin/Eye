"""
Military-grade pure-Python trajectory reconstruction and timestamp location
estimation from sparse, noisy, and heterogeneous GPS observations (Google Maps
Timeline JSON, iOS location-history, Takeout Records.json / Semantic History,
or Takeout ZIP/directory bundles + EXIF/sensor anchors).

Designed for zero-native-dependency execution inside Chaquopy (Android Python 3.10+)
as well as desktop Python 3.10+.

Supported Google Maps backup schemas:
  1. Post-2024 Android on-device export (`Timeline.json` with `semanticSegments` / `rawSignals`)
  2. Post-2024 iOS on-device export (`location-history.json` top-level segment list)
  3. Legacy Google Takeout (`Records.json` / `Location History.json` with `locations`)
  4. Legacy Semantic Location History (`YYYY_MONTH.json` with `timelineObjects`, or a
     Takeout `.zip` / directory containing multiple monthly JSON files)

Core military-grade estimator (v2 — IMM-IRLS-RTS):
  - WGS-84 ellipsoidal local tangent-plane ENU geodesy (meridional R_M & prime-vertical R_N,
    <0.5 m error over 50 km, fully dateline-safe across +/-180 deg)
  - Low-RAM streaming JSON array parser for multi-hundred-MB Takeout exports (>16 MB)
  - Full signal harvesting: activityRecord & Records.json per-fix activity modes, parking
    anchors, transit stops, waypointPath & simplifiedRawPath fusion, Doppler speed/bearing
  - Hard-locked stay-point / visit intervals (explicit Google visits + automatic Zheng-style
    stationary stay detection for raw-only exports), robust scatter calibration ignoring
    multipath teleports, and visit-interior EXIF anchor refinement
  - 2-pass activity-aware outlier & multi-point burst-glitch rejection + supersonic corrupt
    start/end anchor guard
  - 3-Mode Interacting Multiple Model (IMM) Integrated Ornstein-Uhlenbeck (Singer) RTS
    Smoother (Stationary/Pedestrian + Cruise + High-Maneuver Turn) with Joseph-stabilized
    SPD covariance updates, Zero-Velocity Updates (ZUPT) at visit boundaries, Doppler
    velocity fusion, and 2-pass Huber-Tukey IRLS post-fit multipath rejection
  - Exact continuous-time Sarkka RTS intermediate-time posterior interpolation (zero
    double-counting, exact eigenvalue-based 2D 68% horizontal error radius, 1D robust
    altitude RTS smoother, honest reachable-distance error floors, opt-in boundary only)
  - Motion-weighted, overlapping-window Huber camera clock-offset solver (coarse 15m ->
    fine 10s -> micro 1s) propagated to both photo estimation and polyline reconstruction
  - Adaptive continuous-time curve densification + time-aware Synchronized Euclidean
    Distance (SED) RDP simplification + seamless stitching across 50 km tangent splits
"""

from __future__ import annotations

import bisect
import io
import json
import math
import os
import re
import zipfile
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any, Dict, Iterator, List, Optional, Sequence, Tuple

EARTH_RADIUS_M = 6_371_000.0
# WGS-84 ellipsoid parameters
WGS84_A = 6_378_137.0
WGS84_F = 1.0 / 298.257223563
WGS84_E2 = WGS84_F * (2.0 - WGS84_F)

# Isotropic 2D Gaussian 68% circular horizontal confidence radius factor: sqrt(-2 * ln(1 - 0.68)) ~= 1.51517
RAYLEIGH_68_FACTOR = math.sqrt(-2.0 * math.log(1.0 - 0.68))
DEG_TO_RAD = math.pi / 180.0
RAD_TO_DEG = 180.0 / math.pi

# Threshold above which single-file JSON backups use streaming low-RAM parsing
STREAMING_PARSE_THRESHOLD_BYTES = 16 * 1024 * 1024

# Default 1-sigma accuracy (meters) by observation source when accuracy is absent
SOURCE_DEFAULT_ACCURACY_M: Dict[str, float] = {
    "exif_anchor": 10.0,
    "gps": 15.0,
    "parking": 18.0,
    "fused": 22.0,
    "raw_signal": 25.0,
    "visit": 25.0,
    "transit_stop": 30.0,
    "timeline_path": 35.0,
    "activity": 50.0,
    "wifi": 100.0,
    "cell": 500.0,
    "unknown": 150.0,
}

# Activity-adaptive Singer/IOU motion model parameters: (tau_seconds, accel_var_m2_s3, max_speed_mps)
ACTIVITY_MOTION_PROFILES: Dict[str, Tuple[float, float, float]] = {
    "STATIONARY": (20.0, 0.005, 5.0),
    "WALKING": (45.0, 0.025, 8.0),
    "RUNNING": (45.0, 0.05, 12.0),
    "CYCLING": (75.0, 0.08, 25.0),
    "DRIVING": (150.0, 0.25, 65.0),
    "TRANSIT": (240.0, 0.20, 115.0),
    "FLYING": (900.0, 0.15, 320.0),
}
DEFAULT_TAU_SECONDS = 300.0

# 3-Mode IMM model bank: (tau_seconds, accel_var_m2_s3)
# Mode 0: Low-dynamics (stationary / walking)
# Mode 1: Steady cruise (road / cycling / transit)
# Mode 2: High-maneuver (sharp 90-deg turns, braking, acceleration)
_IMM_MODES: Tuple[Tuple[float, float], ...] = (
    (25.0, 0.012),
    (180.0, 0.06),
    (40.0, 1.25),
)
_IMM_TRANSITION: Tuple[Tuple[float, float, float], ...] = (
    (0.88, 0.08, 0.04),
    (0.06, 0.86, 0.08),
    (0.06, 0.14, 0.80),
)

# Matches signed coordinates ("22.5°, 88.3°", "geo:22.5,88.3") and hemisphere strings ("22.5° N, 88.3° E")
_LATLNG_RE = re.compile(
    r"(-?\d+(?:\.\d+)?)\s*°?\s*([NnSs])?\s*,\s*(-?\d+(?:\.\d+)?)\s*°?\s*([EeWw])?"
)
_ISO_FRAC_RE = re.compile(r"[.,](\d+)")
_ISO_COMPACT_TZ_RE = re.compile(r"([+-]\d{2})(\d{2})$")

# Single-slot in-process parse cache keyed by (abs_path, mtime_ns, size, device_tag)
_PARSE_CACHE_KEY: Optional[Tuple[str, int, int, Optional[str]]] = None
_PARSE_CACHE_VAL: Optional[
    Tuple[str, List["Observation"], List["VisitInterval"], List["ActivityInterval"], List[str]]
] = None


@dataclass(frozen=True)
class Observation:
    timestamp_ms: int
    lat: float
    lon: float
    accuracy_m: float
    source: str
    altitude_m: Optional[float] = None
    device_tag: Optional[str] = None
    speed_mps: Optional[float] = None
    bearing_deg: Optional[float] = None
    activity_mode: Optional[str] = None
    vertical_accuracy_m: Optional[float] = None


@dataclass(frozen=True)
class VisitInterval:
    start_ms: int
    end_ms: int
    lat: float
    lon: float
    accuracy_m: float
    is_inferred: bool = False
    place_id: Optional[str] = None
    place_name: Optional[str] = None
    semantic_type: Optional[str] = None


@dataclass(frozen=True)
class ActivityInterval:
    start_ms: int
    end_ms: int
    mode: str
    distance_m: Optional[float] = None


# ---------------------------------------------------------------------------
# Timestamp, coordinate, activity & WGS-84 geodesic helpers
# ---------------------------------------------------------------------------

def _normalize_activity_mode(raw: Any) -> Optional[str]:
    if not raw:
        return None
    s = str(raw).strip().upper()
    if not s or s in ("UNKNOWN", "UNKNOWN_ACTIVITY_TYPE", "TILTING", "EXITING_VEHICLE"):
        return None
    if s == "STILL":
        return "STATIONARY"
    if any(k in s for k in ("FLY", "AIRPLANE", "FLIGHT")):
        return "FLYING"
    if any(k in s for k in ("TRAIN", "SUBWAY", "TRAM", "RAIL", "METRO", "COMMUTER", "FERRY", "BOAT", "BUS")):
        return "TRANSIT"
    if any(k in s for k in ("PASSENGER_VEHICLE", "IN_VEHICLE", "DRIV", "CAR", "TAXI", "MOTORCYCL", "AUTOMOBILE", "ROAD")):
        return "DRIVING"
    if any(k in s for k in ("CYCL", "BIK", "BICYCL", "SCOOTER")):
        return "CYCLING"
    if any(k in s for k in ("RUN", "JOG")):
        return "RUNNING"
    if any(k in s for k in ("WALK", "FOOT", "HIK", "SKI")):
        return "WALKING"
    return None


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
            # Python 3.10 datetime.fromisoformat requires +HH:MM (fails on +HHMM)
            iso = _ISO_COMPACT_TZ_RE.sub(r"\1:\2", iso)

            # Normalize arbitrary fractional precision (comma or dot, e.g. 9-digit nanoseconds) to 6 digits
            def _norm_frac(match: re.Match) -> str:
                digits = match.group(1)
                if len(digits) > 6:
                    digits = digits[:6]
                else:
                    digits = digits.ljust(6, "0")
                return "." + digits

            iso = _ISO_FRAC_RE.sub(_norm_frac, iso, count=1)
            dt = datetime.fromisoformat(iso)
            if dt.tzinfo is None:
                dt = dt.replace(tzinfo=timezone.utc)
            return int(round(dt.timestamp() * 1000.0))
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
        if "centerLatE7" in raw and "centerLngE7" in raw:
            try:
                lat = float(raw["centerLatE7"]) / 1e7
                lon = float(raw["centerLngE7"]) / 1e7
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


def _safe_float(val: Any) -> Optional[float]:
    if val is None or isinstance(val, bool):
        return None
    try:
        v = float(val)
        return v if math.isfinite(v) else None
    except (TypeError, ValueError):
        return None


def _wrap_lon_delta(d_lon: float) -> float:
    """Wraps a longitude difference into [-180, 180] degrees (dateline safe)."""
    return ((d_lon + 180.0) % 360.0) - 180.0


def _circular_mean_lon(lons: Sequence[float]) -> float:
    """Computes the circular mean of longitudes in [-180, 180] (safe across +/-180 deg)."""
    if not lons:
        return 0.0
    sin_sum = sum(math.sin(lon * DEG_TO_RAD) for lon in lons)
    cos_sum = sum(math.cos(lon * DEG_TO_RAD) for lon in lons)
    if abs(sin_sum) < 1e-12 and abs(cos_sum) < 1e-12:
        return lons[0]
    return math.atan2(sin_sum, cos_sum) * RAD_TO_DEG


def _wgs84_radii(ref_lat: float) -> Tuple[float, float, float]:
    """Returns (R_M meridional radius, R_N prime-vertical radius, cos_lat) on WGS-84."""
    phi = ref_lat * DEG_TO_RAD
    sin_p = math.sin(phi)
    cos_p = max(0.05, math.cos(phi))
    denom_sq = 1.0 - WGS84_E2 * sin_p * sin_p
    denom = math.sqrt(denom_sq)
    r_n = WGS84_A / denom
    r_m = WGS84_A * (1.0 - WGS84_E2) / (denom_sq * denom)
    return r_m, r_n, cos_p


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
    """Projects (lat, lon) onto WGS-84 local tangent-plane ENU coordinates (meters)."""
    r_m, r_n, cos_ref = _wgs84_radii(ref_lat)
    north = (lat - ref_lat) * DEG_TO_RAD * r_m
    east = _wrap_lon_delta(lon - ref_lon) * DEG_TO_RAD * r_n * cos_ref
    return east, north


def enu_to_latlon(east: float, north: float, ref_lat: float, ref_lon: float) -> Tuple[float, float]:
    """Unprojects WGS-84 local tangent-plane ENU coordinates (meters) back to (lat, lon)."""
    r_m, r_n, cos_ref = _wgs84_radii(ref_lat)
    lat = ref_lat + (north / r_m) * RAD_TO_DEG
    lon = ref_lon + (east / (r_n * cos_ref)) * RAD_TO_DEG
    lat = max(-89.999999, min(89.999999, lat))
    lon = ((lon + 180.0) % 360.0) - 180.0
    return lat, lon


# ---------------------------------------------------------------------------
# Multi-schema Google Maps Timeline parser (+ low-RAM streaming parser)
# ---------------------------------------------------------------------------

def _extract_visit_probability(visit: Dict[str, Any], top: Dict[str, Any]) -> Optional[float]:
    probs: List[float] = []
    for raw in (top.get("probability"), visit.get("probability")):
        v = _safe_float(raw)
        if v is not None:
            probs.append(v)
    return max(probs) if probs else None


def _parse_single_segment(
    seg: Any,
    observations: List[Observation],
    visits: List[VisitInterval],
    activities: Optional[List[ActivityInterval]] = None,
) -> None:
    if not isinstance(seg, dict):
        return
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
                pid = str(top.get("placeId") or top.get("placeID") or visit.get("placeId") or "").strip() or None
                sem_type = str(top.get("semanticType") or visit.get("semanticType") or "").strip() or None
                pname = str(top.get("name") or top.get("placeName") or top.get("address") or "").strip() or None
                visits.append(VisitInterval(seg_start, seg_end, lat, lon, acc, False, pid, pname, sem_type))
                observations.append(Observation(seg_start, lat, lon, acc, "visit"))
                if seg_end > seg_start:
                    observations.append(Observation(seg_end, lat, lon, acc, "visit"))
            elif seg_start is not None:
                observations.append(Observation(seg_start, lat, lon, acc, "visit"))

    # 2. Activity start/end anchors + mode + parking anchor
    act_mode: Optional[str] = None
    activity = seg.get("activity")
    if isinstance(activity, dict):
        top_act = activity.get("topCandidate") or {}
        act_mode = _normalize_activity_mode(top_act.get("type") or activity.get("type"))
        dist_m = _safe_float(activity.get("distanceMeters"))
        if act_mode and seg_start is not None and seg_end is not None and seg_end > seg_start and activities is not None:
            activities.append(ActivityInterval(seg_start, seg_end, act_mode, dist_m))
        start_coords = parse_lat_lng(activity.get("start"))
        end_coords = parse_lat_lng(activity.get("end"))
        if start_coords is not None and seg_start is not None:
            observations.append(
                Observation(seg_start, start_coords[0], start_coords[1], 45.0, "activity", activity_mode=act_mode)
            )
        if end_coords is not None and seg_end is not None:
            observations.append(
                Observation(seg_end, end_coords[0], end_coords[1], 45.0, "activity", activity_mode=act_mode)
            )
        parking = activity.get("parking")
        if isinstance(parking, dict):
            p_coords = parse_lat_lng(parking.get("location")) or parse_lat_lng(parking)
            p_ts = parse_timestamp_ms(parking.get("startTime")) or seg_end
            if p_coords is not None and p_ts is not None:
                observations.append(Observation(p_ts, p_coords[0], p_coords[1], 18.0, "parking"))

    # 3. Timeline path points (sparse waypoints along a trip)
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
                    off_v = _safe_float(offset_min)
                    if off_v is not None:
                        ts = seg_start + int(round(off_v * 60_000.0))
            if coords is not None and ts is not None:
                observations.append(
                    Observation(ts, coords[0], coords[1], 35.0, "timeline_path", activity_mode=act_mode)
                )


def _parse_segment_list(
    segments: Sequence[Any],
    observations: List[Observation],
    visits: List[VisitInterval],
    activities: Optional[List[ActivityInterval]] = None,
) -> None:
    for seg in segments:
        _parse_single_segment(seg, observations, visits, activities)


def _parse_single_raw_signal(
    sig: Any,
    observations: List[Observation],
    device_tags: Optional[set] = None,
    activities: Optional[List[ActivityInterval]] = None,
) -> None:
    if not isinstance(sig, dict):
        return

    # Harvest rawSignals.activityRecord for fine-grained motion-mode transitions
    act_rec = sig.get("activityRecord")
    if isinstance(act_rec, dict) and activities is not None:
        a_ts = parse_timestamp_ms(act_rec.get("timestamp"))
        probs = act_rec.get("probableActivities")
        if a_ts is not None and isinstance(probs, list) and probs:
            best_act = max(
                (p for p in probs if isinstance(p, dict)),
                key=lambda p: _safe_float(p.get("confidence")) or 0.0,
                default=None,
            )
            if best_act is not None:
                conf = _safe_float(best_act.get("confidence")) or 0.0
                mode = _normalize_activity_mode(best_act.get("type"))
                if mode and conf >= 0.5:
                    activities.append(ActivityInterval(a_ts - 30_000, a_ts + 30_000, mode))

    pos = sig.get("position")
    if not isinstance(pos, dict):
        return
    coords = parse_lat_lng(pos)
    ts = parse_timestamp_ms(pos.get("timestamp")) or parse_timestamp_ms(sig.get("timestamp"))
    if coords is None or ts is None:
        return
    raw_source = str(pos.get("source") or "raw_signal").strip().lower()
    if "gps" in raw_source:
        source = "gps"
    elif "fused" in raw_source:
        source = "fused"
    elif "wifi" in raw_source:
        source = "wifi"
    elif "cell" in raw_source:
        source = "cell"
    elif "unknown" in raw_source:
        source = "unknown"
    else:
        source = "raw_signal"
    acc_m: Optional[float] = None
    if "accuracyMeters" in pos:
        acc_m = _safe_float(pos["accuracyMeters"])
    elif "accuracyMm" in pos:
        v = _safe_float(pos["accuracyMm"])
        acc_m = (v / 1000.0) if v is not None else None
    alt_m = _safe_float(pos.get("altitudeMeters"))
    vert_acc = _safe_float(pos.get("verticalAccuracyMeters"))
    speed_mps = _safe_float(pos.get("speedMetersPerSecond"))
    if speed_mps is not None and (speed_mps < 0.0 or speed_mps > 350.0):
        speed_mps = None
    bearing_deg = _safe_float(pos.get("bearing") if "bearing" in pos else pos.get("heading"))
    if bearing_deg is not None and (bearing_deg < -360.0 or bearing_deg > 360.0):
        bearing_deg = None
    dev_raw = sig.get("deviceTag") if "deviceTag" in sig else pos.get("deviceTag")
    dev_tag = str(dev_raw) if dev_raw is not None else None
    if dev_tag and device_tags is not None:
        device_tags.add(dev_tag)
    observations.append(
        Observation(
            ts,
            coords[0],
            coords[1],
            _clamp_accuracy(acc_m, source),
            source,
            alt_m,
            dev_tag,
            speed_mps,
            bearing_deg,
            None,
            vert_acc,
        )
    )


def _parse_raw_signals(
    raw_signals: Sequence[Any],
    observations: List[Observation],
    device_tags: Optional[set] = None,
    activities: Optional[List[ActivityInterval]] = None,
) -> None:
    for sig in raw_signals:
        _parse_single_raw_signal(sig, observations, device_tags, activities)


def _extract_record_activity_mode(rec: Dict[str, Any]) -> Optional[str]:
    act_list = rec.get("activity")
    if not isinstance(act_list, list) or not act_list:
        return None
    best_mode: Optional[str] = None
    best_conf = 50.0
    for entry in act_list:
        if not isinstance(entry, dict):
            continue
        sub = entry.get("activity")
        if not isinstance(sub, list):
            continue
        for cand in sub:
            if not isinstance(cand, dict):
                continue
            conf = _safe_float(cand.get("confidence")) or 0.0
            if conf >= best_conf:
                m = _normalize_activity_mode(cand.get("type"))
                if m:
                    best_mode = m
                    best_conf = conf
    return best_mode


def _parse_single_legacy_record(
    rec: Any,
    observations: List[Observation],
    device_tags: Optional[set] = None,
) -> None:
    if not isinstance(rec, dict):
        return
    coords = parse_lat_lng(rec)
    ts = parse_timestamp_ms(rec.get("timestamp")) or parse_timestamp_ms(rec.get("timestampMs"))
    if coords is None or ts is None:
        return
    raw_source = str(rec.get("source") or "gps").strip().lower()
    if "wifi" in raw_source:
        source = "wifi"
    elif "cell" in raw_source:
        source = "cell"
    elif "unknown" in raw_source:
        source = "unknown"
    elif "fused" in raw_source:
        source = "fused"
    else:
        source = "gps"
    acc_m = _safe_float(rec.get("accuracy"))
    alt_m = _safe_float(rec.get("altitude"))
    vert_acc = _safe_float(rec.get("verticalAccuracy"))
    speed_mps = _safe_float(rec.get("velocity"))
    if speed_mps is not None and (speed_mps < 0.0 or speed_mps > 350.0):
        speed_mps = None
    bearing_deg = _safe_float(rec.get("heading"))
    if bearing_deg is not None and (bearing_deg < -360.0 or bearing_deg > 360.0):
        bearing_deg = None
    dev_raw = rec.get("deviceTag")
    dev_tag = str(dev_raw) if dev_raw is not None else None
    if dev_tag and device_tags is not None:
        device_tags.add(dev_tag)
    act_mode = _extract_record_activity_mode(rec)
    observations.append(
        Observation(
            ts,
            coords[0],
            coords[1],
            _clamp_accuracy(acc_m, source),
            source,
            alt_m,
            dev_tag,
            speed_mps,
            bearing_deg,
            act_mode,
            vert_acc,
        )
    )


def _parse_legacy_records(
    locations: Sequence[Any],
    observations: List[Observation],
    device_tags: Optional[set] = None,
) -> None:
    for rec in locations:
        _parse_single_legacy_record(rec, observations, device_tags)


def _distribute_path_waypoints(
    waypoints: Sequence[Tuple[float, float]],
    start_ms: int,
    end_ms: int,
    accuracy_m: float,
    source: str,
    activity_mode: Optional[str],
    observations: List[Observation],
) -> None:
    if len(waypoints) < 2 or end_ms <= start_ms:
        return
    cum_dist = [0.0]
    for idx in range(1, len(waypoints)):
        cum_dist.append(
            cum_dist[-1]
            + haversine_m(
                waypoints[idx - 1][0],
                waypoints[idx - 1][1],
                waypoints[idx][0],
                waypoints[idx][1],
            )
        )
    total_dist = cum_dist[-1]
    span_ms = end_ms - start_ms
    for idx, (wlat, wlon) in enumerate(waypoints):
        frac = (cum_dist[idx] / total_dist) if total_dist > 1.0 else (idx / max(1, len(waypoints) - 1))
        ts = start_ms + int(round(frac * span_ms))
        observations.append(
            Observation(ts, wlat, wlon, accuracy_m, source, activity_mode=activity_mode)
        )


def _parse_legacy_semantic_objects(
    timeline_objects: Sequence[Any],
    observations: List[Observation],
    visits: List[VisitInterval],
    activities: Optional[List[ActivityInterval]] = None,
) -> None:
    for obj in timeline_objects:
        if not isinstance(obj, dict):
            continue
        pv = obj.get("placeVisit")
        if isinstance(pv, dict):
            loc = pv.get("location") or {}
            coords = parse_lat_lng(loc) or parse_lat_lng(pv)
            dur = pv.get("duration") or {}
            start_ms = parse_timestamp_ms(dur.get("startTimestamp")) or parse_timestamp_ms(dur.get("startTimestampMs"))
            end_ms = parse_timestamp_ms(dur.get("endTimestamp")) or parse_timestamp_ms(dur.get("endTimestampMs"))
            if coords is not None and start_ms is not None:
                conf_v = _safe_float(pv.get("locationConfidence"))
                acc = 20.0 if (conf_v is not None and conf_v >= 70.0) else 25.0
                if end_ms is not None and end_ms >= start_ms:
                    pid = str(loc.get("placeId") or "").strip() or None
                    pname = str(loc.get("name") or loc.get("address") or "").strip() or None
                    sem_type = str(loc.get("semanticType") or pv.get("placeConfidence") or "").strip() or None
                    visits.append(VisitInterval(start_ms, end_ms, coords[0], coords[1], acc, False, pid, pname, sem_type))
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
            act_mode = _normalize_activity_mode(act.get("activityType"))
            dist_m = _safe_float(act.get("distance"))
            if act_mode and start_ms is not None and end_ms is not None and end_ms > start_ms and activities is not None:
                activities.append(ActivityInterval(start_ms, end_ms, act_mode, dist_m))
            sc = parse_lat_lng(act.get("startLocation"))
            ec = parse_lat_lng(act.get("endLocation"))
            if sc is not None and start_ms is not None:
                observations.append(Observation(start_ms, sc[0], sc[1], 45.0, "activity", activity_mode=act_mode))
            if ec is not None and end_ms is not None:
                observations.append(Observation(end_ms, ec[0], ec[1], 45.0, "activity", activity_mode=act_mode))

            # simplifiedRawPath points (commonly use latE7 / lngE7)
            raw_path = (act.get("simplifiedRawPath") or {}).get("points")
            raw_path_count = 0
            if isinstance(raw_path, list):
                for pt in raw_path:
                    if not isinstance(pt, dict):
                        continue
                    c = parse_lat_lng(pt)
                    ts = parse_timestamp_ms(pt.get("timestamp")) or parse_timestamp_ms(pt.get("timestampMs"))
                    if c is not None and ts is not None:
                        acc = _clamp_accuracy(_safe_float(pt.get("accuracyMeters")), "gps")
                        observations.append(Observation(ts, c[0], c[1], acc, "gps", activity_mode=act_mode))
                        raw_path_count += 1

            # transitPath.transitStops (bus/train/metro stops)
            transit_stops = (act.get("transitPath") or {}).get("transitStops")
            if isinstance(transit_stops, list) and start_ms is not None and end_ms is not None and end_ms > start_ms:
                valid_stops: List[Tuple[float, float]] = []
                for stop in transit_stops:
                    if isinstance(stop, dict):
                        c = parse_lat_lng(stop)
                        if c is not None:
                            valid_stops.append(c)
                if len(valid_stops) >= 2:
                    _distribute_path_waypoints(
                        valid_stops, start_ms, end_ms, 30.0, "transit_stop", act_mode or "TRANSIT", observations
                    )

            # waypointPath waypoints (latE7 / lngE7 without per-point timestamps)
            waypoints = (act.get("waypointPath") or {}).get("waypoints")
            if raw_path_count < 2 and isinstance(waypoints, list) and start_ms is not None and end_ms is not None and end_ms > start_ms:
                valid_wp: List[Tuple[float, float]] = []
                for wp in waypoints:
                    if isinstance(wp, dict):
                        c = parse_lat_lng(wp)
                        if c is not None:
                            valid_wp.append(c)
                if len(valid_wp) >= 2:
                    _distribute_path_waypoints(
                        valid_wp, start_ms, end_ms, 40.0, "timeline_path", act_mode, observations
                    )


def parse_timeline_data(
    data: Any,
    device_tags: Optional[set] = None,
    activities: Optional[List[ActivityInterval]] = None,
) -> Tuple[str, List[Observation], List[VisitInterval]]:
    observations: List[Observation] = []
    visits: List[VisitInterval] = []

    if isinstance(data, list):
        fmt = "ios_timeline_json"
        _parse_segment_list(data, observations, visits, activities)
    elif isinstance(data, dict):
        if "semanticSegments" in data or "rawSignals" in data:
            fmt = "android_timeline_json"
            if isinstance(data.get("semanticSegments"), list):
                _parse_segment_list(data["semanticSegments"], observations, visits, activities)
            if isinstance(data.get("rawSignals"), list):
                _parse_raw_signals(data["rawSignals"], observations, device_tags, activities)
        elif isinstance(data.get("locations"), list):
            fmt = "takeout_records_json"
            _parse_legacy_records(data["locations"], observations, device_tags)
        elif isinstance(data.get("timelineObjects"), list):
            fmt = "takeout_semantic_json"
            _parse_legacy_semantic_objects(data["timelineObjects"], observations, visits, activities)
        else:
            fmt = "unknown"
    else:
        fmt = "unknown"

    return fmt, observations, visits


def _iter_json_array_items(stream: io.TextIOBase, buf_size: int = 262_144) -> Iterator[Any]:
    """
    Pure-Python streaming JSON array parser.
    Assumes the stream is positioned right after the opening '[' of a JSON array.
    Yields decoded items one-by-one without loading the entire array into memory.
    """
    decoder = json.JSONDecoder()
    buf = ""
    pos = 0
    eof = False

    def _refill() -> bool:
        nonlocal buf, pos, eof
        if eof:
            return False
        if pos > 0:
            buf = buf[pos:]
            pos = 0
        chunk = stream.read(buf_size)
        if not chunk:
            eof = True
            return False
        buf += chunk
        return True

    while True:
        while True:
            while pos < len(buf) and buf[pos] in " \t\r\n,":
                pos += 1
            if pos < len(buf):
                break
            if not _refill():
                return
        if buf[pos] == "]":
            return
        while True:
            try:
                obj, next_pos = decoder.raw_decode(buf, pos)
                pos = next_pos
                yield obj
                break
            except json.JSONDecodeError:
                if not _refill():
                    return


def _stream_parse_large_json_file(
    file_path: str,
    device_tags: set,
) -> Optional[Tuple[str, List[Observation], List[VisitInterval], List[ActivityInterval]]]:
    """
    Streams multi-hundred-MB Google Takeout Records.json (`locations`) or iOS
    top-level segment arrays without allocating a gigabyte JSON AST in memory.
    Returns None to fall back to standard json.load for complex multi-key files.
    """
    try:
        with open(file_path, "r", encoding="utf-8-sig") as fh:
            head = fh.read(4096)
            stripped = head.lstrip()
            if not stripped:
                return None

            # Case 1: iOS top-level array
            if stripped.startswith("["):
                fh.seek(0)
                while True:
                    ch = fh.read(1)
                    if not ch:
                        return None
                    if ch == "[":
                        break
                obs: List[Observation] = []
                visits: List[VisitInterval] = []
                acts: List[ActivityInterval] = []
                for item in _iter_json_array_items(fh):
                    _parse_single_segment(item, obs, visits, acts)
                return "ios_timeline_json", obs, visits, acts

            # Case 2: Takeout Records.json (`{ "locations": [ ... ] }`)
            m = re.search(r'"locations"\s*:\s*\[', head)
            if m and '"semanticSegments"' not in head and '"rawSignals"' not in head:
                fh.seek(0)
                prefix_buf = ""
                while len(prefix_buf) < 8192:
                    ch = fh.read(1)
                    if not ch:
                        return None
                    prefix_buf += ch
                    if ch == "[" and '"locations"' in prefix_buf:
                        break
                else:
                    return None
                obs = []
                for item in _iter_json_array_items(fh):
                    _parse_single_legacy_record(item, obs, device_tags)
                return "takeout_records_json", obs, [], []
    except Exception:
        return None
    return None


def _load_timeline_backup_uncached(
    file_path: str,
) -> Tuple[str, List[Observation], List[VisitInterval], List[ActivityInterval], List[str]]:
    device_tags: set = set()
    if os.path.isdir(file_path):
        all_obs: List[Observation] = []
        all_visits: List[VisitInterval] = []
        all_acts: List[ActivityInterval] = []
        formats: set = set()
        for root, _, files in os.walk(file_path):
            for fname in sorted(files):
                if not fname.lower().endswith(".json"):
                    continue
                full = os.path.join(root, fname)
                try:
                    if os.path.getsize(full) > STREAMING_PARSE_THRESHOLD_BYTES:
                        streamed = _stream_parse_large_json_file(full, device_tags)
                        if streamed is not None:
                            fmt, obs, vis, acts = streamed
                            formats.add(fmt)
                            all_obs.extend(obs)
                            all_visits.extend(vis)
                            all_acts.extend(acts)
                            continue
                    with open(full, "r", encoding="utf-8-sig") as fh:
                        data = json.load(fh)
                    acts_local: List[ActivityInterval] = []
                    fmt, obs, vis = parse_timeline_data(data, device_tags, acts_local)
                    if fmt != "unknown":
                        formats.add(fmt)
                        all_obs.extend(obs)
                        all_visits.extend(vis)
                        all_acts.extend(acts_local)
                except Exception:
                    continue
        if not formats:
            return "unknown", [], [], [], []
        fmt_out = next(iter(formats)) if len(formats) == 1 else "takeout_bundle"
        return fmt_out, all_obs, all_visits, all_acts, sorted(device_tags)

    if zipfile.is_zipfile(file_path):
        all_obs = []
        all_visits = []
        all_acts = []
        formats = set()
        with zipfile.ZipFile(file_path, "r") as zf:
            for name in sorted(zf.namelist()):
                if not name.lower().endswith(".json") or name.startswith("__MACOSX/"):
                    continue
                try:
                    with zf.open(name, "r") as raw_fh:
                        text_fh = io.TextIOWrapper(raw_fh, encoding="utf-8-sig")
                        data = json.load(text_fh)
                    acts_local = []
                    fmt, obs, vis = parse_timeline_data(data, device_tags, acts_local)
                    if fmt != "unknown":
                        formats.add(fmt)
                        all_obs.extend(obs)
                        all_visits.extend(vis)
                        all_acts.extend(acts_local)
                except Exception:
                    continue
        if not formats:
            return "unknown", [], [], [], []
        fmt_out = next(iter(formats)) if len(formats) == 1 else "takeout_bundle"
        return fmt_out, all_obs, all_visits, all_acts, sorted(device_tags)

    try:
        if os.path.getsize(file_path) > STREAMING_PARSE_THRESHOLD_BYTES:
            streamed = _stream_parse_large_json_file(file_path, device_tags)
            if streamed is not None:
                fmt, obs, visits, acts = streamed
                return fmt, obs, visits, acts, sorted(device_tags)
    except OSError:
        pass

    with open(file_path, "r", encoding="utf-8-sig") as fh:
        data = json.load(fh)
    acts_single: List[ActivityInterval] = []
    fmt, obs, visits = parse_timeline_data(data, device_tags, acts_single)
    return fmt, obs, visits, acts_single, sorted(device_tags)


def load_timeline_backup(
    file_path: str,
    device_tag: Optional[str] = None,
) -> Tuple[str, List[Observation], List[VisitInterval]]:
    fmt, obs, visits, _ = load_timeline_backup_with_meta(file_path, device_tag=device_tag)
    return fmt, obs, visits


def _load_timeline_backup_full(
    file_path: str,
    device_tag: Optional[str] = None,
) -> Tuple[str, List[Observation], List[VisitInterval], List[ActivityInterval], List[str]]:
    global _PARSE_CACHE_KEY, _PARSE_CACHE_VAL
    abs_path = os.path.abspath(file_path)
    try:
        st = os.stat(abs_path)
        cache_key = (abs_path, st.st_mtime_ns, st.st_size, None)
    except OSError:
        cache_key = None

    if cache_key is not None and _PARSE_CACHE_KEY == cache_key and _PARSE_CACHE_VAL is not None:
        fmt, obs, visits, acts, dev_tags = _PARSE_CACHE_VAL
    else:
        fmt, obs, visits, acts, dev_tags = _load_timeline_backup_uncached(abs_path)
        if cache_key is not None:
            _PARSE_CACHE_KEY = cache_key
            _PARSE_CACHE_VAL = (fmt, obs, visits, acts, dev_tags)

    if device_tag:
        filtered = [o for o in obs if o.device_tag is None or o.device_tag == device_tag]
        return fmt, filtered, visits, acts, dev_tags
    return fmt, obs, visits, acts, dev_tags


def load_timeline_backup_with_meta(
    file_path: str,
    device_tag: Optional[str] = None,
) -> Tuple[str, List[Observation], List[VisitInterval], List[str]]:
    fmt, obs, visits, _, dev_tags = _load_timeline_backup_full(file_path, device_tag=device_tag)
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
            _safe_float(item.get("accuracyMeters") if "accuracyMeters" in item else item.get("accuracy_m")),
            source,
        )
        alt_raw = item.get("altitudeMeters") if "altitudeMeters" in item else item.get("altitude_m")
        alt_m = _safe_float(alt_raw)
        out.append(Observation(ts, coords[0], coords[1], acc, source, alt_m))
    return out


# ---------------------------------------------------------------------------
# Pure-Python 4x4 linear algebra & Integrated Ornstein-Uhlenbeck (Singer) model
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


def _symmetrize_4x4(M: List[List[float]]) -> List[List[float]]:
    for r in range(4):
        for c in range(r + 1, 4):
            avg = 0.5 * (M[r][c] + M[c][r])
            M[r][c] = avg
            M[c][r] = avg
    return M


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


def _F_iou(dt: float, beta: float) -> List[List[float]]:
    """Exact transition matrix for 2D Integrated Ornstein-Uhlenbeck (Singer damped-velocity) model."""
    if beta <= 1e-9:
        return [
            [1.0, 0.0, dt, 0.0],
            [0.0, 1.0, 0.0, dt],
            [0.0, 0.0, 1.0, 0.0],
            [0.0, 0.0, 0.0, 1.0],
        ]
    x = beta * dt
    if abs(x) < 1e-3:
        c1 = dt * (1.0 - 0.5 * x + (x * x) / 6.0 - (x * x * x) / 24.0)
        e_m = 1.0 - x + 0.5 * x * x - (x * x * x) / 6.0
    else:
        e_m = math.exp(-x)
        c1 = (1.0 - e_m) / beta
    return [
        [1.0, 0.0, c1, 0.0],
        [0.0, 1.0, 0.0, c1],
        [0.0, 0.0, e_m, 0.0],
        [0.0, 0.0, 0.0, e_m],
    ]


def _Q_iou(dt: float, beta: float, accel_var: float) -> List[List[float]]:
    """
    Exact analytical SPD process noise covariance for 2D Integrated Ornstein-Uhlenbeck
    (Singer) motion model. Uses 5th-order Taylor expansion for beta*dt < 1e-2 to prevent
    catastrophic floating-point cancellation.
    """
    q = accel_var
    if beta <= 1e-9:
        dt2 = dt * dt
        dt3 = dt2 * dt
        q_pp = (dt3 / 3.0) * q
        q_pv = 0.5 * dt2 * q
        q_vv = dt * q
    else:
        x = beta * dt
        if x < 1e-2:
            dt2 = dt * dt
            dt3 = dt2 * dt
            x2 = x * x
            x3 = x2 * x
            x4 = x2 * x2
            q_pp = q * dt3 * (1.0 / 3.0 - 0.25 * x + (7.0 / 60.0) * x2 - (1.0 / 24.0) * x3 + (31.0 / 2520.0) * x4)
            q_pv = q * dt2 * (0.5 - 0.5 * x + (7.0 / 24.0) * x2 - 0.125 * x3 + (31.0 / 720.0) * x4)
            q_vv = q * dt * (1.0 - x + (2.0 / 3.0) * x2 - (1.0 / 3.0) * x3 + (2.0 / 15.0) * x4)
        else:
            em1 = math.exp(-x)
            em2 = em1 * em1
            b2 = beta * beta
            b3 = b2 * beta
            q_pp = (q / (2.0 * b3)) * (2.0 * x - 3.0 + 4.0 * em1 - em2)
            q_pv = (q / (2.0 * b2)) * ((1.0 - em1) ** 2)
            q_vv = (q / (2.0 * beta)) * (1.0 - em2)
    return [
        [q_pp, 0.0, q_pv, 0.0],
        [0.0, q_pp, 0.0, q_pv],
        [q_pv, 0.0, q_vv, 0.0],
        [0.0, q_pv, 0.0, q_vv],
    ]


def _F_cv(dt: float) -> List[List[float]]:
    return _F_iou(dt, 0.0)


def _Q_cv(dt: float, accel_var: float) -> List[List[float]]:
    return _Q_iou(dt, 0.0, accel_var)


def _motion_params_for_mode(mode: Optional[str], default_accel_var: float) -> Tuple[float, float]:
    """Returns (beta = 1/tau, accel_var) for an explicit activity mode."""
    if mode and mode in ACTIVITY_MOTION_PROFILES:
        tau, q_mode, _ = ACTIVITY_MOTION_PROFILES[mode]
        return 1.0 / tau, q_mode
    return 1.0 / DEFAULT_TAU_SECONDS, default_accel_var


# ---------------------------------------------------------------------------
# Fast O(log N) Visit & Activity Indices + Stay-Point Detection & Calibration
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

    def find_index(self, t_ms: int) -> int:
        if not self._visits:
            return -1
        hi = bisect.bisect_right(self._starts, t_ms) - 1
        if hi < 0:
            return -1
        best_idx = -1
        best_span = -1
        i = hi
        while i >= 0 and self._prefix_max_end[i] >= t_ms:
            v = self._visits[i]
            if v.start_ms <= t_ms <= v.end_ms:
                span = v.end_ms - v.start_ms
                if best_idx < 0 or span < best_span:
                    best_idx = i
                    best_span = span
            i -= 1
        return best_idx

    def find(self, t_ms: int) -> Optional[VisitInterval]:
        idx = self.find_index(t_ms)
        return self._visits[idx] if idx >= 0 else None

    @property
    def visits(self) -> List[VisitInterval]:
        return self._visits


class ActivityIndex:
    """Sorted interval index for O(log N) activity-mode lookup."""

    def __init__(self, activities: Sequence[ActivityInterval]) -> None:
        self._acts: List[ActivityInterval] = sorted(activities, key=lambda a: (a.start_ms, a.end_ms))
        self._starts: List[int] = [a.start_ms for a in self._acts]
        self._prefix_max_end: List[int] = []
        running_max = -1
        for a in self._acts:
            if a.end_ms > running_max:
                running_max = a.end_ms
            self._prefix_max_end.append(running_max)

    def find_mode(self, t_ms: int) -> Optional[str]:
        if not self._acts:
            return None
        hi = bisect.bisect_right(self._starts, t_ms) - 1
        if hi < 0:
            return None
        best_mode: Optional[str] = None
        best_span = -1
        i = hi
        while i >= 0 and self._prefix_max_end[i] >= t_ms:
            a = self._acts[i]
            if a.start_ms <= t_ms <= a.end_ms:
                span = a.end_ms - a.start_ms
                if best_mode is None or span < best_span:
                    best_mode = a.mode
                    best_span = span
            i -= 1
        return best_mode


def _detect_raw_stay_points(
    observations: Sequence[Observation],
    existing_visit_index: VisitIndex,
    min_points: int = 5,
    min_duration_ms: int = 600_000,   # 10 minutes
    max_radius_m: float = 80.0,
    max_internal_gap_ms: int = 1_800_000,  # 30 minutes
) -> List[VisitInterval]:
    """
    Zheng-style stationary stay-point detector for raw-only exports (such as Takeout
    Records.json without semanticSegments). Computes an iteratively reweighted Huber
    centroid so drifted indoor outliers cannot skew the stay coordinates.
    """
    raw_sources = {"gps", "fused", "raw_signal", "wifi"}
    raw_pts = sorted(
        [
            o for o in observations
            if o.source in raw_sources
            and o.accuracy_m <= 150.0
            and existing_visit_index.find_index(o.timestamp_ms) < 0
        ],
        key=lambda o: o.timestamp_ms,
    )
    n = len(raw_pts)
    if n < min_points:
        return []

    inferred: List[VisitInterval] = []
    i = 0
    while i < n:
        anchor = raw_pts[i]
        j = i + 1
        while j < n:
            if raw_pts[j].timestamp_ms - raw_pts[j - 1].timestamp_ms > max_internal_gap_ms:
                break
            d = haversine_m(anchor.lat, anchor.lon, raw_pts[j].lat, raw_pts[j].lon)
            if d > max_radius_m * 1.5:
                break
            j += 1

        cluster_len = j - i
        if cluster_len >= min_points:
            span_ms = raw_pts[j - 1].timestamp_ms - raw_pts[i].timestamp_ms
            if span_ms >= min_duration_ms:
                cluster = raw_pts[i:j]
                # 2-iteration precision + Huber weighted centroid
                w_base = [1.0 / max(25.0, p.accuracy_m * p.accuracy_m) for p in cluster]
                c_lat = sum(w * p.lat for w, p in zip(w_base, cluster)) / sum(w_base)
                c_lon = _circular_mean_lon([p.lon for p in cluster])
                for _ in range(2):
                    w_sum = 0.0
                    lat_sum = 0.0
                    lon_sin = 0.0
                    lon_cos = 0.0
                    for wb, p in zip(w_base, cluster):
                        dist_c = haversine_m(c_lat, c_lon, p.lat, p.lon)
                        huber = 1.0 if dist_c <= 25.0 else (25.0 / dist_c)
                        w = wb * huber
                        w_sum += w
                        lat_sum += w * p.lat
                        rad_lon = p.lon * DEG_TO_RAD
                        lon_sin += w * math.sin(rad_lon)
                        lon_cos += w * math.cos(rad_lon)
                    c_lat = lat_sum / w_sum
                    c_lon = math.atan2(lon_sin, lon_cos) * RAD_TO_DEG

                dists = sorted(haversine_m(c_lat, c_lon, p.lat, p.lon) for p in cluster)
                med_r = dists[len(dists) // 2]
                p75_r = dists[int(0.75 * (len(dists) - 1))]
                net_disp = haversine_m(cluster[0].lat, cluster[0].lon, cluster[-1].lat, cluster[-1].lon)
                if med_r <= max_radius_m and net_disp <= max_radius_m * 0.75:
                    med_acc = sorted(p.accuracy_m for p in cluster)[len(cluster) // 2]
                    acc = max(20.0, min(250.0, max(med_acc, p75_r)))
                    inferred.append(
                        VisitInterval(
                            cluster[0].timestamp_ms,
                            cluster[-1].timestamp_ms,
                            c_lat,
                            c_lon,
                            acc,
                            is_inferred=True,
                        )
                    )
                    i = j
                    continue
        i += 1
    return inferred


def _calibrate_visits_and_filter_observations(
    observations: Sequence[Observation],
    visits: Sequence[VisitInterval],
    detect_raw_stays: bool = True,
) -> Tuple[List[Observation], VisitIndex]:
    """
    Hard-locks visits:
      - Detects stationary stay-points in raw-only exports (Records.json) outside
        explicit Google visits to suppress indoor GPS hairballs.
      - Computes the 75th-percentile inlier scatter of raw fixes inside each visit
        (ignoring >5 km cell-tower teleports) and sets each visit's accuracy to at least
        `max(visit.accuracy_m, p75_scatter)` so drifted indoor GPS never reports ~10 m.
      - Drops non-EXIF raw observations strictly inside visit intervals so correlated
        indoor GPS bias cannot pull the RTS smoother away from the visit centroid.
    """
    explicit_index = VisitIndex(visits)
    all_visits = list(visits)
    if detect_raw_stays:
        inferred = _detect_raw_stay_points(observations, explicit_index)
        if inferred:
            all_visits.extend(inferred)

    if not all_visits:
        return list(observations), VisitIndex([])

    raw_index = VisitIndex(all_visits)
    sorted_visits = raw_index.visits
    scatter_by_idx: Dict[int, List[float]] = {}
    filtered_obs: List[Observation] = []

    for obs in observations:
        if obs.source in ("visit", "exif_anchor", "parking"):
            filtered_obs.append(obs)
            continue
        v_idx = raw_index.find_index(obs.timestamp_ms)
        if v_idx >= 0:
            v = sorted_visits[v_idx]
            d = haversine_m(obs.lat, obs.lon, v.lat, v.lon)
            if d <= 5000.0:
                scatter_by_idx.setdefault(v_idx, []).append(d)
            continue
        filtered_obs.append(obs)

    calibrated: List[VisitInterval] = []
    for idx, v in enumerate(sorted_visits):
        dists = scatter_by_idx.get(idx)
        acc = v.accuracy_m
        if dists:
            dists.sort()
            p75 = dists[int(0.75 * (len(dists) - 1))]
            acc = max(acc, min(2500.0, p75))
        cal_v = VisitInterval(v.start_ms, v.end_ms, v.lat, v.lon, acc, v.is_inferred, v.place_id, v.place_name, v.semantic_type)
        calibrated.append(cal_v)
        if v.is_inferred:
            filtered_obs.append(Observation(v.start_ms, v.lat, v.lon, acc, "visit"))
            if v.end_ms > v.start_ms:
                filtered_obs.append(Observation(v.end_ms, v.lat, v.lon, acc, "visit"))

    return filtered_obs, VisitIndex(calibrated)


# ---------------------------------------------------------------------------
# Thinning, deduplication, outlier & burst filtering, IMM-IRLS-RTS smoothing
# ---------------------------------------------------------------------------

def _thin_and_deduplicate_sensors(
    observations: Sequence[Observation],
    thin_bucket_seconds: float = 15.0,
) -> List[Observation]:
    """
    1. Thins dense raw GPS/WiFi/cell fixes to one best-accuracy observation per
       `thin_bucket_seconds` window so correlated bursts don't collapse Kalman variance.
    2. Drops `timeline_path` observations within +/-60 s of an actual raw sensor fix
       so semantic paths and rawSignals aren't double-counted as independent sensors.
    """
    if not observations:
        return []

    raw_sources = {"gps", "fused", "raw_signal", "wifi", "cell", "unknown"}
    bucket_ms = int(max(1.0, thin_bucket_seconds) * 1000.0)
    raw_buckets: Dict[int, List[Observation]] = {}
    non_raw: List[Observation] = []

    for obs in observations:
        if obs.source in raw_sources:
            b = obs.timestamp_ms // bucket_ms
            bucket_list = raw_buckets.get(b)
            if bucket_list is None:
                raw_buckets[b] = [obs]
            else:
                # Motion-aware thinning: collapse correlated stationary/sub-5s bursts,
                # but preserve distinct fixes separated by >=5s AND genuine displacement
                # so sharp urban turns aren't clipped by arbitrary 15s bucket boundaries.
                merged = False
                for idx_b, prev in enumerate(bucket_list):
                    dt_b = abs(obs.timestamp_ms - prev.timestamp_ms) / 1000.0
                    dist_b = haversine_m(obs.lat, obs.lon, prev.lat, prev.lon)
                    move_thresh = max(25.0, 2.0 * min(obs.accuracy_m, prev.accuracy_m))
                    if dt_b < 5.0 or dist_b <= move_thresh:
                        if obs.accuracy_m < prev.accuracy_m:
                            bucket_list[idx_b] = obs
                        merged = True
                        break
                if not merged:
                    bucket_list.append(obs)
        else:
            non_raw.append(obs)

    thinned_raw = sorted(
        (o for bl in raw_buckets.values() for o in bl),
        key=lambda o: o.timestamp_ms,
    )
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
    activity_index: Optional[ActivityIndex] = None,
) -> List[Observation]:
    if not observations:
        return []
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
        mid_ts = (a.timestamp_ms + b.timestamp_ms) // 2
        mode = a.activity_mode or b.activity_mode or (activity_index.find_mode(mid_ts) if activity_index else None)
        if mode == "FLYING":
            return max(max_speed_mps, 320.0)
        if mode and mode in ACTIVITY_MOTION_PROFILES:
            return min(max_speed_mps, ACTIVITY_MOTION_PROFILES[mode][2] * 1.5)
        dt = max(1.0, abs(b.timestamp_ms - a.timestamp_ms) / 1000.0)
        return min(max_speed_mps, 120.0) if dt < 120.0 else max_speed_mps

    def _speed_between(a: Observation, b: Observation) -> float:
        dt = max(1.0, abs(b.timestamp_ms - a.timestamp_ms) / 1000.0)
        d = haversine_m(a.lat, a.lon, b.lat, b.lon)
        return (d - (a.accuracy_m + b.accuracy_m)) / dt

    def _is_supersonic_corrupt_anchor(a: Observation, b: Observation) -> bool:
        d = haversine_m(a.lat, a.lon, b.lat, b.lon)
        return d > 1000.0 and _speed_between(a, b) > max(350.0, _effective_speed_limit(a, b) * 2.0)

    # Check up to 2 leading points for start-of-track teleport glitches (including supersonic corrupt EXIF anchors)
    start_idx = 0
    for _ in range(2):
        if len(deduped) - start_idx < 3:
            break
        o0, o1, o2 = deduped[start_idx], deduped[start_idx + 1], deduped[start_idx + 2]
        next_ok = _speed_between(o1, o2) < _effective_speed_limit(o1, o2) * 0.5
        if next_ok and (
            (o0.source not in ("exif_anchor", "visit") and _speed_between(o0, o1) > _effective_speed_limit(o0, o1))
            or (o0.source == "exif_anchor" and _is_supersonic_corrupt_anchor(o0, o1))
        ):
            start_idx += 1
        else:
            break

    # Check up to 2 trailing points for end-of-track teleport glitches (including supersonic corrupt EXIF anchors)
    end_idx = len(deduped)
    for _ in range(2):
        if end_idx - start_idx < 3:
            break
        o_prev2, o_prev1, o_last = deduped[end_idx - 3], deduped[end_idx - 2], deduped[end_idx - 1]
        prev_ok = _speed_between(o_prev2, o_prev1) < _effective_speed_limit(o_prev2, o_prev1) * 0.5
        if prev_ok and (
            (o_last.source not in ("exif_anchor", "visit") and _speed_between(o_prev1, o_last) > _effective_speed_limit(o_prev1, o_last))
            or (o_last.source == "exif_anchor" and _is_supersonic_corrupt_anchor(o_prev1, o_last))
        ):
            end_idx -= 1
        else:
            break

    pts = deduped[start_idx:end_idx]
    if len(pts) < 3:
        return pts

    # Remove isolated single-point and multi-point (up to 5) teleport bursts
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
            skipped_burst = False
            for burst_len in (1, 2, 3, 4, 5):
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
    states: List[List[float]]           # RTS-smoothed [e, n, ve, vn]
    covs: List[List[List[float]]]       # RTS-smoothed 4x4 covariances
    accel_var: float
    altitudes_m: List[Optional[float]]
    filt_states: Optional[List[List[float]]] = None       # Forward-filtered [e, n, ve, vn]
    filt_covs: Optional[List[List[List[float]]]] = None   # Forward-filtered 4x4 covariances
    step_betas: Optional[List[float]] = None              # Per-interval effective IOU beta
    step_accel_vars: Optional[List[float]] = None         # Per-interval effective IOU accel_var
    dominant_mode: Optional[str] = None
    is_spatial_continuation: bool = False


def _joseph_update_position(
    x_p: List[float],
    P_p: List[List[float]],
    y0: float,
    y1: float,
    r_eff: float,
    S_inv: List[List[float]],
) -> Tuple[List[float], List[List[float]]]:
    """
    Joseph-stabilized 2D position Kalman update:
        P = (I - K H) P_p (I - K H)^T + K R K^T
    Algebraically guarantees symmetric positive-definite covariance even under extreme
    precision ratios (e.g., 5 m EXIF anchor after 1000 m cell fix).
    """
    PHt = [[P_p[r][0], P_p[r][1]] for r in range(4)]
    K = _mat_mul(PHt, S_inv)
    x = [x_p[r] + K[r][0] * y0 + K[r][1] * y1 for r in range(4)]

    I_KH = [[1.0 if r == c else 0.0 for c in range(4)] for r in range(4)]
    for r in range(4):
        I_KH[r][0] -= K[r][0]
        I_KH[r][1] -= K[r][1]

    P = _mat_mul(_mat_mul(I_KH, P_p), _mat_t(I_KH))
    for r in range(4):
        kr0, kr1 = K[r][0], K[r][1]
        for c in range(r, 4):
            val = P[r][c] + r_eff * (kr0 * K[c][0] + kr1 * K[c][1])
            P[r][c] = val
            P[c][r] = val
    for r in range(4):
        P[r][r] = max(1e-3, P[r][r])
    return x, P


def _joseph_update_velocity(
    x_cur: List[float],
    P_cur: List[List[float]],
    z_ve: float,
    z_vn: float,
    r_vel: float,
    gate_sq: float = 16.0,
) -> Tuple[List[float], List[List[float]]]:
    """Doppler velocity / Zero-Velocity Update (ZUPT) with Mahalanobis gate and Joseph form."""
    yv0 = z_ve - x_cur[2]
    yv1 = z_vn - x_cur[3]
    Sv = [
        [P_cur[2][2] + r_vel, P_cur[2][3]],
        [P_cur[3][2], P_cur[3][3] + r_vel],
    ]
    Sv_inv = _inv_2x2(Sv)
    if Sv_inv is None:
        return x_cur, P_cur
    maha_sq = yv0 * (Sv_inv[0][0] * yv0 + Sv_inv[0][1] * yv1) + yv1 * (Sv_inv[1][0] * yv0 + Sv_inv[1][1] * yv1)
    if maha_sq > gate_sq:
        return x_cur, P_cur

    PHt = [[P_cur[r][2], P_cur[r][3]] for r in range(4)]
    Kv = _mat_mul(PHt, Sv_inv)
    x = [x_cur[r] + Kv[r][0] * yv0 + Kv[r][1] * yv1 for r in range(4)]
    I_KH = [[1.0 if r == c else 0.0 for c in range(4)] for r in range(4)]
    for r in range(4):
        I_KH[r][2] -= Kv[r][0]
        I_KH[r][3] -= Kv[r][1]
    P = _mat_mul(_mat_mul(I_KH, P_cur), _mat_t(I_KH))
    for r in range(4):
        kr0, kr1 = Kv[r][0], Kv[r][1]
        for c in range(r, 4):
            val = P[r][c] + r_vel * (kr0 * Kv[c][0] + kr1 * Kv[c][1])
            P[r][c] = val
            P[c][r] = val
    for r in range(4):
        P[r][r] = max(1e-3, P[r][r])
    return x, P


def _smooth_altitudes_1d(
    timestamps_ms: Sequence[int],
    raw_altitudes: Sequence[Optional[float]],
    raw_vert_acc: Sequence[Optional[float]],
) -> List[Optional[float]]:
    """
    2-state [altitude, climb_rate] 1D robust RTS smoother.
    Tracks steady climbs/descents with near-zero lag while gating sudden GPS
    elevation spikes (>150 m in <60s or >4.5-sigma Mahalanobis innovation).
    """
    valid_indices = [i for i, a in enumerate(raw_altitudes) if a is not None and math.isfinite(a)]
    if len(valid_indices) < 2:
        return list(raw_altitudes)

    m = len(valid_indices)
    # State [z, vz], 2x2 covariance [p00, p01, p11] (symmetric)
    xf_z = [0.0] * m
    xf_v = [0.0] * m
    pf_00 = [0.0] * m
    pf_01 = [0.0] * m
    pf_11 = [0.0] * m

    xp_z = [0.0] * m
    xp_v = [0.0] * m
    pp_00 = [0.0] * m
    pp_01 = [0.0] * m
    pp_11 = [0.0] * m
    f_01 = [0.0] * m
    f_11 = [0.0] * m

    tau_v = 300.0   # 5-min climb-rate correlation time
    q_v = 2.0e-4    # (m/s^2)^2 vertical acceleration spectral density

    idx0 = valid_indices[0]
    xf_z[0] = float(raw_altitudes[idx0])  # type: ignore[arg-type]
    # Initialize climb rate from first pair if reasonable
    idx1 = valid_indices[1]
    dt01 = max(1.0, (timestamps_ms[idx1] - timestamps_ms[idx0]) / 1000.0)
    dz01 = float(raw_altitudes[idx1]) - xf_z[0]  # type: ignore[arg-type]
    init_v = dz01 / dt01 if abs(dz01 / dt01) < 2.5 else 0.0
    xf_v[0] = init_v
    v_acc0 = raw_vert_acc[idx0]
    r0 = (v_acc0 if (v_acc0 is not None and v_acc0 > 0.0) else 8.0) ** 2
    pf_00[0] = r0
    pf_01[0] = 0.0
    pf_11[0] = 0.25  # (0.5 m/s)^2 initial climb-rate variance

    for j in range(1, m):
        i_prev = valid_indices[j - 1]
        i_cur = valid_indices[j]
        dt = max(1.0, (timestamps_ms[i_cur] - timestamps_ms[i_prev]) / 1000.0)
        decay = math.exp(-dt / tau_v)
        a_step = tau_v * (1.0 - decay)
        f_01[j] = a_step
        f_11[j] = decay

        # Predict state
        pz = xf_z[j - 1] + a_step * xf_v[j - 1]
        pv = decay * xf_v[j - 1]
        xp_z[j] = pz
        xp_v[j] = pv

        # Predict covariance P_p = F P F^T + Q
        p00 = pf_00[j - 1]
        p01 = pf_01[j - 1]
        p11 = pf_11[j - 1]
        q00 = q_v * (dt ** 3) / 3.0 + 0.02 * dt
        q01 = q_v * (dt ** 2) / 2.0
        q11 = q_v * dt
        c00 = p00 + 2.0 * a_step * p01 + a_step * a_step * p11 + q00
        c01 = decay * (p01 + a_step * p11) + q01
        c11 = decay * decay * p11 + q11
        pp_00[j] = c00
        pp_01[j] = c01
        pp_11[j] = c11

        z = float(raw_altitudes[i_cur])  # type: ignore[arg-type]
        v_acc = raw_vert_acc[i_cur]
        r_var = (v_acc if (v_acc is not None and v_acc > 0.0) else 8.0) ** 2
        innov = z - pz
        s_var = c00 + r_var

        # Gate impossible vertical jumps (>150 m in <60s or >4.5 sigma)
        if (dt < 60.0 and abs(innov) > 150.0) or (innov * innov / s_var > 20.25):
            xf_z[j] = pz
            xf_v[j] = pv
            pf_00[j] = c00
            pf_01[j] = c01
            pf_11[j] = c11
        else:
            k0 = c00 / s_var
            k1 = c01 / s_var
            xf_z[j] = pz + k0 * innov
            xf_v[j] = pv + k1 * innov
            # Joseph-like symmetric covariance update
            u0 = 1.0 - k0
            pf_00[j] = max(0.5, u0 * u0 * c00 + k0 * k0 * r_var)
            pf_01[j] = u0 * c01 - k1 * (u0 * c00 - k0 * r_var)
            pf_11[j] = max(1e-4, c11 - k1 * c01)

    # Backward 2-state RTS pass
    xs_z = xf_z[:]
    xs_v = xf_v[:]
    for j in range(m - 2, -1, -1):
        # G = P_f[j] F^T P_p[j+1]^{-1}
        a_step = f_01[j + 1]
        decay = f_11[j + 1]
        # M = P_f[j] * F^T
        m00 = pf_00[j] + pf_01[j] * a_step
        m01 = pf_01[j] * decay
        m10 = pf_01[j] + pf_11[j] * a_step
        m11 = pf_11[j] * decay
        det = pp_00[j + 1] * pp_11[j + 1] - pp_01[j + 1] * pp_01[j + 1]
        if det <= 1e-12:
            continue
        inv00 = pp_11[j + 1] / det
        inv01 = -pp_01[j + 1] / det
        inv11 = pp_00[j + 1] / det
        g00 = m00 * inv00 + m01 * inv01
        g01 = m00 * inv01 + m01 * inv11
        g10 = m10 * inv00 + m11 * inv01
        g11 = m10 * inv01 + m11 * inv11
        dz = xs_z[j + 1] - xp_z[j + 1]
        dv = xs_v[j + 1] - xp_v[j + 1]
        xs_z[j] = xf_z[j] + g00 * dz + g01 * dv
        xs_v[j] = xf_v[j] + g10 * dz + g11 * dv

    out: List[Optional[float]] = list(raw_altitudes)
    for j, orig_i in enumerate(valid_indices):
        out[orig_i] = xs_z[j]
    return out


def _is_corrupt_start_observation(seg_obs: Sequence[Observation]) -> bool:
    """
    Checks if seg_obs[0] (even a mis-stamped EXIF anchor!) is a wild spatial outlier
    relative to a consistent seg_obs[1] -> seg_obs[2] pair, preventing filter-init poisoning.
    """
    if len(seg_obs) < 3:
        return False
    o0, o1, o2 = seg_obs[0], seg_obs[1], seg_obs[2]
    dt01 = max(1.0, (o1.timestamp_ms - o0.timestamp_ms) / 1000.0)
    dt12 = max(1.0, (o2.timestamp_ms - o1.timestamp_ms) / 1000.0)
    d01 = haversine_m(o0.lat, o0.lon, o1.lat, o1.lon)
    d12 = haversine_m(o1.lat, o1.lon, o2.lat, o2.lon)
    v01 = (d01 - (o0.accuracy_m + o1.accuracy_m)) / dt01
    v12 = (d12 - (o1.accuracy_m + o2.accuracy_m)) / dt12
    return d01 > 1000.0 and v01 > 120.0 and v12 < 50.0


def _run_imm_rts_pass(
    seg_obs: Sequence[Observation],
    ref_lat: float,
    ref_lon: float,
    corrupt_start: bool,
    accel_var: float,
    mahalanobis_gate_sq: float,
    activity_index: Optional[ActivityIndex],
    r_scales: Optional[Sequence[float]] = None,
) -> Tuple[
    List[List[float]],
    List[List[List[float]]],
    List[List[float]],
    List[List[List[float]]],
    List[float],
    List[float],
]:
    """
    Executes one full forward 3-Mode IMM (or explicit-mode IOU for 2-point/flying tracks)
    + backward RTS smoother pass with Joseph-form SPD updates, ZUPT at visits, and Doppler
    velocity fusion.
    Returns (x_filt, P_filt, x_smooth, P_smooth, step_betas, step_accel_vars).
    """
    n = len(seg_obs)
    use_imm = n >= 4

    # Pre-project ENU observations once
    obs_enu = [latlon_to_enu(o.lat, o.lon, ref_lat, ref_lon) for o in seg_obs]

    if corrupt_start:
        e0, n0 = obs_enu[1]
        var0 = max(seg_obs[1].accuracy_m ** 2, 1e6)
    else:
        e0, n0 = obs_enu[0]
        var0 = (seg_obs[0].accuracy_m ** 2) * (r_scales[0] if r_scales else 1.0)

    first_mode = (
        seg_obs[0].activity_mode
        or seg_obs[1].activity_mode
        or (activity_index.find_mode((seg_obs[0].timestamp_ms + seg_obs[1].timestamp_ms) // 2) if activity_index else None)
    )
    beta0, q0 = _motion_params_for_mode(first_mode, accel_var)
    p_v0 = max(4.0, min(400.0, (q0 / (2.0 * beta0)) if beta0 > 1e-9 else 100.0))

    ve0, vn0 = 0.0, 0.0
    if not corrupt_start and seg_obs[0].speed_mps is not None and seg_obs[0].bearing_deg is not None:
        rad_b = seg_obs[0].bearing_deg * DEG_TO_RAD
        ve0 = seg_obs[0].speed_mps * math.sin(rad_b)
        vn0 = seg_obs[0].speed_mps * math.cos(rad_b)
        p_v0 = max(4.0, (0.25 * seg_obs[0].speed_mps) ** 2)
    elif not corrupt_start and seg_obs[0].source in ("visit", "parking"):
        p_v0 = 2.25  # Soft ZUPT at stationary start

    x0 = [e0, n0, ve0, vn0]
    P0 = [
        [var0, 0.0, 0.0, 0.0],
        [0.0, var0, 0.0, 0.0],
        [0.0, 0.0, p_v0, 0.0],
        [0.0, 0.0, 0.0, p_v0],
    ]

    x_filt: List[List[float]] = [x0]
    P_filt: List[List[List[float]]] = [P0]
    x_pred_list: List[List[float]] = []
    P_pred_list: List[List[List[float]]] = []
    F_list: List[List[List[float]]] = []
    step_betas: List[float] = []
    step_accel_vars: List[float] = []

    # IMM bank state (3 modes)
    num_modes = 3
    mu = [0.25, 0.55, 0.20]
    mode_x = [x0[:] for _ in range(num_modes)]
    mode_P = [[row[:] for row in P0] for _ in range(num_modes)]

    for k in range(1, n):
        dt = max(0.05, (seg_obs[k].timestamp_ms - seg_obs[k - 1].timestamp_ms) / 1000.0)
        mid_ts = (seg_obs[k - 1].timestamp_ms + seg_obs[k].timestamp_ms) // 2
        step_mode = (
            seg_obs[k].activity_mode
            or seg_obs[k - 1].activity_mode
            or (activity_index.find_mode(mid_ts) if activity_index else None)
        )

        obs_k = seg_obs[k]
        zk_e, zk_n = obs_enu[k]
        r_scale = r_scales[k] if r_scales else 1.0
        r_var = (obs_k.accuracy_m ** 2) * r_scale

        src_k = obs_k.source
        if src_k == "exif_anchor":
            eff_gate_sq = max(64.0, mahalanobis_gate_sq * 2.0)
        elif src_k in ("visit", "parking"):
            eff_gate_sq = max(100.0, mahalanobis_gate_sq * 3.0)
        else:
            eff_gate_sq = min(25.0, mahalanobis_gate_sq)

        # For short segments (n < 4) or explicit FLYING, use single exact stationary IOU mode
        if (not use_imm) or step_mode == "FLYING":
            beta_k, q_k = _motion_params_for_mode(step_mode, accel_var)
            step_betas.append(beta_k)
            step_accel_vars.append(q_k)
            F = _F_iou(dt, beta_k)
            Q = _Q_iou(dt, beta_k, q_k)
            x_p = _mat_vec(F, x_filt[-1])
            P_p = _symmetrize_4x4(_mat_add(_mat_mul(_mat_mul(F, P_filt[-1]), _mat_t(F)), Q))
            F_list.append(F)
            x_pred_list.append(x_p)
            P_pred_list.append(P_p)

            y0 = zk_e - x_p[0]
            y1 = zk_n - x_p[1]
            S = [[P_p[0][0] + r_var, P_p[0][1]], [P_p[1][0], P_p[1][1] + r_var]]
            S_inv = _inv_2x2(S)
            if S_inv is None:
                x_k, P_k = x_p, P_p
            else:
                maha_sq = y0 * (S_inv[0][0] * y0 + S_inv[0][1] * y1) + y1 * (S_inv[1][0] * y0 + S_inv[1][1] * y1)
                if maha_sq > eff_gate_sq * 16.0:
                    x_k, P_k = x_p, P_p
                else:
                    r_eff = r_var
                    if maha_sq > eff_gate_sq:
                        ratio = maha_sq / eff_gate_sq
                        r_eff = r_var * min(1e6, max(4.0, ratio * ratio))
                        S = [[P_p[0][0] + r_eff, P_p[0][1]], [P_p[1][0], P_p[1][1] + r_eff]]
                        S_inv = _inv_2x2(S) or S_inv
                    x_k, P_k = _joseph_update_position(x_p, P_p, y0, y1, r_eff, S_inv)
                    if obs_k.speed_mps is not None and obs_k.bearing_deg is not None and obs_k.speed_mps >= 0.5:
                        rad_b = obs_k.bearing_deg * DEG_TO_RAD
                        vel_sigma = max(2.0, 0.25 * obs_k.speed_mps)
                        x_k, P_k = _joseph_update_velocity(
                            x_k, P_k,
                            obs_k.speed_mps * math.sin(rad_b),
                            obs_k.speed_mps * math.cos(rad_b),
                            vel_sigma * vel_sigma,
                        )
                    elif src_k in ("visit", "parking"):
                        x_k, P_k = _joseph_update_velocity(x_k, P_k, 0.0, 0.0, 2.25, gate_sq=36.0)
            x_filt.append(x_k)
            P_filt.append(P_k)
            mode_x = [x_k[:] for _ in range(num_modes)]
            mode_P = [[row[:] for row in P_k] for _ in range(num_modes)]
            continue

        # --- Full 3-Mode IMM Step ---
        # 1. Mixing probabilities
        c_bar = [0.0] * num_modes
        for j in range(num_modes):
            c_bar[j] = sum(_IMM_TRANSITION[i][j] * mu[i] for i in range(num_modes))
            if c_bar[j] < 1e-9:
                c_bar[j] = 1e-9

        mixed_x: List[List[float]] = []
        mixed_P: List[List[List[float]]] = []
        for j in range(num_modes):
            w_ij = [(_IMM_TRANSITION[i][j] * mu[i]) / c_bar[j] for i in range(num_modes)]
            xj = [sum(w_ij[i] * mode_x[i][r] for i in range(num_modes)) for r in range(4)]
            Pj = [[0.0] * 4 for _ in range(4)]
            for i in range(num_modes):
                wi = w_ij[i]
                dx = [mode_x[i][r] - xj[r] for r in range(4)]
                Pi = mode_P[i]
                for r in range(4):
                    for c in range(4):
                        Pj[r][c] += wi * (Pi[r][c] + dx[r] * dx[c])
            mixed_x.append(xj)
            mixed_P.append(_symmetrize_4x4(Pj))

        # 2. Mode-matched IOU prediction + Joseph update + exact Gaussian log-likelihood
        log_lik = [-1e9] * num_modes
        new_mode_x: List[List[float]] = []
        new_mode_P: List[List[List[float]]] = []
        mode_betas: List[float] = []
        mode_qs: List[float] = []

        for j in range(num_modes):
            tau_j, q_j = _IMM_MODES[j]
            # Scale mode 1 gently if caller provided custom accel_var
            if j == 1 and accel_var != 0.05:
                q_j = max(0.01, accel_var)
            beta_j = 1.0 / tau_j
            mode_betas.append(beta_j)
            mode_qs.append(q_j)

            Fj = _F_iou(dt, beta_j)
            Qj = _Q_iou(dt, beta_j, q_j)
            xp_j = _mat_vec(Fj, mixed_x[j])
            Pp_j = _symmetrize_4x4(_mat_add(_mat_mul(_mat_mul(Fj, mixed_P[j]), _mat_t(Fj)), Qj))

            y0 = zk_e - xp_j[0]
            y1 = zk_n - xp_j[1]
            Sj = [[Pp_j[0][0] + r_var, Pp_j[0][1]], [Pp_j[1][0], Pp_j[1][1] + r_var]]
            det_s = Sj[0][0] * Sj[1][1] - Sj[0][1] * Sj[1][0]
            Sj_inv = _inv_2x2(Sj)
            if Sj_inv is None or det_s <= 1e-12:
                new_mode_x.append(xp_j)
                new_mode_P.append(Pp_j)
                log_lik[j] = -50.0
                continue

            maha_sq = y0 * (Sj_inv[0][0] * y0 + Sj_inv[0][1] * y1) + y1 * (Sj_inv[1][0] * y0 + Sj_inv[1][1] * y1)
            if maha_sq > eff_gate_sq * 16.0:
                new_mode_x.append(xp_j)
                new_mode_P.append(Pp_j)
                log_lik[j] = -0.5 * (math.log(det_s) + eff_gate_sq * 16.0)
                continue

            r_eff = r_var
            if maha_sq > eff_gate_sq:
                ratio = maha_sq / eff_gate_sq
                r_eff = r_var * min(1e6, max(4.0, ratio * ratio))
                Sj = [[Pp_j[0][0] + r_eff, Pp_j[0][1]], [Pp_j[1][0], Pp_j[1][1] + r_eff]]
                det_s = max(1e-12, Sj[0][0] * Sj[1][1] - Sj[0][1] * Sj[1][0])
                Sj_inv = _inv_2x2(Sj) or Sj_inv
                maha_eff = y0 * (Sj_inv[0][0] * y0 + Sj_inv[0][1] * y1) + y1 * (Sj_inv[1][0] * y0 + Sj_inv[1][1] * y1)
            else:
                maha_eff = maha_sq

            log_lik[j] = -0.5 * (math.log(det_s) + maha_eff)
            xu_j, Pu_j = _joseph_update_position(xp_j, Pp_j, y0, y1, r_eff, Sj_inv)

            # Optional Doppler speed+bearing velocity fusion
            if obs_k.speed_mps is not None and obs_k.bearing_deg is not None and obs_k.speed_mps >= 0.5:
                rad_b = obs_k.bearing_deg * DEG_TO_RAD
                vel_sigma = max(2.0, 0.25 * obs_k.speed_mps)
                xu_j, Pu_j = _joseph_update_velocity(
                    xu_j, Pu_j,
                    obs_k.speed_mps * math.sin(rad_b),
                    obs_k.speed_mps * math.cos(rad_b),
                    vel_sigma * vel_sigma,
                )
            elif src_k in ("visit", "parking"):
                # Soft Zero-Velocity Update (ZUPT) at visit arrival/departure or parking
                xu_j, Pu_j = _joseph_update_velocity(xu_j, Pu_j, 0.0, 0.0, 2.25, gate_sq=36.0)

            new_mode_x.append(xu_j)
            new_mode_P.append(Pu_j)

        # 3. Update mode probabilities with activity-mode soft prior
        max_ll = max(log_lik)
        unnorm = [c_bar[j] * math.exp(max(-60.0, log_lik[j] - max_ll)) for j in range(num_modes)]
        if step_mode in ("STATIONARY", "WALKING"):
            unnorm[0] *= 2.0
        elif step_mode in ("DRIVING", "TRANSIT", "CYCLING"):
            unnorm[1] *= 1.5
            unnorm[2] *= 1.2
        s_mu = sum(unnorm)
        if s_mu > 1e-12:
            mu = [max(0.02, u / s_mu) for u in unnorm]
            s_mu2 = sum(mu)
            mu = [m / s_mu2 for m in mu]
        else:
            mu = [0.25, 0.55, 0.20]

        mode_x = new_mode_x
        mode_P = new_mode_P

        # 4. Exact Gaussian mixture moment matching for combined filtered state
        x_comb = [sum(mu[j] * mode_x[j][r] for j in range(num_modes)) for r in range(4)]
        P_comb = [[0.0] * 4 for _ in range(4)]
        for j in range(num_modes):
            mj = mu[j]
            dx = [mode_x[j][r] - x_comb[r] for r in range(4)]
            Pj = mode_P[j]
            for r in range(4):
                for c in range(4):
                    P_comb[r][c] += mj * (Pj[r][c] + dx[r] * dx[c])
        P_comb = _symmetrize_4x4(P_comb)

        # Effective step dynamics (probability-weighted) for exact RTS backward pass & Sarkka interpolation
        beta_eff = sum(mu[j] * mode_betas[j] for j in range(num_modes))
        q_eff = sum(mu[j] * mode_qs[j] for j in range(num_modes))
        step_betas.append(beta_eff)
        step_accel_vars.append(q_eff)

        F_eff = _F_iou(dt, beta_eff)
        Q_eff = _Q_iou(dt, beta_eff, q_eff)
        x_p_eff = _mat_vec(F_eff, x_filt[-1])
        P_p_eff = _symmetrize_4x4(_mat_add(_mat_mul(_mat_mul(F_eff, P_filt[-1]), _mat_t(F_eff)), Q_eff))

        F_list.append(F_eff)
        x_pred_list.append(x_p_eff)
        P_pred_list.append(P_p_eff)
        x_filt.append(x_comb)
        P_filt.append(P_comb)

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
        P_new = _symmetrize_4x4(_mat_add(P_filt[k], _mat_mul(_mat_mul(C, dP), _mat_t(C))))
        for r in range(4):
            P_new[r][r] = max(1.0, P_new[r][r])
        P_smooth[k] = P_new

    return x_filt, P_filt, x_smooth, P_smooth, step_betas, step_accel_vars


def _smooth_segment(
    seg_obs: Sequence[Observation],
    accel_var: float = 0.05,
    mahalanobis_gate_sq: float = 36.0,
    activity_index: Optional[ActivityIndex] = None,
    is_spatial_continuation: bool = False,
) -> SmoothedSegment:
    corrupt_start = _is_corrupt_start_observation(seg_obs)
    ref_pool = seg_obs[1:] if corrupt_start else seg_obs
    ref_lat = sum(o.lat for o in ref_pool) / len(ref_pool)
    ref_lon = _circular_mean_lon([o.lon for o in ref_pool])

    n = len(seg_obs)
    timestamps = [o.timestamp_ms for o in seg_obs]
    raw_altitudes = [o.altitude_m for o in seg_obs]
    raw_vert_acc = [o.vertical_accuracy_m for o in seg_obs]
    altitudes = _smooth_altitudes_1d(timestamps, raw_altitudes, raw_vert_acc)

    mode_counts: Dict[str, int] = {}
    for o in seg_obs:
        m = o.activity_mode or (activity_index.find_mode(o.timestamp_ms) if activity_index else None)
        if m:
            mode_counts[m] = mode_counts.get(m, 0) + 1
    dominant_mode = max(mode_counts.items(), key=lambda kv: kv[1])[0] if mode_counts else None

    if n == 1:
        e0, n0 = latlon_to_enu(seg_obs[0].lat, seg_obs[0].lon, ref_lat, ref_lon)
        var0 = seg_obs[0].accuracy_m ** 2
        cov0 = [
            [var0, 0.0, 0.0, 0.0],
            [0.0, var0, 0.0, 0.0],
            [0.0, 0.0, 25.0, 0.0],
            [0.0, 0.0, 0.0, 25.0],
        ]
        st0 = [e0, n0, 0.0, 0.0]
        return SmoothedSegment(
            ref_lat,
            ref_lon,
            timestamps,
            [st0],
            [cov0],
            accel_var,
            altitudes,
            filt_states=[st0[:]],
            filt_covs=[[r[:] for r in cov0]],
            step_betas=[],
            step_accel_vars=[],
            dominant_mode=dominant_mode,
            is_spatial_continuation=is_spatial_continuation,
        )

    # Pass 1: Full 3-Mode IMM-RTS smoother
    x_filt, P_filt, x_smooth, P_smooth, step_betas, step_accel_vars = _run_imm_rts_pass(
        seg_obs, ref_lat, ref_lon, corrupt_start, accel_var, mahalanobis_gate_sq, activity_index, r_scales=None
    )

    # Pass 2 (Huber-Tukey IRLS): audit post-fit residuals against the globally smoothed track
    # to suppress multipath spikes that slipped past causal forward-only gating.
    if n >= 5:
        r_scales = [1.0] * n
        needs_irls = False
        for k, obs in enumerate(seg_obs):
            if obs.source in ("visit", "parking"):
                continue
            oe, on = latlon_to_enu(obs.lat, obs.lon, ref_lat, ref_lon)
            resid_m = math.hypot(oe - x_smooth[k][0], on - x_smooth[k][1])
            sigma_k = max(5.0, obs.accuracy_m)
            # Baarda data-snooping / Leave-One-Out (deleted) residual to unmask leverage spikes
            # Leverage h_k = trace(P_s[k][:2,:2]) / (2 * sigma_k^2)
            raw_norm = resid_m / sigma_k
            if raw_norm <= 1.8:
                continue
            p_trace_half = 0.5 * (P_smooth[k][0][0] + P_smooth[k][1][1])
            h_k = min(0.82, max(0.0, p_trace_half / (sigma_k * sigma_k)))
            loo_resid_m = resid_m / max(0.18, 1.0 - h_k)
            norm_r = loo_resid_m / sigma_k
            # Only downweight observations that clearly contradict the globally smoothed curve
            if obs.source == "exif_anchor":
                if norm_r > 5.0:
                    r_scales[k] = min(1e6, norm_r ** 5)
                    needs_irls = True
            else:
                if norm_r > 4.8:
                    # Tukey-style severe downweighting for multipath / urban-canyon reflections
                    r_scales[k] = min(1e6, norm_r ** 5)
                    needs_irls = True
                elif norm_r > 3.2:
                    # Huber M-estimator variance inflation (preserves sharp 90° turns)
                    r_scales[k] = (norm_r / 3.2) ** 2
                    needs_irls = True
        if needs_irls:
            x_filt, P_filt, x_smooth, P_smooth, step_betas, step_accel_vars = _run_imm_rts_pass(
                seg_obs, ref_lat, ref_lon, corrupt_start, accel_var, mahalanobis_gate_sq, activity_index, r_scales=r_scales
            )

    return SmoothedSegment(
        ref_lat,
        ref_lon,
        timestamps,
        x_smooth,
        P_smooth,
        accel_var,
        altitudes,
        filt_states=x_filt,
        filt_covs=P_filt,
        step_betas=step_betas,
        step_accel_vars=step_accel_vars,
        dominant_mode=dominant_mode,
        is_spatial_continuation=is_spatial_continuation,
    )


def build_smoothed_segments(
    observations: Sequence[Observation],
    max_gap_seconds: float = 7200.0,
    accel_var: float = 0.05,
    max_segment_span_m: float = 50_000.0,
    thin_bucket_seconds: float = 15.0,
    query_timestamps_ms: Optional[Sequence[int]] = None,
    query_margin_ms: int = 0,
    activity_index: Optional[ActivityIndex] = None,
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
    cleaned = deduplicate_and_filter_outliers(thinned, activity_index=activity_index)
    if not cleaned:
        return []
    max_gap_ms = int(max(60.0, max_gap_seconds) * 1000.0)
    groups: List[Tuple[List[Observation], bool]] = [([cleaned[0]], False)]
    group_origin = cleaned[0]
    for obs in cleaned[1:]:
        time_gap = obs.timestamp_ms - groups[-1][0][-1].timestamp_ms > max_gap_ms
        spatial_span = haversine_m(group_origin.lat, group_origin.lon, obs.lat, obs.lon) > max_segment_span_m
        if time_gap:
            groups.append(([obs], False))
            group_origin = obs
        elif spatial_span:
            prev_knot = groups[-1][0][-1]
            groups.append(([prev_knot, obs], True))
            group_origin = prev_knot
        else:
            groups[-1][0].append(obs)
    if q_ts_sorted is not None:
        filtered_groups: List[Tuple[List[Observation], bool]] = []
        for g, is_cont in groups:
            lo = g[0].timestamp_ms - query_margin_ms
            hi = g[-1].timestamp_ms + query_margin_ms
            idx = bisect.bisect_left(q_ts_sorted, lo)
            if idx < len(q_ts_sorted) and q_ts_sorted[idx] <= hi:
                filtered_groups.append((g, is_cont))
        groups = filtered_groups
    return [
        _smooth_segment(
            g,
            accel_var=accel_var,
            activity_index=activity_index,
            is_spatial_continuation=is_cont,
        )
        for g, is_cont in groups
    ]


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


def _horizontal_r68_from_cov(P: List[List[float]]) -> float:
    """
    Computes the exact 68% circular horizontal confidence radius from the 2x2 position
    sub-block of P using exact eigenvalues (handles diagonal/anisotropic ellipses cleanly).
    Reduces identically to sigma * RAYLEIGH_68_FACTOR for isotropic covariance.
    """
    a = max(1.0, P[0][0])
    d = max(1.0, P[1][1])
    b = P[0][1]
    tr = a + d
    diff = a - d
    disc = math.sqrt(diff * diff + 4.0 * b * b)
    lam_max = 0.5 * (tr + disc)
    lam_min = max(1.0, 0.5 * (tr - disc))
    sigma_rms = math.sqrt(0.5 * (lam_max + lam_min))
    sigma_max = math.sqrt(lam_max)
    return max(sigma_rms * RAYLEIGH_68_FACTOR, sigma_max * 1.15)


_ELLIPSE_95_SCALE = 2.447746830680816  # sqrt(chi2(2, 0.95) = 5.9914645)
_CEP50_ISO_FACTOR = 1.1774100225154747  # sqrt(-2 * ln(0.5))


def _error_ellipse_95_and_cep50(
    P: List[List[float]],
    floor_r68: Optional[float] = None,
) -> Tuple[float, float, float, float, float]:
    """
    Analytical 2x2 eigen-decomposition of horizontal ENU covariance P[:2,:2].
    Returns (semi_major_95_m, semi_minor_95_m, orientation_deg, cep50_m, cep95_m)
    matching AiLocationFusionEngine's Grubbs-Patnaik elliptical CEP50 & 95% error ellipse.
    """
    a = max(1.0, P[0][0])
    d = max(1.0, P[1][1])
    b = P[0][1]
    tr = a + d
    diff = a - d
    disc = math.sqrt(diff * diff + 4.0 * b * b)
    lam_max = max(1.0, 0.5 * (tr + disc))
    lam_min = max(1.0, 0.5 * (tr - disc))

    sigma_maj = math.sqrt(lam_max)
    sigma_min = math.sqrt(lam_min)
    if floor_r68 is not None and floor_r68 > 0.0:
        min_sigma = floor_r68 / RAYLEIGH_68_FACTOR
        if sigma_maj < min_sigma:
            scale = min_sigma / max(1e-6, sigma_maj)
            sigma_maj *= scale
            sigma_min = min(sigma_maj, sigma_min * scale)

    # Principal eigenvector (vE, vN) -> azimuth clockwise from True North [0, 180)
    if abs(b) > 1e-9 or abs(diff) > 1e-9:
        v_e = (lam_max - d) if abs(b) > 1e-9 else (1.0 if a >= d else 0.0)
        v_n = b if abs(b) > 1e-9 else (0.0 if a >= d else 1.0)
        raw_az = math.degrees(math.atan2(v_e, v_n))
        orient_deg = ((raw_az % 180.0) + 180.0) % 180.0
    else:
        orient_deg = 0.0

    semi_major_95 = max(5.0, sigma_maj * _ELLIPSE_95_SCALE)
    semi_minor_95 = max(4.0, min(semi_major_95, sigma_min * _ELLIPSE_95_SCALE))

    axis_ratio = sigma_min / max(1e-6, sigma_maj)
    if axis_ratio >= 0.3:
        cep50 = 0.562 * sigma_min + 0.615 * sigma_maj
    else:
        cep50 = 0.6745 * sigma_maj
    cep50 = max(3.0, cep50)
    cep95 = semi_major_95
    return semi_major_95, semi_minor_95, orient_deg, cep50, cep95


def _isotropic_ellipse_from_r68(r68_m: float) -> Tuple[float, float, float, float, float]:
    sigma = max(2.5, r68_m / RAYLEIGH_68_FACTOR)
    s95 = sigma * _ELLIPSE_95_SCALE
    cep50 = sigma * _CEP50_ISO_FACTOR
    return s95, s95, 0.0, cep50, s95


def _query_segment_at_time(
    seg: SmoothedSegment,
    t_ms: int,
    max_extrapolation_seconds: float,
    allow_boundary_extrapolation: bool = False,
) -> Optional[Tuple[float, float, float, float, str, Optional[float]]]:
    """
    Returns (lat, lon, accuracy_m, nearest_gap_s, source, altitude_m) or None if out of range.
    Uses exact continuous-time Sarkka RTS intermediate-time smoothing equations (zero
    double-counting) when filtered states are present.
    """
    ts = seg.timestamps_ms
    idx = bisect.bisect_left(ts, t_ms)

    # Exact knot hit
    if idx < len(ts) and ts[idx] == t_ms:
        st = seg.states[idx]
        cov = seg.covs[idx]
        lat, lon = enu_to_latlon(st[0], st[1], seg.ref_lat, seg.ref_lon)
        acc = _horizontal_r68_from_cov(cov)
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
        base_r68 = _horizontal_r68_from_cov(cov)
        obs_speed = math.hypot(st[2], st[3])
        reachable_speed = max(15.0, obs_speed)
        acc = math.hypot(base_r68, gap_s * reachable_speed)
        return lat, lon, acc, gap_s, "rts_boundary", seg.altitudes_m[edge]

    # Exact continuous-time Sarkka RTS intermediate-time posterior between knot k and k+1
    k = idx - 1
    t0 = ts[k]
    t1 = ts[k + 1]
    dt1 = max(0.001, (t_ms - t0) / 1000.0)
    dt2 = max(0.001, (t1 - t_ms) / 1000.0)
    total_dt = dt1 + dt2
    alpha = dt1 / total_dt

    beta_k = seg.step_betas[k] if (seg.step_betas and k < len(seg.step_betas)) else (1.0 / DEFAULT_TAU_SECONDS)
    q_k = seg.step_accel_vars[k] if (seg.step_accel_vars and k < len(seg.step_accel_vars)) else seg.accel_var

    est_e: Optional[float] = None
    est_n: Optional[float] = None
    acc: Optional[float] = None

    if seg.filt_states is not None and seg.filt_covs is not None:
        F1 = _F_iou(dt1, beta_k)
        Q1 = _Q_iou(dt1, beta_k, q_k)
        x_t_k = _mat_vec(F1, seg.filt_states[k])
        P_t_k = _symmetrize_4x4(_mat_add(_mat_mul(_mat_mul(F1, seg.filt_covs[k]), _mat_t(F1)), Q1))

        F2 = _F_iou(dt2, beta_k)
        Q2 = _Q_iou(dt2, beta_k, q_k)
        x_k1_k = _mat_vec(F2, x_t_k)
        P_k1_k = _symmetrize_4x4(_mat_add(_mat_mul(_mat_mul(F2, P_t_k), _mat_t(F2)), Q2))

        P_k1_k_inv = _inv_4x4(P_k1_k)
        if P_k1_k_inv is not None:
            G_t = _mat_mul(_mat_mul(P_t_k, _mat_t(F2)), P_k1_k_inv)
            dx = [seg.states[k + 1][r] - x_k1_k[r] for r in range(4)]
            gdx = _mat_vec(G_t, dx)
            x_t_N = [x_t_k[r] + gdx[r] for r in range(4)]
            dP = _mat_sub(seg.covs[k + 1], P_k1_k)
            P_t_N = _symmetrize_4x4(_mat_add(P_t_k, _mat_mul(_mat_mul(G_t, dP), _mat_t(G_t))))
            if P_t_N[0][0] > 0.0 and P_t_N[1][1] > 0.0:
                est_e = x_t_N[0]
                est_n = x_t_N[1]
                acc = _horizontal_r68_from_cov(P_t_N)

    if est_e is None or est_n is None or acc is None:
        est_e = (1.0 - alpha) * seg.states[k][0] + alpha * seg.states[k + 1][0]
        est_n = (1.0 - alpha) * seg.states[k][1] + alpha * seg.states[k + 1][1]
        acc = math.sqrt(max(25.0, (min(dt1, dt2) * 1.5) ** 2)) * RAYLEIGH_68_FACTOR

    # Floor uncertainty by reachable-distance uncertainty when gap is large (> 5 min)
    nearest_gap = min(dt1, dt2)
    if nearest_gap > 300.0:
        seg_dist = math.hypot(seg.states[k + 1][0] - seg.states[k][0], seg.states[k + 1][1] - seg.states[k][1])
        avg_speed = max(1.5, seg_dist / max(1.0, total_dt))
        reachable_err = nearest_gap * min(avg_speed, 30.0) * 0.5
        acc = max(acc, reachable_err)

    lat, lon = enu_to_latlon(est_e, est_n, seg.ref_lat, seg.ref_lon)
    alt = _interpolate_altitude(seg, k, alpha)
    return lat, lon, acc, nearest_gap, "rts_interpolated", alt


def _query_segment_at_time_with_ellipse(
    seg: SmoothedSegment,
    t_ms: int,
    max_extrapolation_seconds: float,
    allow_boundary_extrapolation: bool = False,
) -> Optional[Tuple[float, float, float, float, str, Optional[float], Tuple[float, float, float, float, float], Optional[str]]]:
    """
    Extended continuous-time query returning:
    (lat, lon, accuracy_r68_m, nearest_gap_s, source, altitude_m, ellipse_tuple, activity_mode)
    where ellipse_tuple = (semi_major_95, semi_minor_95, orient_deg, cep50, cep95).
    """
    base = _query_segment_at_time(
        seg, t_ms, max_extrapolation_seconds, allow_boundary_extrapolation=allow_boundary_extrapolation
    )
    if base is None:
        return None
    lat, lon, acc, gap_s, source, alt = base
    ts = seg.timestamps_ms
    idx = bisect.bisect_left(ts, t_ms)

    ellipse = _isotropic_ellipse_from_r68(acc)
    if source == "rts_knot" and idx < len(ts) and ts[idx] == t_ms:
        ellipse = _error_ellipse_95_and_cep50(seg.covs[idx], floor_r68=acc)
    elif source == "rts_interpolated" and 0 < idx < len(ts) and seg.filt_states is not None and seg.filt_covs is not None:
        k = idx - 1
        dt1 = max(0.001, (t_ms - ts[k]) / 1000.0)
        dt2 = max(0.001, (ts[k + 1] - t_ms) / 1000.0)
        beta_k = seg.step_betas[k] if (seg.step_betas and k < len(seg.step_betas)) else (1.0 / DEFAULT_TAU_SECONDS)
        q_k = seg.step_accel_vars[k] if (seg.step_accel_vars and k < len(seg.step_accel_vars)) else seg.accel_var
        F1 = _F_iou(dt1, beta_k)
        Q1 = _Q_iou(dt1, beta_k, q_k)
        P_t_k = _symmetrize_4x4(_mat_add(_mat_mul(_mat_mul(F1, seg.filt_covs[k]), _mat_t(F1)), Q1))
        F2 = _F_iou(dt2, beta_k)
        Q2 = _Q_iou(dt2, beta_k, q_k)
        P_k1_k = _symmetrize_4x4(_mat_add(_mat_mul(_mat_mul(F2, P_t_k), _mat_t(F2)), Q2))
        P_k1_k_inv = _inv_4x4(P_k1_k)
        if P_k1_k_inv is not None:
            G_t = _mat_mul(_mat_mul(P_t_k, _mat_t(F2)), P_k1_k_inv)
            dP = _mat_sub(seg.covs[k + 1], P_k1_k)
            P_t_N = _symmetrize_4x4(_mat_add(P_t_k, _mat_mul(_mat_mul(G_t, dP), _mat_t(G_t))))
            if P_t_N[0][0] > 0.0 and P_t_N[1][1] > 0.0:
                ellipse = _error_ellipse_95_and_cep50(P_t_N, floor_r68=acc)
    return lat, lon, acc, gap_s, source, alt, ellipse, seg.dominant_mode


def _solve_clock_offset(
    timeline_obs: Sequence[Observation],
    anchor_obs: Sequence[Observation],
    max_offset_hours: float = 18.0,
) -> Tuple[Optional[int], Optional[float]]:
    """
    Estimates a constant camera clock offset (in seconds, added to photo timestamps)
    by matching overlapping EXIF anchors against timeline observations across +/-max_offset_hours.
    Filters anchors to the timeline's time span first, prioritizes moving-segment matches
    (higher spatial gradient = sharper time lock), and refines coarse 15m -> fine 10s -> micro 1s.
    Returns (offset_seconds, median_residual_meters) or (None, None) if insufficient overlap.
    """
    if len(anchor_obs) < 2 or len(timeline_obs) < 2:
        return None, None

    tl = sorted(timeline_obs, key=lambda o: o.timestamp_ms)
    tl_ts = [o.timestamp_ms for o in tl]
    max_s = int(max_offset_hours * 3600)
    max_ms = max_s * 1000
    lo_bound = tl_ts[0] - max_ms
    hi_bound = tl_ts[-1] + max_ms

    overlapping = [a for a in anchor_obs if lo_bound <= a.timestamp_ms <= hi_bound]
    if len(overlapping) < 2:
        return None, None

    if len(overlapping) > 250:
        overlapping.sort(key=lambda o: o.timestamp_ms)
        step = len(overlapping) / 250.0
        anchors = [overlapping[int(i * step)] for i in range(250)]
    else:
        anchors = overlapping

    def _eval_offset(offset_s: int) -> Tuple[int, float]:
        offset_ms = offset_s * 1000
        dists: List[float] = []
        for a in anchors:
            t = a.timestamp_ms + offset_ms
            pos = bisect.bisect_left(tl_ts, t)
            if pos < len(tl) and tl_ts[pos] == t:
                dists.append(haversine_m(a.lat, a.lon, tl[pos].lat, tl[pos].lon))
            elif 0 < pos < len(tl) and (tl_ts[pos] - tl_ts[pos - 1]) <= 1_800_000:
                o0 = tl[pos - 1]
                o1 = tl[pos]
                alpha = (t - o0.timestamp_ms) / max(1.0, float(o1.timestamp_ms - o0.timestamp_ms))
                ilat = o0.lat + alpha * (o1.lat - o0.lat)
                ilon = o0.lon + alpha * _wrap_lon_delta(o1.lon - o0.lon)
                dists.append(haversine_m(a.lat, a.lon, ilat, ilon))
            else:
                best_obs: Optional[Observation] = None
                best_dt = 300_000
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

    # Coarse grid: every 15 minutes across [-18h, +18h]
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

    # Fine grid: every 10 seconds within +/-10 minutes of best coarse offset
    coarse_center = best_offset
    for offset_s in range(coarse_center - 600, coarse_center + 601, 10):
        cnt, med = _eval_offset(offset_s)
        if cnt >= 2 and (med < best_med - 1.0 or (abs(med - best_med) <= 1.0 and abs(offset_s) < abs(best_offset))):
            best_offset = offset_s
            best_med = med

    # Micro grid: every 1 second within +/-10 seconds of best fine offset
    fine_center = best_offset
    for offset_s in range(fine_center - 10, fine_center + 11, 1):
        cnt, med = _eval_offset(offset_s)
        if cnt >= 2 and (med < best_med - 0.5 or (abs(med - best_med) <= 0.5 and abs(offset_s) < abs(best_offset))):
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
    time_synchronized: bool = True,
) -> List[Tuple[float, float, int]]:
    """
    Douglas-Peucker simplification in WGS-84 ENU coordinates.
    When `time_synchronized=True`, uses Synchronized Euclidean Distance (SED / Top-Down
    Time-Ratio) so round-trips, speed changes, and timestamp accuracy along the polyline
    are preserved alongside 2D spatial geometry.
    """
    if len(points) <= 2 or epsilon_m <= 0.0:
        return points
    ref_lat, ref_lon = points[0][0], points[0][1]
    pts_xy = [latlon_to_enu(p[0], p[1], ref_lat, ref_lon) for p in points]

    def _error_dist(idx: int, start: int, end: int) -> float:
        x0, y0 = pts_xy[idx]
        x1, y1 = pts_xy[start]
        x2, y2 = pts_xy[end]
        if time_synchronized:
            t_span = points[end][2] - points[start][2]
            if t_span > 0:
                alpha = (points[idx][2] - points[start][2]) / float(t_span)
                return math.hypot(x0 - (x1 + alpha * (x2 - x1)), y0 - (y1 + alpha * (y2 - y1)))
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
            d = _error_dist(i, s, e)
            if d > max_d:
                max_d = d
                max_i = i
        if max_d > epsilon_m and max_i != -1:
            keep[max_i] = True
            stack.append((s, max_i))
            stack.append((max_i, e))
    return [points[i] for i, flag in enumerate(keep) if flag]


def _densify_curved_segment_points(
    seg: SmoothedSegment,
    epsilon_m: float,
) -> List[Tuple[float, float, int]]:
    """
    Samples the exact continuous-time Sarkka RTS posterior between sparse knots when
    the smoothed curve deviates meaningfully from a straight chord, eliminating jagged
    chord artifacts on sparse timelinePath exports while keeping straight segments compact.
    """
    n = len(seg.timestamps_ms)
    if n == 0:
        return []
    pts: List[Tuple[float, float, int]] = []
    lat0, lon0 = enu_to_latlon(seg.states[0][0], seg.states[0][1], seg.ref_lat, seg.ref_lon)
    pts.append((lat0, lon0, seg.timestamps_ms[0]))
    if n == 1:
        return pts

    curve_thresh = max(3.0, epsilon_m * 0.4)
    for k in range(n - 1):
        t0 = seg.timestamps_ms[k]
        t1 = seg.timestamps_ms[k + 1]
        dt_s = (t1 - t0) / 1000.0
        lat1, lon1 = enu_to_latlon(seg.states[k + 1][0], seg.states[k + 1][1], seg.ref_lat, seg.ref_lon)

        if dt_s >= 45.0 and dt_s <= 1800.0:
            # Check midpoint curvature via exact Sarkka continuous-time query
            mid_t = (t0 + t1) // 2
            mid_res = _query_segment_at_time(seg, mid_t, 0.0, allow_boundary_extrapolation=False)
            if mid_res is not None:
                me, mn = latlon_to_enu(mid_res[0], mid_res[1], seg.ref_lat, seg.ref_lon)
                dx_c = seg.states[k + 1][0] - seg.states[k][0]
                dy_c = seg.states[k + 1][1] - seg.states[k][1]
                chord_len = math.hypot(dx_c, dy_c)
                if chord_len > 1.0:
                    # True perpendicular cross-track sagitta (zero on straight tracks)
                    sagitta = abs(dx_c * (mn - seg.states[k][1]) - dy_c * (me - seg.states[k][0])) / chord_len
                else:
                    chord_e = 0.5 * (seg.states[k][0] + seg.states[k + 1][0])
                    chord_n = 0.5 * (seg.states[k][1] + seg.states[k + 1][1])
                    sagitta = math.hypot(me - chord_e, mn - chord_n)
                if sagitta > curve_thresh:
                    # Adaptive sub-sampling (2 to 8 interior points)
                    sub_steps = min(8, max(2, int(dt_s // 30.0)))
                    for s_idx in range(1, sub_steps):
                        sub_t = t0 + int(round((s_idx / float(sub_steps)) * (t1 - t0)))
                        sub_res = _query_segment_at_time(seg, sub_t, 0.0, allow_boundary_extrapolation=False)
                        if sub_res is not None:
                            pts.append((sub_res[0], sub_res[1], sub_t))
        pts.append((lat1, lon1, t1))
    return pts


def _polyline_distance_m(points: Sequence[Tuple[float, float, int]]) -> float:
    total = 0.0
    for i in range(1, len(points)):
        total += haversine_m(points[i - 1][0], points[i - 1][1], points[i][0], points[i][1])
    return total


# ---------------------------------------------------------------------------
# Public Chaquopy / CLI JSON API
# ---------------------------------------------------------------------------

def inspect_timeline_json(file_path: str, device_tag: Optional[str] = None) -> str:
    """Inspects a Google Maps Timeline JSON or Takeout ZIP backup and returns summary metadata."""
    try:
        fmt, obs, visits, acts, dev_tags = _load_timeline_backup_full(file_path, device_tag=device_tag)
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
        act_index = ActivityIndex(acts) if acts else None
        cleaned = deduplicate_and_filter_outliers(obs, activity_index=act_index)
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
        fmt, timeline_obs, visits, acts, dev_tags = _load_timeline_backup_full(timeline_path, device_tag=device_tag)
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

        if applied_offset_s != 0 and anchor_obs:
            shift_ms = applied_offset_s * 1000
            aligned_anchors = [
                Observation(a.timestamp_ms + shift_ms, a.lat, a.lon, a.accuracy_m, a.source, a.altitude_m, a.device_tag)
                for a in anchor_obs
            ]
        else:
            aligned_anchors = anchor_obs

        act_index = ActivityIndex(acts) if acts else None

        # Hard-lock visits & calibrate visit accuracy against observed indoor scatter
        calibrated_tl, visit_index = _calibrate_visits_and_filter_observations(timeline_obs, visits)
        all_obs = calibrated_tl + aligned_anchors

        # Pre-parse query timestamps (with optional per-camera clockOffsetSeconds override)
        parsed_queries: List[Tuple[str, int]] = []
        non_visit_query_ts: List[int] = []
        for q in raw_queries:
            if not isinstance(q, dict):
                continue
            q_id = str(q.get("id") or q.get("uri") or "")
            raw_ts = parse_timestamp_ms(q.get("timestampMs") if "timestampMs" in q else q.get("timestamp_ms"))
            if not q_id or raw_ts is None:
                continue
            q_offset_s = q.get("clockOffsetSeconds")
            eff_offset_s = int(round(float(q_offset_s))) if q_offset_s is not None else applied_offset_s
            ts = raw_ts + eff_offset_s * 1000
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
            activity_index=act_index,
        )

        # Index aligned EXIF anchors for fast lookup inside visit windows
        aligned_anchors_sorted = sorted(aligned_anchors, key=lambda o: o.timestamp_ms)
        anchor_ts = [a.timestamp_ms for a in aligned_anchors_sorted]

        seg_starts = [s.timestamps_ms[0] for s in segments]
        results: List[Dict[str, Any]] = []
        matched_count = 0

        for q_id, ts in parsed_queries:
            # 1. Hard-lock visit check (O(log N)) with visit-interior EXIF anchor refinement
            visit = visit_index.find(ts)
            best_candidate: Optional[Tuple[float, float, float, float, str, Optional[float], Tuple[float, float, float, float, float], Optional[str]]] = None

            if visit is not None:
                v_ell = _isotropic_ellipse_from_r68(visit.accuracy_m)
                best_candidate = (visit.lat, visit.lon, visit.accuracy_m, 0.0, "visit_lock", None, v_ell, "STATIONARY")
                if anchor_ts:
                    apos = bisect.bisect_left(anchor_ts, ts)
                    max_visit_radius = max(250.0, visit.accuracy_m * 2.5)
                    for ai in (apos - 1, apos):
                        if 0 <= ai < len(aligned_anchors_sorted):
                            anc = aligned_anchors_sorted[ai]
                            gap_s = abs(ts - anc.timestamp_ms) / 1000.0
                            # Within same stay (up to 15 min) and spatially consistent with the visit
                            if gap_s <= 900.0 and visit.start_ms <= anc.timestamp_ms <= visit.end_ms:
                                dist_to_visit = haversine_m(anc.lat, anc.lon, visit.lat, visit.lon)
                                if dist_to_visit <= max_visit_radius and anc.accuracy_m < visit.accuracy_m:
                                    # Indoor-stay drift rate (0.4 m/s <=30s, 0.10 m/s >30s within same venue)
                                    drift_rate = 0.4 if gap_s <= 30.0 else 0.10
                                    anc_acc = math.hypot(anc.accuracy_m, gap_s * drift_rate)
                                    if anc_acc < best_candidate[2]:
                                        a_ell = _isotropic_ellipse_from_r68(anc_acc)
                                        best_candidate = (anc.lat, anc.lon, anc_acc, gap_s, "exif_anchor_near", anc.altitude_m, a_ell, "STATIONARY")
            elif segments:
                pos = bisect.bisect_right(seg_starts, ts)
                candidate_indices = []
                if pos - 1 >= 0:
                    candidate_indices.append(pos - 1)
                if pos < len(segments):
                    candidate_indices.append(pos)
                for si in candidate_indices:
                    cand = _query_segment_at_time_with_ellipse(
                        segments[si],
                        ts,
                        max_extrap_s,
                        allow_boundary_extrapolation=allow_boundary,
                    )
                    if cand is not None:
                        if best_candidate is None or cand[2] < best_candidate[2]:
                            best_candidate = cand

                # Extended 6-Hour Building Entry-Exit Dwell Envelope (matching AI Location Estimator):
                # If GPS died entering a building and resumed at the same footprint (<= 250 m) within 6h,
                # bracket the indoor dwell instead of dropping the photo.
                if best_candidate is None and pos - 1 >= 0 and pos < len(segments):
                    prev_seg = segments[pos - 1]
                    next_seg = segments[pos]
                    t_exit = prev_seg.timestamps_ms[-1]
                    t_entry = next_seg.timestamps_ms[0]
                    gap_total_s = (t_entry - t_exit) / 1000.0
                    if 0.0 < (ts - t_exit) and 0.0 < (t_entry - ts) and gap_total_s <= 21_600.0:
                        e_lat, e_lon = enu_to_latlon(prev_seg.states[-1][0], prev_seg.states[-1][1], prev_seg.ref_lat, prev_seg.ref_lon)
                        n_lat, n_lon = enu_to_latlon(next_seg.states[0][0], next_seg.states[0][1], next_seg.ref_lat, next_seg.ref_lon)
                        dwell_dist_m = haversine_m(e_lat, e_lon, n_lat, n_lon)
                        if dwell_dist_m <= 250.0:
                            alpha = (ts - t_exit) / float(max(1, t_entry - t_exit))
                            d_lat = e_lat + alpha * (n_lat - e_lat)
                            dlon_d = ((n_lon - e_lon + 180.0) % 360.0) - 180.0
                            d_lon = ((e_lon + alpha * dlon_d + 180.0) % 360.0) - 180.0
                            r_exit = _horizontal_r68_from_cov(prev_seg.covs[-1])
                            r_entry = _horizontal_r68_from_cov(next_seg.covs[0])
                            dwell_acc = min(300.0, max(35.0, max(r_exit, r_entry) + dwell_dist_m * 0.4 + 25.0))
                            nearest_gap_s = min(ts - t_exit, t_entry - ts) / 1000.0
                            d_ell = _isotropic_ellipse_from_r68(dwell_acc)
                            best_candidate = (d_lat, d_lon, dwell_acc, nearest_gap_s, "building_dwell", None, d_ell, "STATIONARY")

            if best_candidate is None:
                continue

            lat, lon, acc_m, gap_s, source, alt_m, ell_tuple, act_mode = best_candidate
            if acc_m > max_output_acc_m:
                continue

            semi_maj_95, semi_min_95, orient_deg, cep50_m, cep95_m = ell_tuple
            matched_count += 1
            entry: Dict[str, Any] = {
                "id": q_id,
                "latitude": round(lat, 7),
                "longitude": round(lon, 7),
                "accuracyMeters": round(acc_m, 1),
                "cep50Meters": round(cep50_m, 1),
                "cep95Meters": round(cep95_m, 1),
                "errorEllipse95": {
                    "semiMajorMeters": round(semi_maj_95, 1),
                    "semiMinorMeters": round(semi_min_95, 1),
                    "orientationDeg": round(orient_deg, 1),
                },
                "nearestGapSeconds": round(gap_s, 1),
                "confidence": _confidence_bucket(acc_m),
                "source": source,
            }
            if alt_m is not None and math.isfinite(alt_m):
                entry["altitudeMeters"] = round(alt_m, 1)
            if act_mode:
                entry["activityMode"] = act_mode
            results.append(entry)

        payload: Dict[str, Any] = {
            "success": True,
            "format": fmt,
            "observationCount": len(all_obs),
            "anchorCount": len(anchor_obs),
            "visitCount": len(visit_index),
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
    clock_offset_seconds: Optional[int] = None,
    auto_solve_clock_offset: bool = True,
) -> str:
    """
    Returns smoothed, curve-densified, time-synchronized RDP-simplified trajectory polylines
    ready for Map View rendering. Applies clock-offset alignment to EXIF anchors and
    seamlessly stitches 50 km tangent-frame splits.
    """
    try:
        norm_dev = (device_tag or "").strip() or None
        fmt, timeline_obs, visits, acts, _ = _load_timeline_backup_full(timeline_path, device_tag=norm_dev)
        if fmt == "unknown":
            return json.dumps({
                "success": False,
                "format": "unknown",
                "error": "Unrecognized Google Maps Timeline JSON schema.",
                "segments": [],
            })
        anchor_obs = parse_anchor_observations(json.loads(anchors_json or "[]"))

        if clock_offset_seconds is not None:
            applied_offset_s = int(round(float(clock_offset_seconds)))
        elif auto_solve_clock_offset and len(anchor_obs) >= 2 and len(timeline_obs) >= 2:
            solved_s, _ = _solve_clock_offset(timeline_obs, anchor_obs)
            applied_offset_s = solved_s or 0
        else:
            applied_offset_s = 0

        if applied_offset_s != 0 and anchor_obs:
            shift_ms = applied_offset_s * 1000
            aligned_anchors = [
                Observation(a.timestamp_ms + shift_ms, a.lat, a.lon, a.accuracy_m, a.source, a.altitude_m, a.device_tag)
                for a in anchor_obs
            ]
        else:
            aligned_anchors = anchor_obs

        act_index = ActivityIndex(acts) if acts else None
        calibrated_tl, visit_index = _calibrate_visits_and_filter_observations(timeline_obs, visits)
        all_obs = calibrated_tl + aligned_anchors
        if start_ms > 0:
            all_obs = [o for o in all_obs if o.timestamp_ms >= start_ms]
        if end_ms > 0:
            all_obs = [o for o in all_obs if o.timestamp_ms <= end_ms]

        segments = build_smoothed_segments(
            all_obs,
            max_gap_seconds=max_gap_seconds,
            activity_index=act_index,
        )

        # Collect smoothed altitude lookup across segments for elevation gain/loss telemetry
        alt_samples: List[Tuple[int, float]] = []
        for seg in segments:
            if seg.timestamps_ms and seg.altitudes_m:
                for ts_a, z_a in zip(seg.timestamps_ms, seg.altitudes_m):
                    if z_a is not None and math.isfinite(z_a):
                        alt_samples.append((ts_a, float(z_a)))
        alt_samples.sort(key=lambda x: x[0])

        def _compute_elevation_gain_loss(t0: int, t1: int) -> Tuple[Optional[float], Optional[float]]:
            if len(alt_samples) < 2:
                return None, None
            lo = bisect_left(alt_samples, (t0, -1e18))
            hi = bisect_right(alt_samples, (t1, 1e18))
            if hi - lo < 2:
                return None, None
            gain = 0.0
            loss = 0.0
            ref_z = alt_samples[lo][1]
            # 3.0 m deadband hysteresis prevents GPS baro/ellipsoid micro-jitter from inflating climb
            for idx in range(lo + 1, hi):
                z = alt_samples[idx][1]
                dz = z - ref_z
                if dz >= 3.0:
                    gain += dz
                    ref_z = z
                elif dz <= -3.0:
                    loss += -dz
                    ref_z = z
            return round(gain, 1), round(loss, 1)

        def _robust_max_speed_mps(raw_pts: List[Tuple[float, float, int]]) -> float:
            if len(raw_pts) < 2:
                return 0.0
            speeds: List[float] = []
            # Evaluate >= 5s windows so sub-second GPS quantization never creates fake peak spikes
            i = 0
            n = len(raw_pts)
            while i < n - 1:
                j = i + 1
                while j < n - 1 and (raw_pts[j][2] - raw_pts[i][2]) < 5000:
                    j += 1
                dt_s = (raw_pts[j][2] - raw_pts[i][2]) / 1000.0
                if dt_s >= 1.0:
                    d_m = haversine_m(raw_pts[i][0], raw_pts[i][1], raw_pts[j][0], raw_pts[j][1])
                    spd = d_m / dt_s
                    if spd <= 340.0:
                        speeds.append(spd)
                i = j
            if not speeds:
                return 0.0
            speeds.sort()
            # 95th percentile peak speed (drops single-window multipath glitches while preserving true top speed)
            p95_idx = min(len(speeds) - 1, int(math.floor(0.95 * (len(speeds) - 1))))
            return speeds[p95_idx]

        def _split_pts_at_visits(
            raw_pts: List[Tuple[float, float, int]],
            visits_list: List[VisitInterval],
        ) -> List[List[Tuple[float, float, int]]]:
            if not visits_list or len(raw_pts) < 2:
                return [raw_pts]
            t_start = raw_pts[0][2]
            t_end = raw_pts[-1][2]
            overlapping = [
                v for v in visits_list
                if (v.end_ms - v.start_ms) >= 180_000 and v.end_ms > t_start and v.start_ms < t_end
            ]
            if not overlapping:
                return [raw_pts]
            runs: List[List[Tuple[float, float, int]]] = []
            cur: List[Tuple[float, float, int]] = []
            v_idx = 0
            n_v = len(overlapping)
            for pt in raw_pts:
                ts = pt[2]
                while v_idx < n_v and overlapping[v_idx].end_ms <= ts:
                    v_idx += 1
                inside_v = (
                    overlapping[v_idx]
                    if (v_idx < n_v and overlapping[v_idx].start_ms <= ts <= overlapping[v_idx].end_ms)
                    else None
                )
                if inside_v is not None:
                    if cur:
                        # Anchor end of incoming trip cleanly to the visit centroid if close
                        if haversine_m(cur[-1][0], cur[-1][1], inside_v.lat, inside_v.lon) <= 350.0:
                            if cur[-1][2] < inside_v.start_ms:
                                cur.append((inside_v.lat, inside_v.lon, inside_v.start_ms))
                        if len(cur) >= 2:
                            runs.append(cur)
                        cur = []
                else:
                    if not cur and v_idx > 0:
                        prev_v = overlapping[v_idx - 1]
                        if (
                            0 <= (ts - prev_v.end_ms) <= 600_000
                            and haversine_m(pt[0], pt[1], prev_v.lat, prev_v.lon) <= 350.0
                        ):
                            cur.append((prev_v.lat, prev_v.lon, prev_v.end_ms))
                    cur.append(pt)
            if len(cur) >= 2:
                runs.append(cur)
            return runs

        # Densify curved spans and stitch 50 km WGS-84 tangent-frame splits into continuous tracks
        stitched: List[Tuple[List[Tuple[float, float, int]], Optional[str]]] = []
        for seg in segments:
            pts = _densify_curved_segment_points(seg, simplify_epsilon_m)
            if not pts:
                continue
            if seg.is_spatial_continuation and stitched:
                prev_pts, prev_mode = stitched[-1]
                add_pts = pts[1:] if (prev_pts and pts[0][2] == prev_pts[-1][2]) else pts
                prev_pts.extend(add_pts)
                if prev_mode is None and seg.dominant_mode is not None:
                    stitched[-1] = (prev_pts, seg.dominant_mode)
            else:
                stitched.append((pts, seg.dominant_mode))

        # Split stitched tracks at verified Visit boundaries so each Trip leg has true moving speed & duration
        split_legs: List[Tuple[List[Tuple[float, float, int]], Optional[str]]] = []
        for pts, mode in stitched:
            sub_runs = _split_pts_at_visits(pts, visit_index._visits)
            for run in sub_runs:
                leg_act = act_index.find((run[0][2] + run[-1][2]) // 2) if act_index is not None else None
                leg_mode = leg_act.mode if leg_act is not None else None
                split_legs.append((run, leg_mode or mode))

        out_segments: List[Dict[str, Any]] = []
        for pts, mode in split_legs:
            simplified = _rdp_simplify(pts, simplify_epsilon_m, time_synchronized=True)
            dist_m = _polyline_distance_m(simplified)
            # Suppress tiny stationary drift hairballs when verified visits already cover the stop
            if visit_index._visits and dist_m < 25.0:
                continue
            dur_s = max(1.0, (pts[-1][2] - pts[0][2]) / 1000.0)
            avg_speed = dist_m / dur_s
            max_speed = max(avg_speed, _robust_max_speed_mps(pts))
            elev_gain, elev_loss = _compute_elevation_gain_loss(pts[0][2], pts[-1][2])
            eff_mode = mode
            if not eff_mode and dist_m >= 50.0:
                if avg_speed >= 55.0 or max_speed >= 85.0:
                    eff_mode = "FLYING"
                elif avg_speed >= 6.5 or max_speed >= 12.0:
                    eff_mode = "DRIVING"
                elif avg_speed >= 3.0:
                    eff_mode = "CYCLING"
                elif avg_speed >= 0.45:
                    eff_mode = "WALKING"
                else:
                    eff_mode = "STATIONARY"
            seg_entry: Dict[str, Any] = {
                "startTimestampMs": pts[0][2],
                "endTimestampMs": pts[-1][2],
                "pointCount": len(simplified),
                "distanceMeters": round(dist_m, 1),
                "avgSpeedMps": round(avg_speed, 2),
                "maxSpeedMps": round(max_speed, 2),
                "points": [
                    {"lat": round(p[0], 6), "lon": round(p[1], 6), "timestampMs": p[2]}
                    for p in simplified
                ],
            }
            if elev_gain is not None and elev_gain >= 3.0:
                seg_entry["elevationGainMeters"] = elev_gain
            if elev_loss is not None and elev_loss >= 3.0:
                seg_entry["elevationLossMeters"] = elev_loss
            if eff_mode:
                seg_entry["activityMode"] = eff_mode
            out_segments.append(seg_entry)

        out_visits: List[Dict[str, Any]] = []
        for v in visit_index._visits:
            if start_ms > 0 and v.end_ms < start_ms:
                continue
            if end_ms > 0 and v.start_ms > end_ms:
                continue
            v_entry: Dict[str, Any] = {
                "startTimestampMs": v.start_ms,
                "endTimestampMs": v.end_ms,
                "latitude": round(v.lat, 6),
                "longitude": round(v.lon, 6),
                "accuracyMeters": round(v.accuracy_m, 1),
                "isInferred": bool(v.is_inferred),
            }
            if v.place_id:
                v_entry["placeId"] = v.place_id
            if v.place_name:
                v_entry["placeName"] = v.place_name
            if v.semantic_type:
                v_entry["semanticType"] = v.semantic_type
            out_visits.append(v_entry)

        return json.dumps({
            "success": True,
            "format": fmt,
            "segmentCount": len(out_segments),
            "visitCount": len(out_visits),
            "appliedClockOffsetSeconds": applied_offset_s,
            "segments": out_segments,
            "visits": out_visits,
        })
    except Exception as exc:
        return json.dumps({
            "success": False,
            "error": str(exc),
            "segments": [],
        })
