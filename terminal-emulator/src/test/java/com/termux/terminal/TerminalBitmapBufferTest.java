package com.termux.terminal;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import com.termux.terminal.graphics.TerminalBitmap;
public class TerminalBitmapBufferTest extends TerminalTestCase {

    @SuppressWarnings("unchecked")
    private static Map<Integer, TerminalBitmap> bitmapMap(TerminalBuffer buffer) throws Exception {
        Field field = TerminalBuffer.class.getDeclaredField("mTerminalBitmaps");
        field.setAccessible(true);
        return (Map<Integer, TerminalBitmap>) field.get(buffer);
    }

    private static void putFakeBitmap(TerminalBuffer buffer, int bitmapNum) throws Exception {
        bitmapMap(buffer).put(bitmapNum, new TerminalBitmap(null, bitmapNum, null, 1, 1, 0, null));
    }

    public void testBitmapKeptWhileAnotherRowReferencesIt() throws Exception {
        TerminalBuffer buffer = new TerminalBuffer(4, 10, 4);
        putFakeBitmap(buffer, 0);
        long style0 = TextStyle.encodeTerminalBitmap(0, 0, 0);
        long style1 = TextStyle.encodeTerminalBitmap(0, 0, 1);
        TerminalRow row0 = buffer.allocateFullLineIfNecessary(buffer.externalToInternalRow(0));
        TerminalRow row1 = buffer.allocateFullLineIfNecessary(buffer.externalToInternalRow(1));
        row0.setChar(0, '+', style0);
        row1.setChar(0, '+', style1);

        buffer.removeScrolledOutTerminalBitmaps(0);
        assertTrue("bitmap was removed while still used on the next row", bitmapMap(buffer).containsKey(0));

        row1.setChar(0, ' ', TextStyle.NORMAL);
        buffer.removeScrolledOutTerminalBitmaps(0);
        assertFalse("unreferenced bitmap was not removed", bitmapMap(buffer).containsKey(0));
    }

    public void testRemovingBitmapInLastRowDoesNotThrow() throws Exception {
        TerminalBuffer buffer = new TerminalBuffer(4, 10, 4);
        putFakeBitmap(buffer, 1);
        long style = TextStyle.encodeTerminalBitmap(1, 0, 0);
        TerminalRow lastScreenRow = buffer.allocateFullLineIfNecessary(buffer.externalToInternalRow(3));
        lastScreenRow.setChar(0, '+', style);

        buffer.removeScrolledOutTerminalBitmaps(buffer.externalToInternalRow(3));
        assertFalse(bitmapMap(buffer).containsKey(1));
    }

}