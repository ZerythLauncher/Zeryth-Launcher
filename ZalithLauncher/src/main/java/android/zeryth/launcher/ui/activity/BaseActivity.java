package android.zeryth.launcher.ui.activity;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

/**
 * Minimal shim for ZL1-ported activities (CustomControlsActivity).
 * ZL1's BaseActivity wires locale, storage permissions, renderers and plugins;
 * the ZL2-based app already handles those at the Compose/application level, so
 * the editor activity only needs the AppCompat base + notch hook.
 */
public abstract class BaseActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    /** @return Whether or not the notch should be ignored */
    public boolean shouldIgnoreNotch() {
        return false;
    }
}
