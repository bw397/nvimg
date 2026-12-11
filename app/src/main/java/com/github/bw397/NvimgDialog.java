package com.github.bw397;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.function.DoubleConsumer;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

/** Installs other versions of nvimg itself. */
final class NvimgDialog extends Dialog<Void> {
    private final Button revert = new Button(
            "Go back to the original (" + Updates.original() + ")");
    private final VersionPicker picker = new VersionPicker("nvimg", Updates.directory()) {
        @Override
        List<GitHubRelease> fetch() throws IOException, InterruptedException {
            return Updates.fetch();
        }

        @Override
        void install(GitHubRelease release, DoubleConsumer progress)
                throws IOException, InterruptedException {
            Updates.install(release, progress);
        }

        @Override
        Optional<String> installedVersion() {
            return Optional.of(Updates.next());
        }

        @Override
        void onFetched() {
            focusInstall();
        }

        @Override
        void onInstalled(GitHubRelease release) {
            changed();
        }

        @Override
        String noVersions() {
            return "There are no versions to install yet. Those before " + Updates.OLDEST
                    + " have to be installed by hand.";
        }
    };

    NvimgDialog() {
        setTitle("nvimg");
        Label heading = new Label("This is nvimg " + Updates.running() + ". If you install another "
                + "version, it's used from the next time you start nvimg.");
        heading.setWrapText(true);
        heading.setMinHeight(Label.USE_PREF_SIZE);
        revert.managedProperty().bind(revert.visibleProperty());
        revert.setVisible(Updates.installed().isPresent());
        revert.disableProperty().bind(picker.busyProperty());
        revert.setOnAction(e -> revert());
        VBox content = new VBox(14, heading, picker, revert);
        content.setPrefWidth(480);
        getDialogPane().setContent(content);
        getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        setOnHidden(e -> picker.cancel());
        picker.start();
    }

    private void revert() {
        try {
            Updates.revert();
        } catch (IOException e) {
            picker.setStatus("Could not go back: " + Background.message(e));
            return;
        }
        picker.refresh();
        changed();
    }

    private void changed() {
        revert.setVisible(Updates.installed().isPresent());
        String next = Updates.next();
        picker.setStatus(next.equals(Updates.running())
                ? "nvimg " + next + " will go on being used."
                : "To use nvimg " + next + ", quit nvimg and start it again.");
    }
}
