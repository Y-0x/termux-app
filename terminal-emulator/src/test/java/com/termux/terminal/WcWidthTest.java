package com.termux.terminal;

import junit.framework.TestCase;

import com.termux.terminal.unicode.WcWidth;
public class WcWidthTest extends TestCase {

	private static void assertWidthIs(int expectedWidth, int codePoint) {
		int wcWidth = WcWidth.width(codePoint);
		assertEquals(expectedWidth, wcWidth);
	}

	public void testPrintableAscii() {
		for (int i = 0x20; i <= 0x7E; i++) {
			assertWidthIs(1, i);
		}
	}

	public void testSomeWidthOne() {
		assertWidthIs(1, 'å');
		assertWidthIs(1, 'ä');
		assertWidthIs(1, 'ö');
		assertWidthIs(1, 0x23F2);
	}

	public void testSomeWide() {
		assertWidthIs(2, 'Ａ');
		assertWidthIs(2, 'Ｂ');
		assertWidthIs(2, 'Ｃ');
		assertWidthIs(2, '中');
		assertWidthIs(2, '文');

		assertWidthIs(2, 0x679C);
		assertWidthIs(2, 0x679D);

		assertWidthIs(2, 0x2070E);
		assertWidthIs(2, 0x20731);

		assertWidthIs(1, 0x1F781);
	}

	public void testSomeNonWide() {
		assertWidthIs(1, 0x1D11E);
		assertWidthIs(1, 0x1D11F);
	}

	public void testCombining() {
		assertWidthIs(0, 0x0302);
		assertWidthIs(0, 0x0308);
		assertWidthIs(0, 0xFE0F);
	}

	public void testWordJoiner() {
		// https://en.wikipedia.org/wiki/Word_joiner
		// The word joiner (WJ) is a code point in Unicode used to separate words when using scripts
		// that do not use explicit spacing. It is encoded since Unicode version 3.2
		// (released in 2002) as U+2060 WORD JOINER (HTML &#8288;).
		// The word joiner does not produce any space, and prohibits a line break at its position.
		assertWidthIs(0, 0x2060);
	}

	public void testSofthyphen() {
		// http://osdir.com/ml/internationalization.linux/2003-05/msg00006.html:
		// "Existing implementation practice in terminals is that the SOFT HYPHEN is
		// a spacing graphical character, and the purpose of my wcwidth() was to
		// predict the advancement of the cursor position after a string is sent to
		// a terminal. Hence, I have no choice but to keep wcwidth(SOFT HYPHEN) = 1.
		// VT100-style terminals do not hyphenate."
		assertWidthIs(1, 0x00AD);
	}

	public void testHangul() {
		assertWidthIs(1, 0x11A3);
	}

	public void testEmojis() {
		assertWidthIs(2, 0x1F428); // KOALA.
		assertWidthIs(2, 0x231a);  // WATCH.
		assertWidthIs(2, 0x1F643); // UPSIDE-DOWN FACE (Unicode 8).
	}

	public void testSkinToneModifierAfterVariationSelector() {
		// Thumbs up followed by a skin tone is one 2-column cell, the modifier has width 0.
		String thumbs = "\uD83D\uDC4D\uD83C\uDFFB";
		char[] chars = thumbs.toCharArray();
		assertEquals(2, WcWidth.width(chars, 0, chars.length, true));
		assertEquals(0, WcWidth.width(chars, 2, chars.length, true));

		// The variation selector between the base and the skin tone does not break the sequence.
		String pointingUp = "\u261D\uFE0F\uD83C\uDFFB";
		chars = pointingUp.toCharArray();
		assertEquals(2, WcWidth.width(chars, 0, chars.length, true));
		assertEquals(0, WcWidth.width(chars, 2, chars.length, true));
	}

	public void testTextPresentationVariationSelector() {
		// U+FE0E requests the text presentation of a default emoji and U+FE0F the emoji presentation of a text symbol.
		char[] chars = "\u2764\uFE0E".toCharArray();
		assertEquals(1, WcWidth.width(chars, 0, chars.length, true));
		assertFalse(WcWidth.isEmojiPresentation(chars, 0, chars.length));
		chars = "\u2764\uFE0F".toCharArray();
		assertEquals(2, WcWidth.width(chars, 0, chars.length, true));
		assertTrue(WcWidth.isEmojiPresentation(chars, 0, chars.length));
	}

