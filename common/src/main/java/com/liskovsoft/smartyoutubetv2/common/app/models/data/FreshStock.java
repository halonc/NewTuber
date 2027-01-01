package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * NEWTUBE(fresh-home): videos put by for Home that the user has not seen yet. They are the related
 * videos of what the user watched lately (one seed brings about thirty), new uploads of the
 * subscriptions, and what was left over of YouTube's own Home.
 *
 * <p>Kept ahead of time because such a request fails now and then (HTTP 403 for whole batches,
 * measured 2027-01-01) and takes a second: a refresh must not wait for it.</p>
 *
 * <p>Pure state (no Android types). The file is the same in SmartTuber and NewTuber: change both.</p>
 */
public final class FreshStock {
    /** Fetch more while fewer new videos than this are left. */
    public static final int TARGET = 300;
    static final int MAX_ITEMS = 500;
    /** A video nobody got to see is dropped after this long. */
    static final long MAX_AGE_MS = 14 * 24 * 60 * 60 * 1_000L;
    /** A seed answers with much the same videos again; leave it alone this long. */
    static final long SEED_REST_MS = 3 * 24 * 60 * 60 * 1_000L;
    private static final int MAX_SEEDS = 500;
    /** Pick among this many of the latest seeds, so that two refreshes in a row differ. */
    private static final int SEED_CHOICE = 8;

    private final LinkedHashMap<String, StockItem> mItems = new LinkedHashMap<>();
    private final LinkedHashMap<String, Long> mUsedSeeds = new LinkedHashMap<>();
    private final Random mRandom;

    public FreshStock() {
        this(new Random());
    }

    FreshStock(Random random) {
        mRandom = random;
    }

    /** @return how many were new */
    public synchronized int add(Collection<StockItem> items, RecentHomeCards recent) {
        int added = 0;

        for (StockItem item : items) {
            if (item != null && !recent.isSeen(item.getVideoId()) && !mItems.containsKey(item.getVideoId())) {
                mItems.put(item.getVideoId(), item);
                added++;
            }
        }

        while (mItems.size() > MAX_ITEMS) {
            mItems.remove(mItems.keySet().iterator().next());
        }

        return added;
    }

    /** Drop what was seen meanwhile or is too old; how many are left. */
    public synchronized int clean(RecentHomeCards recent, long nowMs) {
        Iterator<StockItem> it = mItems.values().iterator();
        while (it.hasNext()) {
            StockItem item = it.next();
            if (nowMs - item.getAddedMs() > MAX_AGE_MS || recent.isSeen(item.getVideoId())) {
                it.remove();
            }
        }
        return mItems.size();
    }

    /**
     * Rows for the Home being filled. The videos stay in stock until they have been on screen, so the
     * ones the user didn't scroll to come first next time.
     */
    public synchronized List<List<StockItem>> rows(RecentHomeCards recent, int maxRows, int rowSize, int minRowSize) {
        List<StockItem> mixed = mix();
        List<String> ids = new ArrayList<>(mixed.size());
        List<String> channels = new ArrayList<>(mixed.size());
        for (StockItem item : mixed) {
            ids.add(item.getVideoId());
            channels.add(item.getChannelKey());
        }

        List<List<StockItem>> result = new ArrayList<>();
        List<StockItem> row = new ArrayList<>();
        for (int index : recent.preview(ids, channels)) {
            row.add(mixed.get(index));
            if (row.size() == rowSize) {
                result.add(row);
                row = new ArrayList<>();
                if (result.size() == maxRows) {
                    return result;
                }
            }
        }

        if (row.size() >= minRowSize) {
            result.add(row);
        }

        return result;
    }

    /** One of each source in turn, the latest source first: no row about a single subject. */
    private List<StockItem> mix() {
        LinkedHashMap<String, List<StockItem>> bySource = new LinkedHashMap<>();
        for (StockItem item : mItems.values()) {
            List<StockItem> list = bySource.get(item.getSource());
            if (list == null) {
                list = new ArrayList<>();
                bySource.put(item.getSource(), list);
            }
            list.add(item);
        }

        List<List<StockItem>> sources = new ArrayList<>(bySource.values());
        List<StockItem> result = new ArrayList<>(mItems.size());
        for (int i = 0; result.size() < mItems.size(); i++) {
            for (int s = sources.size() - 1; s >= 0; s--) {
                if (i < sources.get(s).size()) {
                    result.add(sources.get(s).get(i));
                }
            }
        }
        return result;
    }

    /**
     * The video whose related videos to fetch next, or null if all had their turn lately.
     *
     * @param watched watched videos, latest first
     * @param others to fall back on
     */
    public synchronized String nextSeed(List<String> watched, List<String> others, long nowMs) {
        String seed = pick(watched, nowMs);
        return seed != null ? seed : pick(others, nowMs);
    }

    private String pick(List<String> ids, long nowMs) {
        List<String> rested = new ArrayList<>();
        for (String id : ids) {
            Long usedMs = mUsedSeeds.get(id);
            if (id != null && (usedMs == null || nowMs - usedMs > SEED_REST_MS) && !rested.contains(id)) {
                rested.add(id);
                if (rested.size() == SEED_CHOICE) {
                    break;
                }
            }
        }
        return rested.isEmpty() ? null : rested.get(mRandom.nextInt(rested.size()));
    }

    /** Only after an answer: a seed whose request failed may be asked again. */
    public synchronized void markUsed(String seed, long nowMs) {
        mUsedSeeds.remove(seed);
        mUsedSeeds.put(seed, nowMs);
        while (mUsedSeeds.size() > MAX_SEEDS) {
            mUsedSeeds.remove(mUsedSeeds.keySet().iterator().next());
        }
    }

    public synchronized String save() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Long> entry : mUsedSeeds.entrySet()) {
            sb.append("seed\t").append(entry.getKey()).append('\t').append(entry.getValue()).append('\n');
        }
        for (StockItem item : mItems.values()) {
            sb.append(item.toLine()).append('\n');
        }
        return sb.toString();
    }

    /** Damaged lines are left out. */
    public synchronized void load(String data) {
        if (data == null) {
            return;
        }

        for (String line : data.split("\n")) {
            if (line.startsWith("seed\t")) {
                String[] seed = line.split("\t");
                try {
                    mUsedSeeds.put(seed[1], Long.parseLong(seed[2]));
                } catch (RuntimeException e) {
                    // a damaged entry: the seed may simply be used again
                }
            } else {
                StockItem item = StockItem.fromLine(line);
                if (item != null) {
                    mItems.put(item.getVideoId(), item);
                }
            }
        }
    }

    synchronized int size() {
        return mItems.size();
    }
}
