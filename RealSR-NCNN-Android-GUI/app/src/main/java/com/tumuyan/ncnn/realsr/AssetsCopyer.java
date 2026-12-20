package com.tumuyan.ncnn.realsr;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import android.content.Context;
import android.content.res.AssetManager;
import android.text.TextUtils;
import android.util.Log;

public class AssetsCopyer {

    private static final String TAG = "AssetsCopyer";

    /**
     * Public entry point (called from MainActivity.onCreate).
     * Kept with the original signature; delegates to the boolean-returning
     * implementation so callers do not need to change.
     */
    public static void releaseAssets(Context context, String assetsDir,
                                     String releaseDir, Boolean skipExistFile) {
        if (!releaseAssetsInternal(context, assetsDir, releaseDir, skipExistFile)) {
            Log.w(TAG, "Not all assets were released successfully (assetsDir=" + assetsDir + ")");
        }
    }

    private static boolean releaseAssetsInternal(Context context, String assetsDir,
                                                 String releaseDir, Boolean skipExistFile) {
        if (TextUtils.isEmpty(releaseDir)) {
            return true;
        }

        releaseDir = releaseDir.replaceFirst("/+$", "");

        if (TextUtils.isEmpty(assetsDir) || assetsDir.equals("/")) {
            assetsDir = "";
        } else {
            assetsDir = assetsDir.replaceFirst("/+$", "");
        }

        AssetManager assets = context.getAssets();
        boolean success = true;
        final boolean skip = skipExistFile != null && skipExistFile;

        String[] fileNames;
        try {
            fileNames = assets.list(assetsDir);
        } catch (IOException e) {
            Log.e(TAG, "Failed to list assets in: " + assetsDir, e);
            return false;
        }
        if (fileNames == null) {
            // assetsDir 本身就是一个文件：直接复制。
            return writeAssetFile(assets, assetsDir,
                    releaseDir + File.separator + assetsDir, skip);
        }

        for (String name : fileNames) {
            String assetPath = TextUtils.isEmpty(assetsDir)
                    ? name : assetsDir + File.separator + name;
            try {
                // AssetManager.list() 对普通文件也可能返回空数组，不能靠数组长度
                // 或 nullness 区分文件/目录。真正可靠的方式是尝试按文件打开：
                // 成功 -> 文件；抛 IOException -> 目录（包括空目录）。
                InputStream in;
                try {
                    in = assets.open(assetPath);
                } catch (IOException notAFile) {
                    if (!releaseAssetsInternal(context, assetPath, releaseDir, skip)) {
                        success = false;
                    }
                    continue;
                }

                try (InputStream stream = in) {
                    if (!writeAssetStream(stream,
                            releaseDir + File.separator + assetPath, skip)) {
                        success = false;
                    }
                }
            } catch (Exception e) {
                // 单个资源失败不影响其余资源。
                success = false;
                Log.e(TAG, "Failed to release asset: " + assetPath, e);
            }
        }
        return success;
    }

    private static boolean writeAssetFile(AssetManager assets, String assetPath,
                                          String targetPath, boolean skipExistFile) {
        try (InputStream in = assets.open(assetPath)) {
            return writeAssetStream(in, targetPath, skipExistFile);
        } catch (IOException e) {
            Log.e(TAG, "Failed to open asset: " + assetPath, e);
            return false;
        }
    }

    /** 使用已打开的流写入目标文件；流由调用方负责关闭。 */
    private static boolean writeAssetStream(InputStream in, String fileName, boolean skipExistFile) {
        File file = new File(fileName);
        if (file.exists()) {
            if (skipExistFile) {
                Log.d(TAG, "skip file: " + fileName);
                return true;
            }
            if (!file.delete()) {
                Log.w(TAG, "Failed to delete existing file: " + fileName);
            }
        }

        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            Log.w(TAG, "Failed to create parent directories: " + parent);
        }

        try (OutputStream os = new FileOutputStream(file)) {
            byte[] buffer = new byte[4112];
            int read;
            while ((read = in.read(buffer)) != -1) {
                os.write(buffer, 0, read);
            }
            os.flush();
            Log.d(TAG, "copied file: " + fileName);
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Failed to write asset to: " + fileName, e);
            return false;
        }
    }
}
