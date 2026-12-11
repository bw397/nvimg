package com.github.bw397;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.application.Application;

/**
 * Entry point. Deliberately not a JavaFX {@link Application} itself, so as to be able to hand
 * over to an instance already running without starting JavaFX.
 */
public final class App {
    private App() {}

    /** Takes any number of files, each opened in a tab, along with any nvim options. */
    public static void main(String[] args) {
        if (List.of(args).equals(List.of(Updates.PRINT_VERSION))) {
            System.out.println(Updates.running());
            return;
        }
        switch (SingleInstance.launch(socketDirectory(), filesOnly(args))) {
            case SingleInstance.Result.HandedOver() -> { }
            case SingleInstance.Result.Start(Optional<SingleInstance> instance) -> {
                NvimgApplication.singleInstance = instance;
                Application.launch(NvimgApplication.class, args);
            }
        }
    }

    /**
     * The arguments as absolute paths, or empty if there are nvim options among them: those
     * only make sense for an nvim that's starting up.
     */
    static Optional<List<String>> filesOnly(String... args) {
        List<String> files = new ArrayList<>();
        boolean options = true;
        for (String arg : args) {
            if (options && arg.equals("--")) {
                options = false;
            } else if (options && (arg.startsWith("-") || arg.startsWith("+"))) {
                return Optional.empty();
            } else {
                // Leave URLs, which nvim can open too.
                files.add(arg.contains("://") ? arg
                        : Path.of(arg).toAbsolutePath().normalize().toString());
            }
        }
        return Optional.of(files);
    }

    /** Somewhere only this user has access to. */
    private static Path socketDirectory() {
        String runtime = System.getenv("XDG_RUNTIME_DIR");
        return runtime != null && !runtime.isEmpty()
                ? Path.of(runtime)
                : Path.of(System.getProperty("user.home"), ".cache", "nvimg");
    }
}
