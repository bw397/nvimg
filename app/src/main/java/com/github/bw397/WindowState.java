package com.github.bw397;

import java.util.Comparator;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.property.DoubleProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;
import javafx.util.Duration;

/** Remembers a window's position and size, and the width of its file explorer, from one run to the next. */
final class WindowState {
    private static final double MIN_SIZE = 100;
    /** At least this much of the title bar's width must be on a screen. */
    private static final double MIN_VISIBLE_WIDTH = 150;
    /** The top of the window must be at least this far above the bottom of a screen. */
    private static final double MIN_VISIBLE_HEIGHT = 80;
    /** How far above the top of a screen the window may be, with its title bar still usable. */
    private static final double MAX_ABOVE = 10;

    private final Preferences prefs =
            Preferences.userNodeForPackage(WindowState.class).node("window");
    private final Stage stage;
    private final DoubleProperty explorerWidth;

    WindowState(Stage stage, DoubleProperty explorerWidth) {
        this.stage = stage;
        this.explorerWidth = explorerWidth;
    }

    /** Call before showing the window. Anything not remembered is left at its default. */
    void restore() {
        double x = prefs.getDouble("x", Double.NaN);
        double y = prefs.getDouble("y", Double.NaN);
        double width = prefs.getDouble("width", Double.NaN);
        double height = prefs.getDouble("height", Double.NaN);
        double explorer = prefs.getDouble("explorerWidth", Double.NaN);
        if (explorer >= 0) {
            explorerWidth.set(explorer);
        }
        // Comparisons with NaN are false, so these also check that there are values.
        if (width >= MIN_SIZE && height >= MIN_SIZE) {
            Rectangle2D limit = largestScreen();
            stage.setWidth(Math.min(width, limit.getWidth()));
            stage.setHeight(Math.min(height, limit.getHeight()));
            if (isReachable(x, y, width)) {
                stage.setX(x);
                stage.setY(y);
                correctOnceShown(x, y);
            }
        }
        // Without a position it gets a default one, but a large window may not fit there, and
        // the window manager has the final say. So check where it ended up.
        onceSettled(this::rescueIfOffScreen);
        if (prefs.getBoolean("maximized", false)) {
            // Only once it has been placed, or it forgets what size to be when unmaximized.
            onceSettled(() -> stage.setMaximized(true));
        }
    }

    private static Rectangle2D largestScreen() {
        return Screen.getScreens().stream().map(Screen::getVisualBounds)
                .max(Comparator.comparingDouble(s -> s.getWidth() * s.getHeight()))
                .orElseThrow();
    }

    /** Runs something when the window has been shown and the window manager has placed it. */
    private void onceSettled(Runnable action) {
        PauseTransition settle = new PauseTransition(Duration.millis(300));
        settle.setOnFinished(e -> action.run());
        stage.addEventHandler(WindowEvent.WINDOW_SHOWN, e -> settle.play());
    }

    /**
     * Some window managers (GNOME's, for one) displace a new window by the size of the title bar
     * they give it. Uncorrected, the window would creep down the screen with every launch.
     */
    private void correctOnceShown(double x, double y) {
        ChangeListener<Number> displaced = new ChangeListener<>() {
            @Override
            public void changed(ObservableValue<? extends Number> property, Number old, Number now) {
                if (!stage.isShowing()) {
                    return;
                }
                stage.xProperty().removeListener(this);
                stage.yProperty().removeListener(this);
                // Later, so that x and y have both been updated.
                Platform.runLater(() -> {
                    stage.setX(x);
                    stage.setY(y);
                });
            }
        };
        stage.xProperty().addListener(displaced);
        stage.yProperty().addListener(displaced);
        // Any movement after this is the user's doing.
        onceSettled(() -> {
            stage.xProperty().removeListener(displaced);
            stage.yProperty().removeListener(displaced);
        });
    }

    /** Saves from now on whenever the window or the file explorer has been moved or resized. */
    void track() {
        // Wait for things to settle: saving on every step of a drag would be wasteful, and when
        // maximizing, the new size may be reported before the fact of being maximized.
        PauseTransition settle = new PauseTransition(Duration.millis(500));
        settle.setOnFinished(e -> save());
        InvalidationListener changed = property -> settle.playFromStart();
        stage.xProperty().addListener(changed);
        stage.yProperty().addListener(changed);
        stage.widthProperty().addListener(changed);
        stage.heightProperty().addListener(changed);
        stage.maximizedProperty().addListener(changed);
        explorerWidth.addListener(changed);
    }

    void save() {
        prefs.putDouble("explorerWidth", explorerWidth.get());
        if (stage.isIconified() || stage.isFullScreen()) {
            return;
        }
        prefs.putBoolean("maximized", stage.isMaximized());
        // While maximized, keep the bounds it would go back to.
        if (!stage.isMaximized()) {
            prefs.putDouble("x", stage.getX());
            prefs.putDouble("y", stage.getY());
            prefs.putDouble("width", stage.getWidth());
            prefs.putDouble("height", stage.getHeight());
        }
        try {
            prefs.flush();
        } catch (BackingStoreException e) {
            System.err.println("nvimg: could not save window position: " + e.getMessage());
        }
    }

    /** Moves the window to the middle of the primary screen if it can't be reached. */
    private void rescueIfOffScreen() {
        if (isReachable(stage.getX(), stage.getY(), stage.getWidth())) {
            return;
        }
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        double width = Math.min(stage.getWidth(), screen.getWidth());
        double height = Math.min(stage.getHeight(), screen.getHeight());
        stage.setWidth(width);
        stage.setHeight(height);
        stage.setX(screen.getMinX() + (screen.getWidth() - width) / 2);
        stage.setY(screen.getMinY() + (screen.getHeight() - height) / 2);
    }

    /**
     * Whether enough of the title bar is on some screen to drag the window by. It might not be
     * if a monitor has been unplugged or its resolution changed. Being only partly off screen
     * is fine: that's likely to be where it was put.
     */
    private static boolean isReachable(double x, double y, double width) {
        return Screen.getScreens().stream().map(Screen::getVisualBounds).anyMatch(s ->
                x + width >= s.getMinX() + MIN_VISIBLE_WIDTH
                        && x <= s.getMaxX() - MIN_VISIBLE_WIDTH
                        && y >= s.getMinY() - MAX_ABOVE
                        && y <= s.getMaxY() - MIN_VISIBLE_HEIGHT);
    }
}
