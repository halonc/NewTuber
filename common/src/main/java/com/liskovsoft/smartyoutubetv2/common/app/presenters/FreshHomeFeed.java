package com.liskovsoft.smartyoutubetv2.common.app.presenters;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.prefs.HomeFeedData;

import java.util.List;

import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.core.ObservableSource;
import io.reactivex.rxjava3.functions.Function;

/**
 * NEWTUBE(fresh-home): YouTube's Home between rows of videos the user has not seen
 * ({@link HomeFeedData}). The same in SmartTuber and NewTuber except for the RxJava imports (2 / 3).
 */
final class FreshHomeFeed {
    private FreshHomeFeed() {
    }

    static Observable<List<MediaGroup>> wrap(Observable<List<MediaGroup>> home) {
        return Observable.defer(() -> {
            HomeFeedData.Load load = new HomeFeedData.Load(); // each subscription is a loading of its own
            Function<Throwable, ObservableSource<List<MediaGroup>>> onError =
                    error -> HomeFeedData.hasRows(load) ? Observable.empty() : Observable.error(error);

            // An empty page of YouTube's is passed on: the phone counts pages
            return RxHelper.fromCallable(() -> HomeFeedData.topRows(load)).filter(rows -> !rows.isEmpty())
                    .concatWith(home.map(page -> HomeFeedData.onHomePage(load, page)).onErrorResumeNext(onError))
                    .concatWith(RxHelper.fromCallable(() -> HomeFeedData.bottomRows(load)).filter(rows -> !rows.isEmpty()));
        });
    }
}
