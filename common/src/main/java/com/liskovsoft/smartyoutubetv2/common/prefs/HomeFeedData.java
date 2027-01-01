package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.mediaserviceinterfaces.ServiceManager;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.FreshStock;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.RecentHomeCards;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.StockGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.StockItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService.State;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * NEWTUBE(fresh-home): Home without repetitions. Connects {@link RecentHomeCards} (what was on
 * screen) and {@link FreshStock} (what to show instead) to the app: the switch, the files, the
 * background fetching, and the calls the feed code makes. Nothing here may break a feed: on any
 * failure the cards are shown as the server sent them.
 *
 * <p>The file is the same in SmartTuber and NewTuber: change both.</p>
 */
public class HomeFeedData {
    private static final String TAG = "FreshHome";
    private static final String FRESH_HOME_ENABLED = "fresh_home_enabled";
    /** Up to 1.17.5 / 32.99-fresh2 the seen cards were kept in the prefs. */
    private static final String OLD_SEEN_HOME_CARDS = "seen_home_cards";
    private static final String SEEN_FILE = "fresh_home_seen.txt";
    private static final String STOCK_FILE = "fresh_home_stock.txt";
    /** Rows from stock above YouTube's own. */
    private static final int TOP_ROWS = 2;
    /** Rows from stock below them. The phone asks for another round when it gets there. */
    private static final int BOTTOM_ROWS = 3;
    private static final int ROW_CARDS = 12;
    /** A row with fewer new cards than this is not worth a row: they go into stock. */
    private static final int MIN_ROW_CARDS = 3;
    /** Cards the related videos of the player keep even if all were seen. */
    private static final int MIN_SUGGESTIONS = 8;
    /** Requests per visit to Home. */
    private static final int MAX_SEEDS_PER_RUN = 14;
    private static final int MAX_FAILURES = 2;
    private static final long SEED_PAUSE_MS = 300;
    /** How long the rows at the bottom wait for videos that are being fetched. */
    private static final long MAX_WAIT_MS = 8_000;
    private static final long SUBSCRIPTIONS_MS = 30 * 60 * 1_000L;
    private static final long HISTORY_MS = 6 * 60 * 60 * 1_000L;
    /** A video closed right away says nothing about the user's taste. */
    private static final long MIN_WATCHED_MS = 60_000;

    @SuppressLint("StaticFieldLeak")
    private static HomeFeedData sInstance;

