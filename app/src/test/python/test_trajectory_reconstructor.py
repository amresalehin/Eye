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






    def test_reconstruct_polylines_exports_visits_and_avg_speed(self):
        # Legacy Semantic History with a named placeVisit + a driving path segment
        payload = {
            "timelineObjects": [
                {
                    "placeVisit": {
                        "location": {
                            "latitudeE7": 225726000,
                            "longitudeE7": 883639000,
                            "placeId": "ChIJ_TEST_CAFE",
                            "name": "Flurys Park Street",
                            "semanticType": "TYPE_SEARCHED_ADDRESS",
                        },
                        "duration": {
                            "startTimestamp": "2025-02-10T09:00:00Z",
                            "endTimestamp": "2025-02-10T10:15:00Z",
                        },
                    }
                },
                {
                    "activitySegment": {
                        "duration": {
                            "startTimestamp": "2025-02-10T10:16:00Z",
                            "endTimestamp": "2025-02-10T10:36:00Z",
                        },
                        "startLocation": {"latitudeE7": 225726000, "longitudeE7": 883639000},
                        "endLocation": {"latitudeE7": 226226000, "longitudeE7": 883639000},
                        "waypointPath": {
                            "waypoints": [
                                {"latE7": 225726000, "lngE7": 883639000},
                                {"latE7": 225976000, "lngE7": 883639000},
                                {"latE7": 226226000, "lngE7": 883639000},
                            ]
                        },
                    }
                },
            ]
        }
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "semantic_visit_trip.json")
            with open(path, "w", encoding="utf-8") as fh:
                json.dump(payload, fh)
            raw = tr.reconstruct_trajectory_polylines(path)
        res = json.loads(raw)
        self.assertTrue(res["success"])
        self.assertGreaterEqual(res["visitCount"], 1)
        named = [v for v in res["visits"] if v.get("placeName") == "Flurys Park Street"]
        self.assertEqual(len(named), 1)
        self.assertEqual(named[0]["placeId"], "ChIJ_TEST_CAFE")
        self.assertFalse(named[0]["isInferred"])
        self.assertGreaterEqual(res["segmentCount"], 1)
        seg = res["segments"][0]
        self.assertIn("avgSpeedMps", seg)
        self.assertGreater(seg["avgSpeedMps"], 3.5)
        self.assertIn("maxSpeedMps", seg)
        self.assertGreaterEqual(seg["maxSpeedMps"], seg["avgSpeedMps"])
        self.assertIn("activityMode", seg)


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


