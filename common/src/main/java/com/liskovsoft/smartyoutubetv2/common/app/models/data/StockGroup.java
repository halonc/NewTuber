package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;

import java.util.ArrayList;
import java.util.List;

/**
 * NEWTUBE(fresh-home): a Home row made of {@link FreshStock}. It has no next page. The file is the
 * same in SmartTuber and NewTuber: change both.
 */
public final class StockGroup implements MediaGroup {
    private final String mTitle;
    private final List<MediaItem> mItems;

    public StockGroup(String title, List<StockItem> items) {
        mTitle = title;
        mItems = new ArrayList<>(items);
    }

    @Override
    public int getType() {
        return TYPE_HOME;
    }

    @Override
    public List<MediaItem> getMediaItems() {
        return mItems;
    }

    @Override
    public String getTitle() {
        return mTitle;
    }

    @Override
    public String getChannelId() {
        return null;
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
    public String getNextPageKey() {
        return null;
    }

    @Override
    public String getChannelUrl() {
        return null;
    }

    @Override
    public boolean isEmpty() {
        return mItems.isEmpty();
    }
}
