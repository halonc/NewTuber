package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * NEWTUBE(fresh-home): the cards the user has really had on screen, so a refetch of Home can put the
 * other ones first.
 *
 * <p>YouTube answers the Home browse request with mostly the same cards again (73-94% of a topic feed,
 * measured 2026-11-05), so without help every refresh repaints nearly the same screen.</p>
 *
 * <p>The first version dropped every card that had ever been <i>loaded</i>, 40 a refresh at most. After
 * some use the whole pool counted as shown, the same 40 went each time and the same rest stayed. So now:
 * <ul>
 * <li>a card counts as seen when it is bound to the screen ({@link #markSeen}), not when it is loaded;</li>
 * <li>{@link #arrange} puts the unseen cards of a row first. Seen ones only fill the row up to
 * the caller's minimum, the longest unseen first, so a used-up row rotates and is never empty;</li>
 * <li>a seen card is new again after {@link #SEEN_MS}, by real time stamps that survive a restart.</li>
 * </ul></p>
 *
 * <p>Pure state (no Android types), so the rules can be tested on their own.</p>
 */
public final class RecentHomeCards {
    /** Cards remembered at most. */
    public static final int MAX_IDS = 1_500;
    /** A seen card counts as new again after this long. */
    public static final long SEEN_MS = 12 * 60 * 60 * 1_000L;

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
        flush();
    }

    /** The card is on screen. */
    public synchronized void markSeen(String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return;
        }

        mSeen.remove(videoId); // re-insert at the recent end
        mSeen.put(videoId, now());
        trim();
        mDirty = true;
    }

    /**
     * One Home row (or one more page of it).
     *
     * @param ids the row's video ids in the server's order; null for an item that isn't a video
     * @param minCards seen cards are kept only while the row has fewer cards than this
     * @return indexes into {@code ids}, in the order to show
     */
    public synchronized List<Integer> arrange(List<String> ids, int minCards) {
        List<Integer> result = select(ids, minCards, true);

        for (int index : result) {
            if (ids.get(index) != null) {
                mPlaced.add(ids.get(index));
            }
        }

        return result;
    }

    /** As {@link #arrange}, for a list whose order means something: only leaves cards out. */
    public synchronized List<Integer> thinOut(List<String> ids, int minCards) {
        List<Integer> result = select(ids, minCards, false);
        Collections.sort(result);
        return result;
    }

    /** Whether a row of these cards has hardly anything new: a third at most, and no screenful. */
    public synchronized boolean isWorn(List<String> ids) {
        int fresh = 0;
        for (String id : ids) {
            if (!isSeen(id) && !mPlaced.contains(id)) {
                fresh++;
            }
        }
        return !ids.isEmpty() && fresh * 3 <= ids.size() && fresh < 5;
    }

    private List<Integer> select(List<String> ids, int minCards, boolean skipPlaced) {
        List<Integer> result = new ArrayList<>(ids.size());
        Map<String, Integer> seen = new LinkedHashMap<>();
        int videos = 0;

        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);

            if (id == null) {
                result.add(i);
            } else if (skipPlaced && mPlaced.contains(id)) {
                continue;
            } else if (isSeen(id)) {
                seen.put(id, i);
            } else {
                result.add(i);
                videos++;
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

        return result;
    }

    private boolean isSeen(String videoId) {
        Long seenMs = mSeen.get(videoId);
        return seenMs != null && now() - seenMs < SEEN_MS;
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
