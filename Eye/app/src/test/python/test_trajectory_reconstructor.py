import json
import math
import os
import sys
import tempfile
import unittest
from pathlib import Path

# Allow running directly via `python3 -m unittest` from repo root or app/src/test/python
_THIS_FILE = Path(__file__).resolve()
_PYTHON_SRC = _THIS_FILE.parents[2] / "main" / "python"
if str(_PYTHON_SRC) not in sys.path:
    sys.path.insert(0, str(_PYTHON_SRC))

import trajectory_reconstructor as tr


def _write_json(directory: str, name: str, payload) -> str:
    path = os.path.join(directory, name)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(payload, fh)
    return path


class TrajectoryReconstructorTest(unittest.TestCase):
    def setUp(self):
        self._tmpdir = tempfile.TemporaryDirectory()
        self.tmp = self._tmpdir.name

    def tearDown(self):
        self._tmpdir.cleanup()

    def test_android_timeline_json_parsing_and_visit_lock(self):
        # Kolkata Ballygunge area coordinates
        payload = {
            "semanticSegments": [
                {
                    "startTime": "2026-05-01T08:00:00.000Z",
                    "endTime": "2026-05-01T09:00:00.000Z",
                    "visit": {
                        "topCandidate": {
                            "placeLocation": {
                                "latLng": "22.5280°, 88.3650°"
                            }
                        }
                    },
                },
                {
                    "startTime": "2026-05-01T09:00:00.000Z",
                    "endTime": "2026-05-01T09:20:00.000Z",
                    "timelinePath": [
                        {"point": "22.5280°, 88.3650°", "time": "2026-05-01T09:00:00.000Z"},
                        {"point": "22.5330°, 88.3650°", "time": "2026-05-01T09:10:00.000Z"},
                        {"point": "22.5380°, 88.3650°", "time": "2026-05-01T09:20:00.000Z"},
                    ],
                },
            ]
        }
        path = _write_json(self.tmp, "Timeline.json", payload)

        summary = json.loads(tr.inspect_timeline_json(path))
        self.assertTrue(summary["success"])
        self.assertEqual(summary["format"], "android_timeline_json")
        self.assertEqual(summary["visitCount"], 1)
        self.assertGreaterEqual(summary["cleanObservationCount"], 3)

        # Query 1: inside visit window -> should lock to visit centroid
        # Query 2: departure transition (09:05:00Z) after stationary visit -> smooth curve
        # Query 3: steady-state midpoint (09:15:00Z -> ~22.5355, 88.3650)
        q1_ms = tr.parse_timestamp_ms("2026-05-01T08:30:00.000Z")
        q2_ms = tr.parse_timestamp_ms("2026-05-01T09:05:00.000Z")
        q3_ms = tr.parse_timestamp_ms("2026-05-01T09:15:00.000Z")
        queries = json.dumps([
            {"id": "photo_visit", "timestampMs": q1_ms},
            {"id": "photo_depart", "timestampMs": q2_ms},
            {"id": "photo_walk", "timestampMs": q3_ms},
        ])
        report = json.loads(tr.estimate_locations_for_timestamps(path, queries))
        self.assertTrue(report["success"])
        self.assertEqual(report["matchedCount"], 3)

        by_id = {e["id"]: e for e in report["estimates"]}
        self.assertEqual(by_id["photo_visit"]["source"], "visit_lock")
        self.assertAlmostEqual(by_id["photo_visit"]["latitude"], 22.5280, places=3)
        self.assertAlmostEqual(by_id["photo_visit"]["longitude"], 88.3650, places=3)

        depart = by_id["photo_depart"]
        depart_err = tr.haversine_m(depart["latitude"], depart["longitude"], 22.5305, 88.3650)
        self.assertLess(depart_err, 100.0, f"Expected departure error < 100m, got {depart_err:.1f}m")

        walk = by_id["photo_walk"]
        dist_err = tr.haversine_m(walk["latitude"], walk["longitude"], 22.5355, 88.3650)
        self.assertLess(dist_err, 40.0, f"Expected steady-state midpoint error < 40m, got {dist_err:.1f}m")

    def test_ios_timeline_json_parsing(self):
        payload = [
            {
                "startTime": "2026-06-10T10:00:00Z",
                "endTime": "2026-06-10T10:15:00Z",
                "timelinePath": [
                    {"point": "geo:22.5448,88.3426", "durationMinutesOffsetFromStartTime": "0"},
                    {"point": "geo:22.5498,88.3426", "durationMinutesOffsetFromStartTime": "10"},
                ],
            }
        ]
        path = _write_json(self.tmp, "location-history.json", payload)
        summary = json.loads(tr.inspect_timeline_json(path))
        self.assertTrue(summary["success"])
        self.assertEqual(summary["format"], "ios_timeline_json")
        self.assertEqual(summary["cleanObservationCount"], 2)

        mid_ms = tr.parse_timestamp_ms("2026-06-10T10:05:00Z")
        report = json.loads(
            tr.estimate_locations_for_timestamps(
                path, json.dumps([{"id": "ios_mid", "timestampMs": mid_ms}])
            )
        )
        self.assertTrue(report["success"])
        self.assertEqual(report["matchedCount"], 1)
        est = report["estimates"][0]
        err_m = tr.haversine_m(est["latitude"], est["longitude"], 22.5473, 88.3426)
        self.assertLess(err_m, 40.0)

    def test_takeout_records_json_and_outlier_rejection(self):
        base_ms = 1_770_000_000_000  # 2026 epoch ms
        payload = {
            "locations": [
                # Valid track heading east (~100m every 30s)
                {
                    "latitudeE7": 225280000,
                    "longitudeE7": 883650000,
                    "accuracy": 15,
                    "timestampMs": str(base_ms),
                },
                # Null Island garbage point -> must be dropped
                {
                    "latitudeE7": 0,
                    "longitudeE7": 0,
                    "accuracy": 10,
                    "timestampMs": str(base_ms + 15_000),
                },
                # Impossible teleport glitch (+5 degrees in 30s) -> must be dropped
                {
                    "latitudeE7": 275280000,
                    "longitudeE7": 933650000,
                    "accuracy": 25,
                    "timestampMs": str(base_ms + 30_000),
                },
                {
                    "latitudeE7": 225280000,
                    "longitudeE7": 883670000,
                    "accuracy": 15,
                    "timestampMs": str(base_ms + 60_000),
                },
                {
                    "latitudeE7": 225280000,
                    "longitudeE7": 883690000,
                    "accuracy": 15,
                    "timestampMs": str(base_ms + 120_000),
                },
            ]
        }
        path = _write_json(self.tmp, "Records.json", payload)
        summary = json.loads(tr.inspect_timeline_json(path))
        self.assertTrue(summary["success"])
        self.assertEqual(summary["format"], "takeout_records_json")
        self.assertEqual(summary["rawObservationCount"], 4)  # Null Island skipped on parse
        self.assertEqual(summary["cleanObservationCount"], 3)  # Teleport dropped by speed filter

        query = json.dumps([{"id": "rec_q", "timestampMs": base_ms + 90_000}])
        report = json.loads(tr.estimate_locations_for_timestamps(path, query))
        self.assertEqual(report["matchedCount"], 1)
        est = report["estimates"][0]
        err_m = tr.haversine_m(est["latitude"], est["longitude"], 22.5280, 88.3680)
        self.assertLess(err_m, 30.0)

    def test_legacy_semantic_timeline_objects_parsing(self):
        payload = {
            "timelineObjects": [
                {
                    "placeVisit": {
                        "location": {
                            "latitudeE7": 225726000,
                            "longitudeE7": 883639000,
                        },
                        "duration": {
                            "startTimestamp": "2025-11-10T12:00:00Z",
                            "endTimestamp": "2025-11-10T13:00:00Z",
                        },
                    }
                }
            ]
        }
        path = _write_json(self.tmp, "2025_NOVEMBER.json", payload)
        summary = json.loads(tr.inspect_timeline_json(path))
        self.assertTrue(summary["success"])
        self.assertEqual(summary["format"], "takeout_semantic_json")
        self.assertEqual(summary["visitCount"], 1)

    def test_heterogeneous_precision_weighting_prefers_exif_anchor_over_noisy_cell(self):
        base_ms = 1_772_000_000_000
        # Noisy 1200m cell-tower fixes shifted ~600m north of true location
        payload = {
            "locations": [
                {
                    "latitudeE7": 225335000,
                    "longitudeE7": 883650000,
                    "accuracy": 1200,
                    "timestampMs": str(base_ms),
                },
                {
                    "latitudeE7": 225335000,
                    "longitudeE7": 883650000,
                    "accuracy": 1200,
                    "timestampMs": str(base_ms + 120_000),
                },
            ]
        }
        path = _write_json(self.tmp, "noisy_cells.json", payload)
        # High-precision EXIF anchors at true location (22.5280, 88.3650, accuracy=8m)
        anchors = json.dumps([
            {"timestampMs": base_ms + 30_000, "lat": 22.5280, "lon": 88.3650, "accuracyMeters": 8.0},
            {"timestampMs": base_ms + 90_000, "lat": 22.5280, "lon": 88.3650, "accuracyMeters": 8.0},
        ])
        queries = json.dumps([{"id": "fused_photo", "timestampMs": base_ms + 60_000}])
        report = json.loads(tr.estimate_locations_for_timestamps(path, queries, anchors))
        self.assertTrue(report["success"])
        self.assertEqual(report["anchorCount"], 2)
        self.assertEqual(report["matchedCount"], 1)

        est = report["estimates"][0]
        err_from_truth = tr.haversine_m(est["latitude"], est["longitude"], 22.5280, 88.3650)
        self.assertLess(err_from_truth, 25.0, f"EXIF anchor should dominate noisy cell fix; err={err_from_truth:.1f}m")
        self.assertEqual(est["confidence"], "high")

    def test_uncertainty_grows_across_large_sparse_gap(self):
        base_ms = 1_773_000_000_000
        # 2-minute dense gap vs 30-minute sparse gap
        payload = {
            "locations": [
                {"latitudeE7": 225280000, "longitudeE7": 883650000, "accuracy": 12, "timestampMs": str(base_ms)},
                {"latitudeE7": 225290000, "longitudeE7": 883650000, "accuracy": 12, "timestampMs": str(base_ms + 120_000)},
                {"latitudeE7": 225440000, "longitudeE7": 883650000, "accuracy": 12, "timestampMs": str(base_ms + 1_920_000)},
            ]
        }
        path = _write_json(self.tmp, "gap_test.json", payload)
        queries = json.dumps([
            {"id": "dense_mid", "timestampMs": base_ms + 60_000},
            {"id": "sparse_mid", "timestampMs": base_ms + 1_020_000},
        ])
        report = json.loads(
            tr.estimate_locations_for_timestamps(
                path,
                queries,
                options_json=json.dumps({"maxAccuracyMeters": 5000.0}),
            )
        )
        by_id = {e["id"]: e for e in report["estimates"]}
        self.assertIn("dense_mid", by_id)
        self.assertIn("sparse_mid", by_id)
        self.assertGreater(
            by_id["sparse_mid"]["accuracyMeters"],
            by_id["dense_mid"]["accuracyMeters"],
            "Sparse gap midpoint must report larger uncertainty than dense gap midpoint",
        )

    def test_polyline_reconstruction_and_rdp_simplification(self):
        base_ms = 1_774_000_000_000
        # Straight line of 20 points heading north -> RDP should collapse interior collinear points
        locs = []
        for i in range(20):
            locs.append({
                "latitudeE7": int((22.5200 + i * 0.0005) * 1e7),
                "longitudeE7": int(88.3650 * 1e7),
                "accuracy": 10,
                "timestampMs": str(base_ms + i * 30_000),
            })
        path = _write_json(self.tmp, "straight_line.json", {"locations": locs})
        poly = json.loads(
            tr.reconstruct_trajectory_polylines(path, simplify_epsilon_m=15.0)
        )
        self.assertTrue(poly["success"])
        self.assertEqual(poly["segmentCount"], 1)
        seg = poly["segments"][0]
        self.assertLess(seg["pointCount"], 10)
        self.assertGreaterEqual(seg["pointCount"], 2)




