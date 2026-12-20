package com.tumuyan.ncnn.realsr;

import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 图像处理器类，负责管理后台任务和进程执行。
 *
 * 每个任务拥有独立的 {@link Task} 状态（取消标记、终止回调标记、进程句柄），
 * 避免旧任务的回调污染新任务的 UI / 通知状态。使用单线程执行器保证任务顺序执行。
 */
public class ImageProcessor {
    private static final String TAG = "ImageProcessor";

    private final Object lock = new Object();
    private final ExecutorService executorService;
    private volatile Task activeTask;

    public interface ProcessCallback {
        void onProgress(String line);

        void onCompleted(String result, boolean success);

        void onError(String error);

        /** 用户主动取消任务后的唯一终止回调。 */
        void onCancelled();
    }

    /** 单个任务的所有可变状态，任务之间互不共享。 */
    private static final class Task {
        final String command;
        final String workingDir;
        final ProcessCallback callback;
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AtomicBoolean terminalDelivered = new AtomicBoolean(false);
        volatile Future<?> future;
        volatile Process process;
        volatile boolean ownsProcessGroup;

        Task(String command, String workingDir, ProcessCallback callback) {
            this.command = command;
            this.workingDir = workingDir;
            this.callback = callback;
        }
    }

    public ImageProcessor() {
        this.executorService = Executors.newSingleThreadExecutor();
    }

    /**
     * 提交新任务。被替换的旧任务会被静默取消（不回调，因为新任务会接管 UI/通知状态），
     * 从而杜绝旧任务完成回调覆盖新任务状态的问题。
     */
    public void executeCommand(String command, String workingDir, ProcessCallback callback) {
        synchronized (lock) {
            Task previous = activeTask;
            if (previous != null) {
                cancelTaskInternal(previous, false);
            }
            Task task = new Task(command, workingDir, callback);
            activeTask = task;
            task.future = executorService.submit(() -> runProcess(task));
        }
    }

    private void runProcess(Task task) {
        StringBuilder resultBuilder = new StringBuilder();
        boolean success = false;
        Process process = null;

        try {
            Log.d(TAG, "Executing command: " + task.command);
            // 进程创建、句柄发布与命令提交必须整体受锁保护：
            // 取消方要么早于它（此处 return，绝不启动 shell），要么晚于它（能看到
            // 已发布的句柄并销毁进程），不存在"取消了却仍执行命令"的窗口。
            synchronized (lock) {
                if (task.cancelled.get()) {
                    return;
                }
                process = startProcess(task, task.workingDir); // 可重入
                if (process == null) {
                    return;
                }

                OutputStream os = process.getOutputStream();
                StringBuilder setup = new StringBuilder("cd ")
                        .append(task.workingDir)
                        .append("; chmod +x *ncnn 2>/dev/null; export LD_LIBRARY_PATH=")
                        .append(task.workingDir);
                if (task.ownsProcessGroup) {
                    // setsid 使 shell 成为独立进程组组长；收到 SIGTERM 时把信号转发给整个
                    // 进程组，避免 realsr-ncnn / magick 等子进程变成孤儿继续运行。
                    // 仅在确认 setsid 成功时才使用 -$$，否则可能误伤应用所在进程组。
                    setup.append("; trap 'kill -TERM -$$ 2>/dev/null; exit 143' TERM INT HUP");
                }
                setup.append('\n');

                os.write(setup.toString().getBytes(StandardCharsets.UTF_8));
                // 取消标志在锁外设置，这里再检查一次，避免取消已发出仍提交命令。
                if (task.cancelled.get()) {
                    return;
                }
                os.write((task.command + "\n").getBytes(StandardCharsets.UTF_8));
                os.write("exit\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
                os.close();
            }

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (task.cancelled.get() || Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException("Task cancelled");
                }
                // 过滤无用日志
                if (line.contains("unused DT entry")) continue;
                if (line.startsWith("CPU Group:")) continue;
                if (line.startsWith("(last_midr")) continue;
                if (line.startsWith("Error tunning info")) continue;

                Log.d(TAG, line);
                resultBuilder.append(line).append('\n');
                if (!task.cancelled.get() && isActive(task)) {
                    safeProgress(task, line);
                }
            }

            int exitCode = process.waitFor();
            success = (exitCode == 0);
            Log.d(TAG, "Process finished with exit code: " + exitCode);
        } catch (InterruptedException | IOException e) {
            // 流被关闭 / 线程被中断通常是取消造成的，不向调用方报告错误。
            if (!task.cancelled.get()) {
                Log.w(TAG, "Process interrupted or stream failed", e);
                safeError(task, e.getMessage());
            } else {
                Log.i(TAG, "Task cancelled during process execution");
            }
        } catch (Exception e) {
            Log.e(TAG, "Error executing process", e);
            if (!task.cancelled.get()) {
                safeError(task, e.getMessage());
            }
        } finally {
            destroyProcess(task, process);
            // 终止回调的“认领”与 activeTask 的释放必须在同一把锁内完成，
            // 否则新任务可能在旧任务认领前注册，旧回调随后污染新任务状态。
            boolean claimed = false;
            synchronized (lock) {
                if (task.terminalDelivered.compareAndSet(false, true)) {
                    claimed = true;
                    if (activeTask == task) {
                        activeTask = null;
                    }
                }
            }
            // 取消由 cancelTaskInternal() 统一投递 onCancelled；此处只负责正常完成。
            if (claimed && !task.cancelled.get()) {
                safeCompleted(task, resultBuilder.toString(), success);
            }
        }
    }

