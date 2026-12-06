package com.rc.novelreader.net;

import java.io.IOException;

/** Installed on the cache worker for cancellation and optional pacing. Includes redirects and rendered retries. */
public final class RequestPace {
    public interface Gate { void await() throws IOException; }
    private static final ThreadLocal<Gate> current = new ThreadLocal<>();
    private RequestPace() {}
    public static void install(Gate gate) { current.set(gate); }
    public static void clear() { current.remove(); }
    static void beforeRequest() throws IOException {
        Gate gate = current.get();
        if (gate != null) gate.await();
    }
}
