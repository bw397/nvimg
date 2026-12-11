package com.github.bw397;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** Chooses between the system's nvim and a managed one, and installs versions of the latter. */
final class NvimDialog extends Dialog<ButtonType> {
    /** Work that can throw, done off the FX thread. */
    private interface Job<T> {
        T run() throws IOException, InterruptedException;
    }

    private final NvimBinary running;
    private final RadioButton system = new RadioButton();
    private final RadioButton managed = new RadioButton();
    private final ComboBox<NvimRelease> versions = new ComboBox<>();
    private final Button install = new Button("Install");
    private final ProgressBar progress = new ProgressBar(0);
    private final Label status = new Label();
    private final Optional<Path> systemPath = NvimBinary.findOnPath();
    private boolean systemTooOld;
    private Thread worker;
    private boolean busy;

    /**
     * @param running the nvim in use, or null if there's a problem starting one
     * @param problem what that is
     */
    NvimDialog(NvimBinary running, String problem) {
        this.running = running;
        setTitle("Neovim");

        Label heading = new Label(running == null ? problem
                : "Changing this restarts Neovim, and then reopens your tabs.");
        heading.setWrapText(true);
        ToggleGroup group = new ToggleGroup();
        system.setToggleGroup(group);
        managed.setToggleGroup(group);
        group.selectedToggleProperty().addListener((obs, old, now) -> update());

        versions.setPrefWidth(230);
        versions.setConverter(new StringConverter<>() {
            @Override
            public String toString(NvimRelease release) {
                return release == null ? "" : label(release);
            }

            @Override
            public NvimRelease fromString(String text) {
                throw new UnsupportedOperationException(); // It isn't editable.
            }
        });
        versions.valueProperty().addListener((obs, old, now) -> update());
        install.setMinWidth(Button.USE_PREF_SIZE);
        install.setOnAction(e -> {
            if (versions.getItems().isEmpty()) {
                fetch();
            } else {
                install(versions.getValue());
            }
        });
        HBox controls = new HBox(8, versions, install);
        Label directory = new Label("Kept in " + NvimBinary.directory());
        progress.setMaxWidth(Double.MAX_VALUE);
        status.setWrapText(true);
        status.setMinHeight(Label.USE_PREF_SIZE);
        VBox details = new VBox(8, controls, directory, progress, status);
        details.setPadding(new Insets(0, 0, 0, 26)); // In line with the radio buttons' text.
        VBox content = new VBox(14, heading, system, managed, details);
        content.setPrefWidth(480);

        getDialogPane().setContent(content);
        getDialogPane().getButtonTypes().addAll(ButtonType.OK, running != null ? ButtonType.CANCEL
                : new ButtonType("Quit", ButtonBar.ButtonData.CANCEL_CLOSE));
        ok().setText(running != null ? "OK" : "Start");
        ok().addEventFilter(ActionEvent.ACTION,
                e -> NvimBinary.setUseManaged(managed.isSelected()));
        setOnHidden(e -> {
            if (worker != null) {
                worker.interrupt();
            }
        });

        setSystemText("");
        boolean hasManaged = hasManaged();
        if (hasManaged && (NvimBinary.useManaged() || systemPath.isEmpty())) {
            managed.setSelected(true);
        } else if (systemPath.isPresent()) {
            system.setSelected(true);
        }
        update();
        fetch();
        if (systemPath.isPresent()) {
            start(NvimBinary.SYSTEM::version, this::setSystemVersion,
                    e -> setSystemText(", which doesn't work"));
        }
    }

    private Button ok() {
        return (Button) getDialogPane().lookupButton(ButtonType.OK);
    }

    private void setSystemText(String version) {
        system.setText("System Neovim (" + systemPath.map(Path::toString)
                .orElse("not found on your PATH") + version + ")");
    }

    private void setSystemVersion(String version) {
        systemTooOld = !NvimRelease.isSupported(version);
        setSystemText(", " + version + (systemTooOld ? ", which is too old" : ""));
        if (systemTooOld && system.isSelected()) {
            if (hasManaged()) {
                managed.setSelected(true);
            } else {
                system.setSelected(false);
            }
        }
        update();
    }