class TrajectoryReconstructorMilitaryGradeTest(unittest.TestCase):
    def setUp(self):
        self._tmpdir = tempfile.TemporaryDirectory()
        self.tmp = self._tmpdir.name

    def tearDown(self):
        tr.clear_parse_cache()
        self._tmpdir.cleanup()

    def test_wgs84_enu_roundtrip_and_ellipsoidal_scale(self):
        ref_lat, ref_lon = 22.5726, 88.3639
        target_lat, target_lon = 22.9326, 88.7239  # ~54 km NE
        e, n = tr.latlon_to_enu(target_lat, target_lon, ref_lat, ref_lon)
        rt_lat, rt_lon = tr.enu_to_latlon(e, n, ref_lat, ref_lon)
        self.assertAlmostEqual(rt_lat, target_lat, places=7)
        self.assertAlmostEqual(rt_lon, target_lon, places=7)
        # WGS-84 meridional radius at 22.57 deg is ~6344.9 km (smaller than 6371 km sphere)
        r_m, r_n, _ = tr._wgs84_radii(ref_lat)
        self.assertLess(r_m, 6_350_000.0)
        self.assertGreater(r_n, 6_380_000.0)

    def test_compact_timezone_bom_parking_transit_and_unknown_source(self):
        # Compact +0530 timezone (Python 3.10 compatibility) and comma decimals
        ts1 = tr.parse_timestamp_ms("2026-05-01T13:30:00,250+0530")
        ts2 = tr.parse_timestamp_ms("2026-05-01T08:00:00.250Z")
        self.assertEqual(ts1, ts2)

        # UTF-8 BOM file with UNKNOWN source in Records.json (must NOT get 15m GPS default)
        bom_path = os.path.join(self.tmp, "bom_records.json")
        with open(bom_path, "w", encoding="utf-8-sig") as fh:
            json.dump({
                "locations": [
                    {
                        "latitudeE7": 225280000,
                        "longitudeE7": 883650000,
                        "source": "UNKNOWN",
                        "timestampMs": str(ts2),
                    }
                ]
            }, fh)
        fmt, obs, _ = tr.load_timeline_backup(bom_path)
        self.assertEqual(fmt, "takeout_records_json")
        self.assertEqual(len(obs), 1)
        self.assertEqual(obs[0].source, "unknown")
        self.assertGreaterEqual(obs[0].accuracy_m, 100.0)

        # Legacy Semantic History with centerLatE7 + transitStops + Android parking
        sem_path = _write_json(self.tmp, "sem_rich.json", {
            "timelineObjects": [
                {
                    "placeVisit": {
                        "centerLatE7": 225280000,
                        "centerLngE7": 883650000,
                        "duration": {
                            "startTimestamp": "2026-05-01T08:00:00Z",
                            "endTimestamp": "2026-05-01T08:30:00Z",
                        },
                    }
                },
                {
                    "activitySegment": {
                        "activityType": "IN_SUBWAY",
                        "duration": {
                            "startTimestamp": "2026-05-01T08:30:00Z",
                            "endTimestamp": "2026-05-01T08:50:00Z",
                        },
                        "transitPath": {
                            "transitStops": [
                                {"latitudeE7": 225280000, "longitudeE7": 883650000},
                                {"latitudeE7": 225480000, "longitudeE7": 883650000},
                                {"latitudeE7": 225680000, "longitudeE7": 883650000},
                            ]
                        },
                    }
                },
            ]
        })
        fmt_s, obs_s, vis_s, acts_s, _ = tr._load_timeline_backup_full(sem_path)
        self.assertEqual(fmt_s, "takeout_semantic_json")
        self.assertEqual(len(vis_s), 1)
        self.assertEqual(len(acts_s), 1)
        self.assertEqual(acts_s[0].mode, "TRANSIT")
        self.assertTrue(any(o.source == "transit_stop" for o in obs_s))

    def test_corrupt_first_exif_anchor_does_not_poison_segment(self):
        base_ms = 1_770_000_000_000
        # Corrupt EXIF anchor at k=0 (50 km away), followed by clean GPS track
        obs = [
            tr.Observation(base_ms, 23.0000, 88.3650, 8.0, "exif_anchor"),
            tr.Observation(base_ms + 30_000, 22.5280, 88.3650, 12.0, "gps"),
            tr.Observation(base_ms + 60_000, 22.5290, 88.3650, 12.0, "gps"),
            tr.Observation(base_ms + 90_000, 22.5300, 88.3650, 12.0, "gps"),
        ]
        segs = tr.build_smoothed_segments(obs)
        self.assertEqual(len(segs), 1)
        res = tr._query_segment_at_time(segs[0], base_ms + 75_000, max_extrapolation_seconds=0.0)
        self.assertIsNotNone(res)
        err = tr.haversine_m(res[0], res[1], 22.5295, 88.3650)
        self.assertLess(err, 30.0, f"Corrupt start anchor poisoned track: err={err:.1f}m")

    def test_five_point_teleport_burst_and_flying_mode_preserved(self):
        base_ms = 1_771_000_000_000
        # 5-point teleport burst in middle of walking track -> must be dropped
        obs = [tr.Observation(base_ms + i * 30_000, 22.5280 + i * 0.0002, 88.3650, 15.0, "gps") for i in range(10)]
        for k in range(3, 8):
            obs[k] = tr.Observation(base_ms + k * 30_000, 28.6139, 77.2090, 50.0, "cell")
        cleaned = tr.deduplicate_and_filter_outliers(obs)
        self.assertEqual(len(cleaned), 5)
        for o in cleaned:
            self.assertLess(o.lat, 23.0)

        # Commercial flight at ~240 m/s with 60s sampling -> must NOT be dropped as teleport
        flight_obs = [
            tr.Observation(
                base_ms + i * 60_000,
                22.6500 + i * 0.13,  # ~14.4 km per min = 240 m/s
                88.4500,
                30.0,
                "gps",
                activity_mode="FLYING",
            )
            for i in range(6)
        ]
        cleaned_flight = tr.deduplicate_and_filter_outliers(flight_obs)
        self.assertEqual(len(cleaned_flight), 6)

    def test_auto_stay_point_detection_locks_indoor_drift_on_raw_records(self):
        base_ms = 1_772_000_000_000
        # 15 raw GPS fixes drifting +/-35m around home over 28 minutes (no semanticSegments)
        locs = []
        for i in range(15):
            dlat = (0.00025 if i % 2 == 0 else -0.00025)
            dlon = (0.00020 if i % 3 == 0 else -0.00015)
            locs.append({
                "latitudeE7": int((22.5280 + dlat) * 1e7),
                "longitudeE7": int((88.3650 + dlon) * 1e7),
                "accuracy": 18,
                "timestampMs": str(base_ms + i * 120_000),
            })
        path = _write_json(self.tmp, "raw_stay.json", {"locations": locs})
        rep = json.loads(
            tr.estimate_locations_for_timestamps(
                path,
                json.dumps([{"id": "home_photo", "timestampMs": base_ms + 900_000}]),
            )
        )
        self.assertTrue(rep["success"])
        self.assertGreaterEqual(rep["visitCount"], 1)
        est = rep["estimates"][0]
        self.assertEqual(est["source"], "visit_lock")
        err = tr.haversine_m(est["latitude"], est["longitude"], 22.5280, 88.3650)
        self.assertLess(err, 30.0)

    def test_clock_offset_solver_handles_multi_year_non_overlapping_anchors_and_polylines(self):
        base_ms = 1_775_000_000_000  # 2026
        locs = [
            {
                "latitudeE7": int((22.5000 + i * 0.001) * 1e7),
                "longitudeE7": int(88.3650 * 1e7),
                "accuracy": 10,
                "timestampMs": str(base_ms + i * 60_000),
            }
            for i in range(25)
        ]
        path = _write_json(self.tmp, "multi_year_clock.json", {"locations": locs})
        # Prepend 300 old anchors from 2020 (would previously push out the 2026 anchors due to [:200])
        old_base = 1_580_000_000_000
        anchors = [
            {"timestampMs": old_base + i * 60_000, "lat": 12.9716, "lon": 77.5946, "accuracyMeters": 10.0}
            for i in range(300)
        ]
        # Add 3 overlapping 2026 anchors shifted +5.5 hours ahead
        shift_ms = 19_800_000
        anchors.extend([
            {"timestampMs": base_ms + 4 * 60_000 + shift_ms, "lat": 22.5040, "lon": 88.3650, "accuracyMeters": 8.0},
            {"timestampMs": base_ms + 12 * 60_000 + shift_ms, "lat": 22.5120, "lon": 88.3650, "accuracyMeters": 8.0},
            {"timestampMs": base_ms + 20 * 60_000 + shift_ms, "lat": 22.5200, "lon": 88.3650, "accuracyMeters": 8.0},
        ])
        anchors_json = json.dumps(anchors)

        # 1. Photo estimation recovers -19800s despite 300 earlier 2020 anchors
        rep = json.loads(
            tr.estimate_locations_for_timestamps(
                path,
                json.dumps([{"id": "p1", "timestampMs": base_ms + 10 * 60_000 + shift_ms}]),
                anchors_json,
            )
        )
        self.assertEqual(rep["appliedClockOffsetSeconds"], -19800)
        self.assertEqual(rep["matchedCount"], 1)

        # 2. Polyline reconstruction also aligns anchors so no 100km spikes appear
        poly = json.loads(tr.reconstruct_trajectory_polylines(path, anchors_json=anchors_json))
        self.assertTrue(poly["success"])
        self.assertEqual(poly["appliedClockOffsetSeconds"], -19800)
        # Verify polyline stays strictly along 22.50..22.53
        for seg in poly["segments"]:
            if seg["startTimestampMs"] >= base_ms - 60_000:
                for pt in seg["points"]:
                    self.assertGreaterEqual(pt["lat"], 22.49)
                    self.assertLessEqual(pt["lat"], 22.54)

    def test_spatial_50km_split_stitches_into_single_continuous_polyline(self):
        base_ms = 1_776_000_000_000
        # 90 km continuous highway drive heading north (exceeds 50 km ENU tangent split)
        locs = [
            {
                "latitudeE7": int((22.5000 + i * 0.02) * 1e7),  # ~2.22 km per step -> 40 steps = ~89 km
                "longitudeE7": int(88.3650 * 1e7),
                "accuracy": 15,
                "timestampMs": str(base_ms + i * 120_000),
            }
            for i in range(41)
        ]
        path = _write_json(self.tmp, "highway_90km.json", {"locations": locs})
        poly = json.loads(tr.reconstruct_trajectory_polylines(path, simplify_epsilon_m=20.0))
        self.assertTrue(poly["success"])
        self.assertEqual(poly["segmentCount"], 1, "Continuous 90 km drive must stitch into 1 segment")
        self.assertGreater(poly["segments"][0]["distanceMeters"], 80_000.0)

    def test_streaming_json_parser_matches_standard_parser(self):
        base_ms = 1_777_000_000_000
        payload = {
            "locations": [
                {
                    "latitudeE7": int((22.5200 + i * 0.0005) * 1e7),
                    "longitudeE7": int(88.3650 * 1e7),
                    "accuracy": 12,
                    "velocity": 10.5,
                    "heading": 0.0,
                    "timestampMs": str(base_ms + i * 30_000),
                    "deviceTag": 999,
                }
                for i in range(20)
            ]
        }
        path = _write_json(self.tmp, "stream_test.json", payload)
        dev_tags = set()
        streamed = tr._stream_parse_large_json_file(path, dev_tags)
        self.assertIsNotNone(streamed)
        fmt, obs, visits, acts = streamed
        self.assertEqual(fmt, "takeout_records_json")
        self.assertEqual(len(obs), 20)
        self.assertEqual(obs[0].speed_mps, 10.5)
        self.assertEqual(obs[0].bearing_deg, 0.0)
        self.assertEqual(dev_tags, {"999"})

    def test_imm_sharp_90_degree_turn_and_red_light_stop(self):
        """IMM Mode 2 (High-Maneuver) tracks sharp 90° turn and stop without corner-cutting lag."""
        base_ms = 1_781_000_000_000
        ref_lat, ref_lon = 22.5200, 88.3600

        def truth(t_s: float):
            # 0..120s: drive east at 14 m/s -> (1680, 0)
            # 120..150s: sharp 90-degree turn north (R = 14*30/(pi/2) = 267.38m)
            # 150..210s: red light stop at (1680 + R, R)
            # 210..330s: drive north at 14 m/s
            R = 14.0 * 30.0 / (math.pi / 2.0)
            if t_s <= 120.0:
                return (14.0 * t_s, 0.0)
            elif t_s <= 150.0:
                th = (t_s - 120.0) / 30.0 * (math.pi / 2.0)
                return (1680.0 + R * math.sin(th), R * (1.0 - math.cos(th)))
            elif t_s <= 210.0:
                return (1680.0 + R, R)
            else:
                return (1680.0 + R, R + 14.0 * (t_s - 210.0))

        locs = []
        for t in range(0, 331, 10):
            e, n = truth(t)
            lat, lon = tr.enu_to_latlon(e, n, ref_lat, ref_lon)
            locs.append({
                "latitudeE7": int(round(lat * 1e7)),
                "longitudeE7": int(round(lon * 1e7)),
                "accuracy": 8,
                "timestampMs": str(base_ms + t * 1000),
            })
        path = _write_json(self.tmp, "sharp_turn.json", {"locations": locs})
        # Query mid-turn apex (135s) and mid-stop (180s)
        queries = json.dumps([
            {"id": "apex", "timestampMs": base_ms + 135_000},
            {"id": "stop", "timestampMs": base_ms + 180_000},
        ])
        rep = json.loads(tr.estimate_locations_for_timestamps(path, queries, "[]"))
        self.assertTrue(rep["success"])
        by_id = {e["id"]: e for e in rep["estimates"]}
        for qid, t_q in (("apex", 135.0), ("stop", 180.0)):
            te, tn = truth(t_q)
            tlat, tlon = tr.enu_to_latlon(te, tn, ref_lat, ref_lon)
            err = tr.haversine_m(by_id[qid]["latitude"], by_id[qid]["longitude"], tlat, tlon)
            self.assertLess(err, 15.0, f"{qid} error {err:.2f}m too large")

    def test_irls_post_fit_suppresses_urban_canyon_multipath_spikes(self):
        """Pass-2 Huber-Tukey IRLS rejects a 75 m lateral urban-canyon multipath reflection."""
        base_ms = 1_782_000_000_000
        ref_lat, ref_lon = 22.5250, 88.3650
        locs = []
        for i in range(21):
            t = i * 15
            e = 10.0 * t
            n = 75.0 if i == 10 else 0.0  # 75m multipath reflection at i=10
            lat, lon = tr.enu_to_latlon(e, n, ref_lat, ref_lon)
            locs.append({
                "latitudeE7": int(round(lat * 1e7)),
                "longitudeE7": int(round(lon * 1e7)),
                "accuracy": 12,
                "timestampMs": str(base_ms + t * 1000),
            })
        path = _write_json(self.tmp, "multipath.json", {"locations": locs})
        queries = json.dumps([{"id": "at_spike", "timestampMs": base_ms + 150_000}])
        rep = json.loads(tr.estimate_locations_for_timestamps(path, queries, "[]"))
        self.assertTrue(rep["success"])
        est = rep["estimates"][0]
        tlat, tlon = tr.enu_to_latlon(1500.0, 0.0, ref_lat, ref_lon)
        err = tr.haversine_m(est["latitude"], est["longitude"], tlat, tlon)
        self.assertLess(err, 15.0, f"Multipath spike dragged estimate by {err:.2f}m")

    def test_altitude_rts_rejects_elevation_glitch_while_tracking_climb(self):
        """2-state 1D altitude RTS tracks steady climb with <2m error and gates +300m glitch."""
        base_ms = 1_783_000_000_000
        locs = []
        for i in range(25):
            alt = 100.0 + i * 2.0 + (300.0 if i == 12 else 0.0)
            locs.append({
                "latitudeE7": int((22.5000 + i * 0.0005) * 1e7),
                "longitudeE7": int(88.3650 * 1e7),
                "accuracy": 10,
                "altitude": alt,
                "verticalAccuracy": 4,
                "timestampMs": str(base_ms + i * 30_000),
            })
        path = _write_json(self.tmp, "alt_glitch.json", {"locations": locs})
        queries = json.dumps([
            {"id": "at_glitch", "timestampMs": base_ms + 12 * 30_000},
            {"id": "mid_climb", "timestampMs": base_ms + 18 * 30_000 + 15_000},
        ])
        rep = json.loads(tr.estimate_locations_for_timestamps(path, queries, "[]"))
        self.assertTrue(rep["success"])
        by_id = {e["id"]: e for e in rep["estimates"]}
        self.assertAlmostEqual(by_id["at_glitch"]["altitudeMeters"], 124.0, delta=2.5)
        self.assertAlmostEqual(by_id["mid_climb"]["altitudeMeters"], 137.0, delta=2.5)

    def test_adaptive_curve_densification_smooths_sparse_arc_and_keeps_straight_compact(self):
        """Sparse curved gaps get Särkkä curve densification; straight tracks collapse cleanly."""
        base_ms = 1_784_000_000_000
        ref_lat, ref_lon = 22.5200, 88.3600
        # 1. Sparse curved drive: 4 points, 180s apart, turning 90 degrees smoothly
        curve_en = [(0.0, 0.0), (1500.0, 0.0), (2500.0, 1000.0), (2500.0, 2500.0)]
        curve_locs = []
        for idx, (e, n) in enumerate(curve_en):
            lat, lon = tr.enu_to_latlon(e, n, ref_lat, ref_lon)
            curve_locs.append({
                "latitudeE7": int(round(lat * 1e7)),
                "longitudeE7": int(round(lon * 1e7)),
                "accuracy": 10,
                "timestampMs": str(base_ms + idx * 180_000),
            })
        curve_path = _write_json(self.tmp, "sparse_curve.json", {"locations": curve_locs})
        poly_curve = json.loads(tr.reconstruct_trajectory_polylines(curve_path, simplify_epsilon_m=10.0))
        self.assertTrue(poly_curve["success"])
        self.assertGreater(
            len(poly_curve["segments"][0]["points"]), 4,
            "Sparse curved gap should be densified along the Särkkä arc",
        )

        # 2. Straight highway drive: 4 points, 180s apart, dead straight
        straight_locs = []
        for idx in range(4):
            lat, lon = tr.enu_to_latlon(idx * 1500.0, 0.0, ref_lat, ref_lon)
            straight_locs.append({
                "latitudeE7": int(round(lat * 1e7)),
                "longitudeE7": int(round(lon * 1e7)),
                "accuracy": 10,
                "timestampMs": str(base_ms + idx * 180_000),
            })
        straight_path = _write_json(self.tmp, "sparse_straight.json", {"locations": straight_locs})
        poly_straight = json.loads(tr.reconstruct_trajectory_polylines(straight_path, simplify_epsilon_m=15.0))
        self.assertTrue(poly_straight["success"])
        self.assertLessEqual(
            len(poly_straight["segments"][0]["points"]), 4,
            "Straight segment should collapse cleanly under SED-RDP",
        )

    def test_visit_interior_exif_anchor_refines_campus_photo(self):
        """A photo taken 4 min after an EXIF anchor inside a large visit snaps to the local EXIF wing."""
        ref_lat, ref_lon = 22.5250, 88.3650
        # EXIF anchor is 70m east of the visit centroid (still inside campus)
        wing_lat, wing_lon = tr.enu_to_latlon(70.0, 0.0, ref_lat, ref_lon)
        payload = {
            "semanticSegments": [
                {
                    "startTime": "2026-06-01T10:00:00Z",
                    "endTime": "2026-06-01T12:00:00Z",
                    "visit": {
                        "probability": 0.95,
                        "topCandidate": {
                            "placeLocation": {"latLng": f"{ref_lat}°, {ref_lon}°"},
                            "probability": 0.95,
                        },
                    },
                }
            ]
        }
        path = _write_json(self.tmp, "campus_visit.json", payload)
        t_anchor = tr.parse_timestamp_ms("2026-06-01T11:00:00Z")
        t_photo = tr.parse_timestamp_ms("2026-06-01T11:01:30Z")
        anchors = json.dumps([
            {"timestampMs": t_anchor, "lat": wing_lat, "lon": wing_lon, "accuracyMeters": 8.0}
        ])
        queries = json.dumps([{"id": "wing_photo", "timestampMs": t_photo}])
        rep = json.loads(tr.estimate_locations_for_timestamps(path, queries, anchors))
        self.assertTrue(rep["success"])
        est = rep["estimates"][0]
        dist_to_wing = tr.haversine_m(est["latitude"], est["longitude"], wing_lat, wing_lon)
        self.assertLess(dist_to_wing, 25.0, "Visit-interior photo should refine toward nearby EXIF anchor")

    def test_raw_signals_activity_record_and_records_activity_array_harvested(self):
        """Android rawSignals.activityRecord and Takeout Records.json activity arrays are parsed."""
        android_payload = {
            "semanticSegments": [],
            "rawSignals": [
                {
                    "position": {
                        "LatLng": "22.5200°, 88.3600°",
                        "accuracyMeters": 10,
                        "timestamp": "2026-06-02T09:00:00Z",
                    }
                },
                {
                    "activityRecord": {
                        "timestamp": "2026-06-02T09:01:00Z",
                        "probableActivities": [
                            {"type": "ON_BICYCLE", "confidence": 0.88},
                            {"type": "WALKING", "confidence": 0.12},
                        ],
                    }
                },
                {
                    "position": {
                        "LatLng": "22.5230°, 88.3600°",
                        "accuracyMeters": 10,
                        "timestamp": "2026-06-02T09:02:00Z",
                    }
                },
            ],
        }
        p1 = _write_json(self.tmp, "android_act_rec.json", android_payload)
        fmt1, obs1, _, acts1, _ = tr._load_timeline_backup_full(p1)
        self.assertEqual(fmt1, "android_timeline_json")
        self.assertTrue(any(a.mode == "CYCLING" for a in acts1))

        # Takeout Records.json with per-fix activity array
        base_ms = 1_785_000_000_000
        records_payload = {
            "locations": [
                {
                    "latitudeE7": int((22.5200 + i * 0.001) * 1e7),
                    "longitudeE7": int(88.3600 * 1e7),
                    "accuracy": 10,
                    "timestampMs": str(base_ms + i * 30_000),
                    "activity": [
                        {
                            "timestampMs": str(base_ms + i * 30_000),
                            "activity": [{"type": "IN_VEHICLE", "confidence": 92}],
                        }
                    ],
                }
                for i in range(4)
            ]
        }
        p2 = _write_json(self.tmp, "records_act.json", records_payload)
        _, obs2, _, _, _ = tr._load_timeline_backup_full(p2)
        self.assertTrue(all(o.activity_mode == "DRIVING" for o in obs2))

    def test_harsh_multi_regime_full_hour_benchmark(self):
        """Full-hour multi-regime benchmark: stays, walk, 90° drive, stop, multipath, alt glitch, sparse curve."""
        import random
        rng = random.Random(42)
        base_ms = 1_786_000_000_000
        ref_lat, ref_lon = 22.5250, 88.3650

        def truth_en(t_s: float):
            R = 14.0 * 60.0 / (math.pi / 2.0)
            if t_s <= 600.0:
                return (0.0, 0.0, 10.0)
            elif t_s <= 1200.0:
                dt = t_s - 600.0
                return (1.4 * dt, 0.0, 10.0 + 0.01 * dt)
            elif t_s <= 1500.0:
                dt = t_s - 1200.0
                return (840.0 + 14.0 * dt, 0.0, 16.0 + 0.02 * dt)
            elif t_s <= 1560.0:
                th = (t_s - 1500.0) / 60.0 * (math.pi / 2.0)
                return (5040.0 + R * math.sin(th), R * (1.0 - math.cos(th)), 22.0 + 0.05 * (t_s - 1500.0))
            elif t_s <= 1800.0:
                return (5040.0 + R, R + 14.0 * (t_s - 1560.0), 25.0 + 0.02 * (t_s - 1560.0))
            elif t_s <= 1860.0:
                return (5040.0 + R, R + 14.0 * 240.0, 29.8)
            elif t_s <= 2160.0:
                return (5040.0 + R, R + 14.0 * 240.0 + 14.0 * (t_s - 1860.0), 29.8 + 0.02 * (t_s - 1860.0))
            elif t_s <= 2760.0:
                dt = t_s - 2160.0
                return (5040.0 + R + 300.0 * math.sin(dt / 600.0 * math.pi), R + 14.0 * 540.0 + 16.0 * dt, 35.8 + 0.01 * dt)
            else:
                return (5040.0 + R, R + 14.0 * 540.0 + 16.0 * 600.0, 41.8)

        sample_times = (
            list(range(0, 601, 30)) + list(range(620, 1201, 20)) +
            list(range(1215, 1501, 15)) + list(range(1510, 1561, 10)) +
            list(range(1575, 2161, 15)) + list(range(2220, 2761, 120)) +
            list(range(2790, 3601, 30))
        )
        locs = []
        for t in sample_times:
            e, n, alt = truth_en(t)
            sigma = 10.0 if 600 < t < 2760 else 18.0
            ne = e + rng.gauss(0.0, sigma)
            nn = n + rng.gauss(0.0, sigma) + (80.0 if t in (1350, 1650, 1950) else 0.0)
            nalt = alt + rng.gauss(0.0, 2.0) + (300.0 if t in (1440, 1740) else 0.0)
            lat, lon = tr.enu_to_latlon(ne, nn, ref_lat, ref_lon)
            locs.append({
                "latitudeE7": int(round(lat * 1e7)),
                "longitudeE7": int(round(lon * 1e7)),
                "accuracy": int(sigma),
                "altitude": round(nalt, 2),
                "verticalAccuracy": 5,
                "timestampMs": str(base_ms + t * 1000),
            })

        path = _write_json(self.tmp, "harsh_hour.json", {"locations": locs})
        query_times = list(range(37, 3580, 35))
        queries = [{"id": f"q_{t}", "timestampMs": base_ms + t * 1000} for t in query_times]
        rep = json.loads(tr.estimate_locations_for_timestamps(path, json.dumps(queries), "[]"))
        self.assertTrue(rep["success"])
        self.assertEqual(rep["matchedCount"], len(query_times))

        h_errs, a_errs = [], []
        covered = 0
        for est in rep["estimates"]:
            t = int(est["id"].split("_")[1])
            te, tn, talt = truth_en(t)
            tlat, tlon = tr.enu_to_latlon(te, tn, ref_lat, ref_lon)
            err = tr.haversine_m(est["latitude"], est["longitude"], tlat, tlon)
            h_errs.append(err)
            if err <= est["accuracyMeters"]:
                covered += 1
            if est.get("altitudeMeters") is not None:
                a_errs.append(abs(est["altitudeMeters"] - talt))

        h_errs.sort()
        a_errs.sort()
        self.assertLess(h_errs[len(h_errs) // 2], 12.0)
        self.assertLess(h_errs[int(len(h_errs) * 0.9)], 40.0)
        self.assertLess(a_errs[int(len(a_errs) * 0.9)], 3.0)
        self.assertGreaterEqual(covered / len(h_errs), 0.75)

    def test_anisotropic_error_ellipse_and_cep50_cep95_emitted(self):
        """Every RTS estimate emits Grubbs-Patnaik CEP50, CEP95, and 2D 95% ErrorEllipse."""
        base_ms = 1_787_000_000_000
        ref_lat, ref_lon = 22.5200, 88.3600
        locs = [
            {
                "latitudeE7": int(round(tr.enu_to_latlon(i * 400.0, 0.0, ref_lat, ref_lon)[0] * 1e7)),
                "longitudeE7": int(round(tr.enu_to_latlon(i * 400.0, 0.0, ref_lat, ref_lon)[1] * 1e7)),
                "accuracy": 10,
                "timestampMs": str(base_ms + i * 60_000),
            }
            for i in range(6)
        ]
        path = _write_json(self.tmp, "ellipse_track.json", {"locations": locs})
        queries = json.dumps([{"id": "mid", "timestampMs": base_ms + 150_000}])
        rep = json.loads(tr.estimate_locations_for_timestamps(path, queries, "[]"))
        self.assertTrue(rep["success"])
        est = rep["estimates"][0]
        self.assertIn("cep50Meters", est)
        self.assertIn("cep95Meters", est)
        self.assertIn("errorEllipse95", est)
        ell = est["errorEllipse95"]
        self.assertGreaterEqual(ell["semiMajorMeters"], ell["semiMinorMeters"])
        self.assertLessEqual(est["cep50Meters"], est["cep95Meters"])
        self.assertGreaterEqual(ell["orientationDeg"], 0.0)
        self.assertLess(ell["orientationDeg"], 180.0)

    def test_six_hour_building_entry_exit_dwell_envelope(self):
        """GPS blackout entering a building and resuming 3.5h later within 80m brackets the indoor dwell."""
        base_ms = 1_788_000_000_000
        ref_lat, ref_lon = 22.5300, 88.3700
        exit_lat, exit_lon = tr.enu_to_latlon(60.0, 20.0, ref_lat, ref_lon)
        locs = [
            # Arrival segment (t=0..120s)
            {"latitudeE7": int(round(ref_lat * 1e7)), "longitudeE7": int(round(ref_lon * 1e7)), "accuracy": 12, "timestampMs": str(base_ms)},
            {"latitudeE7": int(round(ref_lat * 1e7)), "longitudeE7": int(round(ref_lon * 1e7)), "accuracy": 12, "timestampMs": str(base_ms + 120_000)},
            # 3.5 hour indoor GPS blackout (> maxGapSeconds=7200s), exiting 63m away
            {"latitudeE7": int(round(exit_lat * 1e7)), "longitudeE7": int(round(exit_lon * 1e7)), "accuracy": 12, "timestampMs": str(base_ms + 12_720_000)},
            {"latitudeE7": int(round(exit_lat * 1e7)), "longitudeE7": int(round(exit_lon * 1e7)), "accuracy": 12, "timestampMs": str(base_ms + 12_840_000)},
        ]
        path = _write_json(self.tmp, "building_dwell.json", {"locations": locs})
        queries = json.dumps([{"id": "indoor_photo", "timestampMs": base_ms + 6_000_000}])
        rep = json.loads(tr.estimate_locations_for_timestamps(path, queries, "[]"))
        self.assertTrue(rep["success"])
        self.assertEqual(rep["matchedCount"], 1)
        est = rep["estimates"][0]
        self.assertEqual(est["source"], "building_dwell")
        self.assertLess(tr.haversine_m(est["latitude"], est["longitude"], ref_lat, ref_lon), 70.0)

    def test_per_query_camera_clock_offset_override(self):
        """Phone photo (0s offset) and DSLR photo (-19800s offset) resolve accurately in one batch."""
        base_ms = 1_789_000_000_000
        locs = [
            {
                "latitudeE7": int((22.5000 + i * 0.001) * 1e7),
                "longitudeE7": int(88.3650 * 1e7),
                "accuracy": 10,
                "timestampMs": str(base_ms + i * 60_000),
            }
            for i in range(20)
        ]
        path = _write_json(self.tmp, "dual_camera.json", {"locations": locs})
        queries = json.dumps([
            {"id": "phone_photo", "timestampMs": base_ms + 5 * 60_000, "clockOffsetSeconds": 0},
            {"id": "dslr_photo", "timestampMs": base_ms + 12 * 60_000 + 19_800_000, "clockOffsetSeconds": -19800},
        ])
        rep = json.loads(tr.estimate_locations_for_timestamps(path, queries, "[]"))
        self.assertTrue(rep["success"])
        self.assertEqual(rep["matchedCount"], 2)
        by_id = {e["id"]: e for e in rep["estimates"]}
        self.assertLess(tr.haversine_m(by_id["phone_photo"]["latitude"], by_id["phone_photo"]["longitude"], 22.5050, 88.3650), 20.0)
        self.assertLess(tr.haversine_m(by_id["dslr_photo"]["latitude"], by_id["dslr_photo"]["longitude"], 22.5120, 88.3650), 20.0)

    def test_reconstruct_polylines_with_activity_types_and_overnight_visit(self):
        """Polyline export uses ActivityIndex.find_mode, splits at visits, and exports telemetry + overnight visits."""
        payload = {
            "semanticSegments": [
                {
                    "startTime": "2026-06-10T08:00:00Z",
                    "endTime": "2026-06-10T09:00:00Z",
                    "visit": {
                        "probability": 0.96,
                        "topCandidate": {
                            "placeId": "ChIJcafe123",
                            "semanticType": "INFERRED_WORK",
                            "placeLocation": {"latLng": "22.5250°, 88.3650°"},
                            "probability": 0.96,
                        },
                    },
                },
                {
                    "startTime": "2026-06-10T09:00:00Z",
                    "endTime": "2026-06-10T09:20:00Z",
                    "activity": {
                        "start": {"latLng": "22.5250°, 88.3650°"},
                        "end": {"latLng": "22.5650°, 88.3650°"},
                        "distanceMeters": 4450.0,
                        "topCandidate": {
                            "type": "IN_PASSENGER_VEHICLE",
                            "probability": 0.94,
                        },
                    },
                },
                {
                    "startTime": "2026-06-10T22:30:00Z",
                    "endTime": "2026-06-11T07:30:00Z",
                    "visit": {
                        "probability": 0.98,
                        "topCandidate": {
                            "placeId": "ChIJhotel456",
                            "semanticType": "INFERRED_HOME",
                            "placeLocation": {"latLng": "22.5650°, 88.3650°"},
                            "probability": 0.98,
                        },
                    },
                },
            ],
            "rawSignals": [
                {
                    "position": {
                        "LatLng": f"{22.5250 + i * 0.004:.6f}°, 88.365000°",
                        "accuracyMeters": 10,
                        "altitudeMeters": 10.0 + i * 2.5,
                        "timestamp": f"2026-06-10T09:{i * 2:02d}:00Z",
                    }
                }
                for i in range(11)
            ],
        }
        path = _write_json(self.tmp, "activity_overnight_poly.json", payload)
        poly = json.loads(tr.reconstruct_trajectory_polylines(path, simplify_epsilon_m=15.0))
        self.assertTrue(poly["success"], poly.get("error"))
        self.assertGreaterEqual(len(poly["visits"]), 2)
        self.assertGreaterEqual(len(poly["segments"]), 1)
        seg = poly["segments"][0]
        self.assertEqual(seg.get("activityMode"), "DRIVING")
        self.assertGreater(seg["distanceMeters"], 3500.0)
        self.assertGreater(seg["avgSpeedMps"], 2.0)
        self.assertGreaterEqual(seg["maxSpeedMps"], seg["avgSpeedMps"])
        self.assertGreater(seg.get("elevationGainMeters", 0.0), 10.0)
