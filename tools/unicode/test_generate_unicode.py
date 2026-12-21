#!/usr/bin/env python3
"""Unit tests for generate_unicode.py, runnable without Unicode data files or network access."""

import contextlib
import importlib.util
import io
import os
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SPEC = importlib.util.spec_from_file_location("generate_unicode", os.path.join(HERE, "generate_unicode.py"))
generator = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(generator)


def minimal_texts():
    return {
        "east_asian_width": "4E00 ; W # CJK\n1F600 ; W # emoji\n",
        "general_category": "0041 ; Lu # A\n0915 ; Lo # KA\n093E ; Mc # AA\nA9C0 ; Mc # pangkon\n200E ; Cf # LRM\n",
        "bidi_class": (
            "# @missing: 0000..10FFFF; Left_To_Right\n"
            "# @missing: 0590..05FF; Right_To_Left\n"
            "05D0 ; R # ALEF\n"
            "0627 ; AL # ALEF ARABIC\n"
            "0660 ; AN # ARABIC-INDIC DIGIT ZERO\n"
        ),
        "grapheme_break": "094D ; Extend\n093E ; SpacingMark\nA9C0 ; Extend\n0600 ; Prepend\n",
        "derived_core": (
            "094D ; InCB; Linker\n"
            "0915 ; InCB; Consonant\n"
            "A9C0 ; Grapheme_Link\n"
            "E0001 ; Default_Ignorable_Code_Point\n"
        ),
        "prop_list": "200E ; Bidi_Control\n",
        "emoji": "1F600 ; Emoji_Presentation # face\n1F600 ; Extended_Pictographic # face\n",
        "emoji_variation": (
            "0023 FE0F ; emoji style; # NUMBER SIGN\n"
            "0023 FE0E ; text style; # NUMBER SIGN\n"
        ),
    }


class WidthTest(unittest.TestCase):

    def test_width_of_special_characters(self):
        width = generator.width_of
        self.assertEqual(1, width(0x41, "Lu", "N", "Other", False, False))
        self.assertEqual(2, width(0x4E00, "Lo", "W", "Other", False, False))
        self.assertEqual(0, width(0x0301, "Mn", "N", "Extend", False, False))
        self.assertEqual(0, width(0x093E, "Mn", "N", "Extend", False, False))
        self.assertEqual(1, width(0x093E, "Mc", "N", "SpacingMark", False, False))
        self.assertEqual(0, width(0x200E, "Cf", "N", "Other", False, False))
        self.assertEqual(0, width(0xE0001, "Cf", "N", "Extend", True, False))
        self.assertEqual(1, width(0x00AD, "Cf", "N", "Control", True, False))
        self.assertEqual(2, width(0x115F, "Lo", "W", "Other", False, False))
        self.assertEqual(1, width(0x0600, "Cf", "N", "Prepend", False, False))
        self.assertEqual(2, width(0x1F1E6, "So", "N", "Regional_Indicator", False, False))
        # Category Mc viramas are grapheme links and must be zero width.
        self.assertEqual(0, width(0xA9C0, "Mc", "N", "Extend", False, True))
        self.assertEqual(0, width(0x1134D, "Mc", "N", "Extend", False, True))
        # A non-link Mc spacing mark keeps its own width when it is alone.
        self.assertEqual(1, width(0x09BE, "Mc", "N", "Extend", False, False))


class ParsingTest(unittest.TestCase):

    def test_parse_ranges(self):
        text = "0041..0042 ; Lu # letters\n0043 ; Ll # letter\n0044 ; Cn # ignored\nbad line\n"
        ranges = generator.parse_ranges(text, generator.LINE_PATTERN, ("Lu", "Ll"), "test")
        self.assertEqual([(0x41, 0x42)], ranges["Lu"])
        self.assertEqual([(0x43, 0x43)], ranges["Ll"])

    def test_parse_ranges_rejects_reversed_range(self):
        with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
            generator.parse_ranges("0042..0041 ; Lu\n", generator.LINE_PATTERN, ("Lu",), "test")

    def test_bidi_missing_ranges_and_explicit_values(self):
        classes = generator.build_bidi_classes(minimal_texts()["bidi_class"])
        self.assertEqual("L", classes[0x41])
        self.assertEqual("R", classes[0x0590])  # @missing Right_To_Left
        self.assertEqual("R", classes[0x05D0])  # explicit
        self.assertEqual("AL", classes[0x0627])
        self.assertEqual("AN", classes[0x0660])
        self.assertEqual("L", classes[0x4E00])

    def test_parse_missing_unknown_value_fails(self):
        with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
            generator.parse_missing_ranges("# @missing: 0000..0010; Not_A_Bidi_Class\n",
                                           generator.BIDI_CLASS_ALIASES, "test")

    def test_parse_variation_bases_requires_matching_styles(self):
        self.assertEqual({0x23}, generator.parse_variation_bases(
            "0023 FE0F ; emoji style;\n0023 FE0E ; text style;\n"))
        with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
            generator.parse_variation_bases("0023 FE0F ; emoji style;\n")

    def test_file_version(self):
        self.assertEqual((18, 0, 0), generator.file_version("# Version: 18.0.0\n", "test"))
        self.assertEqual((18, 0, 0), generator.file_version("# PropList-18.0.0.txt\n", "test"))
        self.assertEqual((18, 0, 0), generator.file_version("# Used with Emoji Version 18.0\n", "test"))
        with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
            generator.file_version("# no version here\n", "test")


