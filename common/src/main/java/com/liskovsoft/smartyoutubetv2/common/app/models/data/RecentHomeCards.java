package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * NEWTUBE(fresh-home): the cards the user has really had on screen. Home never offers them again for
 * {@link #SEEN_MS}.
 *
 * <p>YouTube's Home holds about a hundred different cards and answers a refresh with mostly the same
 * ones (measured 2027-01-01: six fetches, 110 cards, none new in the sixth). Sorting them (up to
 * 1.17.5 / 32.99-fresh2) therefore still repeated 56-66% of thirty cards, and after twelve hours
 * everything counted as new again. Now a seen card is left out, never used as filling; the new ones
 * come from {@link FreshStock}.</p>
 *
 * <p>Pure state (no Android types), so the rules can be tested on their own. The file is the same in
 * SmartTuber and NewTuber: change both.</p>
 */
public final class RecentHomeCards {
    /** Cards remembered at most: 30 days of over 250 a day. */
    public static final int MAX_IDS = 8_000;
    /** A seen card counts as new again after this long. */
    public static final long SEEN_MS = 30 * 24 * 60 * 60 * 1_000L;
    /** Cards of one channel on one Home. */
    public static final int MAX_PER_CHANNEL = 2;

    /** The app's persistence, kept out of this class so it stays testable. */
    public interface Store {
        /** What {@link #save} was given last, or null. */
        String load();

        void save(String data);
    }

    /** Video id to the time it was last on screen, longest ago first. */
    private final LinkedHashMap<String, Long> mSeen = new LinkedHashMap<>();
    /** Cards already placed on the Home being filled now: other rows must not repeat them. */
    private final Set<String> mPlaced = new HashSet<>();
    private final Map<String, Integer> mPlacedPerChannel = new HashMap<>();
    /** Seen cards let through on this Home, because there is nothing else to show. */
    private final Set<String> mAllowed = new HashSet<>();
    /** Cards that were on screen since the last refresh, and how many of them not for the first time. */
    private final Set<String> mShown = new HashSet<>();
    private int mRepeated;
    private final Store mStore;
    private boolean mDirty;
    private long mTestNowMs = -1;

    public RecentHomeCards(Store store) {
        mStore = store;
        load();
    }

    /** A new Home is about to be filled. */
    public synchronized void beginRefresh() {
        mPlaced.clear();
        mPlacedPerChannel.clear();
        mAllowed.clear();
        mShown.clear();
        mRepeated = 0;
        flush();
    }

    /** The card is on screen. */
    public synchronized void markSeen(String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return;
        }

        if (mShown.add(videoId) && isSeen(videoId)) {
            mRepeated++;
        }

        mSeen.remove(videoId); // re-insert at the recent end
        mSeen.put(videoId, now());
        trim();
        mDirty = true;
    }

    /** Videos watched elsewhere (YouTube's history): not new, though never on this screen. */
    public synchronized void markWatched(Collection<String> videoIds) {
        for (String videoId : videoIds) {
            if (videoId != null && !videoId.isEmpty() && !isSeen(videoId)) {
                mSeen.put(videoId, now());
                mDirty = true;
            }
        }
        trim();
    }

    /** On screen (or watched) within {@link #SEEN_MS}. */
    public synchronized boolean isSeen(String videoId) {
        Long seenMs = mSeen.get(videoId);
        return seenMs != null && now() - seenMs < SEEN_MS;
    }

    /** On the Home being shown now. */
    public synchronized boolean isPlaced(String videoId) {
        return mPlaced.contains(videoId);
    }

    /**
     * One Home row (or one more page of it): its new cards, at most {@link #MAX_PER_CHANNEL} of a
     * channel. They now belong to this Home.
     *
     * @param ids the row's video ids in the server's order; null for an item that isn't a video
     * @param channels the channel of each, null if unknown
     * @return indexes into {@code ids}, in their order
     */
    public synchronized List<Integer> arrange(List<String> ids, List<String> channels) {
        List<Integer> result = preview(ids, channels);

        for (int index : result) {
            if (ids.get(index) != null) {
                mPlaced.add(ids.get(index));
                count(mPlacedPerChannel, channels.get(index));
            }
        }

        return result;
    }

    /** What {@link #arrange} would answer, without placing the cards. */
    public synchronized List<Integer> preview(List<String> ids, List<String> channels) {
        List<Integer> result = new ArrayList<>(ids.size());
        Map<String, Integer> perChannel = new HashMap<>(mPlacedPerChannel);
        Set<String> row = new HashSet<>();

        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);

            if (id == null) {
                result.add(i);
            } else if (mPlaced.contains(id) || !row.add(id)) {
                continue;
            } else if (mAllowed.contains(id)) {
                result.add(i);
            } else if (!isSeen(id) && count(perChannel, channels.get(i)) <= MAX_PER_CHANNEL) {
                result.add(i);
            }
        }

        return result;
    }

    /**
     * For the player's related videos, whose order means something: leaves seen ones out, but keeps
     * {@code minCards}, the longest unseen first.
     */
    public synchronized List<Integer> thinOut(List<String> ids, int minCards) {
        List<Integer> result = new ArrayList<>(ids.size());
        Map<String, Integer> seen = new HashMap<>();
        int videos = 0;

        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);

            if (id != null && isSeen(id)) {
                seen.put(id, i);
            } else {
                result.add(i);
                videos += id != null ? 1 : 0;
            }
        }

        if (videos < minCards && !seen.isEmpty()) {
            for (String id : mSeen.keySet()) { // longest ago first
                Integer index = seen.get(id);
                if (index != null) {
                    result.add(index);
                    if (++videos >= minCards) {
                        break;
                    }
                }
            }
        }

        Collections.sort(result);
        return result;
    }

    /** Let these through on this Home although they were seen: the alternative is an empty screen. */
    public synchronized void allow(Collection<String> videoIds) {
        mAllowed.addAll(videoIds);
    }

    /** The cards seen last, most recent first. */
    public synchronized List<String> lastSeen(int count) {
        List<String> ids = new ArrayList<>(mSeen.keySet());
        List<String> result = new ArrayList<>(ids.subList(Math.max(0, ids.size() - count), ids.size()));
        Collections.reverse(result);
        return result;
    }

    /** Cards on screen since the last refresh. */
    public synchronized int shown() {
        return mShown.size();
    }

    /** How many of {@link #shown()} had been on screen before that refresh. The aim is 0. */
    public synchronized int repeated() {
        return mRepeated;
    }

    private static int count(Map<String, Integer> perChannel, String channel) {
        if (channel == null || channel.isEmpty()) {
            return 0;
        }
        Integer old = perChannel.get(channel);
        int result = old != null ? old + 1 : 1;
        perChannel.put(channel, result);
        return result;
    }

    /** Write the seen cards out if they changed. */
    public synchronized void flush() {
        if (!mDirty || mStore == null) {
            return;
        }

        StringBuilder sb = new StringBuilder(mSeen.size() * 21);
        for (Map.Entry<String, Long> entry : mSeen.entrySet()) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(entry.getKey()).append(':').append(Long.toString(entry.getValue(), 36));
        }

        mStore.save(sb.toString());
        mDirty = false;
    }

    private void load() {
        String data = mStore != null ? mStore.load() : null;

        if (data == null || data.isEmpty()) {
            return;
        }

        for (String item : data.split(",")) {
            int split = item.lastIndexOf(':');
            if (split <= 0) {
                continue;
            }
            try {
                mSeen.put(item.substring(0, split), Long.parseLong(item.substring(split + 1), 36));
            } catch (NumberFormatException e) {
                // a damaged entry: the card simply counts as unseen
            }
        }

        trim();
    }

    private void trim() {
        while (mSeen.size() > MAX_IDS) {
            mSeen.remove(mSeen.keySet().iterator().next());
        }
    }

    private long now() {
        return mTestNowMs != -1 ? mTestNowMs : System.currentTimeMillis();
    }

    /** Test seam: stop the clock at this time. */
    void setNowMs(long nowMs) {
        mTestNowMs = nowMs;
    }

    int size() {
        return mSeen.size();
    }
}
