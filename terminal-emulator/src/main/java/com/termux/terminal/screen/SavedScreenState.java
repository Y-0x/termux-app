package com.termux.terminal.screen;

/** Saved cursor, attributes and modes for one screen buffer (DECSC/DECRC). */
public final class SavedScreenState {
    public int mSavedCursorRow, mSavedCursorCol;
    public int mSavedEffect, mSavedForeColor, mSavedBackColor, mSavedUnderlineColor, mSavedUnderlineStyle;
    public int mSavedDecFlags;
    public boolean mSavedAboutToAutoWrap;
    public boolean mUseLineDrawingG0, mUseLineDrawingG1, mUseLineDrawingUsesG0 = true;
}