class PackedPropertyTest(unittest.TestCase):

    def test_pack_fields_and_flags(self):
        value = generator.pack(2, "Lo", "SpacingMark", "Consonant", "AL", ("EMOJI", "BIDI_CONTROL"))
        self.assertEqual(2, generator.field(value, "WIDTH"))
        self.assertEqual(generator.CATEGORIES.index("Lo"), generator.field(value, "CATEGORY"))
        self.assertEqual(generator.GRAPHEME_BREAKS.index("SpacingMark"), generator.field(value, "GRAPHEME_BREAK"))
        self.assertEqual(generator.INDIC_CONJUNCT_BREAKS.index("Consonant"), generator.field(value, "INDIC_CONJUNCT_BREAK"))
        self.assertEqual(generator.BIDI_CLASSES.index("AL"), generator.field(value, "BIDI_CLASS"))
        self.assertTrue(value >> generator.LAYOUT["EMOJI"][0] & 1)
        self.assertTrue(value >> generator.LAYOUT["BIDI_CONTROL"][0] & 1)
        self.assertFalse(value >> generator.LAYOUT["GRAPHEME_LINK"][0] & 1)

    def test_pack_rejects_field_overflow(self):
        with self.assertRaises(SystemExit):
            generator.pack(4, "Lu", "Other", "None", "L", ())

    def test_build_properties_from_minimal_data(self):
        properties = generator.build_properties(minimal_texts())
        self.assertEqual(len(properties), generator.CODE_POINT_COUNT)

        self.assertEqual(1, generator.field(properties[0x41], "WIDTH"))
        self.assertEqual(generator.BIDI_CLASSES.index("L"), generator.field(properties[0x41], "BIDI_CLASS"))
        self.assertEqual("R", generator.BIDI_CLASSES[generator.field(properties[0x0590], "BIDI_CLASS")])
        self.assertEqual("AN", generator.BIDI_CLASSES[generator.field(properties[0x0660], "BIDI_CLASS")])
        self.assertEqual(0, generator.field(properties[0x200E], "WIDTH"))  # Cf is zero width.

        self.assertEqual(0, generator.field(properties[0xA9C0], "WIDTH"))
        self.assertTrue(properties[0xA9C0] >> generator.LAYOUT["GRAPHEME_LINK"][0] & 1)
        self.assertTrue(properties[0x200E] >> generator.LAYOUT["BIDI_CONTROL"][0] & 1)
        self.assertTrue(properties[0x1F600] >> generator.LAYOUT["EMOJI_PRESENTATION"][0] & 1)
        self.assertTrue(properties[0x1F600] >> generator.LAYOUT["EXTENDED_PICTOGRAPHIC"][0] & 1)
        self.assertEqual(0, generator.field(properties[0xE0001], "WIDTH"))
        self.assertEqual(1, generator.field(properties[0x093E], "WIDTH"))

    def test_split_two_stage_round_trip(self):
        indexes = [(i * 7 + i // 13) % 19 for i in range(4096)]
        shift, first, second = generator.split_two_stage(indexes)
        for code_point, expected in enumerate(indexes):
            block = first[code_point >> shift]
            got = second[(block << shift) | (code_point & ((1 << shift) - 1))]
            self.assertEqual(expected, got)

    def test_render_java_contains_new_properties(self):
        tables = {"shift": 1, "first": [0, 1], "second": [0, 1, 2, 3], "palette": [1, 2, 3, 4]}
        java = generator.render_java(tables, "18.0.0")
        self.assertIn('UNICODE_VERSION = "18.0.0"', java)
        self.assertIn("BIDI_CLASS_R =", java)
        self.assertIn("BIDI_CLASS_NSM", java)
        self.assertIn("isRtlOrBidi(int properties)", java)
        self.assertIn("isGraphemeLink(int properties)", java)
        self.assertIn("isBidiControl(int properties)", java)


if __name__ == "__main__":
    unittest.main()
