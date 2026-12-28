package com.termux.terminal.graphics;

import android.graphics.Bitmap;

import com.termux.terminal.Logger;
import com.termux.terminal.TerminalSessionClient;
import java.util.Arrays;

/**
 * A terminal sixel received via `DCS P1;P2;P3;q s..s ST` or `DCS q s..s ST`.
 *
 * See https://vt100.net/docs/vt3xx-gp/chapter14.html.
 */
public class TerminalSixel {

    public static final String LOG_TAG = "TerminalSixel";

    public static final int[] SIXEL__INITIAL_COLOR_MAP = {
        0xFF000000, 0xFF3333CC, 0xFFCC2323, 0xFF33CC33, 0xFFCC33CC, 0xFF33CCCC, 0xFFCCCC33, 0xFF777777,
        0xFF444444, 0xFF565699, 0xFF994444, 0xFF569956, 0xFF995699, 0xFF569999, 0xFF999956, 0xFFCCCCCC
    };

    public static final int SIXEL__LINE_LEN = 6;


    /**
     * A single sixel command cannot advance the cursor more than this many columns. Keeping the
     * bound small prevents a malformed repeat from forcing a huge allocation before we validate
     * the output bitmap size.
     */
    public static final int SIXEL__MAX_REPEAT = 8192;

    public static final int COLOR_REGISTER_COUNT = 256;

    protected final TerminalSessionClient mClient;

    protected int[] mPixels;
    protected int mBitmapWidth;
    protected int mBitmapHeight;
    protected int mBackgroundColor;

    protected int mWidth;
    protected int mHeight;
    protected int mCurX;
    protected int mCurY;

    protected final int[] mColorMap = new int[COLOR_REGISTER_COUNT];
    protected int mColor;

    protected TerminalSixel(TerminalSessionClient client, int[] pixels, int width, int height,
                            int backgroundColor) {
        mClient = client;
        mPixels = pixels;
        mBitmapWidth = width;
        mBitmapHeight = height;
        mBackgroundColor = backgroundColor;
        System.arraycopy(SIXEL__INITIAL_COLOR_MAP, 0, mColorMap, 0, 16);
        mColor = mColorMap[0];
    }

    public static TerminalSixel build(TerminalSessionClient client, int bitmapWidth, int bitmapHeight) {
        return build(client, bitmapWidth, bitmapHeight, true);
    }

    public static TerminalSixel build(TerminalSessionClient client, int bitmapWidth, int bitmapHeight,
                                      boolean transparentBackground) {
        if (bitmapWidth <= 0 || bitmapHeight <= 0 || !isBitmapSizeAllowed(bitmapWidth, bitmapHeight)) {
            Logger.logError(client, LOG_TAG, "Create sixel bitmap for width " + bitmapWidth +
                " with height " + bitmapHeight + " failed: invalid dimensions");
            return null;
        }
        int backgroundColor = transparentBackground ? 0 : SIXEL__INITIAL_COLOR_MAP[0];
        try {
            int[] pixels = new int[bitmapWidth * bitmapHeight];
            if (backgroundColor != 0) Arrays.fill(pixels, backgroundColor);
            return new TerminalSixel(client, pixels, bitmapWidth, bitmapHeight, backgroundColor);
        } catch (Throwable t) {
            if (t instanceof OutOfMemoryError) System.gc();
            Logger.logError(client, LOG_TAG, "Create sixel bitmap for width " + bitmapWidth +
                " with height " + bitmapHeight + " failed: " + t.getMessage());
            return null;
        }
    }

    public TerminalSessionClient getClient() {
        return mClient;
    }

