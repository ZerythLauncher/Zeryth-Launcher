package io.github.juanluci.starling;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

/**
 * Minimal stand-in for Starling's launcher-process activity, covering only
 * what StarlingActivity references: the game-restart hand-off (waits for the
 * old engine process to die, then relaunches the game) and the file-receive
 * entry point (file imports into the engine folder are not wired in this
 * integration yet, so received files are only logged).
 */
public class LauncherActivity extends Activity {

    static final String AFTER = "io.github.juanluci.starling.AFTER";
    static final String MESSAGE = "io.github.juanluci.starling.MESSAGE";

    static void receive(final Activity activity, final Uri file, final Runnable done) {
        Log.w("starling", "file import is not supported in this integration: " + file);
        if (done != null) done.run();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        int after = intent == null ? 0 : intent.getIntExtra(AFTER, 0);
        String message = intent == null ? null : intent.getStringExtra(MESSAGE);
        if (after == 0) {
            finish();
            return;
        }
        TextView text = new TextView(this);
        text.setText(message != null && !message.isEmpty() ? message : "Restarting…");
        text.setTextSize(18f);
        text.setGravity(android.view.Gravity.CENTER);
        setContentView(text);

        new Thread(() -> {
            long deadline = System.currentTimeMillis() + 10_000;
            while (System.currentTimeMillis() < deadline && new java.io.File("/proc/" + after).exists()) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    break;
                }
            }
            runOnUiThread(() -> {
                Intent game = new Intent(LauncherActivity.this, GameActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                String routedHome = getIntent().getStringExtra("zeryth_rust_home");
                if (routedHome != null) game.putExtra("zeryth_rust_home", routedHome);
                startActivity(game);
                finish();
            });
        }, "starling-restart").start();
    }
}
