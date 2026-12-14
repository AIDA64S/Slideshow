package org.teacon.slides.renderer;

import net.minecraft.client.Minecraft;
import org.teacon.slides.Slideshow;
import org.teacon.slides.cache.ImageCache;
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
    private static final AtomicReference<ConcurrentHashMap<String, SlideState>> sCache;

    static {
        sCache = new AtomicReference<>(new ConcurrentHashMap<>());
    }

    private static int cleanerTimer = 0;
    private static long animationTick = 0L;

    private static final int RECYCLE_SECONDS = 120; // 2min
    private static final int RETRY_INTERVAL_SECONDS = 30; // 30s
    private static final int CLEANER_INTERVAL_SECONDS = 720; // 12min


    public static void tick(Minecraft minecraft) {
        // Fallback drain for the paced GPU upload queue (normally drained after each frame render pass).
        SlideDecodeService.processUploads();
        if (!minecraft.isPaused()) {
            if (++animationTick % 20 == 0) {
                ConcurrentHashMap<String, SlideState> map = sCache.getAcquire();
                if (!map.isEmpty()) {
                    map.entrySet().removeIf(entry -> entry.getValue().update());
                }
                if (++cleanerTimer > CLEANER_INTERVAL_SECONDS) {
                    int n = ImageCache.getInstance().cleanResources();
                    if (n != 0) {
                        Slideshow.LOGGER.debug("Cleanup {} http cache image resources", n);
                    }
                    cleanerTimer = 0;
                }
            }
        }
    }

    public static void onPlayerLeft() {
        Minecraft.getInstance().execute(() -> {
            ConcurrentHashMap<String, SlideState> map = sCache.getAndSet(new ConcurrentHashMap<>());
            map.values().forEach(s -> {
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
        ConcurrentHashMap<String, SlideState> map = sCache.getAcquire();
        SlideState state = map.get(location);
        if (state == null) {
            state = map.computeIfAbsent(location, SlideState::new);
        }
        return state.getWithUpdate();
    }


    private Slide mSlide;
    private State mState;
    private final AtomicReference<CompletableFuture<TextureProvider>> mPendingTexture = new AtomicReference<>();
    private volatile boolean mCancelled;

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
            ImageCache.getInstance().getResource(uri, true).thenCompose(data -> {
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
                    // timeout or cancellation
                    Minecraft.getInstance().execute(textureProvider::close);
                }
            }).exceptionally(e -> {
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

    private void cancelLoading() {
        mCancelled = true;
        if (mState == State.LOADING) {
            mState = State.LOADED;
        }
        CompletableFuture<TextureProvider> future = mPendingTexture.getAndSet(null);
        if (future != null) {
            future.cancel(false);
        }
    }

    @Nonnull
    private Slide getWithUpdate() {
        if (mState != State.FAILED) {
            mCounter = RECYCLE_SECONDS;
        }
        return mSlide;
    }

    private boolean update() {
        if (--mCounter < 0) {
            Minecraft.getInstance().execute(() -> {
                if (mState == State.LOADED) {
                    assert mSlide instanceof ImageSlide;
                    mSlide.close();
                } else if (mState == State.LOADING) {
                    assert mSlide == Slide.loading();
                    // timeout
                    cancelLoading();
                } else {
                    assert mSlide instanceof IconSlide;
                    assert mState == State.FAILED;
                }
            });
            return true;
        }
        return false;
    }

    @Nullable
    public static URI createURI(@Nonnull String location) {
        if (!location.isEmpty()) {
            try {
                return URI.create(location);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    @Nonnull
    private static CompletableFuture<TextureProvider> createTexture(byte[] data) {
        return SlideDecodeService.createTexture(data);
    }

    public enum State {
        FAILED, LOADING, NORMAL, LOADED;
    }
}
