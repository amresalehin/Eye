import unittest

import gallery_dl_runner


class YouTubeMetadataSelectionTests(unittest.TestCase):
    def test_youtube_video_id_produces_thumbnail_fallback(self):
        metadata = {
            "id": "abcdefghijk",
            "extractor_key": "Youtube",
            "webpage_url": "https://www.youtube.com/watch?v=abcdefghijk",
        }
        self.assertEqual(
            "https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg",
            gallery_dl_runner._extract_thumbnail_url(metadata),
        )

    def test_non_youtube_metadata_does_not_get_youtube_thumbnail_fallback(self):
        metadata = {
            "id": "abcdefghijk",
            "extractor_key": "Generic",
            "webpage_url": "https://example.test/watch?v=abcdefghijk",
        }
        self.assertIsNone(gallery_dl_runner._extract_thumbnail_url(metadata))

    def test_original_language_audio_beats_higher_bitrate_dub(self):
        formats = [
            {
                "format_id": "137",
                "ext": "mp4",
                "vcodec": "avc1.640028",
                "acodec": "none",
                "height": 1080,
                "width": 1920,
                "fps": 30,
                "tbr": 2500,
            },
            {
                "format_id": "140-dub",
                "ext": "m4a",
                "vcodec": "none",
                "acodec": "mp4a.40.2",
                "language": "hi",
                "language_preference": 5,
                "abr": 256,
                "asr": 48000,
            },
            {
                "format_id": "140-original",
                "ext": "m4a",
                "vcodec": "none",
                "acodec": "mp4a.40.2",
                "language": "en",
                "language_preference": 10,
                "abr": 128,
                "asr": 44100,
            },
        ]

        mode, video, audio = gallery_dl_runner._select_best_ytdlp_formats(
            formats, sdk_int=34
        )

        self.assertEqual("split", mode)
        self.assertEqual("137", video["format_id"])
        self.assertEqual("140-original", audio["format_id"])


class GenericHlsQueryPassthroughTests(unittest.TestCase):
    def test_signed_master_query_is_forwarded_to_variants_fragments_and_keys(self):
        options = gallery_dl_runner._generic_hls_query_extractor_args(
            "https://cdn.example.test/master.m3u8?t=short-lived-token&s=signature"
        )

        generic_args = options["extractor_args"]["generic"]
        self.assertEqual([""], generic_args["variant_query"])
        self.assertEqual([""], generic_args["fragment_query"])
        self.assertEqual([""], generic_args["key_query"])

    def test_hls_query_parameters_survive_when_url_has_fragment(self):
        options = gallery_dl_runner._generic_hls_query_extractor_args(
            "https://cdn.example.test/master.m3u8?token=abc#player"
        )

        self.assertIn("generic", options["extractor_args"])

    def test_non_hls_download_does_not_change_extractor_options(self):
        self.assertEqual(
            {},
            gallery_dl_runner._generic_hls_query_extractor_args(
                "https://cdn.example.test/video.mp4?token=abc"
            ),
        )


if __name__ == "__main__":
    unittest.main()
