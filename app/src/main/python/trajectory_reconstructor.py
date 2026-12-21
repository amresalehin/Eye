"""
Pure-Python trajectory reconstruction and timestamp location estimation from
sparse, noisy, and heterogeneous GPS observations (Google Maps Timeline JSON
backups + EXIF/sensor anchors).

Designed for zero-native-dependency execution inside Chaquopy (Android Python 3.10+)
as well as desktop Python 3.10+.

Supported Google Maps backup schemas:
  1. Post-2024 Android on-device export (`Timeline.json` with `semanticSegments` / `rawSignals`)
  2. Post-2024 iOS on-device export (`location-history.json` top-level segment list)
  3. Legacy Google Takeout (`Records.json` / `Location History.json` with `locations`)
  4. Legacy Semantic Location History (`YYYY_MONTH.json` with `timelineObjects`)

Core estimator:
  - Stay-point / visit interval locking (prevents indoor drift during visits)
  - Outlier & Null-Island filtering + Mahalanobis innovation gating
  - Local ENU 4-state Constant-Velocity Heteroscedastic RTS Kalman Smoother
    (weights every observation by its own accuracy variance sigma^2)
  - Exact continuous-time two-endpoint Gaussian bridge interpolation with
    posterior uncertainty radius (estimatedAccuracyMeters) at arbitrary timestamps
"""

from __future__ import annotations

import bisect
import json
import math
import re
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Sequence, Tuple

EARTH_RADIUS_M = 6_371_000.0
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

_LATLNG_RE = re.compile(r"(-?\d+(?:\.\d+)?)\s*°?\s*,\s*(-?\d+(?:\.\d+)?)\s*°?")


@dataclass(frozen=True)
class Observation:
    timestamp_ms: int
    lat: float
    lon: float
    accuracy_m: float
    source: str
    altitude_m: Optional[float] = None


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
        lon = float(m.group(2))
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


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    d_lat = (lat2 - lat1) * DEG_TO_RAD
    d_lon = (lon2 - lon1) * DEG_TO_RAD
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
    east = (lon - ref_lon) * DEG_TO_RAD * EARTH_RADIUS_M * cos_ref
    return east, north


def enu_to_latlon(east: float, north: float, ref_lat: float, ref_lon: float) -> Tuple[float, float]:
    cos_ref = max(0.05, math.cos(ref_lat * DEG_TO_RAD))
    lat = ref_lat + (north / EARTH_RADIUS_M) * RAD_TO_DEG
    lon = ref_lon + (east / (EARTH_RADIUS_M * cos_ref)) * RAD_TO_DEG
    lat = max(-89.999999, min(89.999999, lat))
    if lon > 180.0:
        lon -= 360.0
    elif lon < -180.0:
        lon += 360.0
    return lat, lon


# ---------------------------------------------------------------------------
# Multi-schema Google Maps Timeline parser
# ---------------------------------------------------------------------------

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
                prob = visit.get("probability")
                acc = 20.0 if (isinstance(prob, (int, float)) and prob >= 0.7) else 35.0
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
        observations.append(
            Observation(ts, coords[0], coords[1], _clamp_accuracy(acc_m, source), source, alt_m)
        )


