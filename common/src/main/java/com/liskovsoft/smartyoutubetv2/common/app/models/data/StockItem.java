package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import com.liskovsoft.mediaserviceinterfaces.data.FeedbackEndpoint;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;

/**
 * NEWTUBE(fresh-home): a video in {@link FreshStock}: what a card needs, in a form that survives a
 * restart. Only plain videos get here. The file is the same in SmartTuber and NewTuber: change both.
 */
public final class StockItem implements MediaItem {
    private static final int FIELDS = 14;

    private final String[] mFields;
    private final long mDurationMs;
    private final long mAddedMs;

    private StockItem(String[] fields) {
        mFields = fields;
        mDurationMs = Long.parseLong(fields[11]);
        mAddedMs = Long.parseLong(fields[12]);
    }

    /**
     * @param source where it came from: videos of one source are not put next to each other
     * @return null if the item is not a plain video the user hasn't started
     */
    public static StockItem from(MediaItem item, String source, long nowMs) {
        if (item == null || item.getVideoId() == null || item.getVideoId().isEmpty()
                || item.getTitle() == null || item.getTitle().isEmpty()
                || item.getPlaylistId() != null || item.isLive() || item.isUpcoming() || item.isShorts()
                || item.isMovie() || item.getPercentWatched() > 0) {
            return null;
        }

        return new StockItem(new String[] {
                plain(item.getVideoId()), plain(item.getTitle()), plain(item.getSecondTitle()),
                plain(item.getAuthor()), plain(item.getChannelId()), plain(item.getBadgeText()),
                plain(item.getCardImageUrl()), plain(item.getBackgroundImageUrl()), plain(item.getVideoPreviewUrl()),
                plain(item.getFeedbackToken()), plain(item.getFeedbackToken2()),
                Long.toString(item.getDurationMs()), Long.toString(nowMs), plain(source)
        });
    }

    static StockItem fromLine(String line) {
        String[] fields = line.split("\t", -1);
        if (fields.length != FIELDS || fields[0].isEmpty()) {
            return null;
        }
        try {
            return new StockItem(fields);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    String toLine() {
        StringBuilder sb = new StringBuilder();
        for (String field : mFields) {
            sb.append(sb.length() > 0 ? "\t" : "").append(field);
        }
        return sb.toString();
    }

    private static String plain(CharSequence text) {
        return text == null ? "" : text.toString().replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private String field(int index) {
        return mFields[index].isEmpty() ? null : mFields[index];
    }

    long getAddedMs() {
        return mAddedMs;
    }

    String getSource() {
        return mFields[13];
    }

    String getChannelKey() {
        return channelKey(getChannelId(), getAuthor(), getSecondTitle());
    }

    /** What tells channels apart: related videos often carry only the "author • views • age" line. */
    public static String channelKey(String channelId, String author, CharSequence secondTitle) {
        if (author != null && !author.isEmpty()) {
            return author.trim();
        }
        if (secondTitle != null && secondTitle.toString().contains(Video.TERTIARY_TEXT_DELIM)) {
            return secondTitle.toString().split(Video.TERTIARY_TEXT_DELIM)[0].trim();
        }
        return channelId;
    }

    @Override
    public int getType() {
        return TYPE_VIDEO;
    }

    @Override
    public String getVideoId() {
        return mFields[0];
    }

    @Override
    public int getId() {
        return mFields[0].hashCode();
    }

    @Override
    public String getTitle() {
        return field(1);
    }

    @Override
    public CharSequence getSecondTitle() {
        return field(2);
    }

    @Override
    public String getAuthor() {
        return field(3);
    }

    @Override
    public String getChannelId() {
        return field(4);
    }

    @Override
    public String getBadgeText() {
        return field(5);
    }

    @Override
    public String getCardImageUrl() {
        return field(6);
    }

    @Override
    public String getBackgroundImageUrl() {
        return field(7);
    }

    @Override
    public String getVideoPreviewUrl() {
        return field(8);
    }

    @Override
    public String getFeedbackToken() {
        return field(9);
    }

    @Override
    public String getFeedbackToken2() {
        return field(10);
    }

    @Override
    public long getDurationMs() {
        return mDurationMs;
    }

    @Override
    public boolean isLive() {
        return false;
    }

    @Override
    public boolean isUpcoming() {
        return false;
    }

    @Override
    public boolean isShorts() {
        return false;
    }

    @Override
    public boolean isMovie() {
        return false;
    }

    @Override
    public int getPercentWatched() {
        return 0;
    }

    @Override
    public int getStartTimeSeconds() {
        return 0;
    }

    @Override
    public FeedbackEndpoint getFeedbackEndpoint() {
        return null;
    }

    @Override
    public String getPlaylistId() {
        return null;
    }

    @Override
    public int getPlaylistIndex() {
        return -1;
    }

    @Override
    public String getParams() {
        return null;
    }

    @Override
    public String getReloadPageKey() {
        return null;
    }

    @Override
    public boolean hasNewContent() {
        return false;
    }

    @Override
    public String getContentType() {
        return null;
    }

    @Override
    public String getProductionDate() {
        return null;
    }

    @Override
    public long getPublishedDate() {
        return 0;
    }

    @Override
    public int getWidth() {
        return 0;
    }

    @Override
    public int getHeight() {
        return 0;
    }

    @Override
    public String getAudioChannelConfig() {
        return null;
    }

    @Override
    public String getPurchasePrice() {
        return null;
    }

    @Override
    public String getRentalPrice() {
        return null;
    }

    @Override
    public int getRatingStyle() {
        return 0;
    }

    @Override
    public double getRatingScore() {
        return 0;
    }

    @Override
    public boolean hasUploads() {
        return false;
    }

    @Override
    public String getClickTrackingParams() {
        return null;
    }

    @Override
    public String getSearchQuery() {
        return null;
    }
}
