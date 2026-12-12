package com.solutions5060.aria.ui.settings

import androidx.exifinterface.media.ExifInterface
import com.solutions5060.aria.ui.settings.PhotoResize.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The EXIF orientations an Android 8 upload is turned upright by (BitmapFactory ignores them). */
class PhotoResizeTurnTest {

    @Test
    fun anUprightOrUnknownPhotoIsLeftAsItIs() {
        assertNull(PhotoResize.turn(ExifInterface.ORIENTATION_NORMAL))
        assertNull(PhotoResize.turn(ExifInterface.ORIENTATION_UNDEFINED))
        assertNull(PhotoResize.turn(42))
    }

    @Test
    fun aPortraitCameraPhotoIsTurnedAQuarterClockwise() {
        // What a phone held upright records: the sensor's landscape pixels and "rotate 90".
        assertEquals(Turn(90, mirrored = false), PhotoResize.turn(ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(Turn(180, mirrored = false), PhotoResize.turn(ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(Turn(270, mirrored = false), PhotoResize.turn(ExifInterface.ORIENTATION_ROTATE_270))
    }

    @Test
    fun mirroredOrientationsTurnThenMirror() {
        assertEquals(Turn(0, mirrored = true), PhotoResize.turn(ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertEquals(Turn(180, mirrored = true), PhotoResize.turn(ExifInterface.ORIENTATION_FLIP_VERTICAL))
        assertEquals(Turn(90, mirrored = true), PhotoResize.turn(ExifInterface.ORIENTATION_TRANSPOSE))
        assertEquals(Turn(270, mirrored = true), PhotoResize.turn(ExifInterface.ORIENTATION_TRANSVERSE))
    }

}
