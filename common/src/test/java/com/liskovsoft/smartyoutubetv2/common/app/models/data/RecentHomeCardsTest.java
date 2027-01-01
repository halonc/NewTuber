package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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

    /** Each card "x" is of channel "x", "c1/x" of channel "c1". */
    private static List<String> show(RecentHomeCards cards, String... ids) {
        List<String> channels = new ArrayList<>();
        for (String id : ids) {
            channels.add(id == null ? null : id.split("/")[0]);
        }
        List<String> result = new ArrayList<>();
        for (int index : cards.arrange(Arrays.asList(ids), channels)) {
            result.add(ids[index]);
        }
        return result;
    }

    @Test
    public void loadedButNeverOnScreenStaysNew() {
        RecentHomeCards cards = cards(NOW);
        assertEquals(Arrays.asList("a", "b", "c"), show(cards, "a", "b", "c"));
        cards.beginRefresh();
        assertEquals(Arrays.asList("a", "b", "c"), show(cards, "a", "b", "c"));
    }

    @Test
    public void seenCardsAreNeverUsedAsFilling() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("b");
        assertEquals(Arrays.asList("a", "c"), show(cards, "a", "b", "c"));
        cards.markSeen("a");
        cards.markSeen("c");
        cards.beginRefresh();
        assertEquals(Collections.emptyList(), show(cards, "a", "b", "c"));
    }

    @Test
    public void otherRowsDontRepeatACard() {
        RecentHomeCards cards = cards(NOW);
        show(cards, "a", "b");
        assertEquals(Arrays.asList("c"), show(cards, "b", "c", "c"));
        cards.beginRefresh();
        assertEquals(Arrays.asList("b", "c"), show(cards, "b", "c"));
    }

    @Test
    public void twoCardsOfAChannelPerHome() {
        RecentHomeCards cards = cards(NOW);
        assertEquals(Arrays.asList("c1/a", "d", "c1/b"), show(cards, "c1/a", "d", "c1/b", "c1/c"));
        assertEquals(Arrays.asList("e"), show(cards, "c1/c", "e"));
        cards.beginRefresh();
        assertEquals(Arrays.asList("c1/c"), show(cards, "c1/c"));
    }

    @Test
    public void unknownChannelsAreNotLimited() {
        RecentHomeCards cards = cards(NOW);
        assertEquals(3, cards.arrange(Arrays.asList("a", "b", "c"), Arrays.asList(null, null, "")).size());
    }

    @Test
    public void previewPlacesNothing() {
        RecentHomeCards cards = cards(NOW);
        List<String> ids = Arrays.asList("a", "b");
        assertEquals(Arrays.asList(0, 1), cards.preview(ids, ids));
        assertEquals(Arrays.asList(0, 1), cards.arrange(ids, ids));
        assertEquals(Collections.emptyList(), cards.preview(ids, ids));
        assertTrue(cards.isPlaced("a"));
        cards.beginRefresh();
        assertFalse(cards.isPlaced("a"));
    }

    @Test
    public void allowedOnlyForThisHome() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("a");
        cards.allow(Arrays.asList("a"));
        assertEquals(Arrays.asList("a"), show(cards, "a"));
        assertEquals(Collections.emptyList(), show(cards, "a"));
        cards.beginRefresh();
        assertEquals(Collections.emptyList(), show(cards, "a"));
    }

    @Test
    public void itemsWithoutVideoAreKept() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("a");
        assertEquals(Arrays.asList(null, "b"), show(cards, "a", null, "b"));
    }

    @Test
    public void thinOutKeepsTheOrderAndAMinimum() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("a");
        cards.markSeen("c");
        List<String> ids = Arrays.asList("a", "b", "c", "d");
        assertEquals(Arrays.asList(0, 1, 3), cards.thinOut(ids, 3));
        assertEquals(Arrays.asList(1, 3), cards.thinOut(ids, 2));
    }

    @Test
    public void seenForThirtyDaysAcrossARestart() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("a");
        cards.flush();

        assertEquals(30 * 24 * 60 * 60 * 1_000L, RecentHomeCards.SEEN_MS);
        assertEquals(Arrays.asList("b"), show(cards(NOW + RecentHomeCards.SEEN_MS - 1), "a", "b"));
        assertEquals(Arrays.asList("a", "b"), show(cards(NOW + RecentHomeCards.SEEN_MS), "a", "b"));
    }

    @Test
    public void countsRepetitionsOncePerRefresh() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("a");
        cards.markSeen("a"); // scrolled back, or back from the player
        assertEquals(1, cards.shown());
        assertEquals(0, cards.repeated());
        cards.beginRefresh();
        cards.markSeen("a");
        cards.markSeen("a");
        cards.markSeen("b");
        assertEquals(2, cards.shown());
        assertEquals(1, cards.repeated());
    }

    @Test
    public void watchedElsewhereIsNotNewButWasNotShown() {
        RecentHomeCards cards = cards(NOW);
        cards.markWatched(Arrays.asList("a", null, ""));
        assertTrue(cards.isSeen("a"));
        assertFalse(cards.isSeen("b"));
        assertEquals(0, cards.shown());
        assertEquals(1, cards.size());
    }

    @Test
    public void lastSeenIsLatestFirst() {
        RecentHomeCards cards = cards(NOW);
        cards.markSeen("a");
        cards.markSeen("b");
        cards.markSeen("c");
        cards.markSeen("a");
        assertEquals(Arrays.asList("a", "c"), cards.lastSeen(2));
        assertEquals(Arrays.asList("a", "c", "b"), cards.lastSeen(10));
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
