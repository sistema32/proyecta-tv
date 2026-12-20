package com.limelight.proyecta;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ShowNamesTest {
    @Test
    public void keepsNamesTheTvUnderstands() {
        assertEquals("clase.pdf", ShowNames.nameFor("clase.pdf", "application/pdf", 0));
        assertEquals("IMG_2041.JPG", ShowNames.nameFor("IMG_2041.JPG", null, 0));
        assertEquals("video.mp4", ShowNames.nameFor("/storage/emulated/0/video.mp4", "video/mp4", 0));
    }

    @Test
    public void addsTheExtensionFromTheType() {
        // Galleries often share a number as the name
        assertEquals("1000123456.jpg", ShowNames.nameFor("1000123456", "image/jpeg", 0));
        assertEquals("guia.pdf", ShowNames.nameFor("guia", "application/pdf", 0));
        assertEquals("archivo-3.mp4", ShowNames.nameFor(null, "video/mp4", 2));
    }

    @Test
    public void refusesWhatTheTvCannotShow() {
        assertNull(ShowNames.nameFor("notas.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 0));
        assertNull(ShowNames.nameFor("audio", "audio/mpeg", 0));
    }

    @Test
    public void shortensLongNames() {
        String longName = new String(new char[150]).replace('\0', 'a') + ".png";
        String name = ShowNames.nameFor(longName, "image/png", 0);
        assertEquals(94, name.length());
        assertEquals("png", ShowRequest.extensionOf(name));
    }

    @Test
    public void jpegNames() {
        assertEquals("IMG_1.jpg", ShowNames.asJpeg("IMG_1.HEIC", 0));
        assertEquals("foto-2.jpg", ShowNames.asJpeg(null, 1));
        assertEquals("photo.jpg", ShowNames.asJpeg("photo.jpg", 0));
    }

    @Test
    public void exifTurns() {
        assertNull(ExifTurn.turnOf(1));
        assertNull(ExifTurn.turnOf(0));
        assertArrayEquals(new int[]{90, 0}, ExifTurn.turnOf(6));
        assertArrayEquals(new int[]{180, 0}, ExifTurn.turnOf(3));
        assertArrayEquals(new int[]{270, 0}, ExifTurn.turnOf(8));
        assertArrayEquals(new int[]{0, 1}, ExifTurn.turnOf(2));
    }
}
