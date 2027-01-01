package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

public class FreshStockTest {
    private static final long NOW = 1_800_000_000_000L;

    private final RecentHomeCards mRecent = new RecentHomeCards(null);
    private final FreshStock mStock = new FreshStock(new Random(1));

    private static StockItem item(String id, String channel, String source) {
        return StockItem.fromLine(id + "\tTitle " + id + "\t" + channel + " • 1K views\t\t\t4:05\thttp://i/" + id
                + "\t\t\t\t\t245000\t" + NOW + "\t" + source);
    }

    private static List<StockItem> items(String source, int count) {
        List<StockItem> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            result.add(item(source + i, source + "-channel" + i, source));
        }
        return result;
    }

    private static List<String> ids(List<StockItem> row) {
        List<String> result = new ArrayList<>();
        for (StockItem item : row) {
            result.add(item.getVideoId());
        }
        return result;
    }

    @Test
    public void rowsMixTheSourcesLatestFirst() {
        mStock.add(items("a", 3), mRecent);
        mStock.add(items("b", 3), mRecent);
        List<List<StockItem>> rows = mStock.rows(mRecent, 2, 4, 1);
        assertEquals(Arrays.asList("b0", "a0", "b1", "a1"), ids(rows.get(0)));
        assertEquals(Arrays.asList("b2", "a2"), ids(rows.get(1)));
    }

    @Test
    public void aShortRestIsNotARow() {
        mStock.add(items("a", 14), mRecent);
        assertEquals(1, mStock.rows(mRecent, 3, 12, 3).size());
        assertEquals(2, mStock.rows(mRecent, 3, 12, 2).size());
    }

    @Test
    public void staysInStockUntilItWasOnScreen() {
        mStock.add(items("a", 4), mRecent);
        mRecent.markSeen("a0");
        mRecent.beginRefresh();
        assertEquals(Arrays.asList("a1", "a2", "a3"), ids(mStock.rows(mRecent, 1, 12, 1).get(0)));
        assertEquals(3, mStock.clean(mRecent, NOW));
        assertEquals(0, mStock.add(items("a", 1), mRecent)); // and doesn't come back
    }

    @Test
    public void notTwiceOnOneHome() {
        mStock.add(items("a", 4), mRecent);
        mRecent.arrange(Arrays.asList("a0", "a1"), Arrays.asList("x", "y"));
        assertEquals(Arrays.asList("a2", "a3"), ids(mStock.rows(mRecent, 1, 12, 1).get(0)));
        assertEquals("placed is not seen", 4, mStock.clean(mRecent, NOW));
    }

    @Test
    public void twoOfAChannel() {
        mStock.add(Arrays.asList(item("1", "c", "s"), item("2", "c", "s"), item("3", "c", "s"), item("4", "d", "s")), mRecent);
        assertEquals(Arrays.asList("1", "2", "4"), ids(mStock.rows(mRecent, 1, 12, 1).get(0)));
    }

    @Test
    public void oldOnesAreDroppedAndTheSizeIsBounded() {
        mStock.add(items("a", 2), mRecent);
        assertEquals(2, mStock.clean(mRecent, NOW + FreshStock.MAX_AGE_MS));
        assertEquals(0, mStock.clean(mRecent, NOW + FreshStock.MAX_AGE_MS + 1));
        mStock.add(items("b", FreshStock.MAX_ITEMS + 10), mRecent);
        assertEquals(FreshStock.MAX_ITEMS, mStock.size());
    }

    @Test
    public void seedsTakeTurnsAndRest() {
        List<String> watched = Arrays.asList("w1", "w2", null, "w1");
        Set<String> used = new HashSet<>();
        for (int i = 0; i < 2; i++) {
            String seed = mStock.nextSeed(watched, Arrays.asList("o"), NOW);
            mStock.markUsed(seed, NOW);
            used.add(seed);
        }
        assertEquals(new HashSet<>(Arrays.asList("w1", "w2")), used);
        assertEquals("o", mStock.nextSeed(watched, Arrays.asList("o"), NOW));
        assertEquals("a failed one may be asked again", "o", mStock.nextSeed(watched, Arrays.asList("o"), NOW));
        mStock.markUsed("o", NOW);
        assertNull(mStock.nextSeed(watched, Arrays.asList("o"), NOW));
        assertNotNull(mStock.nextSeed(watched, Arrays.asList("o"), NOW + FreshStock.SEED_REST_MS + 1));
    }

    @Test
    public void survivesARestartAndDamage() {
        mStock.add(items("a", 2), mRecent);
        mStock.markUsed("w1", NOW);
        FreshStock restored = new FreshStock(new Random(1));
        restored.load(mStock.save() + "seed\tx\nhalf a li\n\n");
        assertEquals(ids(mStock.rows(mRecent, 1, 12, 1).get(0)), ids(restored.rows(mRecent, 1, 12, 1).get(0)));
        assertNull(restored.nextSeed(Arrays.asList("w1"), Collections.emptyList(), NOW));
        StockItem item = restored.rows(mRecent, 1, 12, 1).get(0).get(0);
        assertEquals("Title a0", item.getTitle());
        assertEquals("a-channel0", item.getChannelKey());
        assertEquals(245_000, item.getDurationMs());
        assertNull(item.getChannelId());
        restored.load(null);
    }

    /** The acceptance rule: 20 refreshes, 30 cards looked at each time, none of them ever twice. */
    @Test
    public void twentyRefreshesWithoutARepetition() {
        Set<String> ever = new HashSet<>();
        int repeated = 0;
        for (int refresh = 0; refresh < 20; refresh++) {
            if (mStock.clean(mRecent, NOW) < FreshStock.TARGET) {
                for (int s = 0; s < 3; s++) {
                    mStock.add(items("seed" + refresh + "x" + s + "-", 30), mRecent);
                }
            }
            mRecent.beginRefresh();
            int shown = 0;
            for (List<StockItem> row : mStock.rows(mRecent, 5, 12, 3)) {
                List<String> ids = ids(row);
                for (int index : mRecent.arrange(ids, ids)) {
                    if (shown < 30) {
                        shown++;
                        repeated += ever.add(ids.get(index)) ? 0 : 1;
                        mRecent.markSeen(ids.get(index));
                    }
                }
            }
            assertEquals(30, shown);
            assertEquals(0, mRecent.repeated());
        }
        assertEquals(0, repeated);
        assertTrue(ever.size() == 600);
    }
}
