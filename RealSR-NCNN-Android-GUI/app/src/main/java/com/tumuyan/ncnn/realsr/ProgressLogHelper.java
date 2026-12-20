package com.tumuyan.ncnn.realsr;

/**
 * 处理日志与进度文本的辅助类。
 *
 * 进度由工作线程追加，UI 线程读取展示，因此所有访问共享状态的方法都加锁，
 * 避免 StringBuilder 并发读写造成文本错乱或越界异常。
 */
public class ProgressLogHelper {

    private final StringBuilder logBuilder = new StringBuilder();
    private String lastProgressLine = "";
    private long startTime;

    public synchronized void reset() {
        logBuilder.setLength(0);
        lastProgressLine = "";
        startTime = System.currentTimeMillis();
    }

    public static boolean isProgressLine(String line) {
        return line != null && line.matches("\\s*\\d([0-9.]*)%(\\s.+)?");
    }

    public synchronized void appendLine(String line) {
        if (line == null || line.isEmpty()) return;

        if (isProgressLine(line)) {
            lastProgressLine = line;
        } else {
            logBuilder.append(line).append("\n");
            lastProgressLine = "";
        }
    }

    public synchronized String getDisplayText() {
        if (lastProgressLine.isEmpty()) {
            return logBuilder.toString();
        } else {
            return logBuilder.toString() + lastProgressLine;
        }
    }

    public synchronized String getFullLog() {
        return logBuilder.toString();
    }

    public synchronized String getProgressText() {
        if (!lastProgressLine.isEmpty()) {
            return lastProgressLine.trim().split("\\s")[0];
        }
        return "";
    }

    public synchronized boolean hasProgress() {
        return !lastProgressLine.isEmpty();
    }

    public synchronized float getElapsedTimeSeconds() {
        return (System.currentTimeMillis() - startTime) / 1000f;
    }

    public synchronized String getCompletionSummary(boolean success, String modelName, boolean isNcnnCommand) {
        StringBuilder summary = new StringBuilder();

        if (!success) {
            summary.append("\nfail, use ").append(getElapsedTimeSeconds()).append(" second");
        } else {
            summary.append("\nfinish, use ").append(getElapsedTimeSeconds()).append(" second");
        }

        if (isNcnnCommand && modelName != null && !modelName.isEmpty()) {
            summary.append(", ").append(modelName);
        }

        summary.append("\n");
        return summary.toString();
    }
}
