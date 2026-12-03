package ag.companion;

import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

/**
 * targetSdk 35 draws activities edge to edge. This pads a root view so its
 * content stays clear of the status bar and the navigation bar.
 */
final class AgSystemBarInsets {
    private AgSystemBarInsets() {
    }

    static View apply(View root) {
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int[] bars = bars(insets);
            view.setPadding(view.getPaddingLeft(), bars[0], view.getPaddingRight(), bars[1]);
            return insets;
        });
        return root;
    }

    @SuppressWarnings("deprecation")
    static int[] bars(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            return new int[] {bars.top, bars.bottom};
        }
        return new int[] {insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetBottom()};
    }
}
