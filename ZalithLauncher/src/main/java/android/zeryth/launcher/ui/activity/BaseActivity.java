package android.zeryth.launcher.ui.activity;

import android.os.Bundle;

import android.content.res.Configuration;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import net.kdt.pojavlaunch.Tools;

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
        // ZL1 BaseActivity initializes display metrics here; ControlLayout
        // positions/sizes every control from Tools.currentDisplayMetrics, so
        // skipping this leaves all controls at 0x0 invisible.
        Tools.updateWindowSize(this);
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        Tools.setFullscreen(this);
        Tools.ignoreNotch(shouldIgnoreNotch(), this);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        Tools.updateWindowSize(this);
    }

    /** @return Whether or not the notch should be ignored */
    public boolean shouldIgnoreNotch() {
        return false;
    }
}
