package com.crawlsight;

import java.util.concurrent.CancellationException;

public final class Cancellation {
    private Cancellation() {}

    public static void check() {
        if (Thread.currentThread().isInterrupted())
            throw new CancellationException("Execution interrupted.");
    }
}
