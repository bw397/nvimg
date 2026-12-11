package com.github.bw397;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.DoubleConsumer;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.VBox;

/** Chooses between the system's nvim and a managed one, and installs versions of the latter. */
final class NvimDialog extends Dialog<ButtonType> {
    private final NvimBinary running;
    private final RadioButton system = new RadioButton();
    private final RadioButton managed = new RadioButton();
    private final VersionPicker picker = new VersionPicker("Neovim", NvimBinary.directory()) {
        @Override
        List<GitHubRelease> fetch() throws IOException, InterruptedException {
            return NvimRelease.fetch();
        }

        @Override
        void install(GitHubRelease release, DoubleConsumer progress)
                throws IOException, InterruptedException {
            NvimRelease.install(release, NvimBinary.directory(), progress);
        }

        @Override
        Optional<String> installedVersion() {
            return NvimBinary.installedVersion();
        }

        @Override
        void onFetched() {
            if (ok().isDisabled()) {
                focusInstall(); // As there's nothing to start.
            }
        }

        @Override
        void onInstalled(GitHubRelease release) {
            installed(release);
        }

        @Override
        String noVersions() {
            return "Neovim has no builds for this system.";
        }
    };
    private final Optional<Path> systemPath = NvimBinary.findOnPath();
    private boolean systemTooOld;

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

        picker.busyProperty().addListener((obs, old, now) -> update());
        picker.setPadding(new Insets(0, 0, 0, 26)); // In line with the radio buttons' text.
        VBox content = new VBox(14, heading, system, managed, picker);
        content.setPrefWidth(480);

        getDialogPane().setContent(content);
        getDialogPane().getButtonTypes().addAll(ButtonType.OK, running != null ? ButtonType.CANCEL
                : new ButtonType("Quit", ButtonBar.ButtonData.CANCEL_CLOSE));
        ok().setText(running != null ? "OK" : "Start");
        ok().addEventFilter(ActionEvent.ACTION,
                e -> NvimBinary.setUseManaged(managed.isSelected()));
        setOnHidden(e -> picker.cancel());

        setSystemText("");
        boolean hasManaged = hasManaged();
        if (hasManaged && (NvimBinary.useManaged() || systemPath.isEmpty())) {
            managed.setSelected(true);
        } else if (systemPath.isPresent()) {
            system.setSelected(true);
        }
        update();
        picker.start();
        if (systemPath.isPresent()) {
            Background.start(NvimBinary.SYSTEM::version, this::setSystemVersion,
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

    /** Makes the controls suit what's installed and selected. */
    private void update() {
        boolean busy = picker.busyProperty().get();
        Optional<String> installed = NvimBinary.installedVersion();
        managed.setText("Managed by nvimg (" + installed.orElse("not installed")
                + (installed.isPresent() && !hasManaged() ? ", which is too old" : "") + ")");
        system.setDisable(busy || systemPath.isEmpty() || systemTooOld);
        managed.setDisable(busy || !hasManaged());
        ok().setDisable(busy || !system.isSelected() && !managed.isSelected());
    }

    private void installed(GitHubRelease release) {
        // Leave the one being replaced: there may be an nvim still running from it.
        Set<String> keep = new HashSet<>(Set.of(release.version()));
        NvimBinary.installedVersion().ifPresent(keep::add);
        if (running != null && running.managed()) {
            keep.add(Path.of(running.command()).getParent().getParent().getFileName().toString());
        }
        NvimBinary.setInstalledVersion(release.version());
        Background.start(() -> {
            GitHubRelease.prune(NvimBinary.directory(), keep);
            return null;
        }, result -> { }, e -> System.err.println("nvimg: could not delete old Neovim: " + e));
        managed.setSelected(true);
        update();
        Platform.runLater(ok()::fire); // Installing it means wanting to use it.
    }
}
