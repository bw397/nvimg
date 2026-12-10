package com.github.bw397;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import org.msgpack.core.ExtensionTypeHeader;
import org.msgpack.core.MessagePack;
import org.msgpack.core.MessagePacker;
import org.msgpack.core.MessageUnpacker;

/**
 * An {@code nvim --embed} child process, spoken to with msgpack-RPC over stdin/stdout.
 *
 * <p>Decoded values are plain Java objects: {@code Long}, {@code Double}, {@code Boolean},
 * {@code String}, {@code List}, {@code Map} or null. Buffer/Window/Tabpage handles decode to
 * their {@code Long} id, which the nvim API accepts in their place.
 */
final class NvimRpc {
    private static final int REQUEST = 0;
    private static final int RESPONSE = 1;
    private static final int NOTIFICATION = 2;

    private final Process process;
    private final MessagePacker packer;
    private final AtomicLong nextId = new AtomicLong();
    private final Map<Long, CompletableFuture<Object>> pending = new ConcurrentHashMap<>();
    private final BiConsumer<String, List<?>> onNotification;
    private final Runnable onExit;
    private volatile boolean closed;

    /** Writes happen here so that a busy nvim can never block the UI thread. */
    private final ExecutorService writer = Executors.newSingleThreadExecutor(
            r -> Thread.ofPlatform().daemon().name("nvim-writer").unstarted(r));

    /** Both callbacks are invoked on the reader thread. */
    NvimRpc(NvimBinary binary, List<String> nvimArgs,
            BiConsumer<String, List<?>> onNotification, Runnable onExit) throws IOException {
        this.onNotification = onNotification;
        this.onExit = onExit;
        List<String> args = new ArrayList<>(List.of("--embed"));
        args.addAll(nvimArgs);
        process = binary.process(args)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        packer = MessagePack.newDefaultPacker(new BufferedOutputStream(process.getOutputStream()));
        Thread.ofPlatform().daemon().name("nvim-reader").start(this::readLoop);

        // nvim doesn't load the user's config until a UI attaches, so this comes first.
        notify("nvim_exec_lua", script("completion.lua"), List.of());
    }