	public void testPrependStartsItsOwnCell() {
		// A prepended character advances its own cell, as in wcwidth, and the base follows in its cell.
		char[] chars = "\u0600\u4E2D".toCharArray();
		assertEquals(1, WcWidth.width(chars, 0, chars.length, true));
		assertEquals(2, WcWidth.width(chars, 1, chars.length, true));

		chars = "\u0600\u0600\u4E2D".toCharArray();
		assertEquals(1, WcWidth.width(chars, 0, chars.length, true));
		assertEquals(1, WcWidth.width(chars, 1, chars.length, true));
		assertEquals(2, WcWidth.width(chars, 2, chars.length, true));
		chars = "\u0600\u2764\uFE0F".toCharArray();
		assertEquals(1, WcWidth.width(chars, 0, chars.length, true));
		assertEquals(2, WcWidth.width(chars, 1, chars.length, true));
		// The Arabic number sign and a digit are two cells together.
		chars = "\u0601\u06F1".toCharArray();
		assertEquals(1, WcWidth.width(chars, 0, chars.length, true));
		assertEquals(1, WcWidth.width(chars, 1, chars.length, true));
	}

	private static void assertTerminalWidth(int expected, String text) {
		char[] chars = text.toCharArray();
		int total = 0;
		for (int i = 0; i < chars.length; ) {
			int codePoint = Character.codePointAt(chars, i);
			int width = WcWidth.width(chars, i, chars.length, true);
			if (width > 0) total += width;
			i += Character.charCount(codePoint);
		}
		assertEquals(expected, total);
	}

	public void testComplexScriptClusterWidths() {
		// A spacing mark or an Indic conjunct makes a two-column cluster, as in wcwidth, even when it has more
		// code points. The first code point of the cluster reports the width and the joined marks report zero.
		assertTerminalWidth(2, "\u0915\u093E"); // Devanagari KA + AA.
		assertTerminalWidth(2, "\u0915\u094D\u0915"); // Devanagari KA + VIRAMA + KA.
		assertTerminalWidth(2, "\u0915\u094D\u0915\u093F"); // Devanagari conjunct + vowel sign I.
		assertTerminalWidth(2, "\u0915\u094D\u0915\u093E\u0902");
		assertTerminalWidth(2, "\u0995\u09CD\u09A4\u09BF"); // Bengali conjunct + vowel sign I.
		assertTerminalWidth(2, "\u0D15\u0D4D\u0D15\u0D3E"); // Malayalam.
		assertTerminalWidth(2, "\u1780\u17D2\u1781\u17B6"); // Khmer.
		assertTerminalWidth(2, "\u0E01\u0E48\u0E33"); // Thai base + tone mark + SARA AM.
		assertTerminalWidth(2, "\u1A20\u1A6E\u1A60\u1A2F\u1A68"); // Khün conjunct after a spacing mark.
		assertTerminalWidth(2, "\u0D7B\u0D4D\u0D31\u0D46"); // Malayalam chillu + virama + consonant + vowel sign.
		assertTerminalWidth(2, "\uA98F\uA9C0\uA98F"); // Javanese base + pangkon + consonant.
		assertTerminalWidth(1, "\uA98F\uA9C0"); // Javanese base + pangkon without a following consonant.
		char[] conjunct = "\u0915\u094D\u0915\u093F".toCharArray();
		assertEquals(2, WcWidth.width(conjunct, 0, conjunct.length, true));
		assertEquals(0, WcWidth.width(conjunct, 1, conjunct.length, true));
		assertEquals(0, WcWidth.width(conjunct, 2, conjunct.length, true));
		assertEquals(0, WcWidth.width(conjunct, 3, conjunct.length, true));
	}

	public void testGraphemeLinksAreZeroWidth() {
		// These two viramas have category Mc but are Grapheme_Link, so they must not take a column of their own.
		assertEquals(0, WcWidth.width(0xA9C0)); // Javanese pangkon.
		assertEquals(0, WcWidth.width(0x1134D)); // Grantha virama.
		assertEquals(0, WcWidth.width(0x094D)); // Devanagari virama.
		// A spacing mark that is not a grapheme link still advances when it is not joined to a base.
		assertEquals(1, WcWidth.width(0x09BE)); // Bengali vowel sign AA.
		assertEquals(1, WcWidth.width(0x093E)); // Devanagari vowel sign AA.
	}

	public void testUnpairedSurrogateIsReplacement() {
		// The high surrogate must not combine with the following ideograph into a bogus CJK code point.
		char[] chars = {'\uD800', 0x4E2D};
		assertEquals(1, WcWidth.width(chars, 0, chars.length, true));
		assertEquals(2, WcWidth.width(chars, 1, chars.length, true));
		char[] low = {'a', '\uDC00'};
		assertEquals(1, WcWidth.width(low, 0, low.length, true));
		assertEquals(1, WcWidth.width(low, 1, low.length, true));
	}

}