    /** Whether there's a managed nvim that we can use. */
    private static boolean hasManaged() {
        return NvimBinary.installedVersion().filter(NvimRelease::isSupported).isPresent();
    }

    private String label(NvimRelease release) {
        boolean latest = release == versions.getItems().getFirst();
        boolean installed = NvimBinary.installedVersion().equals(Optional.of(release.version()));
        return release.version()
                + (latest && installed ? " (latest, installed)"
                : latest ? " (latest)" : installed ? " (installed)" : "");
    }

    /** Makes the controls suit what's installed and selected. */
    private void update() {
        Optional<String> installed = NvimBinary.installedVersion();
        managed.setText("Managed by nvimg (" + installed.orElse("not installed")
                + (installed.isPresent() && !hasManaged() ? ", which is too old" : "") + ")");
        system.setDisable(busy || systemPath.isEmpty() || systemTooOld);
        managed.setDisable(busy || !hasManaged());
        versions.setDisable(busy || versions.getItems().isEmpty());
        progress.setVisible(busy);
        ok().setDisable(busy || !system.isSelected() && !managed.isSelected());

        NvimRelease release = versions.getValue();
        if (release == null) {
            return;
        }
        int difference = installed.map(v -> NvimRelease.compare(release.version(), v)).orElse(1);
        install.setText(installed.isEmpty() ? "Install"
                : difference > 0 ? "Upgrade" : difference < 0 ? "Downgrade" : "Installed");
        install.setDisable(busy || difference == 0);
    }

    private void fetch() {
        install.setDisable(true);
        status.setText("Getting the list of versions from GitHub…");
        start(NvimRelease::fetch, this::setReleases, e -> {
            status.setText("Could not get the list of versions: " + message(e));
            install.setText("Try again");
            install.setDisable(false);
        });
    }

    private void setReleases(List<NvimRelease> releases) {
        status.setText(releases.isEmpty() ? "Neovim has no builds for this system." : "");
        versions.getItems().setAll(releases);
        if (!releases.isEmpty()) {
            versions.setValue(releases.getFirst());
        }
        update();
        if (ok().isDisabled()) {
            install.requestFocus(); // As there's nothing to start.
        }
    }

    private void install(NvimRelease release) {
        busy = true;
        progress.setProgress(0);
        status.setText("Downloading Neovim " + release.version() + "…");
        update();
        Path directory = NvimBinary.directory();
        worker = start(() -> {
            release.install(directory, done -> Platform.runLater(() -> progress.setProgress(done)));
            return release;
        }, this::installed, e -> {
            busy = false;
            status.setText("Could not install it: " + message(e));
            update();
        });
    }

    private void installed(NvimRelease release) {
        // Leave the one being replaced: there may be an nvim still running from it.
        Set<String> keep = new HashSet<>(Set.of(release.version()));
        NvimBinary.installedVersion().ifPresent(keep::add);
        if (running != null && running.managed()) {
            keep.add(Path.of(running.command()).getParent().getParent().getFileName().toString());
        }
        NvimBinary.setInstalledVersion(release.version());
        start(() -> {
            NvimRelease.prune(NvimBinary.directory(), keep);
            return null;
        }, result -> { }, e -> System.err.println("nvimg: could not delete old Neovim: " + e));

        busy = false;
        status.setText("Neovim " + release.version() + " is installed.");
        managed.setSelected(true);
        update();
        // So that the labels are brought up to date.
        List<NvimRelease> releases = List.copyOf(versions.getItems());
        versions.getItems().setAll(releases);
        versions.setValue(release);
        ok().fire(); // Installing it means wanting to use it.
    }

    private static String message(Exception e) {
        return e.getMessage() != null ? e.getMessage() : "could not connect";
    }

    /** Does a job on another thread and then, unless it's interrupted, one of the others on this. */
    private static <T> Thread start(Job<T> job, Consumer<T> onSuccess,
            Consumer<Exception> onFailure) {
        return Thread.ofPlatform().daemon().name("nvim-install").start(() -> {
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
}
