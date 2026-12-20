package com.limelight.proyecta;

import android.graphics.Matrix;

/**
 * How to turn a picture so it shows upright, from its EXIF orientation (1 to 8).
 * Used by the TV for pictures it receives and by the phone before sending photos.
 */
final class ExifTurn {
    private ExifTurn() {}

    /** Degrees clockwise to turn, and whether to mirror first, or null when nothing is needed. */
    static int[] turnOf(int orientation) {
        switch (orientation) {
            case 2: return new int[]{0, 1};    // mirrored
            case 3: return new int[]{180, 0};
            case 4: return new int[]{180, 1};
            case 5: return new int[]{90, 1};
            case 6: return new int[]{90, 0};   // the usual portrait photo
            case 7: return new int[]{270, 1};
            case 8: return new int[]{270, 0};
            default: return null;
        }
    }

    static Matrix matrix(int orientation) {
        int[] t = turnOf(orientation);
        if (t == null) {
            return null;
        }
        Matrix m = new Matrix();
        if (t[1] == 1) {
            m.postScale(-1, 1);
        }
        if (t[0] != 0) {
            m.postRotate(t[0]);
        }
        return m;
    }
}