if __name__ == "__main__":
    unittest.main()


class TrajectoryReconstructorRegressionTest(unittest.TestCase):
    def setUp(self):
        self._tmpdir = tempfile.TemporaryDirectory()
        self.tmp = self._tmpdir.name

    def tearDown(self):
        self._tmpdir.cleanup()

    def test_indoor_drift_stays_locked_to_visit_with_scatter_accuracy(self):
        base_ms = 1_770_000_000_000
        # 19 raw GPS fixes drifted ~180m north of visit centroid, each claiming 12m accuracy
        raw_sigs = [
            {
                "position": {
                    "LatLng": "22.52962°, 88.36500°",
                    "accuracyMeters": 12.0,
                    "source": "GPS",
                    "timestamp": base_ms + i * 60_000,
                }
            }
            for i in range(1, 20)
        ]
        payload = {
            "semanticSegments": [
                {
                    "startTime": base_ms,
                    "endTime": base_ms + 3_600_000,
                    "visit": {
                        "topCandidate": {
                            "probability": 0.95,
                            "placeLocation": {"latLng": "22.5280°, 88.3650°"},
                        }
                    },
                }
            ],
            "rawSignals": raw_sigs,
        }
        path = _write_json(self.tmp, "visit_drift.json", payload)
        report = json.loads(
            tr.estimate_locations_for_timestamps(
                path,
                json.dumps([{"id": "indoor_photo", "timestampMs": base_ms + 600_000}]),
            )
        )
        self.assertTrue(report["success"])
        self.assertEqual(report["matchedCount"], 1)
        est = report["estimates"][0]
        self.assertEqual(est["source"], "visit_lock")
        err_m = tr.haversine_m(est["latitude"], est["longitude"], 22.5280, 88.3650)
        self.assertLess(err_m, 1.0)
        # Accuracy must reflect the ~180m indoor scatter, never ~10m
        self.assertGreaterEqual(est["accuracyMeters"], 150.0)
        self.assertNotEqual(est["confidence"], "high")

    def test_legacy_semantic_latE7_lngE7_and_waypointPath_survive(self):
        payload = {
            "timelineObjects": [
                {
                    "activitySegment": {
                        "duration": {
                            "startTimestamp": "2025-11-10T10:00:00Z",
                            "endTimestamp": "2025-11-10T10:10:00Z",
                        },
                        "startLocation": {"latitudeE7": 225280000, "longitudeE7": 883650000},
                        "endLocation": {"latitudeE7": 225380000, "longitudeE7": 883650000},
                        "simplifiedRawPath": {
                            "points": [
                                {
                                    "latE7": 225330000,
                                    "lngE7": 883700000,
                                    "accuracyMeters": 10,
                                    "timestamp": "2025-11-10T10:05:00Z",
                                }
                            ]
                        },
                    }
                },
                {
                    "activitySegment": {
                        "duration": {
                            "startTimestamp": "2025-11-10T11:00:00Z",
                            "endTimestamp": "2025-11-10T11:10:00Z",
                        },
                        "startLocation": {"latitudeE7": 225400000, "longitudeE7": 883650000},
                        "endLocation": {"latitudeE7": 225500000, "longitudeE7": 883650000},
                        "waypointPath": {
                            "waypoints": [
                                {"latE7": 225400000, "lngE7": 883650000},
                                {"latE7": 225450000, "lngE7": 883720000},
                                {"latE7": 225500000, "lngE7": 883650000},
                            ]
                        },
                    }
                },
            ]
        }
        path = _write_json(self.tmp, "legacy_paths.json", payload)
        summary = json.loads(tr.inspect_timeline_json(path))
        self.assertTrue(summary["success"])
        # Both simplifiedRawPath corner and waypointPath corner must be parsed
        self.assertGreaterEqual(summary["rawObservationCount"], 6)

        q_corner = tr.parse_timestamp_ms("2025-11-10T10:05:00Z")
        report = json.loads(
            tr.estimate_locations_for_timestamps(
                path, json.dumps([{"id": "corner", "timestampMs": q_corner}])
            )
        )
        est = report["estimates"][0]
        err = tr.haversine_m(est["latitude"], est["longitude"], 22.5330, 88.3700)
        self.assertLess(err, 30.0)

    def test_boundary_extrapolation_disabled_by_default_and_honest_when_enabled(self):
        base_ms = 1_770_000_000_000
        payload = {
            "locations": [
                {"latitudeE7": 225280000, "longitudeE7": 883650000, "accuracy": 10, "timestampMs": str(base_ms)},
                {"latitudeE7": 225290000, "longitudeE7": 883650000, "accuracy": 10, "timestampMs": str(base_ms + 60_000)},
            ]
        }
        path = _write_json(self.tmp, "boundary.json", payload)
        q = json.dumps([{"id": "after_end", "timestampMs": base_ms + 60_000 + 150_000}])

        # Default: boundary extrapolation must not emit a pin
        default_rep = json.loads(tr.estimate_locations_for_timestamps(path, q))
        self.assertEqual(default_rep["matchedCount"], 0)

        # Opt-in: 150s off the end must NOT pass <=250m filter
        optin_rep = json.loads(
            tr.estimate_locations_for_timestamps(
                path,
                q,
                options_json=json.dumps({
                    "allowBoundaryExtrapolation": True,
                    "maxAccuracyMeters": 5000.0,
                }),
            )
        )
        self.assertEqual(optin_rep["matchedCount"], 1)
        est = optin_rep["estimates"][0]
        self.assertEqual(est["source"], "rts_boundary")
        self.assertGreater(est["accuracyMeters"], 2000.0)
        self.assertEqual(est["confidence"], "low")

    def test_dateline_crossing_stays_near_180(self):
        base_ms = 1_770_000_000_000
        payload = {
            "locations": [
                {"latitudeE7": 10000000, "longitudeE7": 1799000000, "accuracy": 10, "timestampMs": str(base_ms)},
                {"latitudeE7": 10000000, "longitudeE7": -1799000000, "accuracy": 10, "timestampMs": str(base_ms + 60_000)},
            ]
        }
        path = _write_json(self.tmp, "dateline.json", payload)
        rep = json.loads(
            tr.estimate_locations_for_timestamps(
                path,
                json.dumps([{"id": "dl_mid", "timestampMs": base_ms + 30_000}]),
            )
        )
        self.assertEqual(rep["matchedCount"], 1)
        est = rep["estimates"][0]
        self.assertGreater(abs(est["longitude"]), 179.5)

    def test_unrecognized_json_returns_failure_and_nanoseconds_and_hemispheres_parse(self):
        path = _write_json(self.tmp, "unknown.json", {"hello": "world"})
        summary = json.loads(tr.inspect_timeline_json(path))
        self.assertFalse(summary["success"])
        self.assertEqual(summary["format"], "unknown")
        self.assertTrue(summary.get("error"))

        ts = tr.parse_timestamp_ms("2026-05-01T08:00:00.123456789Z")
        self.assertIsNotNone(ts)
        self.assertEqual(ts, 1_777_622_400_123)

        coords_ne = tr.parse_lat_lng("22.5° N, 88.3° E")
        self.assertEqual(coords_ne, (22.5, 88.3))
        coords_sw = tr.parse_lat_lng("33.8° S, 70.6° W")
        self.assertEqual(coords_sw, (-33.8, -70.6))

    def test_clock_offset_solver_recovers_timezone_shift(self):
        base_ms = 1_775_000_000_000
        # Track moves north at ~111m/min for 30 min
        locs = [
            {
                "latitudeE7": int((22.5000 + i * 0.001) * 1e7),
                "longitudeE7": int(88.3650 * 1e7),
                "accuracy": 10,
                "timestampMs": str(base_ms + i * 60_000),
                "altitude": 12.0 + i,
            }
            for i in range(30)
        ]
        path = _write_json(self.tmp, "clock_track.json", {"locations": locs})
        # Camera clock is 5.5 hours AHEAD (local IST saved as UTC), so photo timestamps are +19800s too large
        camera_shift_ms = 19_800_000
        anchors = json.dumps([
            {"timestampMs": base_ms + 5 * 60_000 + camera_shift_ms, "lat": 22.5050, "lon": 88.3650, "accuracyMeters": 10.0},
            {"timestampMs": base_ms + 15 * 60_000 + camera_shift_ms, "lat": 22.5150, "lon": 88.3650, "accuracyMeters": 10.0},
            {"timestampMs": base_ms + 25 * 60_000 + camera_shift_ms, "lat": 22.5250, "lon": 88.3650, "accuracyMeters": 10.0},
        ])
        queries = json.dumps([
            {"id": "shifted_photo", "timestampMs": base_ms + 10 * 60_000 + camera_shift_ms}
        ])
        rep = json.loads(tr.estimate_locations_for_timestamps(path, queries, anchors))
        self.assertTrue(rep["success"])
        self.assertEqual(rep["appliedClockOffsetSeconds"], -19800)
        self.assertEqual(rep["matchedCount"], 1)
        est = rep["estimates"][0]
        err = tr.haversine_m(est["latitude"], est["longitude"], 22.5100, 88.3650)
        self.assertLess(err, 25.0)
        self.assertAlmostEqual(est["altitudeMeters"], 22.0, delta=1.5)

    def test_estimated_anchors_rejected_and_zip_and_device_tag_supported(self):
        # Estimated anchors must never be fed back as truth
        parsed = tr.parse_anchor_observations([
            {"timestampMs": 1_770_000_000_000, "lat": 22.52, "lon": 88.36, "source": "estimated_visit_lock"},
            {"timestampMs": 1_770_000_060_000, "lat": 22.53, "lon": 88.36, "source": "exif_anchor"},
        ])
        self.assertEqual(len(parsed), 1)
        self.assertEqual(parsed[0].source, "exif_anchor")

        # Zip archive with two devices
        import zipfile
        zip_path = os.path.join(self.tmp, "takeout.zip")
        base_ms = 1_776_000_000_000
        with zipfile.ZipFile(zip_path, "w") as zf:
            zf.writestr("Takeout/Records.json", json.dumps({
                "locations": [
                    {"latitudeE7": 225280000, "longitudeE7": 883650000, "accuracy": 10, "timestampMs": str(base_ms), "deviceTag": 111},
                    {"latitudeE7": 286139000, "longitudeE7": 772090000, "accuracy": 10, "timestampMs": str(base_ms + 60_000), "deviceTag": 222},
                ]
            }))
        summary = json.loads(tr.inspect_timeline_json(zip_path))
        self.assertTrue(summary["success"])
        self.assertEqual(summary["deviceTags"], ["111", "222"])
        summary_dev1 = json.loads(tr.inspect_timeline_json(zip_path, device_tag="111"))
        self.assertEqual(summary_dev1["rawObservationCount"], 1)

    def test_68_percent_circular_accuracy_radius(self):
        """Reported RTS accuracy should be scaled by the 2D 68% Rayleigh factor (~1.515x)."""
        base_ms = 1_700_000_000_000
        obs = [tr.Observation(base_ms, 22.5726, 88.3639, 20.0, "gps")]
        segs = tr.build_smoothed_segments(obs)
        self.assertEqual(len(segs), 1)
        res = tr._query_segment_at_time(segs[0], base_ms, max_extrapolation_seconds=0.0)
        self.assertIsNotNone(res)
        # 20.0 * 1.51517 ~= 30.3 m
        self.assertGreater(res[2], 29.0)
        self.assertLess(res[2], 32.0)

    def test_misstamped_exif_anchor_is_gated(self):
        """A wildly wrong EXIF anchor should be gated/rejected rather than dragging the whole track."""
        base_ms = 1_700_000_000_000
        obs = [
            tr.Observation(base_ms + i * 60_000, 22.5726 + i * 0.0005, 88.3639, 15.0, "gps")
            for i in range(6)
        ]
        # Inject a corrupt EXIF anchor 5 km away at t = 180 s
        obs.append(tr.Observation(base_ms + 3 * 60_000, 22.6200, 88.3639, 10.0, "exif_anchor"))
        segs = tr.build_smoothed_segments(obs)
        res = tr._query_segment_at_time(segs[0], base_ms + 3 * 60_000, max_extrapolation_seconds=0.0)
        self.assertIsNotNone(res)
        err_from_track = tr.haversine_m(res[0], res[1], 22.5726 + 3 * 0.0005, 88.3639)
        self.assertLess(err_from_track, 100.0)

    def test_parse_cache_clear(self):
        """clear_parse_cache() resets the in-memory parsed timeline cache."""
        p = os.path.join(self.tmp, "cache_test.json")
        with open(p, "w", encoding="utf-8") as fh:
            json.dump({
                "semanticSegments": [{
                    "startTime": "2024-06-01T10:00:00Z",
                    "endTime": "2024-06-01T10:30:00Z",
                    "visit": {
                        "probability": 0.95,
                        "topCandidate": {"placeLocation": {"latLng": "22.5726°, 88.3639°"}}
                    }
                }]
            }, fh)
        tr.load_timeline_backup_with_meta(p)
        self.assertIsNotNone(tr._PARSE_CACHE_KEY)
        tr.clear_parse_cache()
        self.assertIsNone(tr._PARSE_CACHE_KEY)
        self.assertIsNone(tr._PARSE_CACHE_VAL)

    def test_ground_truth_accuracy_benchmark(self):
        """Deterministic holdout benchmark verifying median/P90 error and high-confidence calibration."""
        import math as _m
        import random
        rng = random.Random(42)
        base_ms = 1_710_000_000_000
        raw_signals = []
        for step in range(61):
            t_ms = base_ms + step * 30_000
            true_lat = 22.5700 + (step * 42.0) / 111_320.0
            true_lon = 88.3600
            noisy_lat = true_lat + rng.gauss(0.0, 12.0) / 111_320.0
            noisy_lon = true_lon + rng.gauss(0.0, 12.0) / (111_320.0 * _m.cos(_m.radians(true_lat)))
            raw_signals.append({
                "position": {
                    "LatLng": f"{noisy_lat:.7f}°, {noisy_lon:.7f}°",
                    "accuracyMeters": 18,
                    "timestamp": tr.datetime.fromtimestamp(t_ms / 1000.0, tz=tr.timezone.utc).isoformat().replace("+00:00", "Z"),
                    "source": "GPS",
                }
            })

        p = os.path.join(self.tmp, "benchmark_timeline.json")
        with open(p, "w", encoding="utf-8") as fh:
            json.dump({"rawSignals": raw_signals}, fh)
        queries = []
        gt_by_id = {}
        for step in range(60):
            t_ms = base_ms + step * 30_000 + 15_000
            true_lat = 22.5700 + ((step + 0.5) * 42.0) / 111_320.0
            true_lon = 88.3600
            qid = f"photo_{step}"
            queries.append({"id": qid, "timestampMs": t_ms})
            gt_by_id[qid] = (true_lat, true_lon)

        out = json.loads(tr.estimate_locations_for_timestamps(p, json.dumps(queries), "[]", "{}"))
        self.assertTrue(out["success"])
        self.assertEqual(out.get("accuracyDefinition"), "horizontal_68_percent_radius_m")
        estimates = out["estimates"]
        coverage = len(estimates) / len(queries)
        self.assertGreaterEqual(coverage, 0.95)

        errors = []
        high_conf_total = 0
        high_conf_bad = 0
        for est in estimates:
            gt_lat, gt_lon = gt_by_id[est["id"]]
            err = tr.haversine_m(est["latitude"], est["longitude"], gt_lat, gt_lon)
            errors.append(err)
            if est["confidence"] == "high":
                high_conf_total += 1
                if err > 100.0:
                    high_conf_bad += 1

        errors.sort()
        median_err = errors[len(errors) // 2]
        p90_err = errors[int(0.90 * (len(errors) - 1))]
        fp_rate = (high_conf_bad / high_conf_total) if high_conf_total > 0 else 0.0
        self.assertLess(median_err, 25.0)
        self.assertLess(p90_err, 50.0)
        self.assertLessEqual(fp_rate, 0.05)

