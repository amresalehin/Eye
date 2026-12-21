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
