package com.github.bw397;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * Lets later launches hand their files to the nvimg that's already running.
 *
 * <p>The first instance holds a file lock, which the OS releases however the process ends, and
 * listens on a Unix socket beside it.
 */
final class SingleInstance {
    private static final long TIMEOUT_MILLIS = 5000;
    private static final long RETRY_MILLIS = 50;

    /** Kept so as to hold the lock until the process ends. */
    @SuppressWarnings({"FieldCanBeLocal", "unused"})
    private final FileLock lock;
    private final ServerSocketChannel server;

    private SingleInstance(FileLock lock, ServerSocketChannel server) {
        this.lock = lock;
        this.server = server;
    }

    /** What to do about a launch. */
    sealed interface Result {
        /** A running instance has taken the files, so there is nothing left to do. */
        record HandedOver() implements Result {}

        /** Start up, and then {@link #listen} if an instance is given. */
        record Start(Optional<SingleInstance> instance) implements Result {}
    }

    /**
     * Hands over to the running instance, or failing that becomes it.
     *
     * @param files the files to hand over, or empty if this launch needs its own instance
     */
    static Result launch(Path directory, Optional<List<String>> files) {
        // By display, as a window on another one would be out of sight.
        String display = Optional.ofNullable(System.getenv("DISPLAY")).orElse("");
        String name = "nvimg" + display.replaceAll("[^A-Za-z0-9]", "_");
        Path socket = directory.resolve(name + ".sock");
        try {
            Files.createDirectories(directory);
            FileChannel lockFile = FileChannel.open(directory.resolve(name + ".lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MILLIS);
            // Retry, as the other instance may be just starting or just exiting.
            do {
                FileLock lock = lockFile.tryLock();
                if (lock != null) {
                    Files.deleteIfExists(socket); // Left by an instance that crashed.
                    ServerSocketChannel server =
                            ServerSocketChannel.open(StandardProtocolFamily.UNIX);
                    server.bind(UnixDomainSocketAddress.of(socket));
                    return new Result.Start(Optional.of(new SingleInstance(lock, server)));
                }
                if (files.isEmpty()) {
                    return new Result.Start(Optional.empty());
                }
                if (send(socket, files.get())) {
                    return new Result.HandedOver();
                }
                Thread.sleep(RETRY_MILLIS);
            } while (System.nanoTime() < deadline);
        } catch (IOException e) {
            System.err.println("nvimg: can't share a window with other launches: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return new Result.Start(Optional.empty());
    }

    /** Starts passing on files from later launches, on another thread. */
    void listen(Consumer<List<String>> onFiles) {
        Thread.ofPlatform().daemon().name("single-instance").start(() -> {
            while (server.isOpen()) {
                try (SocketChannel client = server.accept();
                        DataInputStream in = new DataInputStream(Channels.newInputStream(client));
                        DataOutputStream out =
                                new DataOutputStream(Channels.newOutputStream(client))) {
                    int count = in.readInt();
                    List<String> files = new ArrayList<>();
                    for (int i = 0; i < count; i++) {
                        files.add(in.readUTF());
                    }
                    onFiles.accept(files);
                    out.writeBoolean(true);
                } catch (IOException e) {
                    // That client went away. Carry on with the next.
                }
            }
        });
    }

    private static boolean send(Path socket, List<String> files) throws InterruptedException {
        CompletableFuture<Boolean> sent = new CompletableFuture<>();
        Thread.ofPlatform().daemon().start(() -> {
            try (SocketChannel channel = SocketChannel.open(UnixDomainSocketAddress.of(socket));
                    DataInputStream in = new DataInputStream(Channels.newInputStream(channel));
                    DataOutputStream out =
                            new DataOutputStream(Channels.newOutputStream(channel))) {
                out.writeInt(files.size());
                for (String file : files) {
                    out.writeUTF(file);
                }
                sent.complete(in.readBoolean());
            } catch (IOException e) {
                sent.complete(false);
            }
        });
        try {
            return sent.get(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException e) {
            return false;
        }
    }
}
