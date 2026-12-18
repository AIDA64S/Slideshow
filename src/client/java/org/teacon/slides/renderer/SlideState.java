package org.teacon.slides.renderer;

import net.minecraft.client.Minecraft;
import org.teacon.slides.Slideshow;
import org.teacon.slides.cache.ImageCache;
import org.teacon.slides.projector.ProjectorBlockEntity;
import org.teacon.slides.slide.IconSlide;
import org.teacon.slides.slide.ImageSlide;
import org.teacon.slides.slide.Slide;
import org.teacon.slides.texture.SlideDecodeService;
import org.teacon.slides.texture.TextureProvider;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.net.URI;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

public final class SlideState {
    private static final AtomicReference<ConcurrentHashMap<String, SlideState>> sCache =
            new AtomicReference<>(new ConcurrentHashMap<>());
    private static long animationTick = 0L;
    private static final int RECYCLE_SECONDS = 120;
    private static final int RETRY_INTERVAL_SECONDS = 30;
    private Slide mSlide;
    private State mState;
    private final AtomicReference<CompletableFuture<TextureProvider>> mPendingTexture = new AtomicReference<>();
    private volatile boolean mCancelled;
    private volatile boolean mRetired;
    private int mCounter;

    private SlideState(String location) {
        URI uri = createURI(location);
        if (uri == null) {
            mSlide = Slide.failed();
            mState = State.FAILED;
            mCounter = RETRY_INTERVAL_SECONDS;
        } else {
            mSlide = Slide.loading();
            mState = State.LOADING;
            mCounter = RECYCLE_SECONDS;
            ImageCache.getInstance().getResource(uri).thenCompose(data -> {
                if (mCancelled) {
                    return CompletableFuture.failedFuture(new CancellationException("Slide removed"));
                }
                CompletableFuture<TextureProvider> future = SlideDecodeService.createTexture(data);
                mPendingTexture.set(future);
                if (mCancelled) {
                    if (mPendingTexture.compareAndSet(future, null)) {
                        future.cancel(false);
                    }
                    return CompletableFuture.failedFuture(new CancellationException("Slide removed"));
                }
                return future;
            }).thenAccept(textureProvider -> {
                mPendingTexture.set(null);
                if (mState == State.LOADING) {
                    mSlide = Slide.make(textureProvider);
                    mState = State.LOADED;
                } else {
                    Minecraft.getInstance().execute(textureProvider::close);
                }
            }).exceptionally(_ -> {
                mPendingTexture.set(null);
                Minecraft.getInstance().execute(() -> {
                    if (mState == State.LOADING) {
                        mSlide = Slide.failed();
                        mState = State.FAILED;
                        mCounter = RETRY_INTERVAL_SECONDS;
                    }
                });
                return null;
            });
        }
    }

    public static void tick(Minecraft minecraft) {
        if (!minecraft.isPaused() && ++animationTick % 20 == 0) {
            ConcurrentHashMap<String, SlideState> map = sCache.getAcquire();
            if (!map.isEmpty()) {
                map.entrySet().removeIf(entry -> entry.getValue().update());
            }
        }
    }

    public static void onPlayerLeft() {
        Minecraft.getInstance().execute(() -> {
            ConcurrentHashMap<String, SlideState> map = sCache.getAndSet(new ConcurrentHashMap<>());
            map.values().forEach(s -> {
                s.mRetired = true;
                s.cancelLoading();
                s.mSlide.close();
            });
            Slideshow.LOGGER.debug("Release {} slide images", map.size());
            map.clear();
        });
    }

    public static long getAnimationTick() {
        return animationTick;
    }

    public static Slide getSlide(@Nonnull String location) {
        if (location.isEmpty()) {
            return null;
        }
        return getState(location).getWithUpdate();
    }

    @Nonnull
    static SlideState getState(@Nonnull String location) {
        ConcurrentHashMap<String, SlideState> map = sCache.getAcquire();
        SlideState state = map.get(location);
        if (state == null) {
            state = map.computeIfAbsent(location, SlideState::new);
        }
        return state;
    }

    boolean isRetired() {
        return mRetired;
    }

    @Nullable
    public static URI createURI(@Nonnull String location) {
        if (!ProjectorBlockEntity.ProjectorBlockEntityData.isValidLocation(location)
                || location.isEmpty()) {
            return null;
        }
        try {
            return URI.create(location);
        } catch (Exception e) {
            return null;
        }
    }

    private void cancelLoading() {
        mCancelled = true;
        mState = State.CLOSED;
        CompletableFuture<TextureProvider> future = mPendingTexture.getAndSet(null);
        if (future != null) {
            future.cancel(false);
        }
    }

    @Nonnull
    Slide getWithUpdate() {
        if (mState == State.LOADING || mState == State.LOADED) {
            mCounter = RECYCLE_SECONDS;
        }
        return mSlide;
    }

    private boolean update() {
        if (--mCounter < 0) {
            mRetired = true;
            Minecraft.getInstance().execute(() -> {
                if (mState == State.LOADED) {
                    assert mSlide instanceof ImageSlide;
                    mSlide.close();
                } else if (mState == State.LOADING) {
                    assert mSlide == IconSlide.DEFAULT_LOADING;
                    cancelLoading();
                } else {
                    assert mState == State.FAILED || mState == State.CLOSED;
                    assert mState != State.FAILED || mSlide instanceof IconSlide;
                }
            });
            return true;
        }
        return false;
    }

    public enum State {
        FAILED, LOADING, LOADED, CLOSED
    }
}
