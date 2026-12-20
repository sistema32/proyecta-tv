package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class SenderTvsTest {
    @Test
    public void onlyUsedTvsAreSaved() {
        SenderTvs list = new SenderTvs();
        SenderTvs.Tv a = list.seen("id-a", "Sala 3", "192.168.1.50", 47900, "idle", false);
        list.seen("id-b", "Sala 4", "192.168.1.51", 47900, "idle", false);
        list.used(a, 1000);
        a.token = "tok";
        SenderTvs again = SenderTvs.parse(list.toJson());
        assertEquals(1, again.size());
        SenderTvs.Tv saved = again.ordered().get(0);
        assertEquals("id-a", saved.id);
        assertEquals("Sala 3", saved.name);
        assertEquals("tok", saved.token);
        assertEquals(1000, saved.lastUsed);
        assertFalse(saved.online);
    }

    @Test
    public void sameTvWithNewAddressKeepsItsKey() {
        SenderTvs list = new SenderTvs();
        SenderTvs.Tv a = list.seen("id-a", "Sala 3", "192.168.1.50", 47900, "idle", false);
        a.token = "tok";
        SenderTvs.Tv moved = list.seen("id-a", "Sala 3", "192.168.1.77", 47900, "idle", false);
        assertSame(a, moved);
        assertEquals("192.168.1.77", moved.address);
        assertEquals("tok", moved.token);
        assertEquals(1, list.size());
    }

    @Test
    public void typedCodeMergesWithFoundTv() {
        SenderTvs list = new SenderTvs();
        SenderTvs.Tv typed = list.seen("", "", "192.168.1.50", 47900, "", false);
        SenderTvs.Tv found = list.seen("id-a", "Sala 3", "192.168.1.50", 47900, "idle", false);
        assertSame(typed, found);
        assertEquals("id-a", found.id);
        assertEquals(1, list.size());
    }

    @Test
    public void onlineAndRecentFirst() {
        SenderTvs list = new SenderTvs();
        SenderTvs.Tv old = list.seen("1", "B", "10.0.0.1", 47900, "idle", false);
        SenderTvs.Tv recent = list.seen("2", "C", "10.0.0.2", 47900, "idle", false);
        SenderTvs.Tv off = list.seen("3", "A", "10.0.0.3", 47900, "idle", false);
        list.used(old, 1);
        list.used(recent, 5);
        list.used(off, 9);
        off.online = false;
        List<SenderTvs.Tv> order = list.ordered();
        assertSame(recent, order.get(0));
        assertSame(old, order.get(1));
        assertSame(off, order.get(2));
    }

    @Test
    public void damagedListStartsEmpty() {
        assertEquals(0, SenderTvs.parse("{not json").size());
        assertEquals(0, SenderTvs.parse(null).size());
        assertTrue(SenderTvs.parse("[{\"name\":\"no address\"}]").size() == 0);
    }
}
