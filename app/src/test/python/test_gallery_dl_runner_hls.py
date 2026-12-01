import unittest

import gallery_dl_runner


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