    /** Materialize the pixels once at the end instead of writing each pixel into Android's bitmap. */
    public Bitmap getBitmap() {
        if (mPixels == null || mWidth <= 0 || mHeight <= 0) return null;
        try {
            return Bitmap.createBitmap(mPixels, 0, mBitmapWidth, mWidth, mHeight, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            if (t instanceof OutOfMemoryError) System.gc();
            Logger.logError(mClient, LOG_TAG, "Create sixel bitmap failed: " + t.getMessage());
            return null;
        }
    }

    public int getWidth() {
        return mWidth;
    }

    public int getHeight() {
        return mHeight;
    }

    public int getCurX() {
        return mCurX;
    }

    public int getCurY() {
        return mCurY;
    }

    public int[] getColorMap() {
        return mColorMap;
    }

    public int getColor() {
        return mColor;
    }

    public boolean readData(int codePoint, int repeat) {
        if (mPixels == null) return false;

        if (repeat > SIXEL__MAX_REPEAT || repeat < 0) {
            Logger.logError(mClient, LOG_TAG, "Invalid sixel repeat value " + repeat);
            return false;
        }

        if (codePoint == '$') {
            mCurX = 0;
            return true;
        }
        if (codePoint == '-') {
            mCurX = 0;
            if (mCurY > Integer.MAX_VALUE - SIXEL__LINE_LEN) return false;
            mCurY += SIXEL__LINE_LEN;
            return true;
        }

        if (repeat == 0 || codePoint < '?' || codePoint > '~') return true;

        int requiredWidth = mCurX + repeat;
        int requiredHeight = mCurY + SIXEL__LINE_LEN;
        if (requiredWidth < 0 || requiredHeight < 0) {
            Logger.logError(mClient, LOG_TAG, "The sixel cursor position overflowed");
            return false;
        }
        if (!ensureSize(requiredWidth, requiredHeight)) return false;

        int bits = codePoint - '?';
        if (bits != 0) {
            int rowBase = mCurY * mBitmapWidth + mCurX;
            for (int bit = 0; bit < SIXEL__LINE_LEN; bit++) {
                if ((bits & (1 << bit)) == 0) continue;
                int index = rowBase + bit * mBitmapWidth;
                Arrays.fill(mPixels, index, index + repeat, mColor);
            }
        }

        mCurX = requiredWidth;
        if (mWidth < mCurX) mWidth = mCurX;
        if (mHeight < requiredHeight) mHeight = requiredHeight;
        return true;
    }

    public boolean resize(int sixelWidth, int sixelHeight) {
        if (mPixels == null || sixelWidth < 1 || sixelHeight < 1) return false;
        if (!ensureSize(sixelWidth, sixelHeight)) return false;
        if (mWidth < sixelWidth) mWidth = sixelWidth;
        if (mHeight < sixelHeight) mHeight = sixelHeight;
        return true;
    }

    /**
     * Grow geometrically and copy rows with array operations. Growing by the exact size on every
     * command would repeatedly copy the whole image while receiving a sixel stream.
     */
    private boolean ensureSize(int requiredWidth, int requiredHeight) {
        if (requiredWidth <= mBitmapWidth && requiredHeight <= mBitmapHeight) return true;

        long newWidth = mBitmapWidth;
        long newHeight = mBitmapHeight;
        if (requiredWidth > newWidth) newWidth = Math.max(requiredWidth, newWidth * 2L);
        if (requiredHeight > newHeight) newHeight = Math.max(requiredHeight, newHeight * 2L);
        if (newWidth > Integer.MAX_VALUE || newHeight > Integer.MAX_VALUE ||
            !isBitmapSizeAllowed((int) newWidth, (int) newHeight)) {
            newWidth = Math.max(mBitmapWidth, requiredWidth);
            newHeight = Math.max(mBitmapHeight, requiredHeight);
            if (newWidth > Integer.MAX_VALUE || newHeight > Integer.MAX_VALUE ||
                !isBitmapSizeAllowed((int) newWidth, (int) newHeight)) {
                Logger.logError(mClient, LOG_TAG, "The sixel bitmap size " + newWidth + "x" + newHeight +
                    " exceeds the maximum bitmap size");
                return false;
            }
        }

        return resizePixels((int) newWidth, (int) newHeight);
    }

    private boolean resizePixels(int targetWidth, int targetHeight) {
        try {
            int[] pixels = new int[targetWidth * targetHeight];
            if (mBackgroundColor != 0) Arrays.fill(pixels, mBackgroundColor);
            if (mPixels != null) {
                for (int row = 0; row < mBitmapHeight; row++) {
                    System.arraycopy(mPixels, row * mBitmapWidth, pixels, row * targetWidth, mBitmapWidth);
                }
            }
            mPixels = pixels;
            mBitmapWidth = targetWidth;
            mBitmapHeight = targetHeight;
            return true;
        } catch (Throwable t) {
            if (t instanceof OutOfMemoryError) System.gc();
            Logger.logError(mClient, LOG_TAG, "Resize sixel bitmap to " + targetWidth + "x" +
                targetHeight + " failed: " + t.getMessage());
            return false;
        }
    }

    private static boolean isBitmapSizeAllowed(int width, int height) {
        long bytes = (long) width * height * 4L;
        return bytes > 0 && bytes <= TerminalBitmap.MAX_BITMAP_SIZE;
    }

    public void setColor(int color) {
        if (color >= 0 && color < mColorMap.length) {
            mColor = mColorMap[color];
        }
    }

    /** Convert a sixel percentage (0-100) to an 8-bit color component with rounding. */
    public static int percentToByte(int value) {
        int clamped = Math.max(0, Math.min(100, value));
        return (clamped * 255 + 50) / 100;
    }

    /**
     * Convert sixel HLS values to ARGB. DEC measures hue from blue: 0=blue, 120=red, 240=green.
     */
    public static int hlsToRgb(int h, int l, int s) {
        double hue = ((h + 240) % 360 + 360) % 360;
        double lightness = Math.max(0, Math.min(100, l)) / 100.0;
        double saturation = Math.max(0, Math.min(100, s)) / 100.0;
        double chroma = (1.0 - Math.abs(2.0 * lightness - 1.0)) * saturation;
        double x = chroma * (1.0 - Math.abs((hue / 60.0) % 2.0 - 1.0));
        double m = lightness - chroma / 2.0;
        double r = 0, g = 0, b = 0;
        if (hue < 60) {
            r = chroma; g = x;
        } else if (hue < 120) {
            r = x; g = chroma;
        } else if (hue < 180) {
            g = chroma; b = x;
        } else if (hue < 240) {
            g = x; b = chroma;
        } else if (hue < 300) {
            r = x; b = chroma;
        } else {
            r = chroma; b = x;
        }
        int red = Math.max(0, Math.min(255, (int) Math.round((r + m) * 255.0)));
        int green = Math.max(0, Math.min(255, (int) Math.round((g + m) * 255.0)));
        int blue = Math.max(0, Math.min(255, (int) Math.round((b + m) * 255.0)));
        return 0xff000000 | (red << 16) | (green << 8) | blue;
    }

    public void setRGBColor(int color, int r, int g, int b) {
        if (color >= 0 && color < mColorMap.length) {
            int red = percentToByte(r);
            int green = percentToByte(g);
            int blue = percentToByte(b);
            mColor = 0xff000000 + (red << 16) + (green << 8) + blue;
            mColorMap[color] = mColor;
        }
    }

    public void setHLSColor(int color, int h, int l, int s) {
        if (color >= 0 && color < mColorMap.length) {
            mColor = hlsToRgb(h, l, s);
            mColorMap[color] = mColor;
        }
    }
}