    private final Context mContext;
    private final AppPrefs mPrefs;
    private final RecentHomeCards mRecent;
    private final FreshStock mStock = new FreshStock();
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, TAG);
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private final AtomicBoolean mFilling = new AtomicBoolean();
    private volatile boolean mVisible;
    private volatile List<String> mHistory = Collections.emptyList();
    private long mHistoryMs;
    private long mSubscriptionsMs;

    /** One loading of Home: whether it has put anything on screen, and the rows left out. */
    public static final class Load {
        private final List<MediaGroup> mHeld = new ArrayList<>();
        private boolean mHasRows;
    }

    private HomeFeedData(Context context) {
        mContext = context.getApplicationContext();
        mPrefs = AppPrefs.instance(context);
        mRecent = new RecentHomeCards(new RecentHomeCards.Store() {
            @Override
            public String load() {
                String old = mPrefs.getString(OLD_SEEN_HOME_CARDS, null);
                if (old != null && !old.isEmpty()) {
                    mPrefs.putString(OLD_SEEN_HOME_CARDS, "");
                    write(SEEN_FILE, old);
                    return old;
                }
                return read(SEEN_FILE);
            }

            @Override
            public void save(String data) {
                mExecutor.execute(() -> write(SEEN_FILE, data));
            }
        });
        mStock.load(read(STOCK_FILE));
    }

    public static synchronized HomeFeedData instance(Context context) {
        if (sInstance == null) {
            sInstance = new HomeFeedData(context);
        }

        return sInstance;
    }

    public boolean isFreshHomeEnabled() {
        return mPrefs.getBoolean(FRESH_HOME_ENABLED, true);
    }

    public void setFreshHomeEnabled(boolean value) {
        mPrefs.putBoolean(FRESH_HOME_ENABLED, value);
    }

    /** Home is about to be fetched. */
    public static void onHomeRefresh() {
        HomeFeedData data = enabledOrNull();
        if (data != null) {
            data.logShown();
            data.mRecent.beginRefresh();
            data.mVisible = true;
            data.fill();
        }
    }

    /** The feed is on screen again, maybe after a video: its related ones can go into stock. */
    public static void onHomeResumed() {
        HomeFeedData data = enabledOrNull();
        if (data != null) {
            data.mVisible = true;
            data.fill();
        }
    }

    /** The feed leaves the screen: the process may be gone before the next chance to save. */
    public static void onHomePaused() {
        HomeFeedData data = enabledOrNull();
        if (data != null) {
            data.mVisible = false;
            data.mRecent.flush();
            data.logShown();
        }
    }

    /** A card is on screen, whatever the section. */
    public static void onCardShown(Video video) {
        HomeFeedData data = video != null ? enabledOrNull() : null;
        if (data == null) {
            return;
        }

        // The card holds its group by a weak reference only; on the phone it is often gone by now
        String key = keyOf(video.videoId, video.playlistId, video.channelId, video.title);
        VideoGroup group = video.getGroup();
        if (group != null ? isRecommendation(group.getType()) : data.mRecent.isPlaced(key)) {
            data.mRecent.markSeen(key);
        }
    }

    /** The rows that open Home. Not on the main thread: the first call reads the files. */
    public static List<MediaGroup> topRows(Load load) {
        HomeFeedData data = enabledOrNull();
        if (data == null) {
            return Collections.emptyList();
        }

        Utils.post(data::fill); // the phone loads Home again at its end, without a refresh
        return data.stockRows(load, TOP_ROWS);
    }

    /** A page of YouTube's Home: without the rows that have hardly anything new. */
    public static List<MediaGroup> onHomePage(Load load, List<MediaGroup> page) {
        HomeFeedData data = enabledOrNull();
        if (data == null) {
            return page;
        }

        List<MediaGroup> result = new ArrayList<>(page.size());
        for (MediaGroup group : page) {
            if (data.isWorthARow(group)) {
                result.add(group);
                load.mHasRows = true;
            } else {
                load.mHeld.add(group);
            }
        }
        return result;
    }

    /** YouTube's Home has ended (or failed): more from stock. */
    public static List<MediaGroup> bottomRows(Load load) {
        HomeFeedData data = enabledOrNull();
        if (data == null) {
            return Collections.emptyList();
        }

        data.awaitStock();
        List<MediaGroup> result = data.stockRows(load, BOTTOM_ROWS);
        if (!load.mHasRows && !load.mHeld.isEmpty()) { // better the old ones than an empty screen
            List<String> ids = new ArrayList<>();
            for (MediaGroup group : load.mHeld) {
                for (MediaItem item : group.getMediaItems()) {
                    if (item != null) {
                        ids.add(keyOf(item.getVideoId(), item.getPlaylistId(), item.getChannelId(), item.getTitle()));
                    }
                }
            }
            data.mRecent.allow(ids);
            result = new ArrayList<>(load.mHeld);
            load.mHeld.clear();
            android.util.Log.i(TAG, "nothing new: showing " + ids.size() + " old cards");
        }
        return result;
    }

    /** Whether {@link #topRows} or a page has put something on screen: a failure must not cover it. */
    public static boolean hasRows(Load load) {
        return load.mHasRows;
    }

    /** The cards of {@code group} (or of its next page) to show. */
    public static List<Video> freshOnly(VideoGroup group, List<Video> videos) {
        int type = group.getType();
        HomeFeedData data = isRecommendation(type) && !videos.isEmpty() ? enabledOrNull() : null;

        if (data == null || isInProgress(videos)
                || (type != MediaGroup.TYPE_HOME && videos.get(0).hasPlaylist())) { // a playlist keeps its order
            return videos;
        }

        List<String> ids = new ArrayList<>(videos.size());
        List<String> channels = new ArrayList<>(videos.size());
        for (Video video : videos) {
            ids.add(keyOf(video.videoId, video.playlistId, video.channelId, video.title));
            channels.add(StockItem.channelKey(video.channelId, video.author, video.secondTitle));
        }

        List<Integer> order = type == MediaGroup.TYPE_HOME
                ? data.mRecent.arrange(ids, channels) : data.mRecent.thinOut(ids, MIN_SUGGESTIONS);

        List<Video> result = new ArrayList<>(order.size());
        for (int index : order) {
            result.add(videos.get(index));
        }
        return result;
    }

    /** What a card is remembered by: playlists, channels and albums are repeated as well as videos. */
    static String keyOf(String videoId, String playlistId, String channelId, String title) {
        return videoId != null ? videoId : playlistId != null ? "list:" + playlistId
                : channelId != null ? "channel:" + channelId
                : title != null ? "title:" + Integer.toHexString(title.hashCode()) : null; // null: a "more" item
    }

    /** If there are too few videos for the rows and more are on their way, wait for them. */
    private void awaitStock() {
        long endMs = System.currentTimeMillis() + MAX_WAIT_MS;
        try {
            while (mFilling.get() && System.currentTimeMillis() < endMs
                    && mStock.rows(mRecent, BOTTOM_ROWS, ROW_CARDS, ROW_CARDS).size() < BOTTOM_ROWS) {
                Thread.sleep(200);
            }
        } catch (InterruptedException e) {
            // Home was left or refreshed: nobody waits for the rows any more
        }
    }

    private List<MediaGroup> stockRows(Load load, int maxRows) {
        List<MediaGroup> result = new ArrayList<>();
        for (List<StockItem> row : mStock.rows(mRecent, maxRows, ROW_CARDS, MIN_ROW_CARDS)) {
            result.add(new StockGroup(mContext.getString(R.string.fresh_home_row), row));
            load.mHasRows = true;
        }
        return result;
    }

    private boolean isWorthARow(MediaGroup group) {
        List<MediaItem> items = group != null ? group.getMediaItems() : null;
        if (items == null || items.isEmpty() || group.getType() != MediaGroup.TYPE_HOME) {
            return true; // not ours to judge
        }

        List<String> ids = new ArrayList<>();
        List<String> channels = new ArrayList<>();
        List<StockItem> plain = new ArrayList<>();
        int started = 0;
        for (MediaItem item : items) {
            String key = item != null ? keyOf(item.getVideoId(), item.getPlaylistId(), item.getChannelId(), item.getTitle()) : null;
            if (key != null) {
                ids.add(key);
                channels.add(StockItem.channelKey(item.getChannelId(), item.getAuthor(), item.getSecondTitle()));
                plain.add(StockItem.from(item, "home", System.currentTimeMillis()));
                started += item.getPercentWatched() > 0 ? 1 : 0;
            }
        }

        if (ids.isEmpty() || started * 2 > ids.size()) { // "Continue watching"
            return true;
        }

        if (mRecent.preview(ids, channels).size() >= MIN_ROW_CARDS) {
            return true;
        }

        mStock.add(plain, mRecent);
        return false;
    }

    /** Fetch related videos until there are enough in stock. Only while Home is on screen. */
    private void fill() {
        if (!mFilling.compareAndSet(false, true)) {
            return;
        }

        VideoStateService.instance(mContext); // not thread safe: let it be created here, on the main thread

        mExecutor.execute(() -> {
            try {
                fillInt();
            } catch (Throwable e) { // whatever it is, Home goes on without
                android.util.Log.w(TAG, "fill failed: " + e);
            } finally {
                mFilling.set(false);
            }
        });
    }

    private void fillInt() throws InterruptedException {
        ServiceManager service = YouTubeServiceManager.instance();
        long nowMs = System.currentTimeMillis();
        int before = mStock.clean(mRecent, nowMs);

        if (before >= FreshStock.TARGET) {
            return;
        }

        if (service.getSignInService().isSigned()) {
            addAccountVideos(service, nowMs);
        }

        int seeds = 0;
        int failures = 0;
        while (mVisible && seeds < MAX_SEEDS_PER_RUN && failures < MAX_FAILURES
                && mStock.clean(mRecent, nowMs) < FreshStock.TARGET) {
            String seed = mStock.nextSeed(watchedIds(), seenVideoIds(), nowMs);
            if (seed == null) {
                break;
            }

            if (addRelated(service, seed, nowMs)) {
                mStock.markUsed(seed, nowMs);
                seeds++;
            } else {
                failures++;
            }
            Thread.sleep(SEED_PAUSE_MS);
        }

        int after = mStock.clean(mRecent, nowMs);
        write(STOCK_FILE, mStock.save());
        android.util.Log.i(TAG, "stock " + before + " -> " + after + " seeds=" + seeds + " failures=" + failures);
    }

    private boolean addRelated(ServiceManager service, String seed, long nowMs) {
        List<StockItem> items = new ArrayList<>();
        try {
            MediaItemMetadata metadata = service.getMediaItemService().getMetadata(seed);
            List<MediaGroup> groups = metadata != null ? metadata.getSuggestions() : null;
            if (groups != null) {
                for (MediaGroup group : groups) {
                    collect(group, seed, nowMs, items);
                }
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "related videos: " + e);
        }
        mStock.add(items, mRecent);
        return !items.isEmpty();
    }

    /** Signed in: new uploads of the subscriptions, and what was watched on the other devices. */
    private void addAccountVideos(ServiceManager service, long nowMs) {
        try {
            if (nowMs - mHistoryMs > HISTORY_MS) {
                MediaGroup history = service.getContentService().getHistory();
                List<String> ids = new ArrayList<>();
                if (history != null && history.getMediaItems() != null) {
                    for (MediaItem item : history.getMediaItems()) {
                        if (item != null && item.getVideoId() != null && !item.isShorts()) {
                            ids.add(item.getVideoId());
                        }
                    }
                    mHistoryMs = nowMs;
                }
                mHistory = ids;
                mRecent.markWatched(ids);
            }

            if (nowMs - mSubscriptionsMs > SUBSCRIPTIONS_MS) {
                List<StockItem> items = new ArrayList<>();
                collect(service.getContentService().getSubscriptions(), "subscriptions", nowMs, items);
                mStock.add(items, mRecent);
                mSubscriptionsMs = nowMs;
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "account videos: " + e);
        }
    }

    private static void collect(MediaGroup group, String source, long nowMs, List<StockItem> result) {
        if (group == null || group.getMediaItems() == null) {
            return;
        }
        for (MediaItem item : group.getMediaItems()) {
            StockItem stockItem = StockItem.from(item, source, nowMs);
            if (stockItem != null) {
                result.add(stockItem);
            }
        }
    }

    /** Watched here, latest first, then watched elsewhere. */
    private List<String> watchedIds() {
        List<String> result = new ArrayList<>();
        VideoStateService states = VideoStateService.instance(mContext);
        if (states != null) {
            for (State state : new ArrayList<>(states.getStates())) {
                Video video = state != null ? state.video : null;
                if (video != null && video.videoId != null && !video.isLive && !video.isShorts
                        && (state.positionMs >= MIN_WATCHED_MS || state.positionMs * 3 > state.durationMs && state.durationMs > 0)) {
                    result.add(0, video.videoId);
                }
            }
        }
        result.addAll(mHistory);
        return result;
    }

    private List<String> seenVideoIds() {
        List<String> result = new ArrayList<>();
        for (String key : mRecent.lastSeen(100)) {
            if (key.indexOf(':') < 0) { // see keyOf
                result.add(key);
            }
        }
        return result;
    }

    private void logShown() {
        if (mRecent.shown() > 0) {
            android.util.Log.i(TAG, "shown=" + mRecent.shown() + " repeated=" + mRecent.repeated());
        }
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

    private static HomeFeedData enabledOrNull() {
        Context context = GlobalPreferences.context();
        if (context == null) {
            return null;
        }

        try {
            HomeFeedData data = instance(context);
            return data.isFreshHomeEnabled() ? data : null;
        } catch (Throwable e) { // a storage failure must never empty the feed
            android.util.Log.e(TAG, "unavailable: " + e);
            return null;
        }
    }

    private String read(String name) {
        File file = new File(mContext.getFilesDir(), name);
        if (!file.exists()) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) file.length() + 1);
            byte[] buffer = new byte[16 * 1024];
            for (int n = in.read(buffer); n > 0; n = in.read(buffer)) {
                out.write(buffer, 0, n);
            }
            return out.toString("UTF-8");
        } catch (Exception e) {
            android.util.Log.w(TAG, "read " + name + ": " + e);
            return null;
        }
    }

    private void write(String name, String data) {
        File file = new File(mContext.getFilesDir(), name);
        File part = new File(mContext.getFilesDir(), name + ".part");
        try {
            try (FileOutputStream out = new FileOutputStream(part)) {
                out.write(data.getBytes("UTF-8"));
            }
            if (!part.renameTo(file)) {
                android.util.Log.w(TAG, "can't replace " + name);
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "write " + name + ": " + e);
        }
    }
}
