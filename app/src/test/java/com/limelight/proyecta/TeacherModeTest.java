package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TeacherModeTest {
    @Test
    public void oneTeacherAtATime() {
        TeacherMode t = new TeacherMode();
        assertFalse(t.isActive(0));
        assertTrue(t.claim("10.0.0.2", "Profe", 0));
        assertTrue(t.isTeacher("10.0.0.2", 1));
        assertFalse(t.isTeacher("10.0.0.3", 1));
        assertFalse(t.claim("10.0.0.3", "Alumno", 10));
        assertEquals("Profe", t.teacherName(10));
        assertFalse(t.release("10.0.0.3", 10));
        assertTrue(t.release("10.0.0.2", 10));
        assertTrue(t.claim("10.0.0.3", "Otro", 20));
    }

    @Test
    public void endsWhenTheTeacherStopsCheckingIn() {
        TeacherMode t = new TeacherMode();
        t.claim("10.0.0.2", "Profe", 0);
        t.seen("10.0.0.2", 80_000);
        assertTrue(t.isActive(80_000 + TeacherMode.EXPIRY_MS - 1));
        assertFalse(t.isActive(80_000 + TeacherMode.EXPIRY_MS + 1));
        assertNull(t.teacherName(200_000));
        assertTrue(t.claim("10.0.0.3", "Otro", 200_000));
    }
}
