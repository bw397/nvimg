package com.github.bw397;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.function.Consumer;
import javafx.application.Platform;

/** Slow work for dialogs, such as downloads. */
final class Background {
    private Background() {}

    /** Work that can throw, done off the FX thread. */
    interface Job<T> {
        T run() throws IOException, InterruptedException;
    }

    /** Does a job on another thread and then, unless it's interrupted, one of the others on FX's. */
    static <T> Thread start(Job<T> job, Consumer<T> onSuccess, Consumer<Exception> onFailure) {
        return Thread.ofPlatform().daemon().name("background").start(() -> {
            try {
                T result = job.run();
                Platform.runLater(() -> onSuccess.accept(result));
            } catch (InterruptedException | InterruptedIOException e) {
                // The dialog was closed.
            } catch (IOException | RuntimeException e) {
                Platform.runLater(() -> onFailure.accept(e));
            }
        });
    }

    static String message(Exception e) {
        return e.getMessage() != null ? e.getMessage() : "could not connect";
    }
}
