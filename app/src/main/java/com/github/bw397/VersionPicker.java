package com.github.bw397;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.DoubleConsumer;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** Part of a dialog that lists the releases of something, and installs the one that's picked. */
abstract class VersionPicker extends VBox {
    private final String product;
    private final ComboBox<GitHubRelease> versions = new ComboBox<>();
    private final Button install = new Button("Install");
    private final ProgressBar progress = new ProgressBar(0);
    private final Label status = new Label();
    private final ReadOnlyBooleanWrapper busy = new ReadOnlyBooleanWrapper();
    private Thread worker;

    VersionPicker(String product, Path directory) {
        super(8);
        this.product = product;
        versions.setPrefWidth(230);
        versions.setConverter(new StringConverter<>() {
            @Override
            public String toString(GitHubRelease release) {
                return release == null ? "" : label(release);
            }

            @Override
            public GitHubRelease fromString(String text) {
                throw new UnsupportedOperationException(); // It isn't editable.
            }
        });
        versions.valueProperty().addListener((obs, old, now) -> update());
        install.setMinWidth(Button.USE_PREF_SIZE);
        install.setOnAction(e -> {
            if (versions.getItems().isEmpty()) {
                start();
            } else {
                install(versions.getValue());
            }
        });
        progress.setMaxWidth(Double.MAX_VALUE);
        status.setWrapText(true);
        status.setMinHeight(Label.USE_PREF_SIZE);
        getChildren().addAll(new HBox(8, versions, install), new Label("Kept in " + directory),
                progress, status);
        update();
    }

    /** Off the FX thread. */
    abstract List<GitHubRelease> fetch() throws IOException, InterruptedException;

    /** Off the FX thread. */
    abstract void install(GitHubRelease release, DoubleConsumer progress)
            throws IOException, InterruptedException;

    abstract Optional<String> installedVersion();

    /** Called once the list has come, if there's anything in it. */
    abstract void onFetched();

    abstract void onInstalled(GitHubRelease release);

    /** What to say if there's nothing to list. */
    abstract String noVersions();

    /** Whether it's installing something. */
    ReadOnlyBooleanProperty busyProperty() {
        return busy.getReadOnlyProperty();
    }

    void focusInstall() {
        install.requestFocus();
    }

    void setStatus(String text) {
        status.setText(text);
    }

    /** Gets the list of releases. */
    void start() {
        install.setDisable(true);
        status.setText("Getting the list of versions from GitHub…");
        Background.start(this::fetch, this::setReleases, e -> {
            status.setText("Could not get the list of versions: " + Background.message(e));
            install.setText("Try again");
            install.setDisable(false);
        });
    }

    /** Stops any installation. */
    void cancel() {
        if (worker != null) {
            worker.interrupt();
        }
    }

    /** Shows any change in which version is installed. */
    void refresh() {
        GitHubRelease selected = versions.getValue();
        List<GitHubRelease> releases = List.copyOf(versions.getItems());
        versions.getItems().setAll(releases); // So that the labels are brought up to date.
        versions.setValue(selected);
        update();
    }

    private String label(GitHubRelease release) {
        boolean latest = release == versions.getItems().getFirst();
        boolean installed = installedVersion().equals(Optional.of(release.version()));
        return release.version()
                + (latest && installed ? " (latest, installed)"
                : latest ? " (latest)" : installed ? " (installed)" : "");
    }

    private void update() {
        versions.setDisable(busy.get() || versions.getItems().isEmpty());
        progress.setVisible(busy.get());
        GitHubRelease release = versions.getValue();
        if (release == null) {
            return;
        }
        Optional<String> installed = installedVersion();
        int difference =
                installed.map(v -> GitHubRelease.compare(release.version(), v)).orElse(1);
        install.setText(installed.isEmpty() ? "Install"
                : difference > 0 ? "Upgrade" : difference < 0 ? "Downgrade" : "Installed");
        install.setDisable(busy.get() || difference == 0);
    }

    private void setReleases(List<GitHubRelease> releases) {
        status.setText(releases.isEmpty() ? noVersions() : "");
        versions.getItems().setAll(releases);
        if (!releases.isEmpty()) {
            versions.setValue(releases.getFirst());
        }
        update();
        if (!releases.isEmpty()) {
            onFetched();
        }
    }

    private void install(GitHubRelease release) {
        progress.setProgress(0);
        status.setText("Downloading " + product + " " + release.version() + "…");
        setBusy(true);
        worker = Background.start(() -> {
            install(release, done -> Platform.runLater(() -> progress.setProgress(done)));
            return release;
        }, installed -> {
            status.setText(product + " " + release.version() + " is installed.");
            onInstalled(installed);
            setBusy(false);
            refresh();
        }, e -> {
            status.setText("Could not install it: " + Background.message(e));
            setBusy(false);
        });
    }

    private void setBusy(boolean value) {
        busy.set(value);
        update();
    }
}
