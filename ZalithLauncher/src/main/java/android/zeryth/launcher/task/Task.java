package android.zeryth.launcher.task;

  import java.util.concurrent.Callable;
  import java.util.concurrent.Executor;
  import java.util.function.Consumer;

  public class Task<T> {
      private Runnable mRunnable;
      private Callable<T> mCallable;
      private Executor mExecutor;
      private Executor mEndedExecutor;
      private Consumer<T> mEndedConsumer;

      public static <T> Task<T> runTask(Executor executor, Callable<T> callable) {
          Task<T> task = new Task<>();
          task.mCallable = callable;
          task.mExecutor = executor;
          return task;
      }

      public static <T> Task<T> runTask(Callable<T> callable) {
          Task<T> task = new Task<>();
          task.mCallable = callable;
          task.mExecutor = TaskExecutors.getIO();
          return task;
      }

      public static Task<Void> runTask(Runnable runnable) {
          return runTask(TaskExecutors.getAndroidUI(), runnable);
      }

      public static Task<Void> runTask(Executor executor, Runnable runnable) {
          Task<Void> task = new Task<>();
          task.mRunnable = () -> executor.execute(runnable);
          return task;
      }

      public Task<T> ended(Executor executor, Consumer<T> consumer) {
          mEndedExecutor = executor;
          mEndedConsumer = consumer;
          return this;
      }

      public Task<T> finallyTask(Runnable r) { return this; }
      public Task<T> onSuccess(Runnable r) { return this; }

      public void execute() {
          if (mCallable != null) {
              Executor ex = mExecutor != null ? mExecutor : TaskExecutors.getIO();
              ex.execute(() -> {
                  T result;
                  try {
                      result = mCallable.call();
                  } catch (Exception ignored) {
                      return;
                  }
                  if (mEndedConsumer != null) {
                      Executor ee = mEndedExecutor != null ? mEndedExecutor : TaskExecutors.getAndroidUI();
                      T r = result;
                      ee.execute(() -> mEndedConsumer.accept(r));
                  }
              });
          } else if (mRunnable != null) {
              mRunnable.run();
          }
      }
  }
