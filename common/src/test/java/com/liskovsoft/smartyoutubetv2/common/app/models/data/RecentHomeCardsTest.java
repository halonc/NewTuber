package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class RecentHomeCardsTest {
    private static final long NOW = 1_800_000_000_000L;

    private static final class MemoryStore implements RecentHomeCards.Store {
        String data;

        @Override
        public String load() {
            return data;
        }

        @Override
        public void save(String data) {
            this.data = data;
        }
    }

    private final MemoryStore mStore = new MemoryStore();

    private RecentHomeCards cards(long nowMs) {
        RecentHomeCards cards = new RecentHomeCards(mStore);
        cards.setNowMs(nowMs);
        return cards;
    }

    private static List<String> show(RecentHomeCards cards, int minCards, String... ids) {
        List<String> result = new ArrayList<>();
        for (int index : cards.arrange(Arrays.asList(ids), minCards)) {
            result.add(ids[index]);
        }
        return result;
    }

    @Test
    public void loadedButNeverOnScreenStaysNew() {
        RecentHomeCards cards = cards(NOW);
        assertEquals(Arrays.asList("a", "b", "c"), show(cards, 8, "a", "b", "c"));
        cards.beginRefresh();
        assertEquals(Arrays.asList("a", "b", "c"), show(cards, 8, "a", "b", "c"));
    }

    @Test
    public void unseenFirstThenLongestUnseen() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("b");
        cards.markSeen("a");
        assertEquals(Arrays.asList("c", "d", "b", "a"), show(cards, 8, "a", "b", "c", "d"));
        cards.beginRefresh();
        assertEquals(Arrays.asList("c", "d"), show(cards, 2, "a", "b", "c", "d"));
    }

    @Test
    public void usedUpRowRotatesAndIsNeverEmpty() {
        RecentHomeCards cards = cards(NOW);
        String[] row = {"a", "b", "c", "d", "e", "f"};
        for (String id : row) {
            cards.markSeen(id);
        }
        List<String> first = show(cards, 2, row);
        assertEquals(Arrays.asList("a", "b"), first);
        for (String id : first) {
            cards.markSeen(id);
        }
        cards.beginRefresh();
        assertEquals(Arrays.asList("c", "d"), show(cards, 2, row));
    }

    @Test
    public void otherRowsDontRepeatACard() {
        RecentHomeCards cards = cards(NOW);
        show(cards, 8, "a", "b");
        assertEquals(Arrays.asList("c"), show(cards, 8, "b", "c"));
        cards.beginRefresh();
        assertEquals(Arrays.asList("b", "c"), show(cards, 8, "b", "c"));
    }

    @Test
    public void itemsWithoutVideoAreKept() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("a");
        assertEquals(Arrays.asList(null, "b"), show(cards, 1, "a", null, "b"));
    }

    @Test
    public void thinOutKeepsTheOrder() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("a");
        cards.markSeen("c");
        List<String> ids = Arrays.asList("a", "b", "c", "d");
        assertEquals(Arrays.asList(0, 1, 3), cards.thinOut(ids, 3));
        assertEquals(Arrays.asList(1, 3), cards.thinOut(ids, 2));
    }

    @Test
    public void seenCardsExpireOnTheRunningClockAndAcrossARestart() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("a");
        cards.flush();
        cards.setNowMs(NOW + RecentHomeCards.SEEN_MS);
        assertEquals(Arrays.asList("a", "b"), show(cards, 1, "a", "b"));

        assertEquals(Arrays.asList("b"), show(cards(NOW + RecentHomeCards.SEEN_MS - 1), 1, "a", "b"));
        assertEquals(Arrays.asList("a", "b"), show(cards(NOW + RecentHomeCards.SEEN_MS), 1, "a", "b"));
    }

    @Test
    public void wornRow() {
        RecentHomeCards cards = cards(NOW);
        List<String> row = Arrays.asList("a", "b", "c", "d", "e");
        assertFalse(cards.isWorn(row));
        assertFalse(cards.isWorn(new ArrayList<>()));
        for (String id : row.subList(0, 4)) {
            cards.markSeen(id);
        }
        assertTrue(cards.isWorn(row));
    }

    @Test
    public void damagedAndOldDataAreIgnoredAndTheSizeIsBounded() {
        mStore.data = "a,b:,:x,c:!!,d:" + Long.toString(NOW, 36);
        assertEquals(1, cards(NOW).size());

        RecentHomeCards cards = cards(NOW);
        for (int i = 0; i < RecentHomeCards.MAX_IDS + 50; i++) {
            cards.markSeen("v" + i);
        }
        assertEquals(RecentHomeCards.MAX_IDS, cards.size());
    }
}