def _parse_legacy_records(
    locations: Sequence[Any],
    observations: List[Observation],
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
        observations.append(
            Observation(ts, coords[0], coords[1], _clamp_accuracy(acc_m, source), source, alt_m)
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
            raw_path = (act.get("simplifiedRawPath") or {}).get("points")
            if isinstance(raw_path, list):
                for pt in raw_path:
                    if not isinstance(pt, dict):
                        continue
                    c = parse_lat_lng(pt)
                    ts = parse_timestamp_ms(pt.get("timestamp")) or parse_timestamp_ms(pt.get("timestampMs"))
                    if c is not None and ts is not None:
                        acc = _clamp_accuracy(pt.get("accuracyMeters"), "gps")
                        observations.append(Observation(ts, c[0], c[1], acc, "gps"))


def load_timeline_backup(file_path: str) -> Tuple[str, List[Observation], List[VisitInterval]]:
    with open(file_path, "r", encoding="utf-8") as fh:
        data = json.load(fh)
    return parse_timeline_data(data)


def parse_timeline_data(data: Any) -> Tuple[str, List[Observation], List[VisitInterval]]:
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
                _parse_raw_signals(data["rawSignals"], observations)
        elif isinstance(data.get("locations"), list):
            fmt = "takeout_records_json"
            _parse_legacy_records(data["locations"], observations)
        elif isinstance(data.get("timelineObjects"), list):
            fmt = "takeout_semantic_json"
            _parse_legacy_semantic_objects(data["timelineObjects"], observations, visits)
        else:
            fmt = "unknown"
    else:
        fmt = "unknown"

    return fmt, observations, visits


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
        acc = _clamp_accuracy(
            item.get("accuracyMeters") if "accuracyMeters" in item else item.get("accuracy_m"),
            source,
        )
        out.append(Observation(ts, coords[0], coords[1], acc, source))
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
# Cleaning, segmentation, RTS smoothing, and continuous-time interpolation
# ---------------------------------------------------------------------------

def deduplicate_and_filter_outliers(
    observations: Sequence[Observation],
    max_speed_mps: float = 300.0,
) -> List[Observation]:
    if not observations:
        return []
    # Sort by timestamp ascending, then best accuracy first
    ordered = sorted(observations, key=lambda o: (o.timestamp_ms, o.accuracy_m))
    deduped: List[Observation] = []
    for obs in ordered:
        if deduped and deduped[-1].timestamp_ms == obs.timestamp_ms:
            continue
        deduped.append(obs)

    if len(deduped) < 3:
        return deduped

    # Remove isolated single-point teleport spikes (impossible speed to BOTH neighbors)
    cleaned: List[Observation] = [deduped[0]]
    for i in range(1, len(deduped) - 1):
        prev_o = cleaned[-1]
        cur_o = deduped[i]
        next_o = deduped[i + 1]
        dt1 = max(1.0, (cur_o.timestamp_ms - prev_o.timestamp_ms) / 1000.0)
        dt2 = max(1.0, (next_o.timestamp_ms - cur_o.timestamp_ms) / 1000.0)
        d1 = haversine_m(prev_o.lat, prev_o.lon, cur_o.lat, cur_o.lon)
        d2 = haversine_m(cur_o.lat, cur_o.lon, next_o.lat, next_o.lon)
        d_skip = haversine_m(prev_o.lat, prev_o.lon, next_o.lat, next_o.lon)
        v1 = (d1 - (prev_o.accuracy_m + cur_o.accuracy_m)) / dt1
        v2 = (d2 - (cur_o.accuracy_m + next_o.accuracy_m)) / dt2
        v_skip = d_skip / max(1.0, (next_o.timestamp_ms - prev_o.timestamp_ms) / 1000.0)
        if v1 > max_speed_mps and v2 > max_speed_mps and v_skip < max_speed_mps * 0.5:
            continue
        cleaned.append(cur_o)
    cleaned.append(deduped[-1])
    return cleaned


@dataclass
class SmoothedSegment:
    ref_lat: float
    ref_lon: float
    timestamps_ms: List[int]
    states: List[List[float]]       # [e, n, ve, vn]
    covs: List[List[List[float]]]   # 4x4 posterior covariances
    accel_var: float


def _smooth_segment(
    seg_obs: Sequence[Observation],
    accel_var: float = 0.05,
    mahalanobis_gate_sq: float = 36.0,
) -> SmoothedSegment:
    ref_lat = sum(o.lat for o in seg_obs) / len(seg_obs)
    ref_lon = sum(o.lon for o in seg_obs) / len(seg_obs)

    n = len(seg_obs)
    timestamps = [o.timestamp_ms for o in seg_obs]
    if n == 1:
        e0, n0 = latlon_to_enu(seg_obs[0].lat, seg_obs[0].lon, ref_lat, ref_lon)
        var0 = seg_obs[0].accuracy_m ** 2
        cov0 = [
            [var0, 0.0, 0.0, 0.0],
            [0.0, var0, 0.0, 0.0],
            [0.0, 0.0, 25.0, 0.0],
            [0.0, 0.0, 0.0, 25.0],
        ]
        return SmoothedSegment(ref_lat, ref_lon, timestamps, [[e0, n0, 0.0, 0.0]], [cov0], accel_var)

    # Forward Kalman filter pass with heteroscedastic R_k and Mahalanobis gating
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
        # Scale process noise gently down over very long gaps so covariance stays well-conditioned
        eff_q = accel_var if dt <= 300.0 else max(0.005, accel_var * (300.0 / dt))
        Q = _Q_cv(dt, eff_q)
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

        # Mahalanobis gating for noisy low-accuracy spikes (never gate EXIF anchors)
        maha_sq = (
            y0 * (S_inv[0][0] * y0 + S_inv[0][1] * y1)
            + y1 * (S_inv[1][0] * y0 + S_inv[1][1] * y1)
        )
        if seg_obs[k].source not in ("exif_anchor", "visit") and seg_obs[k].accuracy_m >= 80.0 and maha_sq > mahalanobis_gate_sq:
            # Inflate measurement variance instead of hard-dropping to preserve continuity
            inflate = max(4.0, maha_sq / mahalanobis_gate_sq)
            r_eff = r_var * inflate
            S = [
                [P_p[0][0] + r_eff, P_p[0][1]],
                [P_p[1][0], P_p[1][1] + r_eff],
            ]
            S_inv = _inv_2x2(S) or S_inv

        # Kalman gain K = P_p * H^T * S^-1 (H picks first 2 rows/cols)
        PHt = [[P_p[r][0], P_p[r][1]] for r in range(4)]
        K = _mat_mul(PHt, S_inv)
        x = [x_p[r] + K[r][0] * y0 + K[r][1] * y1 for r in range(4)]

        # Joseph-like stabilized covariance update: (I - K H) P_p
        I_KH = [[1.0 if r == c else 0.0 for c in range(4)] for r in range(4)]
        for r in range(4):
            I_KH[r][0] -= K[r][0]
            I_KH[r][1] -= K[r][1]
        P = _mat_mul(I_KH, P_p)
        # Symmetrize for numerical stability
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

    return SmoothedSegment(ref_lat, ref_lon, timestamps, x_smooth, P_smooth, accel_var)


def build_smoothed_segments(
    observations: Sequence[Observation],
    max_gap_seconds: float = 7200.0,
    accel_var: float = 0.05,
) -> List[SmoothedSegment]:
    cleaned = deduplicate_and_filter_outliers(observations)
    if not cleaned:
        return []
    max_gap_ms = int(max(60.0, max_gap_seconds) * 1000.0)
    groups: List[List[Observation]] = [[cleaned[0]]]
    for obs in cleaned[1:]:
        if obs.timestamp_ms - groups[-1][-1].timestamp_ms > max_gap_ms:
            groups.append([obs])
        else:
            groups[-1].append(obs)
    return [_smooth_segment(g, accel_var=accel_var) for g in groups]


def _query_segment_at_time(
    seg: SmoothedSegment,
    t_ms: int,
    max_extrapolation_seconds: float,
) -> Optional[Tuple[float, float, float, float, str]]:
    """
    Returns (lat, lon, accuracy_m, nearest_gap_s, source) or None if out of range.
    Uses precision-weighted two-endpoint Gaussian bridge fusion between knots.
    """
    ts = seg.timestamps_ms
    idx = bisect.bisect_left(ts, t_ms)

    # Exact knot hit
    if idx < len(ts) and ts[idx] == t_ms:
        st = seg.states[idx]
        cov = seg.covs[idx]
        lat, lon = enu_to_latlon(st[0], st[1], seg.ref_lat, seg.ref_lon)
        acc = math.sqrt(max(1.0, 0.5 * (cov[0][0] + cov[1][1])))
        return lat, lon, acc, 0.0, "rts_knot"

    # Boundary extrapolation (damped to endpoint position with inflated uncertainty)
    if idx == 0 or idx == len(ts):
        edge = 0 if idx == 0 else len(ts) - 1
        gap_s = abs(t_ms - ts[edge]) / 1000.0
        if gap_s > max_extrapolation_seconds:
            return None
        st = seg.states[edge]
        cov = seg.covs[edge]
        lat, lon = enu_to_latlon(st[0], st[1], seg.ref_lat, seg.ref_lon)
        base_var = max(1.0, 0.5 * (cov[0][0] + cov[1][1]))
        # Grow uncertainty conservatively with time from endpoint (1.5 m/s walk drift)
        acc = math.sqrt(base_var + (gap_s * 1.5) ** 2)
        return lat, lon, acc, gap_s, "rts_boundary"

    # Continuous-time two-endpoint Gaussian bridge between knot k and knot k+1
    k = idx - 1
    t0 = ts[k]
    t1 = ts[k + 1]
    dt_f = max(0.001, (t_ms - t0) / 1000.0)
    dt_b = max(0.001, (t1 - t_ms) / 1000.0)
    total_dt = dt_f + dt_b
    eff_q = seg.accel_var if total_dt <= 300.0 else max(0.005, seg.accel_var * (300.0 / total_dt))

    # Forward prediction from k
    Ff = _F_cv(dt_f)
    Qf = _Q_cv(dt_f, eff_q)
    xf = _mat_vec(Ff, seg.states[k])
    Pf = _mat_add(_mat_mul(_mat_mul(Ff, seg.covs[k]), _mat_t(Ff)), Qf)

    # Backward prediction from k+1 (negative dt)
    Fb = _F_cv(-dt_b)
    Qb = _Q_cv(dt_b, eff_q)
    xb = _mat_vec(Fb, seg.states[k + 1])
    Pb = _mat_add(_mat_mul(_mat_mul(Fb, seg.covs[k + 1]), _mat_t(Fb)), Qb)

    # Fuse 2D position marginals by precision weighting: P = (Pf^-1 + Pb^-1)^-1
    Pf2 = [[Pf[0][0], Pf[0][1]], [Pf[1][0], Pf[1][1]]]
    Pb2 = [[Pb[0][0], Pb[0][1]], [Pb[1][0], Pb[1][1]]]
    Pf_inv = _inv_2x2(Pf2)
    Pb_inv = _inv_2x2(Pb2)

    if Pf_inv is not None and Pb_inv is not None:
        prec = _mat_add(Pf_inv, Pb_inv)
        P_fused = _inv_2x2(prec)
    else:
        P_fused = None

    if P_fused is not None and Pf_inv is not None and Pb_inv is not None:
        rhs0 = Pf_inv[0][0] * xf[0] + Pf_inv[0][1] * xf[1] + Pb_inv[0][0] * xb[0] + Pb_inv[0][1] * xb[1]
        rhs1 = Pf_inv[1][0] * xf[0] + Pf_inv[1][1] * xf[1] + Pb_inv[1][0] * xb[0] + Pb_inv[1][1] * xb[1]
        est_e = P_fused[0][0] * rhs0 + P_fused[0][1] * rhs1
        est_n = P_fused[1][0] * rhs0 + P_fused[1][1] * rhs1
        acc = math.sqrt(max(1.0, 0.5 * (P_fused[0][0] + P_fused[1][1])))
    else:
        # Numerically safe linear fallback
        alpha = dt_f / total_dt
        est_e = (1.0 - alpha) * seg.states[k][0] + alpha * seg.states[k + 1][0]
        est_n = (1.0 - alpha) * seg.states[k][1] + alpha * seg.states[k + 1][1]
        acc = math.sqrt(max(25.0, (min(dt_f, dt_b) * 1.5) ** 2))

    lat, lon = enu_to_latlon(est_e, est_n, seg.ref_lat, seg.ref_lon)
    return lat, lon, acc, min(dt_f, dt_b), "rts_interpolated"


def _find_matching_visit(
    visits: Sequence[VisitInterval],
    t_ms: int,
) -> Optional[VisitInterval]:
    best: Optional[VisitInterval] = None
    best_span = -1
    for v in visits:
        if v.start_ms <= t_ms <= v.end_ms:
            span = v.end_ms - v.start_ms
            if best is None or span < best_span:
                best = v
                best_span = span
    return best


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

def inspect_timeline_json(file_path: str) -> str:
    """Inspects a Google Maps Timeline JSON backup and returns summary metadata as JSON."""
    try:
        fmt, obs, visits = load_timeline_backup(file_path)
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
    Reconstructs trajectories from a Google Maps JSON backup + optional heterogeneous
    anchor observations (e.g. EXIF GPS from existing photos) and estimates locations
    for each requested photo timestamp.
    """
    try:
        fmt, timeline_obs, visits = load_timeline_backup(timeline_path)
        raw_queries = json.loads(queries_json or "[]")
        raw_anchors = json.loads(anchors_json or "[]")
        options = json.loads(options_json or "{}")

        max_gap_s = float(options.get("maxGapSeconds", 7200.0))
        max_extrap_s = float(options.get("maxExtrapolationSeconds", 1800.0))
        accel_var = float(options.get("processNoiseAccelVar", 0.05))
        max_output_acc_m = float(options.get("maxAccuracyMeters", 1500.0))

        anchor_obs = parse_anchor_observations(raw_anchors)
        all_obs = list(timeline_obs) + anchor_obs
        segments = build_smoothed_segments(all_obs, max_gap_seconds=max_gap_s, accel_var=accel_var)

        seg_starts = [s.timestamps_ms[0] for s in segments]
        results: List[Dict[str, Any]] = []
        matched_count = 0

        for q in raw_queries:
            if not isinstance(q, dict):
                continue
            q_id = str(q.get("id") or q.get("uri") or "")
            ts = parse_timestamp_ms(q.get("timestampMs") if "timestampMs" in q else q.get("timestamp_ms"))
            if not q_id or ts is None:
                continue

            # 1. Check stay-point / visit lock first (unless a closer EXIF anchor exists)
            visit = _find_matching_visit(visits, ts)
            best_candidate: Optional[Tuple[float, float, float, float, str]] = None

            if segments:
                pos = bisect.bisect_right(seg_starts, ts)
                candidate_indices = []
                if pos - 1 >= 0:
                    candidate_indices.append(pos - 1)
                if pos < len(segments):
                    candidate_indices.append(pos)
                for si in candidate_indices:
                    cand = _query_segment_at_time(segments[si], ts, max_extrap_s)
                    if cand is not None:
                        if best_candidate is None or cand[2] < best_candidate[2]:
                            best_candidate = cand

            if visit is not None:
                # Prefer visit centroid inside a visit unless an RTS knot/anchor is tighter
                if best_candidate is None or best_candidate[2] > visit.accuracy_m:
                    best_candidate = (visit.lat, visit.lon, visit.accuracy_m, 0.0, "visit_lock")

            if best_candidate is None:
                continue

            lat, lon, acc_m, gap_s, source = best_candidate
            if acc_m > max_output_acc_m:
                continue

            matched_count += 1
            results.append({
                "id": q_id,
                "latitude": round(lat, 7),
                "longitude": round(lon, 7),
                "accuracyMeters": round(acc_m, 1),
                "nearestGapSeconds": round(gap_s, 1),
                "confidence": _confidence_bucket(acc_m),
                "source": source,
            })

        return json.dumps({
            "success": True,
            "format": fmt,
            "observationCount": len(all_obs),
            "anchorCount": len(anchor_obs),
            "visitCount": len(visits),
            "segmentCount": len(segments),
            "queryCount": len(raw_queries),
            "matchedCount": matched_count,
            "estimates": results,
        })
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
) -> str:
    """
    Returns smoothed, simplified trajectory polylines ready for Map View rendering.
    """
    try:
        fmt, timeline_obs, _ = load_timeline_backup(timeline_path)
        anchor_obs = parse_anchor_observations(json.loads(anchors_json or "[]"))
        all_obs = list(timeline_obs) + anchor_obs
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