    /** The text of one of our Lua scripts. */
    static String script(String name) throws IOException {
        try (InputStream in = NvimRpc.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    CompletableFuture<Object> request(String method, Object... args) {
        long id = nextId.getAndIncrement();
        CompletableFuture<Object> future = new CompletableFuture<>();
        pending.put(id, future);
        send(Arrays.asList(REQUEST, id, method, Arrays.asList(args)));
        if (closed && pending.remove(id) != null) {
            future.completeExceptionally(new IOException("nvim has exited"));
        }
        return future;
    }

    void notify(String method, Object... args) {
        send(Arrays.asList(NOTIFICATION, method, Arrays.asList(args)));
    }

    boolean isClosed() {
        return closed;
    }

    /** Closes nvim's stdin, which makes an embedded nvim quit. */
    void close() {
        try {
            writer.execute(() -> {
                try {
                    packer.close();
                } catch (IOException e) {
                    process.destroy();
                }
            });
        } catch (RejectedExecutionException e) {
            // Already closed.
        }
    }

    private void send(Object message) {
        try {
            writer.execute(() -> {
                try {
                    pack(packer, message);
                    packer.flush();
                } catch (IOException e) {
                    // nvim is gone; the reader thread sees EOF and reports the exit.
                }
            });
        } catch (RejectedExecutionException e) {
            // nvim has already exited.
        }
    }

    private void readLoop() {
        try (MessageUnpacker in = MessagePack.newDefaultUnpacker(process.getInputStream())) {
            while (in.hasNext()) {
                handle((List<?>) unpack(in));
            }
        } catch (IOException e) {
            // Broken pipe: nvim died. Handled the same way as EOF.
        } catch (RuntimeException e) {
            e.printStackTrace();
        } finally {
            closed = true;
            writer.shutdown();
            try {
                // It may still be tidying up, such as by deleting its swap files.
                process.waitFor(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            process.destroy();
            IOException gone = new IOException("nvim has exited");
            pending.values().forEach(f -> f.completeExceptionally(gone));
            pending.clear();
            onExit.run();
        }
    }

    private void handle(List<?> message) {
        switch (((Long) message.get(0)).intValue()) {
            case REQUEST -> send(Arrays.asList(
                    RESPONSE, message.get(1), "nvimg does not handle requests", null));
            case RESPONSE -> {
                CompletableFuture<Object> future = pending.remove((Long) message.get(1));
                if (future == null) {
                    return;
                }
                Object error = message.get(2);
                if (error == null) {
                    future.complete(message.get(3));
                } else {
                    // Errors arrive as [type, text].
                    Object text = error instanceof List<?> l && l.size() > 1 ? l.get(1) : error;
                    future.completeExceptionally(new NvimException(String.valueOf(text)));
                }
            }
            case NOTIFICATION -> onNotification.accept(
                    (String) message.get(1), (List<?>) message.get(2));
            default -> throw new IllegalStateException("Bad msgpack-rpc message: " + message);
        }
    }

    /** An error returned by an nvim API call. */
    static final class NvimException extends Exception {
        NvimException(String message) {
            super(message);
        }
    }

    static void pack(MessagePacker out, Object value) throws IOException {
        switch (value) {
            case null -> out.packNil();
            case Boolean b -> out.packBoolean(b);
            case Integer i -> out.packInt(i);
            case Long l -> out.packLong(l);
            case Double d -> out.packDouble(d);
            case String s -> out.packString(s);
            case List<?> list -> {
                out.packArrayHeader(list.size());
                for (Object item : list) {
                    pack(out, item);
                }
            }
            case Map<?, ?> map -> {
                out.packMapHeader(map.size());
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    pack(out, entry.getKey());
                    pack(out, entry.getValue());
                }
            }
            default -> throw new IllegalArgumentException("Cannot pack " + value.getClass());
        }
    }

    static Object unpack(MessageUnpacker in) throws IOException {
        switch (in.getNextFormat().getValueType()) {
            case NIL -> {
                in.unpackNil();
                return null;
            }
            case BOOLEAN -> {
                return in.unpackBoolean();
            }
            case INTEGER -> {
                return in.unpackLong();
            }
            case FLOAT -> {
                return in.unpackDouble();
            }
            case STRING -> {
                // Not unpackString(): nvim may send bytes that aren't valid UTF-8, which it rejects.
                byte[] bytes = in.readPayload(in.unpackRawStringHeader());
                return new String(bytes, StandardCharsets.UTF_8);
            }
            case BINARY -> {
                byte[] bytes = in.readPayload(in.unpackBinaryHeader());
                return new String(bytes, StandardCharsets.UTF_8);
            }
            case ARRAY -> {
                int size = in.unpackArrayHeader();
                List<Object> list = new ArrayList<>(size);
                for (int i = 0; i < size; i++) {
                    list.add(unpack(in));
                }
                return list;
            }
            case MAP -> {
                int size = in.unpackMapHeader();
                Map<Object, Object> map = new LinkedHashMap<>();
                for (int i = 0; i < size; i++) {
                    Object key = unpack(in);
                    map.put(key, unpack(in));
                }
                return map;
            }
            case EXTENSION -> {
                // Buffer/Window/Tabpage: the payload is the msgpack-encoded integer handle.
                ExtensionTypeHeader header = in.unpackExtensionTypeHeader();
                byte[] payload = in.readPayload(header.getLength());
                try (MessageUnpacker handle = MessagePack.newDefaultUnpacker(payload)) {
                    return handle.unpackLong();
                }
            }
            default -> throw new UncheckedIOException(new IOException("Unknown msgpack type"));
        }
    }
}
