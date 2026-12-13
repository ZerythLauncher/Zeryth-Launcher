package net.kdt.pojavlaunch;

import android.graphics.Color;
import android.os.Bundle;
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.drawerlayout.widget.DrawerLayout;

import android.zeryth.launcher.databinding.ActivityCustomControlsBinding;
import android.zeryth.launcher.feature.background.BackgroundManager;
import android.zeryth.launcher.feature.background.BackgroundType;
import android.zeryth.launcher.ui.activity.BaseActivity;
import android.zeryth.launcher.ui.subassembly.view.GameMenuViewWrapper;

import net.kdt.pojavlaunch.customcontrols.ControlLayout;
import net.kdt.pojavlaunch.customcontrols.EditorExitable;

import java.io.IOException;

public class CustomControlsActivity extends BaseActivity implements EditorExitable {
	public static final String BUNDLE_CONTROL_PATH = "control_path";
	private ActivityCustomControlsBinding binding;
	private String mControlPath = null;

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		parseBundle();
		binding = ActivityCustomControlsBinding.inflate(getLayoutInflater());
		setContentView(binding.getRoot());

		ControlLayout controlLayout = binding.customctrlControllayout;
		DrawerLayout drawerLayout = binding.customctrlDrawerlayout;
		FrameLayout drawerNavigationView = binding.customctrlNavigationView;

		new GameMenuViewWrapper(this, v -> {
			boolean open = drawerLayout.isDrawerOpen(drawerNavigationView);

			if (open) drawerLayout.closeDrawer(drawerNavigationView);
			else drawerLayout.openDrawer(drawerNavigationView);
		}, false).setVisibility(true);

		BackgroundManager.setBackgroundImage(this, BackgroundType.CUSTOM_CONTROLS, binding.backgroundView, null);

		drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
		drawerLayout.setScrimColor(Color.TRANSPARENT);
		binding.controlsTip.postDelayed(() -> binding.controlsTip.setVisibility(android.view.View.GONE), 5000);
		drawerLayout.addDrawerListener(new DrawerLayout.DrawerListener() {
			@Override public void onDrawerSlide(android.view.View drawerView, float slideOffset) {}
			@Override public void onDrawerOpened(android.view.View drawerView) {
				// The hint has served its purpose once the menu is first opened.
				binding.controlsTip.setVisibility(android.view.View.GONE);
			}
			@Override public void onDrawerClosed(android.view.View drawerView) {}
			@Override public void onDrawerStateChanged(int newState) {}
		});

		androidx.compose.ui.platform.ComposeView composeView = new androidx.compose.ui.platform.ComposeView(this);
		composeView.setContent(android.zeryth.launcher.ui.subassembly.menu.ControlMenuComposeKt.controlMenuContent(
				CustomControlsActivity.this, CustomControlsActivity.this, controlLayout, true));

		drawerNavigationView.addView(composeView);
		controlLayout.setModifiable(true);
		try {
			if (mControlPath == null) controlLayout.loadLayout((String) null);
			else controlLayout.loadLayout(mControlPath);
		} catch (IOException e) {
			Tools.showError(this, e);
		}

		getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
			@Override
			public void handleOnBackPressed() {
				binding.customctrlControllayout.askToExit(CustomControlsActivity.this);
			}
		});
	}

	private void parseBundle() {
		Bundle bundle = getIntent().getExtras();
		if (bundle != null) {
			mControlPath = bundle.getString(BUNDLE_CONTROL_PATH);
		}
	}

	@Override
	public boolean shouldIgnoreNotch() {
		// Allow drawing into the display cutout (short edge in landscape);
		// MODE_NEVER letterboxes a black bar over the notch area.
		return true;
	}

	@Override
	public void exitEditor() {
		finish();
	}
}
