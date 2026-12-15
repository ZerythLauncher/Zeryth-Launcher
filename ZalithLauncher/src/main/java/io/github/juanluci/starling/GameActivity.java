package io.github.juanluci.starling;

import android.content.Intent;

/** Native game component; StarlingActivity keeps the existing Java/JNI bridge API. */
public final class GameActivity extends StarlingActivity {

    /**
     * Zeryth integration: the engine ends a process by design (finish_and_exit
     * then _exit, and onDestroy kills its pid), which is harmless in the
     * game's own :game process. When hosted by Zeryth (routed home extra),
     * bring the hosting launcher forward first so Quit Game returns to
     * Zeryth instead of closing the app. The in-game Launcher button path
     * (restart into LauncherActivity) does not come through here.
     */
    @Override
    public void finish() {
        try {
            String routedHome = getIntent() != null
                    ? getIntent().getStringExtra("zeryth_rust_home")
                    : null;
            if (!zerythForwardHandled && !zerythRestarting
                    && routedHome != null && !routedHome.isEmpty()) {
                Intent back = new Intent(
                        this, android.zeryth.launcher.ui.activities.MainActivity.class);
                back.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(back);
            }
        } catch (Exception ignored) {
            // Falling through to a plain finish still closes only :game.
        }
        super.finish();
    }
}
