package net.kdt.pojavlaunch;

  import android.view.KeyEvent;
  import java.util.ArrayList;
  import java.util.List;

  /**
   * Compatibility shim: delegates to android.zeryth.launcher.game.input.EfficientAndroidLWJGLKeycode
   * for static methods that exist in the Zeryth implementation.
   */
  public class EfficientAndroidLWJGLKeycode {

      public static boolean containsIndex(int index) {
          return android.zeryth.launcher.game.input.EfficientAndroidLWJGLKeycode.containsIndex(index);
      }

      public static void execKey(KeyEvent event, int valueIndex) {
          android.zeryth.launcher.game.input.EfficientAndroidLWJGLKeycode.execKey(event, valueIndex);
      }

      public static void execKeyIndex(int index) {
          android.zeryth.launcher.game.input.EfficientAndroidLWJGLKeycode.execKeyIndex(index);
      }

      public static short getValueByIndex(int index) {
          return android.zeryth.launcher.game.input.EfficientAndroidLWJGLKeycode.getValueByIndex(index);
      }

      public static int getIndexByKey(int key) {
          return android.zeryth.launcher.game.input.EfficientAndroidLWJGLKeycode.getIndexByKey(key);
      }

      public static int getIndexByValue(int lwjglKey) {
          return android.zeryth.launcher.game.input.EfficientAndroidLWJGLKeycode.getIndexByValue(lwjglKey);
      }

      /**
       * Generates a list of human-readable key names, aligned with the
       * app implementation's keycode table order (spinner selections index into this).
       */
      public static List<String> generateKeyName() {
          return android.zeryth.launcher.game.input.EfficientAndroidLWJGLKeycode.generateKeyName();
      }
  }
  