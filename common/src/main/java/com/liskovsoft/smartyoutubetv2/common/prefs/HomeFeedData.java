package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.RecentHomeCards;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;

import java.util.ArrayList;
import java.util.List;

/**
 * NEWTUBE(fresh-home): connects {@link RecentHomeCards} to the app - its switch, its place in the
 * prefs, and the calls the feed code makes. Nothing here may break a feed: on any failure the cards
 * are shown as the server sent them.
 */
public class HomeFeedData {
    private static final String TAG = HomeFeedData.class.getSimpleName();
    private static final String SEEN_HOME_CARDS = "seen_home_cards";
    /** Up to 1.17.4 / 32.99: every card ever loaded, without time stamps. Not worth converting. */
    private static final String OLD_RECENT_HOME_CARDS = "recent_home_cards";
    private static final String FRESH_HOME_ENABLED = "fresh_home_enabled";
    /** Cards a Home row keeps even if all were seen. Low: the phone joins all rows into one grid. */
    private static final int MIN_ROW_CARDS = 2;
    /** The same for the related videos of the player. */
    private static final int MIN_SUGGESTIONS = 8;

    @SuppressLint("StaticFieldLeak")
    private static HomeFeedData sInstance;

    private final AppPrefs mPrefs;
    private RecentHomeCards mRecent;

    private HomeFeedData(Context context) {
        mPrefs = AppPrefs.instance(context);
        String old = mPrefs.getString(OLD_RECENT_HOME_CARDS, null);
        if (old != null && !old.isEmpty()) {
            mPrefs.putString(OLD_RECENT_HOME_CARDS, "");
        }
        rebuild();
    }

    public static HomeFeedData instance(Context context) {
        if (sInstance == null) {
            sInstance = new HomeFeedData(context);
        }

        return sInstance;
    }

    /** The seen cards, or null when the feature is off. */
    private RecentHomeCards recent() {
        return isFreshHomeEnabled() ? mRecent : null;
    }

    public boolean isFreshHomeEnabled() {
        return mPrefs.getBoolean(FRESH_HOME_ENABLED, true);
    }

    public void setFreshHomeEnabled(boolean value) {
        mPrefs.putBoolean(FRESH_HOME_ENABLED, value);
        rebuild();
    }

    /** Home is about to be fetched. */
    public static void onHomeRefresh() {
        RecentHomeCards recent = recentOrNull();
        if (recent != null) {
            recent.beginRefresh();
        }
    }

    /** The feed leaves the screen: the process may be gone before the next chance to save. */
    public static void onHomePaused() {
        RecentHomeCards recent = recentOrNull();
        if (recent != null) {
            recent.flush();
        }
    }

    /** A card was bound to the screen, whatever the section. */
    public static void onCardShown(Video video) {
        VideoGroup group = video != null ? video.getGroup() : null;
        if (group == null || !isRecommendation(group.getType())) {
            return;
        }

        RecentHomeCards recent = recentOrNull();
        if (recent != null) {
            recent.markSeen(video.videoId);
        }
    }

    /** The cards of {@code group} (or of its next page) as they should be shown: unseen ones first. */
    public static List<Video> freshFirst(VideoGroup group, List<Video> videos) {
        int type = group.getType();
        RecentHomeCards recent = isRecommendation(type) && !videos.isEmpty() ? recentOrNull() : null;

        if (recent == null || isInProgress(videos)
                || (type != MediaGroup.TYPE_HOME && videos.get(0).hasPlaylist())) { // a playlist keeps its order
            return videos;
        }

        List<String> ids = new ArrayList<>(videos.size());
        for (Video video : videos) {
            ids.add(video.videoId);
        }

        List<Integer> order = type == MediaGroup.TYPE_HOME
                ? recent.arrange(ids, MIN_ROW_CARDS) : recent.thinOut(ids, MIN_SUGGESTIONS);

        List<Video> result = new ArrayList<>(order.size());
        List<Video> last = new ArrayList<>();
        for (int index : order) {
            Video video = videos.get(index);
            // See Video.isContinuation: a "more" item stays behind the cards
            (video.videoId == null && video.cardImageUrl == null ? last : result).add(video);
        }
        result.addAll(last);

        return result;
    }

    /** A "Continue watching" row: having seen its cards is the point of it. */
    private static boolean isInProgress(List<Video> videos) {
        int started = 0;
        for (Video video : videos) {
            if (video.percentWatched > 0) {
                started++;
            }
        }
        return started * 2 > videos.size();
    }

    private static boolean isRecommendation(int groupType) {
        return groupType == MediaGroup.TYPE_HOME || groupType == MediaGroup.TYPE_SUGGESTIONS;
    }

    private static RecentHomeCards recentOrNull() {
        Context context = GlobalPreferences.context();
        if (context == null) {
            return null;
        }

        try {
            return instance(context).recent();
        } catch (Throwable e) { // a prefs failure must never empty the feed
            Log.e(TAG, "Seen cards unavailable: %s", e.getMessage());
            return null;
        }
    }

    private void rebuild() {
        if (mRecent != null) {
            mRecent.flush();
        }

        mRecent = new RecentHomeCards(new RecentHomeCards.Store() {
            @Override
            public String load() {
                return mPrefs.getString(SEEN_HOME_CARDS, null);
            }

            @Override
            public void save(String data) {
                mPrefs.putString(SEEN_HOME_CARDS, data);
            }
        });
    }
}
