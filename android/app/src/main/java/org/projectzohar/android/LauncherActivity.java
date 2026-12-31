package org.projectzohar.android;

import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.FrameLayout;

/** The launcher: the program without --game. */
public class LauncherActivity extends ZoharActivity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (mBrokenLibraries)
            return;
        Button report = new Button(this);
        report.setText("Report a problem");
        report.setAlpha(0.5f);
        report.setFocusable(false); /* the keys and gamepads stay the program's */
        report.setOnClickListener(view -> new Thread(
            () -> Report.show(this, "Report", Report.make(this, "asked for"))).start());
        addContentView(report, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                                                            FrameLayout.LayoutParams.WRAP_CONTENT,
                                                            Gravity.TOP | Gravity.END));
    }

    @Override
    int firstPictureSeconds() {
        return 12;
    }
}
