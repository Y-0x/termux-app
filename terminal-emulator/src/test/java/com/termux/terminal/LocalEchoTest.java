package com.termux.terminal;

public class LocalEchoTest extends TerminalTestCase {

	public void testLocalEchoNewlines() {
		withTerminalSized(4, 2);
		mTerminal.appendLocalEcho("a\nb");
		assertLineIs(0, "a   ");
		assertLineIs(1, "b   ");
		assertCursorAt(1, 1);

		withTerminalSized(4, 2);
		mTerminal.appendLocalEcho("a\r\nb");
		assertLineIs(0, "a   ");
		assertLineIs(1, "b   ");
		assertCursorAt(1, 1);
	}

	public void testLocalEchoBackspaceErasesWideCell() {
		withTerminalSized(4, 2);
		mTerminal.appendLocalEcho("\u4E2D");
		assertLineIs(0, "\u4E2D  ");
		assertCursorAt(0, 2);
		mTerminal.appendLocalEcho("\b");
		assertLineIs(0, "    ");
		assertCursorAt(0, 0);
	}

	public void testLocalEchoReplacesUnpairedSurrogate() {
		withTerminalSized(4, 2);
		mTerminal.appendLocalEcho("\uD800");
		assertLineIs(0, "\uFFFD   ");
		assertCursorAt(0, 1);
	}

}