    /**
     * 启动 shell；优先使用 setsid 获得独立进程组，失败时回退到普通 sh。
     * 进程创建、取消检查与句柄发布在同一把锁内完成，取消方要么看到 null，
     * 要么看到已发布的句柄，不会出现“取消了却仍然启动命令”的窗口。
     */
    private Process startProcess(Task task, String workingDir) throws IOException {
        synchronized (lock) {
            if (task.cancelled.get()) {
                return null;
            }
            ProcessBuilder builder = new ProcessBuilder("setsid", "sh");
            builder.directory(new File(workingDir));
            builder.redirectErrorStream(true);
            try {
                Process process = builder.start();
                task.ownsProcessGroup = true;
                task.process = process;
                return process;
            } catch (IOException e) {
                Log.i(TAG, "setsid unavailable; falling back to plain sh", e);
                builder = new ProcessBuilder("sh");
                builder.directory(new File(workingDir));
                builder.redirectErrorStream(true);
                task.ownsProcessGroup = false;
                Process process = builder.start();
                task.process = process;
                return process;
            }
        }
    }

    private void destroyProcess(Task task, Process process) {
        synchronized (lock) {
            Process p = process != null ? process : task.process;
            if (p == null) {
                return;
            }
            try {
                p.destroy();
            } catch (Exception e) {
                Log.w(TAG, "Failed to destroy process", e);
            }
            task.process = null;
        }
    }

    /** 用户主动取消：投递唯一一次 onCancelled，交由调用方清理前台服务/UI 状态。 */
    public void cancelCurrentTask() {
        Task task;
        synchronized (lock) {
            task = activeTask;
        }
        if (task == null) {
            return;
        }
        if (cancelTaskInternal(task, true)) {
            safeCancelled(task);
        }
    }

    /**
     * @param notify 是否投递 onCancelled（被新任务替换时不投递，避免破坏新任务状态）
     * @return 是否应由调用方投递 onCancelled
     */
    private boolean cancelTaskInternal(Task task, boolean notify) {
        if (task == null || !task.terminalDelivered.compareAndSet(false, true)) {
            return false;
        }
        task.cancelled.set(true);

        Future<?> future = task.future;
        if (future != null && !future.isDone()) {
            future.cancel(true);
        }
        synchronized (lock) {
            destroyProcess(task, null);
            if (activeTask == task) {
                activeTask = null;
            }
        }
        return notify;
    }

    public void shutdown() {
        Task task;
        synchronized (lock) {
            task = activeTask;
        }
        // 服务销毁时不回调已经/正在销毁的 Activity，只做静默清理。
        if (task != null) {
            cancelTaskInternal(task, false);
        }
        executorService.shutdownNow();
    }

    private boolean isActive(Task task) {
        return activeTask == task;
    }

    private void safeProgress(Task task, String line) {
        try {
            if (task.callback != null) task.callback.onProgress(line);
        } catch (Exception e) {
            Log.w(TAG, "onProgress callback failed", e);
        }
    }

    private void safeCompleted(Task task, String result, boolean success) {
        try {
            if (task.callback != null) task.callback.onCompleted(result, success);
        } catch (Exception e) {
            Log.w(TAG, "onCompleted callback failed", e);
        }
    }

    private void safeError(Task task, String error) {
        boolean claimed = false;
        synchronized (lock) {
            if (task.terminalDelivered.compareAndSet(false, true)) {
                claimed = true;
                if (activeTask == task) {
                    activeTask = null;
                }
            }
        }
        if (!claimed) return;
        try {
            if (task.callback != null) task.callback.onError(error);
        } catch (Exception e) {
            Log.w(TAG, "onError callback failed", e);
        }
    }

    private void safeCancelled(Task task) {
        try {
            if (task.callback != null) task.callback.onCancelled();
        } catch (Exception e) {
            Log.w(TAG, "onCancelled callback failed", e);
        }
    }
}
