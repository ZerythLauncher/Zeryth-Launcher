package io.github.juanluci.starling;

import android.app.Activity;
import android.os.Bundle;

/**
 * Minimal stand-in for Starling's diagnostics screen (not ported in this
 * integration): finishes immediately so the engine's diagnostics request
 * degrades gracefully instead of crashing on a missing activity.
 */
public class DiagnosticsActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        finish();
    }
}
